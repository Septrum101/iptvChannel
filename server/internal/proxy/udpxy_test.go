package proxy

import (
	"bytes"
	"net/url"
	"sync"
	"sync/atomic"
	"testing"
)

// TestStripRTPHeader covers RTP v2 packets with and without extensions,
// plus raw MPEG-TS pass-through.
func TestStripRTPHeader(t *testing.T) {
	payload := bytes.Repeat([]byte{0x47, 0x40, 0x00, 0x10}, 7) // 7 TS packets

	// Plain RTP header: v2, no CSRC, no extension, payload type 33.
	rtp := append([]byte{0x80, 0x21, 0x00, 0x01, 0x00, 0x00, 0x00, 0x02,
		0x00, 0x00, 0x00, 0x00}, payload...)
	if got := stripRTPHeader(rtp); !bytes.Equal(got, payload) {
		t.Errorf("plain RTP: got %d bytes, want %d", len(got), len(payload))
	}

	// RTP with one CSRC.
	rtpCsrc := append([]byte{0x81, 0x21, 0x00, 0x01, 0, 0, 0, 2, 0, 0, 0, 0,
		0xAA, 0xBB, 0xCC, 0xDD}, payload...)
	if got := stripRTPHeader(rtpCsrc); !bytes.Equal(got, payload) {
		t.Errorf("CSRC RTP: got %d bytes, want %d", len(got), len(payload))
	}

	// RTP with header extension (2 words).
	rtpExt := append([]byte{0x90, 0x21, 0x00, 0x01, 0, 0, 0, 2, 0, 0, 0, 0,
		0xBE, 0xDE, 0x00, 0x02, 1, 2, 3, 4, 5, 6, 7, 8}, payload...)
	if got := stripRTPHeader(rtpExt); !bytes.Equal(got, payload) {
		t.Errorf("ext RTP: got %d bytes, want %d", len(got), len(payload))
	}

	// Raw TS passes through untouched.
	if got := stripRTPHeader(payload); !bytes.Equal(got, payload) {
		t.Errorf("raw TS: got %d bytes, want %d", len(got), len(payload))
	}

	// Short packets pass through.
	short := []byte{0x80, 0x21}
	if got := stripRTPHeader(short); !bytes.Equal(got, short) {
		t.Errorf("short: got %v", got)
	}
}

func TestParseTarget(t *testing.T) {
	if _, err := ParseTarget("239.11.0.65:5140"); err != nil {
		t.Errorf("multicast target rejected: %v", err)
	}
	if _, err := ParseTarget("8.8.8.8:53"); err == nil {
		t.Error("unicast target should be rejected")
	}
	if _, err := ParseTarget("not an address"); err == nil {
		t.Error("garbage should be rejected")
	}
}

// TestUnsubscribeReleaseRace hammers the race window where the last subscriber
// is leaving while a new one joins the same group. Before the closeIfEmpty
// fix, the departing subscriber's release could close the newcomer's channel:
// the newcomer's Serve loop observed ok=false and dropped the connection
// (clients saw an immediate stream cut, e.g. right after a channel switch).
func TestUnsubscribeReleaseRace(t *testing.T) {
	const rounds = 100_000
	var killed atomic.Int64 // subscribe succeeded but the sub was closed by the release race

	for i := 0; i < rounds; i++ {
		u := &Udpxy{groups: make(map[string]*mcastGroup)}
		g := &mcastGroup{owner: u, host: "239.255.255.250:1999", subs: make(map[chan []byte]struct{})}
		u.groups[g.host] = g

		// Subscriber A joins, then leaves concurrently with B joining.
		subA := g.subscribe()
		if subA == nil {
			t.Fatal("subscribe A failed on fresh group")
		}
		var wg sync.WaitGroup
		wg.Add(1)
		go func() {
			defer wg.Done()
			g.unsubscribe(subA)
		}()
		subB := g.subscribe()
		if subB != nil {
			// B must never see a closed channel caused by A's release.
			select {
			case _, ok := <-subB:
				if !ok {
					killed.Add(1)
				}
			default:
			}
			g.unsubscribe(subB)
		}
		wg.Wait()
	}
	if k := killed.Load(); k > 0 {
		t.Fatalf("release race killed %d subscribers (want 0)", k)
	}
}

// TestUnsubscribeLastReleases verifies the group is actually released (removed
// from the owner map) once the last subscriber is really gone.
func TestUnsubscribeLastReleases(t *testing.T) {
	u := &Udpxy{groups: make(map[string]*mcastGroup)}
	g := &mcastGroup{owner: u, host: "239.255.255.251:1999", subs: make(map[chan []byte]struct{})}
	u.groups[g.host] = g

	sub := g.subscribe()
	if sub == nil {
		t.Fatal("subscribe failed")
	}
	g.unsubscribe(sub)

	if _, ok := u.groups[g.host]; ok {
		t.Fatal("group still registered after last unsubscribe")
	}
	if !g.isClosed() {
		t.Fatal("group not closed after last unsubscribe")
	}
}

// TestSubscribeAfterRelease verifies a post-release subscribe is rejected
// (nil → Serve answers 503) instead of handing out a dead channel.
func TestSubscribeAfterRelease(t *testing.T) {
	u := &Udpxy{groups: make(map[string]*mcastGroup)}
	g := &mcastGroup{owner: u, host: "239.255.255.252:1999", subs: make(map[chan []byte]struct{})}
	u.groups[g.host] = g

	sub := g.subscribe()
	g.unsubscribe(sub)

	if s := g.subscribe(); s != nil {
		t.Fatal("subscribe on closed group must return nil")
	}
}

func TestHlsSignVerify(t *testing.T) {
	h := NewHLS(NewManager(), "test-secret", "", 0)

	raw := "http://zxhk.scmcc.sctv.com:8089/a/b/c.m3u8"
	key := h.Sign(raw)

	got, ok := h.Verify(key)
	if !ok || got != raw {
		t.Errorf("Verify(Sign) = %q, %v", got, ok)
	}

	if _, ok := h.Verify(key + "x"); ok {
		t.Error("tampered key should fail")
	}
	if _, ok := h.Verify("a.b"); ok {
		t.Error("garbage key should fail")
	}
}

func TestRewritePlaylist(t *testing.T) {
	h := NewHLS(NewManager(), "test-secret", "", 0)

	base, _ := url.Parse("http://cdn.example.com:8089/live/playlist.m3u8?IASHttpSessionId=abc")
	body := `#EXTM3U
#EXT-X-VERSION:3
#EXTINF:10.0,
seg001.ts
#EXTINF:10.0,
http://other.cdn.example.com/seg002.ts
#EXT-X-ENDLIST`

	out := h.rewritePlaylist(body, base, "tok")

	if !containsLine(out, "/hls/seg/") {
		t.Errorf("segment not rewritten:\n%s", out)
	}
	if !containsLine(out, "/hls/pl/") && !containsLine(out, "/hls/seg/") {
		t.Error("no rewrite happened")
	}

	// Relative segment must resolve against the base host.
	segKey := extractFirstBetween(out, "/hls/seg/", "?token")
	raw, ok := h.Verify(segKey)
	if !ok {
		t.Fatalf("rewritten key invalid: %q", segKey)
	}
	if raw != "http://cdn.example.com:8089/live/seg001.ts" {
		t.Errorf("resolved segment url = %q", raw)
	}

	// Absolute segment stays absolute.
	seg2 := extractNthBetween(out, "/hls/seg/", "?token", 2)
	raw2, ok := h.Verify(seg2)
	if !ok || raw2 != "http://other.cdn.example.com/seg002.ts" {
		t.Errorf("absolute segment url = %q ok=%v", raw2, ok)
	}

	// Token is propagated.
	if !containsLine(out, "token=tok") {
		t.Errorf("token missing:\n%s", out)
	}
}

func TestRewriteMasterPlaylist(t *testing.T) {
	h := NewHLS(NewManager(), "test-secret", "", 0)
	base, _ := url.Parse("http://cdn.example.com/master.m3u8")

	body := `#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
720p/playlist.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=800000
360p/index.m3u8`

	out := h.rewritePlaylist(body, base, "")
	// Variant URIs must become playlist URLs, not segments.
	count := 0
	for _, ln := range splitLines(out) {
		if len(ln) > 0 && ln[0] != '#' {
			count++
			if !startsWith(ln, "/hls/pl/") {
				t.Errorf("variant URI not proxied as playlist: %q", ln)
			}
		}
	}
	if count != 2 {
		t.Errorf("variant count = %d, want 2", count)
	}
}

func TestRewriteAttrsURI(t *testing.T) {
	h := NewHLS(NewManager(), "test-secret", "", 0)
	base, _ := url.Parse("http://cdn.example.com/pl.m3u8")

	line := `#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="zh",URI="audio/128k.m3u8"`
	out := h.rewriteAttrs(line, base, "", true)
	if !containsLine(out, `/hls/pl/`) {
		t.Errorf("EXT-X-MEDIA URI not rewritten: %q", out)
	}

	keyLine := `#EXT-X-KEY:METHOD=AES-128,URI="key.info",IV=0x1234`
	out = h.rewriteAttrs(keyLine, base, "", false)
	if !containsLine(out, "/hls/seg/") {
		t.Errorf("EXT-X-KEY URI not rewritten: %q", out)
	}
}

// --- tiny helpers to keep assertions readable ---

func containsLine(s, sub string) bool {
	return len(s) >= len(sub) && indexOfStr(s, sub) >= 0
}

func indexOfStr(s, sub string) int {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return i
		}
	}
	return -1
}

func startsWith(s, prefix string) bool {
	return len(s) >= len(prefix) && s[:len(prefix)] == prefix
}

func splitLines(s string) []string {
	var out []string
	start := 0
	for i := 0; i < len(s); i++ {
		if s[i] == '\n' {
			line := trim(s[start:i])
			if line != "" {
				out = append(out, line)
			}
			start = i + 1
		}
	}
	if last := trim(s[start:]); last != "" {
		out = append(out, last)
	}
	return out
}

func trim(s string) string {
	for len(s) > 0 && (s[len(s)-1] == '\r' || s[len(s)-1] == ' ') {
		s = s[:len(s)-1]
	}
	return s
}

func extractFirstBetween(s, start, end string) string {
	return extractNthBetween(s, start, end, 1)
}

func extractNthBetween(s, start, end string, n int) string {
	idx := -1
	for i := 0; i < n; i++ {
		idx = indexOfStr(s, start)
		if idx < 0 {
			return ""
		}
		s = s[idx+len(start):]
	}
	if e := indexOfStr(s, end); e >= 0 {
		return s[:e]
	}
	return s
}
