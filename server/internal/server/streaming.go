package server

import (
	"fmt"
	"net/http"
	"strings"

	"github.com/labstack/echo/v4"
)

// handleLive serves /rtp/239.11.0.65:5140 (also /udp/..., /rtp/ip/port).
func (s *Server) handleLive(c echo.Context) error {
	host := liveTargetHost(c)
	if host == "" {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid stream address")
	}

	channelName := s.channelNameByHost(host)
	// The streaming routes do not go through tokenMiddleware, so the token has to be parsed from
	// ?token= here; otherwise the session's TokenID would be 0, the kick on channel switch
	// (CloseByToken) would never match, and the zombie-stream problem would be back.
	tok := s.resolveToken(c)
	var tokenID int64
	if tok != nil {
		tokenID = tok.ID
	}

	s.udpxy.Serve(c.Response(), c.Request(), host, channelName, tokenID)
	return nil
}

func liveTargetHost(c echo.Context) string {
	addr := c.Param("addr")
	if addr != "" {
		// Strip any path suffix that snuck in (some players append "/").
		addr = strings.SplitN(addr, "/", 2)[0]
		if ip, port := c.Param("ip"), c.Param("port"); ip != "" && port != "" {
			addr = ip + ":" + port
		}
		return addr
	}
	if ip, port := c.Param("ip"), c.Param("port"); ip != "" && port != "" {
		return ip + ":" + port
	}
	return ""
}

// handleHlsPlaylist proxies a catchup playlist.
func (s *Server) handleHlsPlaylist(c echo.Context) error {
	key := c.Param("key")
	tok := s.resolveToken(c)
	var tokenID int64
	if tok != nil {
		tokenID = tok.ID
	}
	s.hls.ServePlaylist(c.Response(), c.Request(), key, c.QueryParam("ch"), tokenID)
	return nil
}

// handleHlsSegment proxies one HLS segment.
func (s *Server) handleHlsSegment(c echo.Context) error {
	key := c.Param("key")
	tok := s.resolveToken(c)
	var tokenID int64
	if tok != nil {
		tokenID = tok.ID
	}
	s.hls.ServeSegment(c.Response(), c.Request(), key, c.QueryParam("ch"), tokenID)
	return nil
}

// channelNameByHost resolves a display name for a multicast target.
func (s *Server) channelNameByHost(host string) string {
	channels, err := s.st.LoadChannels()
	if err != nil {
		return ""
	}
	for i := range channels {
		if channels[i].MulticastHost == host {
			return channels[i].DisplayName()
		}
	}
	return ""
}

// externalBase returns the address clients should use to reach stream
// endpoints: the configured external address or the request host.
func (s *Server) externalBase(c echo.Context) string {
	if addr := s.hot.ExternalAddr(); addr != "" {
		return strings.TrimRight(addr, "/")
	}
	scheme := c.Scheme()
	host := c.Request().Host
	return fmt.Sprintf("%s://%s", scheme, host)
}
