// Package server wires the HTTP surface: client v2 API, admin API,
// streaming proxy endpoints and the embedded admin UI.
package server

import (
	"context"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/labstack/echo/v4"
	"github.com/labstack/echo/v4/middleware"
	log "github.com/sirupsen/logrus"

	"github.com/Septrum101/iptvChannel/internal/config"
	"github.com/Septrum101/iptvChannel/internal/proxy"
	"github.com/Septrum101/iptvChannel/internal/store"
	syncpkg "github.com/Septrum101/iptvChannel/internal/sync"
)

// Server aggregates every runtime dependency behind the HTTP interface.
type Server struct {
	Echo   *echo.Echo
	cfg    *config.Config
	hot    *config.Hot
	st     *store.Store
	syncer *syncpkg.Syncer
	mgr    *proxy.Manager
	udpxy  *proxy.Udpxy
	hls    *proxy.HLS
	jwtKey []byte

	nowMu    sync.Mutex
	nowCache map[string]nowEntry
	nowAt    time.Time

	epgMu         sync.Mutex
	epgRefreshing map[string]bool // in-flight on-demand EPG refreshes (uuid|date)
}

// Deps bundles what New needs.
type Deps struct {
	Cfg    *config.Config
	Hot    *config.Hot
	Store  *store.Store
	Syncer *syncpkg.Syncer
}

// New builds the echo application.
func New(d Deps) (*Server, error) {
	s := &Server{
		Echo:   echo.New(),
		cfg:    d.Cfg,
		hot:    d.Hot,
		st:     d.Store,
		syncer: d.Syncer,
		mgr:    proxy.NewManager(),
	}

	if d.Cfg.Proxy.Enabled {
		u, err := proxy.NewUdpxy(s.mgr, d.Cfg.Proxy.MulticastInterface)
		if err != nil {
			return nil, err
		}
		s.udpxy = u

		secret, err := s.jwtSecret()
		if err != nil {
			return nil, err
		}
		cacheDir := ""
		if d.Cfg.Proxy.HlsCacheEnabled {
			cacheDir = d.Cfg.Proxy.HlsCacheDir
		}
		s.hls = proxy.NewHLS(s.mgr, secret, cacheDir, d.Cfg.Proxy.HlsCacheTTL)
	}

	secret, err := s.jwtSecret()
	if err != nil {
		return nil, err
	}
	s.jwtKey = []byte(secret)

	s.Echo.HideBanner = true
	s.Echo.Use(
		middleware.Recover(),
		middleware.GzipWithConfig(middleware.GzipConfig{
			Level: 5,
			Skipper: func(c echo.Context) bool {
				p := c.Path()
				return strings.HasPrefix(p, "/rtp") || strings.HasPrefix(p, "/udp") ||
					strings.HasPrefix(p, "/hls") || strings.HasPrefix(p, "/api/v2/channels") ||
					strings.HasPrefix(p, "/api/admin/login")
			},
		}),
		requestLogger(),
	)

	s.routes()
	if d.Cfg.Proxy.Enabled {
		s.WatchActiveEPG() // preheat today's EPG for channels with live viewers
	}

	return s, nil
}

func requestLogger() echo.MiddlewareFunc {
	return middleware.RequestLoggerWithConfig(middleware.RequestLoggerConfig{
		LogURI:       true,
		LogStatus:    true,
		LogError:     true,
		LogRemoteIP:  true,
		LogMethod:    true,
		LogUserAgent: true,
		HandleError:  true,
		LogValuesFunc: func(c echo.Context, v middleware.RequestLoggerValues) error {
			entry := log.WithFields(log.Fields{
				"remote_ip":  v.RemoteIP,
				"method":     v.Method,
				"URI":        v.URI,
				"user_agent": v.UserAgent,
				"status":     v.Status,
			})
			// Stream pulls are noisy; keep them at debug level.
			if strings.HasPrefix(v.URI, "/rtp/") || strings.HasPrefix(v.URI, "/udp/") || strings.HasPrefix(v.URI, "/hls/") {
				entry.Debug("request")
			} else if v.Error != nil {
				entry.WithField("error", v.Error.Error()).Error("request error")
			} else {
				entry.Info("request")
			}
			return nil
		},
	})
}

func (s *Server) routes() {
	e := s.Echo

	e.GET("/healthz", func(c echo.Context) error {
		return c.JSON(http.StatusOK, map[string]any{
			"status":  "ok",
			"version": config.Version(),
		})
	})

	// Streaming endpoints (token via query param; players cannot set headers).
	if s.udpxy != nil {
		for _, prefix := range []string{"/rtp", "/udp"} {
			e.GET(prefix+"/:addr", s.handleLive)
			e.GET(prefix+"/:ip/:port", s.handleLive)
		}
	}
	if s.hls != nil {
		e.GET("/hls/pl/:key", s.handleHlsPlaylist)
		e.GET("/hls/seg/:key", s.handleHlsSegment)
	}

	// Client API.
	v2 := e.Group("/api/v2", s.tokenMiddleware())
	v2.GET("/status", s.v2Status)
	v2.GET("/categories", s.v2Categories)
	v2.GET("/channels", s.v2Channels)
	v2.GET("/channels/:uuid", s.v2ChannelDetail)
	v2.GET("/channels/:uuid/play", s.v2ChannelPlay)
	v2.GET("/channels/:uuid/epg", s.v2ChannelEPG)
	v2.GET("/now", s.v2Now)
	v2.GET("/favorites", s.v2Favorites)
	v2.PUT("/favorites", s.v2PutFavorites)
	v2.POST("/tvcode", s.v2TvCode)

	// TV pairing redemption is unauthenticated: the code is the credential.
	e.POST("/api/v2/pairing/redeem", s.v2RedeemPairing)

	// Admin API.
	admin := e.Group("/api/admin")
	admin.POST("/login", s.adminLogin)
	authed := admin.Group("", s.adminJWTMiddleware())
	authed.GET("/overview", s.adminOverview)
	authed.GET("/channels", s.adminChannels)
	authed.PUT("/channels/:uuid", s.adminUpdateChannel)
	authed.POST("/sync", s.adminSync)
	authed.GET("/sessions", s.adminSessions)
	authed.GET("/tokens", s.adminListTokens)
	authed.POST("/tokens", s.adminCreateToken)
	authed.PUT("/tokens/:id", s.adminUpdateToken)
	authed.DELETE("/tokens/:id", s.adminDeleteToken)
	authed.GET("/epg", s.adminEPG)
	authed.GET("/settings", s.adminGetSettings)
	authed.PUT("/settings", s.adminPutSettings)

	// Embedded admin UI (SPA) at root.
	s.mountAdminUI(e)
}

// Start runs the HTTP server; Shutdown stops it.
func (s *Server) Start() error {
	return s.Echo.Start(s.cfg.Address)
}

// Shutdown gracefully stops the HTTP server.
func (s *Server) Shutdown(ctx context.Context) error {
	return s.Echo.Shutdown(ctx)
}
