package proxy

import (
	"crypto/hmac"
	"crypto/sha256"
	"crypto/sha512"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"

	log "github.com/sirupsen/logrus"
)

const (
	hlsPlaylistPath = "/hls/pl/"
	hlsSegmentPath  = "/hls/seg/"
)

// HLS proxies catchup VOD playlists: upstream m3u8s are rewritten so that
// every nested URI also points back at this server, hiding the CDN and
// enabling optional disk caching.
type HLS struct {
	mgr    *Manager
	client *http.Client
	secret []byte

	cacheDir string
	cacheTTL time.Duration

	sessMu   sync.Mutex
	sessions map[int64]*Session // per tokenID
}

// NewHLS creates the HLS proxy. secret signs the opaque URL keys.
func NewHLS(mgr *Manager, secret, cacheDir string, cacheTTL time.Duration) *HLS {
	if len(secret) == 0 {
		panic("hls proxy requires a secret")
	}
	h := &HLS{
		mgr:      mgr,
		client:   &http.Client{Timeout: 30 * time.Second},
		secret:   []byte(secret),
		cacheDir: cacheDir,
		cacheTTL: cacheTTL,
		sessions: make(map[int64]*Session),
	}
	go h.janitor()
	return h
}

// ---- key signing -------------------------------------------------------

// Sign encodes an upstream URL into a tamper-proof opaque key.
func (h *HLS) Sign(rawurl string) string {
	mac := hmac.New(sha256.New, h.secret)
	mac.Write([]byte(rawurl))
	sum := mac.Sum(nil)

	return base64.RawURLEncoding.EncodeToString([]byte(rawurl)) + "." +
		base64.RawURLEncoding.EncodeToString(sum[:10])
}

// Verify decodes a key back into the upstream URL, checking the signature.
func (h *HLS) Verify(key string) (string, bool) {
	u64, s64, ok := strings.Cut(key, ".")
	if !ok {
		return "", false
	}
	raw, err := base64.RawURLEncoding.DecodeString(u64)
	if err != nil {
		return "", false
	}
	sig, err := base64.RawURLEncoding.DecodeString(s64)
	if err != nil || len(sig) != 10 {
		return "", false
	}

	mac := hmac.New(sha256.New, h.secret)
	mac.Write(raw)
	want := mac.Sum(nil)
	if !hmac.Equal(sig, want[:10]) {
		return "", false
	}
	return string(raw), true
}

// PlaylistURL builds the client-facing URL for a program playlist.
func (h *HLS) PlaylistURL(externalAddr, upstreamURL, token string) string {
	return fmt.Sprintf("%s%s%s?token=%s", externalAddr, hlsPlaylistPath, h.Sign(upstreamURL), token)
}

// ---- handlers ----------------------------------------------------------

// ServePlaylist proxies and rewrites an upstream m3u8.
func (h *HLS) ServePlaylist(w http.ResponseWriter, r *http.Request, key, channelName string, tokenID int64) {
	upstream, ok := h.Verify(key)
	if !ok {
		http.Error(w, "invalid key", http.StatusForbidden)
		return
	}

	body, finalURL, err := h.fetch(upstream, r)
	if err != nil {
		log.WithError(err).WithField("url", upstream).Debug("hls playlist fetch failed")
		http.Error(w, "upstream playlist unavailable", http.StatusBadGateway)
		return
	}

	sess := h.touchSession(tokenID, key, channelName)
	defer sess.addBytes(int64(len(body)))

	base, err := url.Parse(finalURL)
	if err != nil {
		http.Error(w, "invalid upstream url", http.StatusBadGateway)
		return
	}
	token := r.URL.Query().Get("token")

	rewritten := h.rewritePlaylist(string(body), base, token)
	rewritten = completeAiredLookback(rewritten, upstream)

	w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write([]byte(rewritten))
}

// ServeSegment streams one media segment, passing Range requests through and
// caching full responses on disk when enabled.
func (h *HLS) ServeSegment(w http.ResponseWriter, r *http.Request, key, channelName string, tokenID int64) {
	upstream, ok := h.Verify(key)
	if !ok {
		http.Error(w, "invalid key", http.StatusForbidden)
		return
	}

	sess := h.touchSession(tokenID, key, channelName)

	if !h.cacheEnabled() {
		h.streamSegment(w, r, upstream, sess)
		return
	}

	cachePath := h.cachePath(upstream)
	if info, err := os.Stat(cachePath); err == nil && time.Since(info.ModTime()) < h.cacheTTL {
		f, err := os.Open(cachePath)
		if err == nil {
			defer f.Close()
			w.Header().Set("Content-Type", "video/mp2t")
			w.WriteHeader(http.StatusOK)
			n, _ := io.Copy(w, f)
			sess.addBytes(n)
			return
		}
	}

	h.streamAndCache(w, r, upstream, cachePath, sess)
}

func (h *HLS) streamSegment(w http.ResponseWriter, r *http.Request, upstream string, sess *Session) {
	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, upstream, nil)
	if err != nil {
		http.Error(w, "invalid upstream url", http.StatusBadRequest)
		return
	}
	if rng := r.Header.Get("Range"); rng != "" {
		req.Header.Set("Range", rng)
	}

	resp, err := h.client.Do(req)
	if err != nil {
		http.Error(w, "upstream segment unavailable", http.StatusBadGateway)
		return
	}
	defer resp.Body.Close()

	copyHeader(w.Header(), resp.Header, "Content-Type", "Content-Length", "Content-Range", "Accept-Ranges")
	w.WriteHeader(resp.StatusCode)
	n, _ := io.Copy(w, resp.Body)
	sess.addBytes(n)
}

func (h *HLS) streamAndCache(w http.ResponseWriter, r *http.Request, upstream, cachePath string, sess *Session) {
	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, upstream, nil)
	if err != nil {
		http.Error(w, "invalid upstream url", http.StatusBadRequest)
		return
	}
	// Cached entries are always full bodies.
	req.Header.Set("Range", "")

	resp, err := h.client.Do(req)
	if err != nil {
		http.Error(w, "upstream segment unavailable", http.StatusBadGateway)
		return
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK || r.Header.Get("Range") != "" {
		copyHeader(w.Header(), resp.Header, "Content-Type", "Content-Length", "Content-Range", "Accept-Ranges")
		w.WriteHeader(resp.StatusCode)
		n, _ := io.Copy(w, resp.Body)
		sess.addBytes(n)
		return
	}

	if err := os.MkdirAll(filepath.Dir(cachePath), 0o755); err != nil {
		log.WithError(err).Debug("hls cache mkdir failed")
	}

	tmp := cachePath + ".tmp"
	f, err := os.Create(tmp)
	if err != nil {
		// Cache problems must never break playback.
		copyHeader(w.Header(), resp.Header, "Content-Type", "Content-Length")
		w.WriteHeader(resp.StatusCode)
		n, _ := io.Copy(w, resp.Body)
		sess.addBytes(n)
		return
	}

	copyHeader(w.Header(), resp.Header, "Content-Type", "Content-Length")
	w.WriteHeader(resp.StatusCode)
	n, _ := io.Copy(io.MultiWriter(w, f), resp.Body)
	sess.addBytes(n)
	_ = f.Close()
	if err := os.Rename(tmp, cachePath); err != nil {
		_ = os.Remove(tmp)
	}
}

// ---- playlist rewriting ------------------------------------------------

// rewritePlaylist maps every URI inside an m3u8 to a signed local proxy URL.
func (h *HLS) rewritePlaylist(body string, base *url.URL, token string) string {
	lines := strings.Split(body, "\n")
	out := make([]string, 0, len(lines))

	nextURIIsPlaylist := false
	for _, line := range lines {
		trimmed := strings.TrimSpace(line)

		switch {
		case trimmed == "":
			out = append(out, line)
			continue
		case strings.HasPrefix(trimmed, "#EXT-X-STREAM-INF"),
			strings.HasPrefix(trimmed, "#EXT-X-I-FRAME-STREAM-INF"):
			// The URI of a variant may be inline or on the next line.
			line = h.rewriteAttrs(line, base, token, true)
			nextURIIsPlaylist = true
		case strings.HasPrefix(trimmed, "#EXT-X-MEDIA"),
			strings.HasPrefix(trimmed, "#EXT-X-SESSION-KEY"):
			line = h.rewriteAttrs(line, base, token, true)
		case strings.HasPrefix(trimmed, "#EXT-X-KEY"),
			strings.HasPrefix(trimmed, "#EXT-X-MAP"),
			strings.HasPrefix(trimmed, "#EXT-X-PART"),
			strings.HasPrefix(trimmed, "#EXT-X-PRELOAD-HINT"),
			strings.HasPrefix(trimmed, "#EXT-X-RENDITION-REPORT"),
			strings.HasPrefix(trimmed, "#EXT-X-SKIP"):
			line = h.rewriteAttrs(line, base, token, false)
		case strings.HasPrefix(trimmed, "#"):
			// Other tags carry no URIs.
		default:
			// A bare URI line: variant playlist or media segment.
			isPlaylist := nextURIIsPlaylist || strings.HasSuffix(trimmed, ".m3u8")
			line = h.rewriteURI(line, base, token, isPlaylist)
		}
		nextURIIsPlaylist = false
		out = append(out, line)
	}

	return strings.Join(out, "\n")
}

// rewriteAttrs rewrites URI="..." attributes inside a tag line.
func (h *HLS) rewriteAttrs(line string, base *url.URL, token string, isPlaylist bool) string {
	var b strings.Builder
	i := 0
	for {
		j := strings.Index(line[i:], `URI="`)
		if j < 0 {
			b.WriteString(line[i:])
			break
		}
		start := i + j + 5
		end := strings.IndexByte(line[start:], '"')
		if end < 0 {
			b.WriteString(line[i:])
			break
		}
		end += start

		b.WriteString(line[i:start])
		b.WriteString(h.rewriteURI(line[start:end], base, token, isPlaylist))
		b.WriteByte('"')
		i = end + 1
	}
	return b.String()
}

func (h *HLS) rewriteURI(uri string, base *url.URL, token string, isPlaylist bool) string {
	ref, err := url.Parse(strings.TrimSpace(uri))
	if err != nil {
		return uri
	}
	resolved := base.ResolveReference(ref).String()

	path := hlsSegmentPath
	if isPlaylist {
		path = hlsPlaylistPath
	}
	local := fmt.Sprintf("%s%s", path, h.Sign(resolved))
	if token != "" {
		local += "?token=" + token
	}
	return local
}

// ---- helpers -----------------------------------------------------------

// lookbackRangeRe matches the aired range embedded in ysten lookback URLs:
// …/lookback/<channel>/<yyyyMMddHHmmss>/<yyyyMMddHHmmss>/… (CST, UTC+8).
var lookbackRangeRe = regexp.MustCompile(`/lookback/[^/]+/(\d{14})/(\d{14})/`)

// completeAiredLookback appends #EXT-X-ENDLIST to fully-aired catchup windows
// whose upstream playlist never carries the tag. Once the embedded end time has
// passed no new segment can appear, so the frozen sliding window is in effect a
// complete VOD — but without ENDLIST players treat it as a live window and
// cannot resolve a duration (client progress bar / time labels break).
func completeAiredLookback(body, upstream string) string {
	if strings.Contains(body, "#EXT-X-ENDLIST") {
		return body
	}
	m := lookbackRangeRe.FindStringSubmatch(upstream)
	if m == nil {
		return body
	}
	cst := time.FixedZone("CST", 8*3600)
	end, err := time.ParseInLocation("20060102150405", m[2], cst)
	if err != nil {
		return body
	}
	// 60s grace: the nominal end is the last segment's boundary and upstream
	// slicing can land a few seconds late.
	if time.Now().In(cst).Before(end.Add(60 * time.Second)) {
		return body
	}
	return strings.TrimRight(body, "\n") + "\n#EXT-X-ENDLIST"
}

func (h *HLS) fetch(rawurl string, r *http.Request) (body []byte, finalURL string, err error) {
	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, rawurl, nil)
	if err != nil {
		return nil, "", err
	}
	resp, err := h.client.Do(req)
	if err != nil {
		return nil, "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, "", fmt.Errorf("upstream HTTP %d", resp.StatusCode)
	}
	body, err = io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	return body, resp.Request.URL.String(), err
}

func (h *HLS) cacheEnabled() bool {
	return h.cacheDir != "" && h.cacheTTL > 0
}

func (h *HLS) cachePath(rawurl string) string {
	sum := sha512.Sum512([]byte(rawurl))
	hexsum := hex.EncodeToString(sum[:])
	return filepath.Join(h.cacheDir, hexsum[:2], hexsum)
}

// touchSession returns the per-token HLS session, creating or refreshing it.
func (h *HLS) touchSession(tokenID int64, target, channelName string) *Session {
	if tokenID == 0 {
		return &Session{}
	}

	h.sessMu.Lock()
	defer h.sessMu.Unlock()

	s, ok := h.sessions[tokenID]
	if !ok {
		s = h.mgr.Start(KindHls, "", target, channelName, tokenID)
		h.sessions[tokenID] = s
	}
	s.lastActive.Store(time.Now().Unix())
	if target != "" {
		s.Target = target
	}
	if channelName != "" {
		s.Channel = channelName
	}
	return s
}

// janitor closes HLS sessions idle for too long.
func (h *HLS) janitor() {
	ticker := time.NewTicker(30 * time.Second)
	defer ticker.Stop()
	for range ticker.C {
		cutoff := time.Now().Add(-2 * time.Minute).Unix()
		h.sessMu.Lock()
		for id, s := range h.sessions {
			if s.lastActive.Load() < cutoff {
				h.mgr.Close(s)
				delete(h.sessions, id)
			}
		}
		h.sessMu.Unlock()
	}
}

func copyHeader(dst, src http.Header, keys ...string) {
	for _, k := range keys {
		if v := src.Get(k); v != "" {
			dst.Set(k, v)
		}
	}
}
