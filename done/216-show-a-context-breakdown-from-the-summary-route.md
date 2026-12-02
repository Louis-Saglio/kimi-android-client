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

- [x] New `ModelTest` scenario: after a turn with a tool call, the ring's
      dialog lists "System prompt", "Tool definitions", "Your messages" and
      "Tool results", each with a token count, largest first.
- [x] New scenario: the dialog of a second session never shows the first
      session's rows.
- [x] `ModelTest#theContextRingShowsTheTurnsUsage` still passes.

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

## Implementation notes

- Data: `ChatApi.contextSummary` (exposed as `ChatRepository.getContextSummary`)
  reads `GET /api/v1/sessions/{id}/context/summary` without `agent_id` and maps
  it to `ContextSummary(usedTokens, groups)` (`data/chat/ContextSummary.kt`);
  the groups are `ContextGroup(role, count, tokens)` sorted by tokens, largest
  first. `ContextRole` is an enum of the seven wire roles; a group of a role the
  app does not know is left out rather than failing the whole read. DTOs
  `ContextSummaryDto` / `ContextTokensDto` / `ContextGroupDto` in `ChatDtos.kt`.
- UI: tapping the ring calls `ChatViewModel.onContextDetailsOpened`, which
  cancels any read in flight, clears `UiState.contextSummary` and reads it
  again. `ContextUsageRing` lists the groups with `tokens > 0` under the
  existing numbers, one merged row each: the label, then
  `"<n> tokens · <share>"`, the share of `tokens.used` rounded, `<1%` for a
  non-empty group that rounds to 0. While loading and on failure the dialog
  shows only what it showed before. The dialog stays open across a rotation
  (its flag is saveable) and keeps the summary already read (it lives in the
  ViewModel); it is not re-read then.
- Fetch on every open, nothing kept across sessions: the summary lives in the
  per-session `ChatViewModel` and is cleared on each opening.
- Deviation: the ticket asked to map `max?` and `model?` too. Nothing shows
  them (the dialog's top line keeps the ring's numbers), so they are not
  decoded; they can be added with the first reader.
- Server: as the ticket says, except that the groups arrive in a fixed role
  order (`system`, `definition`, `user`, `reminder`, `assistant`, `tool`), not
  by size, so the app sorts them. Probe recorded in `docs/server-api.md`
  (Context inspection, verification log). The server's web client reads the
  same route on opening its context view and drops a reply that belongs to a
  session it has left; the per-session ViewModel gives the same guarantee.
- Scenarios: `ModelTest#theContextDialogListsWhatFillsTheContextLargestFirst`
  (a turn with a Bash call sent from the app; the four named rows show with a
  token count and the rows read top to bottom in non-increasing token order;
  with the sort removed it fails, the server's order putting `System prompt`
  above `Tool definitions`), and
  `ModelTest#aSecondSessionsContextDialogNeverShowsTheFirstSessionsRows`
  (the first session's dialog shows `Tool results`; the second session, a
  turn without a tool, never shows it, checked right after the tap and after
  its own rows arrived).
- Not covered by a scenario: a failed read (the dialog keeps its numbers), a
  `Compaction summary` or zero-token row, and reopening the dialog to see a
  newer breakdown.

- Build: the change adds no compiler warning; the main source set's existing
  warnings (same list as `main`) are ticket 225's.
