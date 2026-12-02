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

- [x] `ChatTest#olderHistoryPagesInWhenScrollingUp` passes against the pinned
      server.
- [x] `SearchTest#aSearchInsideTheSessionFindsItsMessage` still passes (a hit
      in an older page must be reachable).
- [x] No source references `/messages`, `transcript/ops` or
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

## Implementation notes

What was built:

- **Read.** `ChatApi.turns(settings, sessionId, agentId, beforeOrdinal, pageSize)`
  reads `GET .../agents/{agent_id}/turns` (`TurnsPageDto`) and maps the turns
  through `ConversationMapper` into a `Conversation` page.
- **State.** `SessionSocket.loadOlder(sessionId, agentId, fetch)` reads the page
  before the first held turn (`before_ordinal` = its `ordinal`) and prepends it
  with the pure `Conversation.withOlder` (takes the page's `has_more`, skips a
  turn already held). One read at a time: `AgentState.loadingOlder` is the guard
  and the spinner's source. Nothing is read without a page, with
  `hasMore:false` or with no turn. Each `turns` frame bumps a per-agent counter
  (`Session.pagesReceived`, under the session's monitor like the completion), and
  a page whose read spans a frame is dropped, as the web client does with
  `latestPages`. A cancelled read clears the flag; an agent no longer observed is
  not recreated. `ChatRepository.loadOlderTurns(settings, sessionId, agentId)`
  wires it to the REST read with a page size of 20 (the web client's); ticket
  202 calls it with the child's id.
- **Chat.** `ChatViewModel.onHistoryTopReached` calls it; `UiState.isLoadingMoreHistory`
  follows `loadingOlder`; `ChatScreen` passes both to `MessageList`, whose
  near-top trigger and overlay spinner were still there (the sub-agent page
  uses them).
- **Deleted.** `ChatApi.messages`, `ChatRepository.getMessages`,
  `MessageListData`, `MessageDto` with its origin DTOs, `MessagePage`,
  `ChatMessage.originKind`, `ORIGIN_KIND_COMPACTION_SUMMARY` (and
  `ChatTimeline`'s two reads of it), the origin-attachment and notice mapping,
  the file-store id regex, and the history-only fields of `ContentPartDto`
  (thinking, tool use and result). `TranscriptColdStart` stops reading
  `/messages`: it mines `Agent` calls from the running transcript turn only (the
  class is dead on 2.8.1, where `/transcript` is a 404, and 202 deletes it).

Decisions and deviations:

- The `MessageDto` mapping is deleted, but the prompt queue (`GET .../prompts`)
  mapped its content parts through it. It now goes through
  `ChatMessageMapper.queuedMessage`, which keeps only what a prompt's content can
  render: text (envelopes stripped) and image parts. `ContentPartDto` keeps those
  fields only.
- Failure states "as today": a failed older read leaves the turns as they are
  and is logged; the next approach of the top retries (the `HistoryPager`
  behaviour). A 40401 (unknown session or agent) becomes the agent's
  `loadFailure`, so the chat shows its existing load-failure state (the
  snackbar once rows exist).
- The scenario passed after 198 without paging for two reasons: its three turns
  fit the subscribe's page, and its check `isShown("<marker>-1 question")`
  matched the session's title, which the server derives from the first prompt,
  so it never scrolled. It now titles the session and creates 12 turns. Run with
  the ViewModel hook turned into a no-op, it fails (the first two turns never
  show); with the hook, it passes.

What the server turned out to do (2.8.1 bench, recorded in
`docs/server-api.md`): the `turns` frame holds the latest 10 turns
(`CONVERSATION_PAGE_TURNS = 10`: ordinals 2–11 of a 12-turn session,
`has_more:true`); `before_ordinal=2&page_size=20` returned ordinals 0–1 with
`has_more:false`; an unknown agent answers HTTP 200 with `code:40401`,
`msg:"agent not found: <id>"`, so it reaches the app as `DataError.Api(40401)`.

Not covered by a scenario: a page dropped because a `turns` frame arrived during
its read (needs a reconnect mid-read), a failed older read, the 40401 path, and
more than one older page in a row (would need more than 30 turns).

Suite runs on this branch: `ChatTest`, `SearchTest`, `TurnTest`,
`ConnectionTest`, `SessionsTest`: 23/23 pass. `ApprovalTest`, `QuestionTest`,
`ToolTest`, `ModelTest`, `AgentWorkTest`, `SettingsTest`, `SessionListTest`: 47
run, 1 ignored, 11 fail, exactly the scenarios already failing on `main` for
tickets 201, 202, 203, 207, 208 and 210.
