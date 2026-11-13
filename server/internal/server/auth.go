package server

import (
	"crypto/rand"
	"encoding/hex"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"github.com/labstack/echo/v4"

	"github.com/Septrum101/iptvChannel/internal/model"
	"github.com/Septrum101/iptvChannel/internal/store"
)

const tokenCtxKey = "iptv.token"

// jwtSecret returns the signing secret, persisting a generated one on first
// use so admin sessions survive restarts.
func (s *Server) jwtSecret() (string, error) {
	if s.cfg.Auth.JwtSecret != "" {
		return s.cfg.Auth.JwtSecret, nil
	}
	if v, ok, err := s.st.GetSetting(model.SettingJwtSecret); err != nil {
		return "", err
	} else if ok {
		return v, nil
	}

	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return "", err
	}
	secret := hex.EncodeToString(raw)
	if err := s.st.SetSetting(model.SettingJwtSecret, secret); err != nil {
		return "", err
	}
	return secret, nil
}

// tokenMiddleware authenticates device tokens via Bearer header or ?token=.
func (s *Server) tokenMiddleware() echo.MiddlewareFunc {
	touch := newTokenToucher(s.st)
	return func(next echo.HandlerFunc) echo.HandlerFunc {
		return func(c echo.Context) error {
			plaintext := bearerToken(c)
			if plaintext == "" {
				return echo.NewHTTPError(http.StatusUnauthorized, "missing token")
			}
			tok, err := s.st.FindTokenByPlaintext(plaintext)
			if err != nil {
				return echo.NewHTTPError(http.StatusInternalServerError, "token lookup failed")
			}
			if tok == nil || tok.Revoked {
				return echo.NewHTTPError(http.StatusUnauthorized, "invalid token")
			}
			touch.touch(tok.ID)
			c.Set(tokenCtxKey, tok)
			return next(c)
		}
	}
}

func bearerToken(c echo.Context) string {
	if h := c.Request().Header.Get(echo.HeaderAuthorization); h != "" {
		if scheme, cred, ok := strings.Cut(h, " "); ok && strings.EqualFold(scheme, "Bearer") {
			return strings.TrimSpace(cred)
		}
	}
	return c.QueryParam("token")
}

func tokenFrom(c echo.Context) *model.Token {
	t, _ := c.Get(tokenCtxKey).(*model.Token)
	return t
}

// resolveToken is tokenFrom for routes that bypass tokenMiddleware (the
// streaming endpoints /rtp /udp /hls): they authenticate via ?token= in the
// URL themselves, so nothing populated the context — resolve from the
// plaintext here. Returns nil for anonymous streams (tokenID 0).
func (s *Server) resolveToken(c echo.Context) *model.Token {
	if t := tokenFrom(c); t != nil {
		return t
	}
	plain := bearerToken(c)
	if plain == "" {
		return nil
	}
	tok, err := s.st.FindTokenByPlaintext(plain)
	if err != nil || tok == nil || tok.Revoked {
		return nil
	}
	return tok
}

// newTokenToucher rate-limits last_used_at writes to one per minute per token.
func newTokenToucher(st *store.Store) *tokenToucher {
	return &tokenToucher{st: st, seen: make(map[int64]time.Time)}
}

type tokenToucher struct {
	st   *store.Store
	mu   sync.Mutex
	seen map[int64]time.Time
}

func (t *tokenToucher) touch(id int64) {
	t.mu.Lock()
	if last, ok := t.seen[id]; ok && time.Since(last) < time.Minute {
		t.mu.Unlock()
		return
	}
	t.seen[id] = time.Now()
	t.mu.Unlock()

	if err := t.st.TouchToken(id); err != nil {
		// last_used is advisory only
		_ = err
	}
}

// adminLogin exchanges credentials for a 24h JWT.
func (s *Server) adminLogin(c echo.Context) error {
	var req struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := c.Bind(&req); err != nil {
		return echo.NewHTTPError(http.StatusBadRequest, "invalid body")
	}
	if req.Username != s.cfg.Auth.AdminUser || req.Password != s.cfg.Auth.AdminPass {
		return echo.NewHTTPError(http.StatusUnauthorized, "用户名或密码错误")
	}

	claims := jwt.RegisteredClaims{
		Subject:   req.Username,
		ExpiresAt: jwt.NewNumericDate(time.Now().Add(24 * time.Hour)),
		IssuedAt:  jwt.NewNumericDate(time.Now()),
	}
	signed, err := jwt.NewWithClaims(jwt.SigningMethodHS256, claims).SignedString(s.jwtKey)
	if err != nil {
		return echo.NewHTTPError(http.StatusInternalServerError, "sign token failed")
	}
	return c.JSON(http.StatusOK, map[string]string{"token": signed})
}

// adminJWTMiddleware guards the admin API.
func (s *Server) adminJWTMiddleware() echo.MiddlewareFunc {
	return func(next echo.HandlerFunc) echo.HandlerFunc {
		return func(c echo.Context) error {
			h := c.Request().Header.Get(echo.HeaderAuthorization)
			scheme, cred, ok := strings.Cut(h, " ")
			if !ok || !strings.EqualFold(scheme, "Bearer") {
				return echo.NewHTTPError(http.StatusUnauthorized, "missing bearer token")
			}
			claims := &jwt.RegisteredClaims{}
			if _, err := jwt.ParseWithClaims(cred, claims, func(t *jwt.Token) (any, error) {
				if _, ok := t.Method.(*jwt.SigningMethodHMAC); !ok {
					return nil, echo.NewHTTPError(http.StatusUnauthorized, "unexpected signing method")
				}
				return s.jwtKey, nil
			}); err != nil {
				return echo.NewHTTPError(http.StatusUnauthorized, "invalid token")
			}
			return next(c)
		}
	}
}
