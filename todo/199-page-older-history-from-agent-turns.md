# Page older history from the per-agent turns route

- **ID:** 199
- **Created:** 2026-11-17
- **Depends on:** 198

## Context

Server 2.6.0 removed `GET /api/v1/sessions/{id}/transcript` and
`.../transcript/ops`; 2.7.0 removed `GET .../messages` and `/messages/{id}`.
All are plain HTTP 404s on 2.8.1. The only conversation read is
`GET /api/v1/sessions/{id}/agents/{agent_id}/turns`: `{turns, has_more}`,
oldest first, with `before_ordinal` and `page_size` (1–200, default 50), at
most 1 MiB per page. There is no `seq` and no catch-up route.

Ticket 198 takes the latest page from the socket's `turns` frame, as the
server's web client does. That client calls the REST route in one place only:
to load the page before the first loaded turn (`before_ordinal` = that turn's
`ordinal`). This ticket does the same for the chat's "scroll up for older
history" (ticket 043), then removes the REST code of the old protocol.

An earlier version of this ticket also read the latest page over REST at cold
open. The `turns` frame makes that read redundant, and a reconnect must discard
REST pages anyway (`docs/server-api.md` → WebSocket → Reconnecting).

## Description

- Add `ChatApi.turns(settings, sessionId, agentId, beforeOrdinal, pageSize)`
  and map its turns through the ticket-198 model.
- `HistoryPager` pages with `before_ordinal` (the first loaded turn's
  `ordinal`) instead of `before_turn`, and prepends the page without
  duplicates. `has_more:false` ends the paging.
- After a reconnect the `turns` frame replaces the conversation; drop the
  older pages loaded before it and any page request still in flight.
- Delete what no longer has a route: `ChatApi.transcript`, `ChatApi.messages`
  and its `MessageDto` mapping, `TranscriptSyncApi.catchUp`,
  `transcriptWatermark`, `TranscriptColdStart`'s REST read, and the DTOs
  `TranscriptData`, `TranscriptItemDto`, `TranscriptStepDto`,
  `TranscriptFrameDto`, `TranscriptCatchUpData`.

## Acceptance criteria

- [ ] `ChatTest#olderHistoryPagesInWhenScrollingUp` passes against the pinned
      server.
- [ ] `SearchTest#aSearchInsideTheSessionFindsItsMessage` still passes (a hit
      in an older page must be reachable).
- [ ] No source references `/transcript`, `/messages`, `before_turn`,
      `transcriptWatermark` or `TranscriptCatchUp`.

## Out of scope

- The live frames and the cold open (ticket 198).
- The sub-agent page's history (ticket 202).

## Notes

- `docs/server-api.md` → Conversation → Read turns.
- `before_ordinal` need not exist (an undo can remove the turn it names).
- An unknown agent answers `40401`: show the existing load-failure state.
