# Read context fill from the `context` frame

- **ID:** 210
- **Created:** 2026-11-19
- **Depends on:** 198

## Context

Server 2.7.0 (commit `2f33641b`) renamed the per-agent context frame from
`usage` to `context`. The payload is unchanged: `{type:"context", session_id,
agent_id, event_created_at, context_tokens, max_context_tokens?}`. It is sent
after a subscribe and, coalesced over 250 ms, whenever the fill changes.

`SessionSocket` matches `"usage"` and decodes `UsageFrame`, so on 2.8.1 the
chat's context ring never receives a value.

## Description

- Match `"context"` in `SessionSocket` and rename `UsageFrame` to
  `ContextFrame` (same fields). The `usage` branch goes: the frame no longer
  exists.
- The UI model (`contextTokens` / `maxContextTokens`) is unchanged.

## Acceptance criteria

- [x] `ModelTest#theContextRingShowsTheTurnsUsage` passes against the pinned
      server.
- [x] New scenario: a session that already holds a turn shows its fill in the
      ring when opened, before any new prompt (the frame that follows the
      subscribe).
- [x] No source references `UsageFrame` or a `"usage"` session frame.

## Out of scope

- The context breakdown (ticket 216).
- The `agent` frame's `status:"ended"` value (any status other than `running`
  already reads as not busy).

## Notes

- `docs/server-api.md` → WebSocket → Session frames (`context`).
- A frame without `max_context_tokens` leaves the ring in its "unknown limit"
  state, as today.
- Found in the review of ticket 198: `SessionSocket` still matches the frame type
  `usage`, which 2.7.0 renamed `context`; `UsageFrame` already decodes the same fields, so
  only the type string and the name are wrong.

## Implementation notes

- `SessionSocket` now matches the `context` frame and decodes it as
  `ContextFrame` (renamed from `UsageFrame` in `ChatDtos.kt`, same fields). The
  `usage` branch is gone. A frame without a positive `max_context_tokens` is
  still ignored, so the ring stays hidden until it knows the limit.
- New scenario `ModelTest#anOpenedSessionShowsItsContextFillBeforeAnyPrompt`:
  the bench creates a session and runs one turn that reports 70k + 2k tokens.
  The app then opens it and the ring reads "72k of 262.1k" with no prompt
  sent, so the value can only come from the `context` frame that follows the
  subscribe.
- `docs/server-api.md` already described the `context` frame correctly. Only
  `docs/conventions.md` (the session state's fill) and `docs/e2e-coverage.md`
  (new row) changed.
- The only `"usage"` string left in the sources is `Bench.withUsage`'s key in
  the testkit script. It is the fake model's token report, not a session frame.
- The server behaved as the ticket says: no deviation.
- Not covered by a scenario: the 250 ms coalescing, and a frame without
  `max_context_tokens` (the testkit model always reports a limit).

