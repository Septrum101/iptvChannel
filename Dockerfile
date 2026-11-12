# 1. 管理后台前端构建（输出到 go:embed 目录）
FROM node:20-alpine AS web
WORKDIR /src
COPY server/web/package.json server/web/package-lock.json ./web/
RUN cd web && npm ci
COPY server/web/ ./web/
RUN cd web && npm run build
# 产物：/src/internal/server/web/dist

# 2. Go 构建（嵌入前端产物）
FROM golang:alpine AS builder
ARG VERSION=dev

WORKDIR /build
COPY server/go.mod server/go.sum ./
RUN go mod download
COPY server/ ./
COPY --from=web /src/internal/server/web/dist ./internal/server/web/dist

RUN go build -trimpath -ldflags="-s -w \
    -X 'github.com/Septrum101/iptvChannel/internal/config.date=$(date -Iseconds)' \
    -X 'github.com/Septrum101/iptvChannel/internal/config.version=$VERSION' \
    " -o iptvChannel .

# 3. 运行时
FROM alpine

RUN apk update --no-cache && apk add --no-cache ca-certificates tzdata
ENV TZ Asia/Shanghai

WORKDIR /app
COPY --from=builder /build/iptvChannel /app/iptvChannel
VOLUME /app/data
EXPOSE 8888

# 直播代理需要接收 IPTV 组播，请使用 host 网络或 macvlan：
#   docker run -d --network host -v /path/data:/app/data ghcr.io/septrum101/iptvchannel:latest
ENTRYPOINT ["/app/iptvChannel"]
