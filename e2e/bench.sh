#!/usr/bin/env bash
# Start the end-to-end bench (see e2e/bench.mts) in the foreground. Installs the
# pinned server and testkit first. Prints BENCH_READY once it accepts tests.
set -euo pipefail

here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
source "$here/versions.env"
cache=${KIMI_E2E_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/kimi-android-e2e}
"$here/setup.sh" >&2

export KIMI_E2E_KIMI=$cache/server-$KIMI_SERVER_VERSION/node_modules/.bin/kimi
export KIMI_E2E_TESTKIT=$cache/testkit-${TESTKIT_COMMIT:0:12}
exec "$KIMI_E2E_TESTKIT/node_modules/.bin/tsx" "$here/bench.mts"
