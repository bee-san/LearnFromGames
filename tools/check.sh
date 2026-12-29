#!/usr/bin/env bash
# The same checks as .github/workflows/check.yml, run here: unit tests, lint
# (with AnkiDroid's fatal checks that block a release build), and both APKs.
#   tools/check.sh            everything
#   tools/check.sh --offline  without Gradle looking at the network
set -euo pipefail
cd "$(dirname "$0")/.."
# The dictionary engine for this machine, which the shared lookup cases run on.
cmake -S app/src/main/cpp -B host-build -G Ninja -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build host-build --target lfg_dict_host
export LFG_DICT_HOST="$PWD/host-build/lfg_dict_host"
exec ./gradlew "$@" :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :fakegame:assembleDebug
