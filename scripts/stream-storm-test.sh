#!/bin/bash
# 多令牌多频道并发压测：验证服务端并发流 + 换台踢流（tokenkick）全链路。
#
# 用法：./stream-storm-test.sh [时长秒，默认120] [服务器地址，默认10.0.0.249:8888]
#
# 拓扑：
#   客户端A (令牌A) —— 持续拉 频道1，全程监测断流/停滞
#   客户端B (令牌B) —— 持续拉 频道2，全程监测断流/停滞
#   客户端C (令牌C) —— 每 15s 换台（完整链路：调 play API=触发服务端踢流，再拉新流 10s）
#
# 判定：A/B 采样窗口（10s）字节零增长 = 停滞；curl 提前退出 = 被断。
set -u
DUR=${1:-120}
BASE=${2:-10.0.0.249:8888}
WORK=$(mktemp -d /tmp/streamstorm.XXXX)
trap 'rm -rf "$WORK"' EXIT

say() { printf "\033[36m[%s]\033[0m %s\n" "$(date +%H:%M:%S)" "$*"; }

# ---- 1. admin 登录 + 建 3 个一次性令牌 ----
JWT=$(curl -s -m 5 -X POST "http://$BASE/api/admin/login" -H 'Content-Type: application/json' \
    -d '{"username":"admin","password":"admin123456"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')
[ -n "$JWT" ] || { echo "admin login failed"; exit 1; }

TOKENS=()
for i in 1 2 3; do
    T=$(curl -s -m 5 -X POST "http://$BASE/api/admin/tokens" -H "Authorization: Bearer $JWT" \
        -H 'Content-Type: application/json' -d "{\"name\":\"压测-$i-$(date +%H%M%S)\"}" \
        | python3 -c 'import sys,json;print(json.load(sys.stdin)["plaintext"])')
    [ -n "$T" ] || { echo "token $i create failed"; exit 1; }
    TOKENS+=("$T")
done
say "已创建 3 个压测令牌"

# ---- 2. 取频道（用令牌A走真实客户端路径）→ 组播 URL ----
CHANNELS=$(curl -s -m 8 "http://$BASE/api/v2/channels?token=${TOKENS[0]}" | python3 -c '
import sys, json
chs = json.load(sys.stdin)
# 过滤出有 num 的正常频道，取前 5 个
out = [c["uuid"] for c in chs if c.get("num")][:5]
print("\n".join(out))')
[ -n "$CHANNELS" ] || { echo "channel list failed"; exit 1; }
UUIDS=()
while IFS= read -r line; do UUIDS+=("$line"); done <<< "$CHANNELS"
say "测试频道: ${UUIDS[*]}"

stream_url() { # $1=uuid $2=token -> 返回 urls[0]
    curl -s -m 8 "http://$BASE/api/v2/channels/$1/play?token=$2" \
        | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d["urls"][0]["url"])' 2>/dev/null
}

# ---- 3. A/B 持续流 + C 换台风暴 ----
URL_A=$(stream_url "${UUIDS[0]}" "${TOKENS[0]}")
URL_B=$(stream_url "${UUIDS[1]}" "${TOKENS[1]}")
say "A拉 ${UUIDS[0]}  B拉 ${UUIDS[1]}"
say "  $URL_A"
say "  $URL_B"

(curl -s -m "$DUR" "$URL_A?token=${TOKENS[0]}" -o "$WORK/a.ts"; echo $? > "$WORK/a.rc") &
PID_A=$!
(curl -s -m "$DUR" "$URL_B?token=${TOKENS[1]}" -o "$WORK/b.ts"; echo $? > "$WORK/b.rc") &
PID_B=$!

# C：换台风暴（完整链路含 play API）
(
    for r in $(seq 1 $((DUR / 15))); do
        U=$(stream_url "${UUIDS[$((r % 3))]}" "${TOKENS[2]}")   # 在前3个频道间轮换
        [ -n "$U" ] && timeout 10 curl -s "$U?token=${TOKENS[2]}" -o /dev/null
        sleep 3
    done
) &
PID_C=$!

# ---- 4. 采样监测（10s 窗口零增长=停滞） ----
PREV_A=0; PREV_B=0; STALL_A=0; STALL_B=0; T=0
say "开始监测 ${DUR}s ..."
while [ $T -lt "$DUR" ]; do
    sleep 10; T=$((T + 10))
    SA=$(stat -f%z "$WORK/a.ts" 2>/dev/null || echo 0)
    SB=$(stat -f%z "$WORK/b.ts" 2>/dev/null || echo 0)
    DA=$((SA - PREV_A)); DB=$((SB - PREV_B)); PREV_A=$SA; PREV_B=$SB
    MARK_A="✓"; MARK_B="✓"
    [ "$DA" -eq 0 ] && { MARK_A="⛔停滞"; STALL_A=$((STALL_A + 1)); }
    [ "$DB" -eq 0 ] && { MARK_B="⛔停滞"; STALL_B=$((STALL_B + 1)); }
    printf "T+%3ds  A:%+9d B/s %s   B:%+9d B/s %s\n" "$T" "$DA" "$MARK_A" "$DB" "$MARK_B"
done

wait $PID_A $PID_B 2>/dev/null; wait $PID_C 2>/dev/null

# ---- 5. 判决 ----
RC_A=$(cat "$WORK/a.rc" 2>/dev/null); RC_A=${RC_A//[!0-9]/}; RC_A=${RC_A:-?}
RC_B=$(cat "$WORK/b.rc" 2>/dev/null); RC_B=${RC_B//[!0-9]/}; RC_B=${RC_B:-?}
TA=$(stat -f%z "$WORK/a.ts" 2>/dev/null || echo 0)
TB=$(stat -f%z "$WORK/b.ts" 2>/dev/null || echo 0)
echo
say "==== 结果 ===="
echo "A: $(echo "scale=1; $TA/1048576" | bc)MB  停滞窗口=$STALL_A  curl退出码=$RC_A（28=超时正常，非28=被断）"
echo "B: $(echo "scale=1; $TB/1048576" | bc)MB  停滞窗口=$STALL_B  curl退出码=$RC_B"
if [ "$RC_A" = "28" ] && [ "$RC_B" = "28" ] && [ "$STALL_A" -eq 0 ] && [ "$STALL_B" -eq 0 ]; then
    echo "✅ 双流全程稳定，换台风暴无影响"
else
    echo "❌ 存在异常：见上方停滞标记/退出码"
fi

# ---- 6. 清理压测令牌 ----
curl -s -m 5 "http://$BASE/api/admin/tokens" -H "Authorization: Bearer $JWT" | python3 -c "
import sys, json
toks = json.load(sys.stdin)
for t in toks:
    if '压测-' in t.get('name', ''):
        print(t['id'])
" | while read -r ID; do
    curl -s -m 5 -X DELETE "http://$BASE/api/admin/tokens/$ID" -H "Authorization: Bearer $JWT" >/dev/null
done
say "完成（压测令牌已清理）"
