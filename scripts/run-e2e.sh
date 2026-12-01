#!/usr/bin/env bash
# Run the instrumented Android suite (app/src/androidTest) through the
# kimi-android-uitest emulator runner, on this machine or on a runner host.
# See AGENTS.md, "E2E tests: run through the emulator runner".
#
#   scripts/run-e2e.sh                      # current working tree, uncommitted changes included
#   scripts/run-e2e.sh --class <FQCN>       # one class (comma-separated for several)
#   scripts/run-e2e.sh --ref <branch|sha>   # clean checkout of a ref, fetched from GitHub
#
# KIMI_E2E_HOST (ssh destination, or `local` to run the runner on this machine)
# and KIMI_E2E_RUNNER (runner path on that host) come from the environment or
# from scripts/e2e.local.env, which is gitignored because they are
# machine-specific.
#
# In local mode the app and test APKs are built incrementally in this checkout
# (Gradle daemon and caches) and handed to the runner; --ref and remote hosts
# build from a fresh copy on the runner host instead.
#
# Any remaining argument is forwarded to kimi-android-uitest on the runner host.
# Last stdout line: RESULT=pass|fail|infra-error REPORT_DIR=<path>
# Exit codes: 0 pass, 1 test/build failure, 2 infra error, 3 busy or low resources.

set -euo pipefail

repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
if [[ -f $repo/scripts/e2e.local.env ]]; then
  # shellcheck source=/dev/null
  source "$repo/scripts/e2e.local.env"
fi
host=${KIMI_E2E_HOST:?set KIMI_E2E_HOST (ssh destination of the e2e runner, or local), e.g. in scripts/e2e.local.env}
runner=${KIMI_E2E_RUNNER:?set KIMI_E2E_RUNNER (path of kimi-android-uitest on the runner host)}

ref=
args=()
while (($#)); do
  case $1 in
    --ref)
      ref=${2:?--ref needs a branch, tag or commit}
      shift 2
      ;;
    *)
      args+=("$1")
      shift
      ;;
  esac
done

# The scenarios need the bench (e2e/bench.sh: real server + fake model) on the
# machine hosting the emulator. In local mode, start it for the run.
bench_pid=
stop_bench() {
  [[ -n $bench_pid ]] && kill "$bench_pid" 2>/dev/null && wait "$bench_pid" 2>/dev/null
  return 0
}
if [[ $host == local ]]; then
  bench_log=$(mktemp)
  trap 'stop_bench; rm -f "$bench_log"' EXIT
  "$repo/e2e/bench.sh" > "$bench_log" 2>&1 &
  bench_pid=$!
  for _ in $(seq 600); do
    grep -q '^BENCH_READY' "$bench_log" && break
    kill -0 "$bench_pid" 2>/dev/null || { cat "$bench_log" >&2; echo "RESULT=infra-error REPORT_DIR= (bench failed)"; exit 2; }
    sleep 0.2
  done
  grep '^BENCH_READY' "$bench_log" >&2 || { cat "$bench_log" >&2; echo "RESULT=infra-error REPORT_DIR= (bench timeout)"; exit 2; }
fi

# Run the runner command given as arguments, here or on the runner host.
on_runner() {
  if [[ $host == local ]]; then
    "$@"
  else
    local remote
    printf -v remote '%q ' "$@"
    ssh -o BatchMode=yes "$host" "$remote"
  fi
}

if [[ -n $ref ]]; then
  on_runner "$runner" --ref "$ref" "${args[@]}"
  exit
fi

if [[ $host == local ]]; then
  (cd "$repo" && nice -n 10 ./gradlew --quiet --console=plain :app:assembleDebug :app:assembleDebugAndroidTest) >&2 \
    || { echo "RESULT=fail REPORT_DIR= (build failed)"; exit 1; }
  "$runner" \
    --app-apk "$repo/app/build/outputs/apk/debug/app-debug.apk" \
    --test-apk "$repo/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" \
    "${args[@]}"
  exit
fi

tar -C "$repo" \
  --exclude=./.git \
  --exclude=./.gradle \
  --exclude=./.kotlin \
  --exclude=./.idea \
  --exclude=./build \
  --exclude=./app/build \
  --exclude=./local.properties \
  -czf - . \
  | on_runner "$runner" --src-tar - "${args[@]}"
