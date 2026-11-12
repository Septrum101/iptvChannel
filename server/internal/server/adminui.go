package server

import (
	"embed"
	"io/fs"
	"net/http"
	"strings"

	"github.com/labstack/echo/v4"
)

// The admin UI is a Vite build dropped into web/dist (see server/web). The
// directory always contains a committed .gitkeep so `go build` works on a
// fresh clone; when the real bundle is absent a built-in fallback page is
// served instead. The Docker image always builds the real one first.
//
//go:embed all:web/dist
var adminUIFS embed.FS

// fallbackHTML is served when the frontend bundle has not been built.
const fallbackHTML = `<!DOCTYPE html>
<html lang="zh-CN">
<head><meta charset="UTF-8"><title>iptvChannel 管理后台</title>
<style>body{font-family:-apple-system,"PingFang SC","Microsoft YaHei",sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;color:#555}
code{background:#f5f5f5;padding:2px 6px;border-radius:4px}</style></head>
<body><div style="text-align:center">
<h2>iptvChannel 管理后台</h2>
<p>前端资源未构建。请在 <code>server/web</code> 执行 <code>npm ci && npm run build</code>，<br/>
或使用官方 Docker 镜像（已内置构建好的界面）。</p>
</div></body></html>`

func (s *Server) mountAdminUI(e *echo.Echo) {
	sub, err := fs.Sub(adminUIFS, "web/dist")
	if err != nil {
		return
	}

	index, indexErr := fs.ReadFile(sub, "index.html")
	if indexErr != nil {
		index = []byte(fallbackHTML)
	}

	fileServer := http.FileServer(http.FS(sub))

	handler := func(c echo.Context) error {
		path := c.Request().URL.Path
		if strings.HasPrefix(path, "/api") {
			// Unknown API paths must stay JSON 404s, not the SPA.
			return echo.NewHTTPError(http.StatusNotFound, "Not Found")
		}
		needsIndex := path == "/" || path == "/index.html" ||
			(!strings.HasPrefix(path, "/assets/") && !strings.Contains(path, "."))
		if needsIndex {
			return c.Blob(http.StatusOK, "text/html; charset=utf-8", index)
		}
		fileServer.ServeHTTP(c.Response(), c.Request())
		return nil
	}

	// The catch-all doubles as the SPA fallback for client-side routes
	// (/channels, /tokens, …). Registered routes above always win.
	e.GET("/*", handler)
	e.GET("/favicon.ico", func(c echo.Context) error {
		return c.NoContent(http.StatusNoContent)
	})
}
