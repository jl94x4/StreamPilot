#!/bin/bash
# usage: recwrite.sh <device> <serverId>   -> out/${OUT:-writes}.json (fetch is stubbed: nothing is sent to Plex)
export MSYS_NO_PATHCONV=1
SP="$(cd "$(dirname "$0")" && pwd -W 2>/dev/null || pwd)"
export WSMOD="$SP/../../node_modules/ws"
A="adb -s $1"
mkdir -p "$SP/out"
PID=$($A shell pidof com.streampilot.mediaplayer | tr -d '\r')
$A forward tcp:9335 localabstract:webview_devtools_remote_$PID >/dev/null
WS=$(curl -s -m 5 localhost:9335/json | grep -o 'ws://[^"]*' | head -1)
sed "s#__SERVER__#$2#" $SP/${TPL:-recwrite.tpl.js} > $SP/out/${OUT:-recwrite}.js
timeout 90 node $SP/ev.cjs $WS $SP/out/${OUT:-recwrite}.js > $SP/out/${OUT:-writes}.json
wc -c $SP/out/${OUT:-writes}.json
