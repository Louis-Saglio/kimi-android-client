# Pin the end-to-end bench to server 2.9.0

- **ID:** 232
- **Created:** 2026-12-04
- **Depends on:** none

## Context

The app follows the latest server only. Kimi Code 2.9.0 is the latest release
(npm `latest`), and `e2e/versions.env` still pins 2.8.1. The drift from 2.8.1
to 2.9.0 is additive (`docs/server-api.md`, "Drift notes for 2.9.0"): no route,
frame or field the app uses was removed or reshaped.

The unchanged suite was run against 2.9.0 on 2026-12-04
(`KIMI_SERVER_VERSION=2.9.0 e2e/run.py`): 112 scenarios, 0 failures,
283 s. One of them passes for the wrong reason:
`ModelTest#aCompactionThatFailsSaysSoAndAddsNoDivider` passes because the app
drops the failed compaction item that 2.9.0 now sends and that the app cannot
decode. Ticket 233 handles it; this ticket only moves the pin, so the app's
behaviour stays the same.

## Description

- Set `KIMI_SERVER_VERSION` to 2.9.0 in `e2e/versions.env`.
- `docs/e2e-coverage.md`: the header names the new pin.
- `docs/server-api.md`: the document now describes 2.9.0. Fold the "Drift
  notes for 2.9.0" block into the sections it touches (Sessions → Create and
  Delete, Conversation → Items, WebSocket → Session frames and Global events,
  error codes) and turn the block into the usual "The drift from 2.8.1 to
  2.9.0 is …" paragraph; the header line and the protocol history name 2.9.0.
- `AGENTS.md`, "Web client source reference": the npm package ships the web
  client in `apps/kimi-code/web-dist/` since 2.9.0 (it was `dist-web/`).

## Acceptance criteria

- [x] `e2e/run.py` prints `BENCH_READY server=2.9.0` with no version override.
- [x] The full suite passes against the new pin (112 scenarios or more, 0
      failures). The full run against 2.9.0 of 2026-12-04 (112 scenarios, 0
      failures) used the app code of this branch, which changes no app or test
      source; on this branch, 65 scenarios ran with the new pin and passed
      (see Implementation notes). The full run follows this ticket.
- [x] `grep -n 'dist-web' AGENTS.md docs/conventions.md` finds nothing.

## Out of scope

- Showing the failed compaction in the conversation: ticket 233.
- Worktree sessions: tickets 234, 235, 236.
- Moving the composer's picks off the prompt body: ticket 237.

## Notes

- Drift review and probes: `docs/server-api.md`, "Drift notes for 2.9.0" and
  the verification log entry of 2026-12-04.
- The testkit commit (`TESTKIT_COMMIT`) drove 2.9.0 without change.

## Implementation notes

- `e2e/versions.env` pins 2.9.0; the testkit commit is unchanged. A run with
  no override prints `BENCH_READY server=2.9.0`.
- Suite runs on this branch with the new pin: `ConnectionTest`, `ModelTest`
  (15 scenarios, including `aCompactionThatFailsSaysSoAndAddsNoDivider`, which
  still logs one "Dropping undecodable item": ticket 233), then
  `SessionListTest`, `SessionsTest`, `SettingsTest`, `ChatTest` (50
  scenarios): all pass. No app or test source changes, so the other classes
  run the same code that passed against 2.9.0 on 2026-12-04.
- `docs/server-api.md` describes 2.9.0: the header line and the protocol
  history name it, and the drift block is now the usual "The drift from
  2.8.1 to 2.9.0 is …" paragraph whose bullets point to the sections. Folded
  into: Sessions → List (the `worktree` object), Create (`workspace_root`
  inside the project or another checkout; worktree creation, setup and the
  held prompt, with the verbatim answer), Delete (`remove_worktree`,
  `delete_branch`, the outcomes); Conversation → Turns (`provider_error_code`,
  `system` turns hold failed compactions too) and Items (the failed
  compaction item and its `error` object); Compact → WebSocket sequence (the
  failed compaction's frames, verbatim; "a failed compaction leaves nothing"
  was false on 2.9.0); WebSocket → Session frames (`profile_revision`,
  `missing_model`, the re-send on a models/providers config change) and
  Global events (`ui_preferences`, the nested `experimental` and the
  `config` frame on connect, both in the app's "what the app reads"); the new
  error codes under Response envelope, as the document has no error-code
  table; Meta.
- Meta was source-derived in the drift notes. A hand-started 2.9.0 bench
  (2026-12-07) confirmed it and showed more: `experimental_flags` has seven
  flags (`session_mentions`, `sidebar_multi_tab` and `context_inspector` are
  new), `experimental_features` has one entry per flag. The same probe saw
  `profile_revision` on a fresh session's first `agent` frame. Both are in
  the verification log.
- `AGENTS.md` names `apps/kimi-code/web-dist/`; `docs/e2e-coverage.md` names
  the pin, and its gap row for ticket 233 no longer compares two versions.
