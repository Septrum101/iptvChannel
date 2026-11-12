# iptvChannel

家庭 IPTV / 视频服务中心：从运营商 IPTV 网络拉取频道与节目单，统一转换为自有服务，向手机、平板、Android TV 等设备提供直播、回看与管理能力。

```
                ┌────────────────────────────────────────────┐
 IPTV 专网 ────▶│              iptvChannel 服务端             │
 (组播/ysten)   │  ysten 源 → SQLite → v2 API / 管理后台      │
                │  内置 udpxy（组播→HTTP-TS） + HLS 回看代理   │
                └───────────┬───────────────────┬────────────┘
                            │                   │
                     手机 / 平板客户端      Android TV 客户端
```

## 功能

- **单一数据源**：四川电信银河 ysten 平台（`chlist` 频道列表 + `pglist` 节目单/回看地址），匿名拉取，断网时自动降级到本地快照
- **内置 udpxy**：RTP 组播 → HTTP MPEG-TS（`/rtp/239.x.x.x:5140`），无需外部 udpxy，多客户端共享同一路组播
- **HLS 回看代理**：节目单点播 7 天内节目，m3u8 重写 + 分片透传 + 可选磁盘缓存，隐藏上游 CDN
- **管理后台**：Ant Design（嵌入单二进制），仪表盘 / 频道管理（启停、重命名）/ 节目单 / 播放会话监控 / 设备令牌 / 运行时设置
- **客户端 API（v2）**：Token 鉴权，分类、频道、节目单、收藏，播放地址一次下发
- **多端客户端**：`clients/android` 手机端 + Android TV 端（Compose + Media3），鸿蒙端预留 `clients/harmony`

## 部署要求

直播代理依赖 IPTV 组播，服务端必须部署在**能访问 IPTV 专网（VLAN）的设备**上，如软路由、NAS、家庭服务器。回看（HLS）走公网 CDN，任意位置均可播放。

### Docker（推荐）

```bash
# 组播需要 host 网络（或 macvlan）；data 卷存放 SQLite/快照/缓存
docker run -d --network host \
  -v /path/to/data:/app/data \
  ghcr.io/septrum101/iptvchannel:latest
```

管理后台：`http://<host>:8888/`。`AdminPass` 未设置时启动日志会打印一次性随机密码；登录后建议在「设备令牌」页为每台客户端签发 Token。

### 二进制

从 [Releases](../../releases) 下载对应平台版本，同目录放置 `config.yaml`（参考 `server/config.example.yaml`），全部配置项均可用 `IPTV_` 前缀环境变量覆盖（如 `IPTV_SOURCE_APIHOST`、`IPTV_AUTH_ADMINPASS`）。

## 仓库结构

```
server/               Go 服务端（echo + SQLite + 内嵌前端）
  internal/ysten/     上游源客户端（chlist/pglist）
  internal/proxy/     udpxy 组播代理 + HLS 回看代理 + 会话统计
  internal/server/    v2 客户端 API / admin API / 流媒体端点
  web/                Ant Design 管理后台（Vite + React + antd 5）
clients/android/      Android 客户端（:core 共享 + :app 手机 + :tv 电视）
clients/harmony/      鸿蒙客户端（预留）
```

## 快速开始（开发）

```bash
# 服务端
cd server
cp config.example.yaml config.yaml   # 按需修改
go run .
# 管理后台开发模式（可选）
cd web && npm install && npm run dev  # 代理到 127.0.0.1:8888

# Android 客户端
cd clients/android
./gradlew :app:assembleDebug          # 手机端 APK
./gradlew :tv:assembleDebug           # TV 端 APK
```

## 上游说明

- `Source.AbilityString` 控制授权频道集合：`{"userGroupIds":["3174"]}` 为成都 105 频道，`{"deviceGroupIds":["4136"]}` 为 98 频道，可叠加 `labelIds` 解锁本地频道
- 部分频道（购物、CGTN 小语种等）上游本就无节目单（COS-900），同步状态中会如实列出
- 播放直链与回看链路来自对烽通 HG680-KF 机顶盒的抓包逆向，详见个人分析资料

## 致谢

- 原项目 [thank243/iptvChannel](https://github.com/thank243/iptvChannel) 的接口与转换思路
