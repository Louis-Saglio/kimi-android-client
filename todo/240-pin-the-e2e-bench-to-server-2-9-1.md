# Pin the end-to-end bench to server 2.9.1

- **ID:** 240
- **Created:** 2026-12-09
- **Depends on:** none

## Context

The app follows the latest server only. Kimi Code 2.9.1 is the latest release,
and `e2e/versions.env` still pins 2.9.0. The drift from 2.9.0 to 2.9.1 is one
behaviour change (`docs/server-api.md`, "Drift notes for 2.9.1"): when the
model sends a tool call whose arguments are not valid (broken JSON, blank, or
missing a required field), 2.9.0 removed the call and asked the model again
behind a `retry`; 2.9.1 keeps it as a `tool_call` item with
`outcome:"failed"`, `input:{}` and an `error` text that starts with
`Invalid args for tool "<name>"`, and the model reads that text and goes on.
No route, frame or field changed shape.

The unchanged suite was run against 2.9.1 on 2026-12-09
(`KIMI_SERVER_VERSION=2.9.1 e2e/run.py`): 123 scenarios, 0 failures, 288 s,
no "Dropping undecodable" in logcat. A throwaway scenario on the emulator
showed that the app already renders such a call: a "Bash ✗" row with no
description inside a "2 tool calls · error" group, `{}` and the error text
once expanded, then the model's next reply. No scenario covers it yet, and
the bench cannot script invalid arguments today.

## Description

- Set `KIMI_SERVER_VERSION` to 2.9.1 in `e2e/versions.env` (the testkit
  commit drove 2.9.1 unchanged).
- `e2e/bench.mts`: a `call` step accepts an optional `raw` string, passed to
  the testkit's `call(…, { rawArguments })`, so the model sends exactly that
  text as the call's arguments. Document it in the control API comment.
  `Model` in the test sources gets a matching helper.
- New `ToolTest` scenario: a tool call the model sent with invalid arguments
  shows as a failed row, and the turn goes on. Script a Bash call with
  truncated JSON (`{"command": "echo hi`), then a valid Bash call with a
  description, then a reply; send the prompt; the reply shows, the first row
  carries the failed mark, and expanding it shows the text
  `Invalid args for tool "Bash"`. Reopen the session through its app link and
  check the failed row is still there (it comes from the turns page). See it
  fail once with the server pinned back to 2.9.0, where no row exists.
- `docs/server-api.md`: the document now describes 2.9.1. Fold the "Drift
  notes for 2.9.1" block into the sections it touches (Conversation → Items:
  a `tool_call` with invalid arguments; Live conversation frames: `retry` is
  for failed model requests only) and turn the block into the usual "The
  drift from 2.9.0 to 2.9.1 is …" paragraph; the header line and the protocol
  history name 2.9.1.
- `docs/e2e-coverage.md`: the header names the new pin; the new scenario
  joins the Tool calls table.

## Acceptance criteria

- [ ] `e2e/run.py` prints `BENCH_READY server=2.9.1` with no version override.
- [ ] The new `ToolTest` scenario passes on 2.9.1 and fails with
      `KIMI_SERVER_VERSION=2.9.0`.
- [ ] The full suite passes against the new pin (124 scenarios or more, 0
      failures).

## Out of scope

- Changing how a failed tool call looks (the "· error" group label after a
  turn that recovered, the `{}` input of an invalid call, a row title taken
  from the arguments the model sent): the app shows it like any failed tool
  call. A change there is a product choice for a separate ticket.

## Notes

- Drift review and probes: `docs/server-api.md`, "Drift notes for 2.9.1" and
  the verification log entry of 2026-12-09.
- The testkit's `call(name, args, { rawArguments })` sends the raw text in
  place of `JSON.stringify(args)` (`src/model/steps.ts`, `argumentsText`).
- `ToolTest` runs its sessions in "Never Ask". Arguments that are not a JSON
  object are rejected before any tool hook runs (2.9.1 changelog), so the
  scenario does not depend on the permission mode either way.
