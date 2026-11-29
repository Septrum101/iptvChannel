package server

import (
	"github.com/Septrum101/iptvChannel/internal/proxy"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/labstack/echo/v4"

	log "github.com/sirupsen/logrus"

	"github.com/Septrum101/iptvChannel/internal/config"
	"github.com/Septrum101/iptvChannel/internal/model"
)

// v2Status is a lightweight health probe for client apps.
func (s *Server) v2Status(c echo.Context) error {
	return c.JSON(http.StatusOK, map[string]any{
		"version": config.Version(),
		"time":    time.Now().Unix(),
	})
}

// v2Categories lists channel categories with counts.
func (s *Server) v2Categories(c echo.Context) error {
	channels, err := s.st.LoadChannels()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}

	counts := map[string]int{}
	for _, ch := range channels {
		if ch.Enabled {
			counts[ch.Category]++
		}
	}

	type cat struct {
		Name  string `json:"name"`
		Count int    `json:"count"`
	}
	out := make([]cat, 0, len(counts))
	for _, name := range model.Categories {
		if counts[name] > 0 {
			out = append(out, cat{Name: name, Count: counts[name]})
		}
	}
	return c.JSON(http.StatusOK, out)
}

// channelDTO is the wire format for channel listings.
type channelDTO struct {
	UUID        string `json:"uuid"`
	Num         string `json:"num"`
	Name        string `json:"name"`
	Category    string `json:"category"`
	HD          bool   `json:"hd"`
	IsShowBack  bool   `json:"isShowBack"`
	Resolutions []struct {
		Name string `json:"name"`
	} `json:"resolutions"`
	Favorite bool `json:"favorite"`
}

func toDTO(ch model.Channel, favs map[string]bool) channelDTO {
	dto := channelDTO{
		UUID:       ch.UUID,
		Num:        ch.Num,
		Name:       ch.DisplayName(),
		Category:   ch.Category,
		IsShowBack: ch.IsShowBack,
		Favorite:   favs[ch.UUID],
	}
	for _, r := range ch.Resolutions {
		dto.Resolutions = append(dto.Resolutions, struct {
			Name string `json:"name"`
		}{Name: r.Name})
		if strings.Contains(r.Name, "高清") || strings.Contains(r.Name, "HD") ||
			strings.Contains(r.Name, "4K") || strings.Contains(r.Name, "超清") {
			dto.HD = true
		}
	}
	return dto
}

// v2Channels lists channels, optionally filtered by category or search term.
func (s *Server) v2Channels(c echo.Context) error {
	channels, err := s.st.LoadChannels()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}

	favs := s.favoriteSet(c)
	category := c.QueryParam("category")
	search := strings.ToLower(c.QueryParam("search"))

	out := make([]channelDTO, 0, len(channels))
	for _, ch := range channels {
		if !ch.Enabled {
			continue
		}
		if category != "" && ch.Category != category {
			continue
		}
		if search != "" && !strings.Contains(strings.ToLower(ch.DisplayName()), search) {
			continue
		}
		out = append(out, toDTO(ch, favs))
	}

	sort.SliceStable(out, func(i, j int) bool {
		if out[i].Category != out[j].Category {
			return categoryOrder(out[i].Category) < categoryOrder(out[j].Category)
		}
		return numLess(out[i].Num, out[j].Num)
	})
	return c.JSON(http.StatusOK, out)
}

// numLess compares channel numbers numerically when possible ("2" < "10").
func numLess(a, b string) bool {
	na, aerr := strconv.Atoi(a)
	nb, berr := strconv.Atoi(b)
	if aerr == nil && berr == nil {
		return na < nb
	}
	return a < b
}

func categoryOrder(cat string) int {
	for i, name := range model.Categories {
		if name == cat {
			return i
		}
	}
	return len(model.Categories)
}

// v2ChannelDetail returns one channel with resolution details.
func (s *Server) v2ChannelDetail(c echo.Context) error {
	ch, err := s.loadChannel(c.Param("uuid"))
	if err != nil {
		return err
	}
	favs := s.favoriteSet(c)

	type detailDTO struct {
		channelDTO
		MulticastHost   string   `json:"multicastHost"`
		TimeShiftAlias  string   `json:"timeShiftAlias,omitempty"`
		ResolutionNames []string `json:"resolutionNames"`
	}
	dto := detailDTO{channelDTO: toDTO(*ch, favs), MulticastHost: ch.MulticastHost, TimeShiftAlias: ch.TimeShiftAlias}
	for _, r := range ch.Resolutions {
		dto.ResolutionNames = append(dto.ResolutionNames, r.Name)
	}
	return c.JSON(http.StatusOK, dto)
}

// v2ChannelPlay returns ready-to-use live play URLs.
func (s *Server) v2ChannelPlay(c echo.Context) error {
	ch, err := s.loadChannel(c.Param("uuid"))
	if err != nil {
		return err
	}
	if s.udpxy == nil {
		return echo.NewHTTPError(http.StatusServiceUnavailable, "直播代理未启用")
	}

	// Every channel switch goes through this endpoint: it kicks the device token's old live session
	// at once. The old TCP connection may be half dead from tunnel packet loss (the RST never
	// arrived) while the server keeps streaming to the dead peer, and two streams saturate the
	// uplink so the new one starves (the client just shows a buffer). The kick is per token, so it
	// only hits this device's session and leaves other devices alone.
	if tok := tokenFrom(c); tok != nil {
		s.mgr.CloseByToken(tok.ID, proxy.KindLive)
	}

	base := s.externalBase(c)

	type playDTO struct {
		Name string `json:"name"`
		URL  string `json:"url"` // client appends ?token=<its token>
	}
	out := make([]playDTO, 0, len(ch.Resolutions))
	for _, r := range ch.Resolutions {
		host := r.MulticastHost
		if host == "" {
			host = ch.MulticastHost
		}
		if host == "" {
			continue
		}
		out = append(out, playDTO{Name: r.Name, URL: base + "/rtp/" + host})
	}
	if len(out) == 0 {
		return echo.NewHTTPError(http.StatusNotFound, "频道没有可用的组播地址")
	}
	return c.JSON(http.StatusOK, map[string]any{"channel": ch.DisplayName(), "urls": out})
}

// v2ChannelEPG returns the program list of a channel/day. Catchup entries
// carry proxied playlist URLs. Today's/yesterday's data may be refreshed in
// the background (stale-while-revalidate) so freshly-aired programs gain
// their catchup URLs within minutes instead of waiting for the next full sync.
func (s *Server) v2ChannelEPG(c echo.Context) error {
	uuid := c.Param("uuid")
	if _, err := s.loadChannel(uuid); err != nil {
		return err
	}

	date := c.QueryParam("date")
	if date == "" {
		date = time.Now().Format("2006-01-02")
	}
	programs, err := s.st.LoadEPG(uuid, date)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	s.maybeRefreshEPG(uuid, date, programs)

	type programDTO struct {
		Name       string `json:"name"`
		Start      int64  `json:"start"`
		End        int64  `json:"end"`
		CatchupURL string `json:"catchupUrl,omitempty"`
	}
	out := make([]programDTO, 0, len(programs))
	base := s.externalBase(c)
	token := c.QueryParam("token")
	for _, p := range programs {
		dto := programDTO{Name: p.Name, Start: p.Start, End: p.End}
		if p.CatchupURL != "" && s.hls != nil {
			// The token rides along so players following the rewritten
			// playlist stay authenticated.
			dto.CatchupURL = s.hls.PlaylistURL(base, p.CatchupURL, token)
		}
		out = append(out, dto)
	}
	return c.JSON(http.StatusOK, map[string]any{"date": date, "programs": out})
}

// nowEntry is the current program of one channel.
type nowEntry struct {
	Name  string `json:"name"`
	Start int64  `json:"start"`
	End   int64  `json:"end"`
}

// v2Now returns the current program of every channel in one call (30s cache)
// so clients can decorate channel lists without per-channel EPG requests.
func (s *Server) v2Now(c echo.Context) error {
	s.nowMu.Lock()
	if s.nowCache == nil || time.Since(s.nowAt) > 30*time.Second {
		channels, err := s.st.LoadChannels()
		if err != nil {
			s.nowMu.Unlock()
			return echo.NewHTTPError(http.StatusInternalServerError, err)
		}
		today := time.Now().Format("2006-01-02")
		yesterday := time.Now().AddDate(0, 0, -1).Format("2006-01-02")
		unix := time.Now().Unix()
		m := make(map[string]nowEntry, len(channels))
		for _, ch := range channels {
			if !ch.Enabled {
				continue
			}
			found := false
			// A programme that straddles midnight (e.g. 23:50-00:30) lives in the previous day's bucket, so yesterday is searched when today has no hit.
			for _, date := range []string{today, yesterday} {
				programs, err := s.st.LoadEPG(ch.UUID, date)
				if err != nil {
					continue
				}
				for _, p := range programs {
					if p.Start <= unix && unix < p.End {
						m[ch.UUID] = nowEntry{Name: p.Name, Start: p.Start, End: p.End}
						found = true
						break
					}
				}
				if found {
					break
				}
			}
		}
		s.nowCache = m
		s.nowAt = time.Now()
	}
	cached := s.nowCache
	s.nowMu.Unlock()

	return c.JSON(http.StatusOK, cached)
}

// v2Favorites lists the caller's favorite channels.
func (s *Server) v2Favorites(c echo.Context) error {
	tok := tokenFrom(c)
	if tok == nil {
		return echo.NewHTTPError(http.StatusUnauthorized, "token required")
	}
	uuids, err := s.st.ListFavorites(tok.ID)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}

	channels, err := s.st.LoadChannels()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	byUUID := make(map[string]model.Channel, len(channels))
	for _, ch := range channels {
		byUUID[ch.UUID] = ch
	}

	out := make([]channelDTO, 0, len(uuids))
	for _, u := range uuids {
		if ch, ok := byUUID[u]; ok && ch.Enabled {
			out = append(out, toDTO(ch, map[string]bool{u: true}))
		}
	}
	return c.JSON(http.StatusOK, out)
}

// v2PutFavorites replaces the caller's favorite set.
func (s *Server) v2PutFavorites(c echo.Context) error {
	tok := tokenFrom(c)
	if tok == nil {
		return echo.NewHTTPError(http.StatusUnauthorized, "token required")
	}
	var req struct {
		Channels []string `json:"channels"`
	}
	if err := c.Bind(&req); err != nil {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid body")
	}
	if len(req.Channels) > 500 {
		return echo.NewHTTPError(http.StatusBadRequest, "too many channels")
	}
	if err := s.st.SetFavorites(tok.ID, req.Channels); err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	return c.NoContent(http.StatusNoContent)
}

func (s *Server) loadChannel(uuid string) (*model.Channel, error) {
	channels, err := s.st.LoadChannels()
	if err != nil {
		return nil, echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	for i := range channels {
		if channels[i].UUID == uuid {
			return &channels[i], nil
		}
	}
	return nil, echo.NewHTTPError(http.StatusNotFound, "频道不存在")
}

func (s *Server) favoriteSet(c echo.Context) map[string]bool {
	tok := tokenFrom(c)
	if tok == nil {
		return nil
	}
	uuids, err := s.st.ListFavorites(tok.ID)
	if err != nil {
		return nil
	}
	set := make(map[string]bool, len(uuids))
	for _, u := range uuids {
		set[u] = true
	}
	return set
}

// ---------------------------------------------------------------- epg swr

const (
	epgRefreshMinAge  = 10 * time.Minute // throttle per channel/day
	activeEPGInterval = 15 * time.Minute // active-channel preheat cadence
)

// maybeRefreshEPG re-fetches a channel/day in the background when the stored
// copy looks stale: only today/yesterday, only when an already-aired program
// still lacks its catchup URL, at most once per epgRefreshMinAge per day.
// The response already returns; the fresh data lands on the next poll.
func (s *Server) maybeRefreshEPG(uuid, date string, programs []model.Program) {
	now := time.Now()
	if date != now.Format("2006-01-02") && date != now.AddDate(0, 0, -1).Format("2006-01-02") {
		return
	}
	need := false
	for _, p := range programs {
		if p.End <= now.Unix() && p.CatchupURL == "" {
			need = true
			break
		}
	}
	if !need {
		return
	}
	if t, ok := s.st.EPGUpdatedAt(uuid, date); ok && now.Sub(t) < epgRefreshMinAge {
		return
	}
	key := uuid + "|" + date
	s.epgMu.Lock()
	if s.epgRefreshing == nil {
		s.epgRefreshing = make(map[string]bool)
	}
	if s.epgRefreshing[key] {
		s.epgMu.Unlock()
		return
	}
	s.epgRefreshing[key] = true
	s.epgMu.Unlock()

	go func() {
		defer func() {
			s.epgMu.Lock()
			delete(s.epgRefreshing, key)
			s.epgMu.Unlock()
		}()
		if err := s.syncer.RefreshChannelDate(uuid, date); err != nil {
			log.WithError(err).WithFields(log.Fields{"channel": uuid, "date": date}).Debug("epg on-demand refresh failed")
		}
	}()
}

// WatchActiveEPG preheats today's EPG for channels with live viewers so the
// catchup URLs appear without anyone opening the guide. Runs until the server
// stops; call once from New.
func (s *Server) WatchActiveEPG() {
	go func() {
		t := time.NewTicker(activeEPGInterval)
		defer t.Stop()
		for range t.C {
			names := s.mgr.ActiveChannels()
			if len(names) == 0 {
				continue
			}
			channels, err := s.st.LoadChannels()
			if err != nil {
				continue
			}
			byName := make(map[string]string, len(channels))
			for _, ch := range channels {
				byName[ch.Name] = ch.UUID
			}
			today := time.Now().Format("2006-01-02")
			for _, name := range names {
				uuid, ok := byName[name]
				if !ok {
					continue
				}
				go func(u string) {
					if err := s.syncer.RefreshChannelDate(u, today); err != nil {
						log.WithError(err).WithField("channel", u).Debug("epg preheat failed")
					}
				}(uuid)
			}
		}
	}()
}


// ---------------------------------------------------------------- tv pairing

const pairingTTL = 10 * time.Minute

// v2TvCode issues a one-time 6-digit pairing code bound to a freshly created
// device token. Any logged-in client (e.g. the phone app) can generate one so
// a TV only needs its remote's number keys to sign in.
func (s *Server) v2TvCode(c echo.Context) error {
	tok := tokenFrom(c)
	if tok == nil {
		return echo.NewHTTPError(http.StatusUnauthorized, "token required")
	}
	name := "电视-" + time.Now().Format("0102-1504")
	plaintext, _, err := s.st.CreateToken(name)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	code, err := s.st.CreatePairing(plaintext, name, pairingTTL)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	return c.JSON(http.StatusOK, map[string]any{
		"code":             code,
		"name":             name,
		"expiresInSeconds": int(pairingTTL.Seconds()),
	})
}

// v2RedeemPairing swaps a pairing code for the full token + server address.
// Unauthenticated by design: the code itself is the credential.
func (s *Server) v2RedeemPairing(c echo.Context) error {
	var req struct {
		Code string `json:"code"`
	}
	if err := c.Bind(&req); err != nil || len(req.Code) == 0 {
		return echo.NewHTTPError(http.StatusBadRequest, "code required")
	}
	plaintext, _, ok, err := s.st.RedeemPairing(req.Code)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	if !ok {
		return echo.NewHTTPError(http.StatusNotFound, "配对码无效或已过期")
	}
	return c.JSON(http.StatusOK, map[string]any{
		"token":     plaintext,
		"serverUrl": s.externalBase(c),
	})
}
