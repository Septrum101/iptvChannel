package server

import (
	"net/http"
	"sort"
	"strconv"
	"time"

	"github.com/labstack/echo/v4"

	"github.com/Septrum101/iptvChannel/internal/config"
)

// adminOverview powers the dashboard.
func (s *Server) adminOverview(c echo.Context) error {
	channels, err := s.st.LoadChannels()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	enabled := 0
	for _, ch := range channels {
		if ch.Enabled {
			enabled++
		}
	}
	coverage, err := s.st.EPGCoverage()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	tokens, err := s.st.ListTokens()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}

	today := time.Now().Format("2006-01-02")
	return c.JSON(http.StatusOK, map[string]any{
		"version":     config.Version(),
		"buildDate":   config.BuildDate(),
		"channels":    map[string]int{"total": len(channels), "enabled": enabled},
		"epgCoverage": coverage,
		"epgToday":    coverage[today],
		"sync":        s.syncer.Status(),
		"sessions":    s.mgr.List(),
		"tokens":      len(tokens),
	})
}

// adminChannels lists channels including disabled ones.
func (s *Server) adminChannels(c echo.Context) error {
	channels, err := s.st.LoadChannels()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}

	type dto struct {
		UUID        string `json:"uuid"`
		Num         string `json:"num"`
		Name        string `json:"name"`
		CustomName  string `json:"customName"`
		Category    string `json:"category"`
		MulticastHost string `json:"multicastHost"`
		Resolutions int    `json:"resolutions"`
		IsShowBack  bool   `json:"isShowBack"`
		Enabled     bool   `json:"enabled"`
	}
	out := make([]dto, 0, len(channels))
	for _, ch := range channels {
		out = append(out, dto{
			UUID:          ch.UUID,
			Num:           ch.Num,
			Name:          ch.Name,
			CustomName:    ch.CustomName,
			Category:      ch.Category,
			MulticastHost: ch.MulticastHost,
			Resolutions:   len(ch.Resolutions),
			IsShowBack:    ch.IsShowBack,
			Enabled:       ch.Enabled,
		})
	}
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].Category != out[j].Category {
			return categoryOrder(out[i].Category) < categoryOrder(out[j].Category)
		}
		return out[i].Num < out[j].Num
	})
	return c.JSON(http.StatusOK, out)
}

// adminUpdateChannel toggles or renames a channel.
func (s *Server) adminUpdateChannel(c echo.Context) error {
	var req struct {
		Enabled    *bool   `json:"enabled"`
		CustomName *string `json:"customName"`
	}
	if err := c.Bind(&req); err != nil {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid body")
	}
	if err := s.st.UpdateChannelOverride(c.Param("uuid"), req.Enabled, req.CustomName); err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	return c.NoContent(http.StatusNoContent)
}

// adminSync triggers an immediate refresh.
func (s *Server) adminSync(c echo.Context) error {
	s.syncer.RunAsync()
	return c.JSON(http.StatusAccepted, map[string]string{"status": "syncing"})
}

// adminSessions lists active proxy sessions.
func (s *Server) adminSessions(c echo.Context) error {
	sessions := s.mgr.List()
	sort.Slice(sessions, func(i, j int) bool { return sessions[i].StartedAt.Before(sessions[j].StartedAt) })
	return c.JSON(http.StatusOK, sessions)
}

// adminListTokens lists device tokens (hashes never leave the server).
func (s *Server) adminListTokens(c echo.Context) error {
	tokens, err := s.st.ListTokens()
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	return c.JSON(http.StatusOK, tokens)
}

// adminCreateToken issues a device token; the plaintext is shown once.
func (s *Server) adminCreateToken(c echo.Context) error {
	var req struct {
		Name string `json:"name"`
	}
	if err := c.Bind(&req); err != nil || req.Name == "" {
		return echo.NewHTTPError(http.StatusBadRequest, "name required")
	}
	plaintext, tok, err := s.st.CreateToken(req.Name)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	return c.JSON(http.StatusCreated, map[string]any{"token": tok, "plaintext": plaintext})
}

// adminUpdateToken revokes/restores a token.
func (s *Server) adminUpdateToken(c echo.Context) error {
	id, err := strconv.ParseInt(c.Param("id"), 10, 64)
	if err != nil {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid id")
	}
	var req struct {
		Revoked *bool `json:"revoked"`
	}
	if err := c.Bind(&req); err != nil || req.Revoked == nil {
		return echo.NewHTTPError(http.StatusBadRequest, "revoked required")
	}
	if err := s.st.RevokeToken(id, *req.Revoked); err != nil {
		return echo.NewHTTPError(http.StatusNotFound, err)
	}
	return c.NoContent(http.StatusNoContent)
}

// adminDeleteToken removes a token.
func (s *Server) adminDeleteToken(c echo.Context) error {
	id, err := strconv.ParseInt(c.Param("id"), 10, 64)
	if err != nil {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid id")
	}
	if err := s.st.DeleteToken(id); err != nil {
		return echo.NewHTTPError(http.StatusNotFound, err)
	}
	return c.NoContent(http.StatusNoContent)
}

// adminEPG previews stored programs of a channel/day.
func (s *Server) adminEPG(c echo.Context) error {
	uuid := c.QueryParam("uuid")
	if uuid == "" {
		return echo.NewHTTPError(http.StatusBadRequest, "uuid required")
	}
	date := c.QueryParam("date")
	if date == "" {
		date = time.Now().Format("2006-01-02")
	}
	programs, err := s.st.LoadEPG(uuid, date)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, err)
	}
	return c.JSON(http.StatusOK, map[string]any{"uuid": uuid, "date": date, "programs": programs})
}

// hotSettingKeys maps settings-table keys to hot-config setters.
const (
	settingAbilityString = "hot.abilityString"
	settingExternalAddr  = "hot.externalAddr"
)

// adminGetSettings returns runtime-editable settings plus read-only info.
func (s *Server) adminGetSettings(c echo.Context) error {
	return c.JSON(http.StatusOK, map[string]any{
		"source": map[string]string{
			"provider":      s.cfg.Source.Provider,
			"apiHost":       s.cfg.Source.ApiHost,
			"abilityString": s.hot.AbilityString(),
			"cron":          s.cfg.Cron,
		},
		"proxy": map[string]any{
			"enabled":         s.cfg.Proxy.Enabled,
			"externalAddr":    s.hot.ExternalAddr(),
			"hlsCacheEnabled": s.cfg.Proxy.HlsCacheEnabled,
			"hlsCacheTTL":     s.cfg.Proxy.HlsCacheTTL.String(),
			"groupsJoined":    s.udpxyGroupCount(),
		},
	})
}

func (s *Server) udpxyGroupCount() int {
	if s.udpxy == nil {
		return 0
	}
	return s.udpxy.CountGroups()
}

// adminPutSettings updates runtime-editable settings (persisted).
func (s *Server) adminPutSettings(c echo.Context) error {
	var req struct {
		AbilityString *string `json:"abilityString"`
		ExternalAddr  *string `json:"externalAddr"`
	}
	if err := c.Bind(&req); err != nil {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid body")
	}

	if req.AbilityString != nil && *req.AbilityString != "" {
		if err := s.st.SetSetting(settingAbilityString, *req.AbilityString); err != nil {
			return echo.NewHTTPError(http.StatusInternalServerError, err)
		}
		s.hot.SetAbilityString(*req.AbilityString)
	}
	if req.ExternalAddr != nil {
		if err := s.st.SetSetting(settingExternalAddr, *req.ExternalAddr); err != nil {
			return echo.NewHTTPError(http.StatusInternalServerError, err)
		}
		s.hot.SetExternalAddr(*req.ExternalAddr)
	}
	return c.NoContent(http.StatusNoContent)
}
