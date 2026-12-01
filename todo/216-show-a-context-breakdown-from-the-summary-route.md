# Show a context breakdown from the context summary route

- **ID:** 216
- **Created:** 2026-11-25
- **Depends on:** 210

## Context

Server 2.8.0 (kap-server commits `638fd94b` and `ca71dc29`) added
context-inspection routes. `GET /api/v1/sessions/{id}/context/summary`
answers `{session_id, agent_id, captured_at, model?, tokens:{used,max?},
groups:[{role,count,tokens}]}`. The roles are `system`, `definition` (the
tools), `user`, `reminder`, `assistant`, `tool` and `compaction`. A live
probe read 7 451 system tokens, 14 419 in 32 tool definitions, and 120, 221,
514 and 326 across the message groups. `GET .../context/items` and
`.../context/items/{item_id}` give the per-item outline and content. The
server's web client shows this breakdown.

The app has the place for it: the composer's context ring
(`ui/chat/ContextUsageRing.kt`) opens a details dialog with
`"used / max tokens · pct%"` and, at high usage, a "Compact session" action.
The dialog says how full the window is, not what fills it, which is the
question before compacting or starting a new session. The ring's `context`
frame (ticket 210) only carries the totals.

## Description

- `ChatApi.contextSummary(settings, sessionId): Result<ContextSummary>` calls
  the summary route (no `agent_id`: the chat is the main agent) and maps
  `used`, `max?`, `model?` and the groups, sorted by tokens, largest first.
- When the details dialog opens, fetch the summary and list the non-zero
  groups under the existing numbers: a label (`System prompt`,
  `Tool definitions`, `Your messages`, `Reminders`, `Assistant`,
  `Tool results`, `Compaction summary`), the token count and its share of
  `tokens.used`.
- While loading and on failure the dialog shows what it shows today, with no
  error message.
- Fetch on every open; keep nothing across sessions.

## Acceptance criteria

- [ ] New `ModelTest` scenario: after a turn with a tool call, the ring's
      dialog lists "System prompt", "Tool definitions", "Your messages" and
      "Tool results", each with a token count, largest first.
- [ ] New scenario: the dialog of a second session never shows the first
      session's rows.
- [ ] `ModelTest#theContextRingShowsTheTurnsUsage` still passes.

## Out of scope

- The per-item list and its detail view.
- Live updates of the breakdown.
- A separate screen, and sub-agent contexts.
- The ring's percentage and its high-usage threshold.

## Notes

- `docs/server-api.md` → Context inspection.
- `groups[].count` is the number of messages or tools behind the tokens.
- `tokens.used` is the measured count when the session has one, otherwise an
  estimate: the rows need not add up to the ring's number.
