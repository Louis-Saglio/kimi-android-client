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
open. The `turns` frame makes that read redundant.

After a reconnect the web client keeps the older pages when the new `turns`
frame joins them: the frame's first turn is already held, by `turn_id`. It
drops a page request that was in flight when a `turns` frame arrived. The app
does the same (`docs/conversation-store.md`, rule 1).

## Description

- Add `ChatApi.turns(settings, sessionId, agentId, beforeOrdinal, pageSize)`
  and map its turns through the ticket-198 model.
- The agent's state (ticket 198) gains "load older": it reads the page before
  the first held turn (`before_ordinal` = that turn's `ordinal`) and prepends
  it. One request at a time; `has_more:false` ends the paging; a page that
  comes back after a `turns` frame arrived is dropped.
- The chat's scroll-to-top calls it and shows its loading and failure states
  as today, without `HistoryPager`.
- Delete the REST code only the chat used: `ChatApi.messages` and its
  `MessageDto` mapping, `TranscriptSyncApi.catchUp` and
  `TranscriptCatchUpData`. `ChatApi.transcript` and its DTOs are still
  compiled into the sub-agent page's old classes; ticket 202 deletes them
  together.

## Acceptance criteria

- [ ] `ChatTest#olderHistoryPagesInWhenScrollingUp` passes against the pinned
      server.
- [ ] `SearchTest#aSearchInsideTheSessionFindsItsMessage` still passes (a hit
      in an older page must be reachable).
- [ ] No source references `/messages`, `transcript/ops` or
      `TranscriptCatchUp`.

## Out of scope

- The live frames and the cold open (ticket 198).
- The sub-agent page's history (ticket 202 calls the same "load older" with
  the child's id).

## Notes

- `docs/server-api.md` → Conversation → Read turns.
- `before_ordinal` need not exist (an undo can remove the turn it names).
- An unknown agent answers `40401`: show the existing load-failure state.
- Left by ticket 198: `TranscriptSyncApi` became `PromptQueueApi` (the prompt
  queue only) and `catchUp`/`TranscriptCatchUpData` are already deleted. The
  chat has no scroll-to-top hook any more (`UiState.hasMoreHistory`,
  `isLoadingMoreHistory` and `onHistoryTopReached` were removed with
  `HistoryPager`); `Conversation.hasMore` is the flag to page on.
  `ChatTest#olderHistoryPagesInWhenScrollingUp` passes after 198 without
  paging: its three turns fit the `turns` frame's page. To prove paging it needs
  more turns than one page holds (the frame's page size is the server's).
