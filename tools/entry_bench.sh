#!/bin/sh
# Times the dictionary entry drawn by LFG against the WebView, on a device with a debug build installed,
# and with "shots" draws every lookup with both, side by side, into OUT/shots.
#
#   tools/entry_fixtures.py DICTS_DIR fixtures.json
#   tools/entry_bench.sh fixtures.json OUT [rounds] [shots]
#
# ANDROID_SERIAL picks the device (f34c1a3d is the Thor). The lookups go to the app's own files by run-as,
# which a debug build allows.
set -e
fixtures=$1
out=$2
rounds=${3:-3}
shots=$4
[ -n "$fixtures" ] && [ -n "$out" ] || { sed -n '2,8p' "$0"; exit 1; }
pkg=io.github.beesan.lfg
mkdir -p "$out"
adb push "$fixtures" /data/local/tmp/entrybench-fixtures.json >/dev/null
adb shell "run-as $pkg sh -c 'mkdir -p files/entrybench && cat /data/local/tmp/entrybench-fixtures.json > files/entrybench/fixtures.json'"
adb shell rm /data/local/tmp/entrybench-fixtures.json
if [ "$shots" = shots ]; then
    adb shell am instrument -w -e shots true $pkg/.EntryBench | tee "$out/shots.txt"
    mkdir -p "$out/shots"
    for f in $(adb shell "run-as $pkg ls files/entrybench/shots" | tr -d '\r'); do
        adb exec-out run-as $pkg cat "files/entrybench/shots/$f" > "$out/shots/$f"
    done
    exit 0
fi
adb shell am instrument -w -e rounds "$rounds" $pkg/.EntryBench | tee "$out/bench.txt"
# The WebView's renderer is a process of its own: its memory is not in the app's.
{
    echo "Memory after the run (dumpsys meminfo, KB):"
    adb shell dumpsys meminfo $pkg | grep -E "TOTAL PSS|TOTAL:" | head -1
    for p in $(adb shell ps -A -o PID,NAME | grep -E "sandboxed_process|webview" | awk '{print $1}'); do
        adb shell dumpsys meminfo "$p" | grep -E "^\*\* MEMINFO|TOTAL PSS|TOTAL:" | head -2
    done
} | tee -a "$out/bench.txt"
