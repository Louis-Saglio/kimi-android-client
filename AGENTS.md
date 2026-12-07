# Kimi Android Client

## What this project is

A native Android clone of the Kimi Code web client: it drives the Kimi Code
agent from a phone with a native UX instead of the browser. The app talks to
the same backend as the web client — the HTTP + WebSocket server embedded in
the `kimi` binary.

The app only ever runs against the LATEST server version, the one pinned in
`e2e/versions.env`: never keep
compatibility shims for older server APIs (legacy event shapes, removed error
codes, superseded fields). When the server drops something, drop it here too —
`docs/server-api.md` always describes the current version.

## Machine-specific setup: `AGENTS.local.md`

This repository is public. Everything tied to one machine — where the APKs to
try are published, the Firebase project and its credentials, the server's
hostnames — lives in `AGENTS.local.md`, which is gitignored. Read it at the start of every session when it exists; when it does
not, the steps it describes do not apply.

## Public repo hygiene

Never commit anything machine- or user-specific:

- `app/google-services.json`, `local.properties`, `AGENTS.local.md` and
  `e2e/local.env` are gitignored — keep them that way. Without
  `google-services.json` the build simply leaves Firebase Crashlytics out.
- Commits, docs and tickets carry no personal hostnames, IP addresses,
  credentials or home paths: use placeholders such as `agent.example.com` and
  `100.64.0.1`.

## Comments: only what the code cannot say, and no history

A comment says what the code cannot: a fact about the server the code depends
on, an invariant, a pitfall, a deliberate choice that looks like a bug, what a
null or empty value means. Write it in the present tense and say it once.

If a reader can infer it from the code beside it (the names, the types, the
body), do not write it: no walk through a function's parameters, no layout
narration, no list of the cases a `when` handles, no copy of what
`docs/server-api.md` documents. Most declarations need no comment, and the
ones that do need a sentence.

Never put the story of a change in a comment: no ticket numbers, no "since
server 2.5.0", no account of the earlier design or of the bug that led to the
code. Tickets (`done/`) and `git log` hold that. When a ticket changes code,
it rewrites the comments around it to describe the result.

## Tests: end-to-end only, against a real server

There are no unit tests and no simulated server: do not add any. Every
behaviour is verified by the end-to-end scenarios in
`app/src/androidTest/java/fr/louissaglio/kimi/android/e2e/`, which drive the
real app on an emulator against a real Kimi Code server. That server runs on
the emulator's host inside the bench (`e2e/bench.mts`), with Moonshot's scripted
fake model (`packages/testkit` of the Kimi Code repo) as its LLM, so replies are
deterministic and cost nothing. `e2e/versions.env` pins the server version the
app supports and the testkit commit; `e2e/setup.sh` installs both into a cache
outside the repo. Scenario rules are in `docs/conventions.md` (Tests).

Run it with `e2e/run.py`. It starts the bench, builds the app and test APKs,
boots a headless emulator from a clean snapshot and runs the scenarios, every
process at low CPU priority (`nice`). One run at a time per machine: a second
one exits at once with code 3. Its settings (SDK path, ports, GPU mode) have
defaults and can be overridden in the environment or in the gitignored
`e2e/local.env`; `e2e/run.py --help` lists them. Never hand-roll an emulator
session for the suite.

```bash
e2e/run.py                               # this checkout, uncommitted changes included
e2e/run.py --class <FQCN>[#method]       # some scenarios (comma-separated)
e2e/run.py --ref <branch|sha>            # a clean build of a commit
e2e/run.py --show                        # the emulator in a window, to watch the scenarios
KIMI_SERVER_VERSION=<version> e2e/run.py # try another server version
```

The last stdout line is `RESULT=pass|fail|infra-error REPORT_DIR=<path>`; exit
codes are 0 pass, 1 test or build failure, 2 infra error, 3 another run in
progress.
`REPORT_DIR` holds `summary.json`, `run.log`, `instrument.txt`, `logcat.txt`,
`gradle.log`, `bench.log`, `emulator.log` and, on failure, `final-screen.png`.

## Web client source reference

The Kimi Code repo is at <https://github.com/MoonshotAI/kimi-code>. Up to
server 0.32.0 the web client source lived in `apps/kimi-web`; **from 0.33.0
that folder is gone** — the web client ships as a prebuilt bundle
(`apps/kimi-code/web-dist/`, minified; `web-dist/` in the npm package). For
the HTTP + WebSocket API, diff `packages/kap-server` and
`packages/agent-core-v2` between release tags — the wire-protocol definitions
in `packages/agent-core-v2` are the ground truth (up to 0.41.0 they lived in
`packages/protocol`, which 0.42.0 deleted).

## References

- `docs/server-api.md` — the wire protocol reference for the server's HTTP +
  WebSocket API; keep it accurate when touching the data layer.
- `docs/conventions.md` — the code layout and the conventions the code follows:
  the data layer, the session socket and its state, the chat, sub-agents and
  swarms, the session list, search, and the scenario rules.
- `docs/e2e-coverage.md` — the scenario map: each feature's scenarios, their
  tickets and the class that holds them, the deferred scenarios and the open
  gaps; keep it in step with the test sources.
- `docs/crashlytics.md` — querying Crashlytics issues and stack traces from
  the command line, and closing verified-fixed issues.
