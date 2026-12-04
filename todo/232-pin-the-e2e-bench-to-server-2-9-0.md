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

- [ ] `e2e/run.py` prints `BENCH_READY server=2.9.0` with no version override.
- [ ] The full suite passes against the new pin (112 scenarios or more, 0
      failures).
- [ ] `grep -n 'dist-web' AGENTS.md docs/conventions.md` finds nothing.

## Out of scope

- Showing the failed compaction in the conversation: ticket 233.
- Worktree sessions: tickets 234, 235, 236.
- Moving the composer's picks off the prompt body: ticket 237.

## Notes

- Drift review and probes: `docs/server-api.md`, "Drift notes for 2.9.0" and
  the verification log entry of 2026-12-04.
- The testkit commit (`TESTKIT_COMMIT`) drove 2.9.0 without change.
