#!/bin/bash
# usage: homecmp.sh <adb-serial> <name> <0|1 full>  -- JS Home next to Kotlin Home on a device
export MSYS_NO_PATHCONV=1
SP="$(cd "$(dirname "$0")" && pwd -W 2>/dev/null || pwd)"
export WSMOD="$SP/../../../../../node_modules/ws"
[ -d "$WSMOD" ] || export WSMOD="$SP/../../node_modules/ws"
A="adb -s $1"
mkdir -p "$SP/out"
PID=$($A shell pidof com.streampilot.mediaplayer | tr -d '\r')
$A forward tcp:9338 localabstract:webview_devtools_remote_$PID >/dev/null
WS=$(curl -s -m 5 localhost:9338/json | grep -o 'ws://[^"]*' | head -1)
sed "s/__FULL__/$([ "$3" = 1 ] && echo true || echo false)/" "$SP/homecmp.tpl.js" > "$SP/out/homecmp.$2.js"
timeout 120 node "$SP/ev.cjs" "$WS" "$SP/out/homecmp.$2.js" > "$SP/out/homecmp.$2.json"
cat "$SP/out/homecmp.$2.json"
