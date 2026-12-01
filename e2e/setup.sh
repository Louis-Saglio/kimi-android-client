#!/usr/bin/env bash
# Install what the end-to-end bench needs into a cache directory (default
# ~/.cache/kimi-android-e2e, override with KIMI_E2E_CACHE): the pinned Kimi Code
# server and Moonshot's testkit (fake model), with tsx to run it. Idempotent.
set -euo pipefail

here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
source "$here/versions.env"
cache=${KIMI_E2E_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/kimi-android-e2e}

server=$cache/server-$KIMI_SERVER_VERSION
if [[ ! -x $server/node_modules/.bin/kimi ]]; then
  mkdir -p "$server"
  echo '{"private":true}' > "$server/package.json"
  npm install --prefix "$server" --no-audit --no-fund --silent "@moonshot-ai/kimi-code@$KIMI_SERVER_VERSION"
fi
echo "server: $("$server/node_modules/.bin/kimi" --version)"

testkit=$cache/testkit-${TESTKIT_COMMIT:0:12}
if [[ ! -x $testkit/node_modules/.bin/tsx ]]; then
  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT
  git -C "$tmp" init -q
  git -C "$tmp" remote add origin https://github.com/MoonshotAI/kimi-code.git
  git -C "$tmp" fetch -q --depth 1 --filter=blob:none origin "$TESTKIT_COMMIT"
  rm -rf "$testkit" && mkdir -p "$testkit"
  git -C "$tmp" archive FETCH_HEAD packages/testkit | tar -x -C "$testkit" --strip-components=2
  npm install --prefix "$testkit" --no-audit --no-fund --silent --omit=dev
  npm install --prefix "$testkit" --no-audit --no-fund --silent --omit=dev --no-save tsx@4
fi
echo "testkit: $TESTKIT_COMMIT"
