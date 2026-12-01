# Kimi Android Client

A native Android client for [Kimi Code](https://github.com/MoonshotAI/kimi-code),
the open-source coding agent: drive the agent from your phone with a native UI
instead of the browser.

The app talks to the same backend as the Kimi Code web client — the HTTP +
WebSocket server embedded in the `kimi` binary. It supports one server version
at a time, the one pinned in [`e2e/versions.env`](e2e/versions.env), with no
compatibility code for older ones; [`todo/`](todo/) holds the work to reach the
latest release. It has been in daily use since July 2026.

<p align="center">
  <img src="docs/screenshots/sessions.png" width="260" alt="Sessions grouped by workspace">
  <img src="docs/screenshots/chat-tool-calls.png" width="260" alt="Chat with an expanded Bash tool call and its output">
  <img src="docs/screenshots/chat-answer.png" width="260" alt="Agent answer rendered as Markdown">
</p>

## Features

- **Sessions** — list grouped by workspace with live status (running spinner,
  unread dot, pending-approval badge); create a session in any workspace;
  fork, archive or delete; offline cache of the list.
- **Chat** — live streaming with Markdown rendering; rich tool-call rows: bash
  with its output, file edits as diffs, file reads and writes, grep and glob
  results, web search and fetch; per-turn file changes with a before/after
  viewer; file and image attachments; message search, in a session or across
  all of them.
- **Steering the agent** — approve permission requests, answer the agent's
  questions (multi-select included), steer or stop a running turn, pick the
  model and thinking effort per session, switch permission modes, compact the
  context from the context-usage ring.
- **Sub-agents and background work** — sub-agent pages with live transcripts,
  agent-swarm roster with aggregate progress, background job screens, the
  agent's todo list.

## How it is built

The app is developed agent-first. A coding agent writes the code;
the human side is product direction, the guardrails
in this repository, and trying every build on a real phone.

- **Tickets.** Every change starts as a small ticket in [`todo/`](todo/) with
  acceptance criteria, and moves to [`done/`](done/) with implementation notes
  once it ships.
- **Agent instructions.** [`AGENTS.md`](AGENTS.md) and
  [`docs/conventions.md`](docs/conventions.md) hold the project rules: one
  server version, no compatibility shims, where the protocol ground truth
  lives.
- **Protocol tracking.** For a new Kimi Code release, an agent reads the
  upstream changelog, re-verifies the wire protocol against a live server,
  updates [`docs/server-api.md`](docs/server-api.md), and files tickets for
  what broke and for new server capabilities the app could use.
- **Tests.** End-to-end only: scenarios drive the app on an emulator against a
  real Kimi Code server whose model is the scripted fake model from Moonshot's
  own test kit. One command, [`e2e/run.py`](e2e/run.py), starts that server,
  builds the app, boots the emulator and runs them. No unit tests, no simulated
  server.
- **Crash loop.** The maintainer's builds report to Firebase Crashlytics; a
  crash becomes a ticket, and its Crashlytics issue is closed from the command
  line once the fix has shipped ([`docs/crashlytics.md`](docs/crashlytics.md)).

## Stack

Kotlin 2.4 · Jetpack Compose (Material 3) · Hilt · coroutines and Flow ·
OkHttp 5 (HTTP and WebSocket) · kotlinx.serialization · DataStore · Navigation
Compose with type-safe routes · Android Gradle Plugin 9.

## Build and run

Requirements: JDK 21 and the Android SDK (compile SDK 37), found through
`ANDROID_HOME` or `sdk.dir` in `local.properties`. The app runs on Android 16
and newer.

```bash
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

In the app settings, enter the URL of your Kimi Code web server and its bearer
token (`~/.kimi-code/server.token` on the server machine; rotate it with
`kimi web rotate-token`). The phone must reach the server, for example over
Tailscale; plain HTTP is allowed because traffic stays inside the tailnet.

Crash reporting is optional: put your own `google-services.json` in `app/` to
build with Firebase Crashlytics.

## License

[MIT](LICENSE)
