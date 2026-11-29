#!/bin/bash
# Concurrency stress test with several tokens and channels: exercises the whole path of
# concurrent server streams + the kick on channel switch (tokenkick).
#
# Usage: ./stream-storm-test.sh [duration in seconds, default 120] [server address, default 10.0.0.249:8888]
#
# Topology:
#   Client A (token A) -- pulls channel 1 continuously, watching for cuts/stalls throughout
#   Client B (token B) -- pulls channel 2 continuously, watching for cuts/stalls throughout
#   Client C (token C) -- switches channel every 15s (the full path: calls the play API, which
#                         makes the server kick the old stream, then pulls the new one for 10s)
#
# Verdict: zero byte growth over A/B's sampling window (10s) = stalled; curl exiting early = cut.
set -u
DUR=${1:-120}
BASE=${2:-10.0.0.249:8888}
WORK=$(mktemp -d /tmp/streamstorm.XXXX)
trap 'rm -rf "$WORK"' EXIT

say() { printf "\033[36m[%s]\033[0m %s\n" "$(date +%H:%M:%S)" "$*"; }

# ---- 1. Log in as admin + create 3 one-off tokens ----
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

# ---- 2. Fetch the channels (with token A, the real client path) -> multicast URL ----
CHANNELS=$(curl -s -m 8 "http://$BASE/api/v2/channels?token=${TOKENS[0]}" | python3 -c '
import sys, json
chs = json.load(sys.stdin)
# Keep the normal channels that have a num; take the first 5
out = [c["uuid"] for c in chs if c.get("num")][:5]
print("\n".join(out))')
[ -n "$CHANNELS" ] || { echo "channel list failed"; exit 1; }
UUIDS=()
while IFS= read -r line; do UUIDS+=("$line"); done <<< "$CHANNELS"
say "测试频道: ${UUIDS[*]}"

stream_url() { # $1 = uuid, $2 = token -> returns urls[0]
    curl -s -m 8 "http://$BASE/api/v2/channels/$1/play?token=$2" \
        | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d["urls"][0]["url"])' 2>/dev/null
}

# ---- 3. Continuous streams for A/B + the channel-switch storm from C ----
URL_A=$(stream_url "${UUIDS[0]}" "${TOKENS[0]}")
URL_B=$(stream_url "${UUIDS[1]}" "${TOKENS[1]}")
say "A拉 ${UUIDS[0]}  B拉 ${UUIDS[1]}"
say "  $URL_A"
say "  $URL_B"

(curl -s -m "$DUR" "$URL_A?token=${TOKENS[0]}" -o "$WORK/a.ts"; echo $? > "$WORK/a.rc") &
PID_A=$!
(curl -s -m "$DUR" "$URL_B?token=${TOKENS[1]}" -o "$WORK/b.ts"; echo $? > "$WORK/b.rc") &
PID_B=$!

# C: channel-switch storm (the full path, play API included)
(
    for r in $(seq 1 $((DUR / 15))); do
        U=$(stream_url "${UUIDS[$((r % 3))]}" "${TOKENS[2]}")   # rotate among the first 3 channels
        [ -n "$U" ] && timeout 10 curl -s "$U?token=${TOKENS[2]}" -o /dev/null
        sleep 3
    done
) &
PID_C=$!

# ---- 4. Sampled monitoring (zero growth over a 10s window = stalled) ----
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

# ---- 5. Verdict ----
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

# ---- 6. Remove the stress-test tokens ----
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
