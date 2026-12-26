#!/bin/sh
# Builds the mod and runs the test harness on a hidden desktop.
# Usage: tools/run_harness.sh RUN_DIR [timeout seconds] [extra java options...]
# HARNESS_WAIT is how many seconds to wait for another test run to finish.
# RUN_DIR is relative to fabric-1.21.11 and keeps the world, options and results.
set -e
cd "$(dirname "$0")/../fabric-1.21.11"
run=$1; limit=${2:-120}; shift; [ $# -gt 0 ] && shift
../gradlew -q --console=plain writeLaunchArgs
mkdir -p "$run"
[ -f "$run/options.txt" ] || cp ../tools/harness-options.txt "$run/options.txt"
cd "$run"
rm -rf out
python ../../tools/hidden_run.py --timeout "$limit" --wait "${HARNESS_WAIT:-300}" --log run.log --cwd "$(pwd -W 2>/dev/null || pwd)" -- \
    java -Xmx2G -Dharness.output=out "$@" @../build/launch.args --width 1280 --height 720 && status=0 || status=1
grep -a -E "Harness|Pyroclast|ERROR|Exception|Caused by|crashed" run.log | cut -c1-300 | head -60
exit $status
