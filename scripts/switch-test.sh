#!/usr/bin/env bash
# App-switch test: opens the 4 main apps twice in a row, prints launch state + time.
# Usage: bash scripts/switch-test.sh [label]
export MSYS_NO_PATHCONV=1
A="adb -s ${DEVICE:-192.168.0.32:5555} shell"
APPS="com.nuvio.tv/.launcher.AppIconGraphite com.spotify.tv.android/.SpotifyTVActivity io.gh.reisxd.tizentube.cobalt/dev.cobalt.app.MainActivity com.mtssi.supernovabih/.activities.MainActivity"
echo "## ${1:-run} ($(date +%H:%M))"
for round in 1 2; do
  for c in $APPS; do
    out=$($A am start -W -n $c | tr -d '\r')
    st=$(echo "$out" | grep -oE 'LaunchState: [A-Z]+' | cut -d' ' -f2); t=$(echo "$out" | grep -oE 'TotalTime: [0-9]+' | cut -d' ' -f2)
    printf "round %s  %-6s %6s ms  %s\n" $round "$st" "$t" "${c%%/*}"
    sleep 6
  done
done
$A input keyevent KEYCODE_HOME
$A dumpsys meminfo | tr -d '\r' | grep -E "Used RAM|ZRAM"
