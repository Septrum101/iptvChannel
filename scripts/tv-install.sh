#!/bin/bash
# Install the TV APK on the living-room TCL TV straight over adb.
#
# The stock firmware rejects `adb install` ("install apk has be disabled from pm by system
# default"), but the TV's own system installer, com.tcl.packageinstaller.service.renew, exposes
# an exported service that installs silently for whoever asks. This pushes the APK, hands its
# path to that service and waits for the package's update time to change. Same package name and
# signature, so an existing install is replaced in place and its data (pairing) is kept.
#
# usage: scripts/tv-install.sh [apk] [--launch]
#   apk      defaults to the tv release build; --launch starts the app afterwards
set -eu

TV=${TV_ADB:-10.0.0.106:5555}
PKG=io.github.septrum101.iptv
ACTIVITY="$PKG/io.github.septrum101.iptv.app.tv.TvMainActivity"
SERVICE_PKG=com.tcl.packageinstaller.service.renew
SERVICE=$SERVICE_PKG.PackageInstallerService
REMOTE=/sdcard/Download/iptv-tv-install.apk
ROOT=$(cd "$(dirname "$0")/.." && pwd)

APK=$ROOT/clients/android/app/build/outputs/apk/tv/release/app-tv-release.apk
LAUNCH=0
for arg in "$@"; do
    case "$arg" in
        --launch) LAUNCH=1 ;;
        *) APK=$arg ;;
    esac
done
[ -f "$APK" ] || { echo "APK not found: $APK (build it with ./gradlew :app:assembleTvRelease)" >&2; exit 1; }

tv() { adb -s "$TV" shell "$@"; }
# The TV's shell prints a "Init wrapper sys mutex successful" banner on stdout; keep matching lines only.
stamp() { tv "dumpsys package $PKG" 2>/dev/null | grep -m1 'lastUpdateTime=' | sed -E 's/.*lastUpdateTime=//' | tr -d '\r'; }
installed_md5() { tv "md5sum \$(pm path $PKG | sed 's/package://')" 2>/dev/null | grep -oE '^[0-9a-f]{32}' | head -1; }

echo "==> connecting to $TV"
adb connect "$TV" >/dev/null
state=""
for _ in $(seq 1 10); do
    state=$(adb devices | awk -v s="$TV" '$1 == s { print $2 }')
    [ "$state" = "device" ] && break
    sleep 1
done
[ "$state" = "device" ] || { echo "TV is not reachable over adb (state: ${state:-unknown}). Is it awake?" >&2; exit 1; }

local_md5=$(md5 -q "$APK")
before=$(stamp)
echo "==> pushing $(basename "$APK") ($local_md5)"
adb -s "$TV" push "$APK" "$REMOTE" >/dev/null
remote_md5=$(tv "md5sum $REMOTE" | grep -oE '^[0-9a-f]{32}' | head -1)
[ "$remote_md5" = "$local_md5" ] || { tv "rm -f $REMOTE"; echo "APK arrived damaged on the TV ($remote_md5)" >&2; exit 1; }

echo "==> installing through the system installer service"
# The service queues requests in a static list that lives as long as its process. If its process
# is stopped before it has retired the previous request (it processes the result ~1s after the
# package changes), the stale entry makes every later request look like "already installing" and
# it silently ignores them. Start from a clean process every time, and never stop the service.
tv "am force-stop $SERVICE_PKG" >/dev/null 2>&1
tv "am startservice -a $SERVICE --es uri file://$REMOTE --es currentPackageName $PKG" >/dev/null
after=""
for _ in $(seq 1 45); do
    sleep 2
    after=$(stamp)
    [ -n "$after" ] && [ "$after" != "$before" ] && break
done
tv "rm -f $REMOTE"

[ -n "$after" ] && [ "$after" != "$before" ] || { echo "INSTALL FAILED: the package was not updated (still $before)" >&2; exit 1; }
got=$(installed_md5)
[ "$got" = "$local_md5" ] || { echo "INSTALL FAILED: installed $got, expected $local_md5" >&2; exit 1; }

echo "==> installed: lastUpdateTime $before -> $after"
if [ "$LAUNCH" = "1" ]; then
    tv "am start -n $ACTIVITY" >/dev/null
    echo "==> app started"
fi
