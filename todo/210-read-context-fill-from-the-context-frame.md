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

- [ ] `ModelTest#theContextRingShowsTheTurnsUsage` passes against the pinned
      server.
- [ ] New scenario: a session that already holds a turn shows its fill in the
      ring when opened, before any new prompt (the frame that follows the
      subscribe).
- [ ] No source references `UsageFrame` or a `"usage"` session frame.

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
