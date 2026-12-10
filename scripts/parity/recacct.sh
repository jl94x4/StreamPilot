#!/bin/bash
# usage: recacct.sh <device> <name> <route>   -> out/<name>.json (account routes: session / owner tokens masked too)
export MSYS_NO_PATHCONV=1
SP="$(cd "$(dirname "$0")" && pwd -W 2>/dev/null || pwd)"
export WSMOD="$SP/../../node_modules/ws"
A="adb -s $1"
mkdir -p "$SP/out"
PID=$($A shell pidof com.streampilot.mediaplayer | tr -d '\r')
$A forward tcp:9335 localabstract:webview_devtools_remote_$PID >/dev/null
WS=$(curl -s -m 5 localhost:9335/json | grep -o 'ws://[^"]*' | head -1)
sed "s#__ROUTE__#$3#" $SP/recacct.tpl.js > $SP/out/rec.$2.js
timeout 60 node $SP/ev.cjs $WS $SP/out/rec.$2.js > $SP/out/$2.json
wc -c $SP/out/$2.json
