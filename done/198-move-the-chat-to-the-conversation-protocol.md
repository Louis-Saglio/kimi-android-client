# Move the chat to the conversation protocol

- **ID:** 198
- **Created:** 2026-11-17
- **Depends on:** 222

## Context

Server 2.6.0 replaced the chat's whole live protocol (commits `725194d7` and
`1dd55786`; unchanged through 2.8.1). The app still speaks 2.5:

- **Heartbeat.** The server sends a bare `{"type":"ping"}` every 10 s and
  closes a connection silent for 20 s. `SessionSocket` answers only a ping
  with a `nonce`, so it never answers and is dropped every 20 s (the 2.8.1 run
  of ticket 222 shows "Connection lost — reconnecting…").
- **Subscription.** `subscribe_v2`, `server_hello` and `ack` are gone. The
  app's `subscribe_v2` is ignored, so the chat receives no session frame. The
  command is now flat, `{"type":"subscribe","request_id":…,"session_id":…,
  "agent_ids":[…]}`, answered by one `{"type":"response","request_id":…,
  "code":…}` (`40401` unknown session, `40001` malformed).
- **Conversation.** There is no `transcript.reset`, `transcript.ops`, op union
  or `seq`. A subscribed agent gets one `turns` frame (its latest page, the
  running turn included), then `turn.started`, `turn.ended`, `turn.updated`,
  `item.started`, `item.ended`, `item.updated`, `item.delta`, `item.removed`,
  `turns.removed`, `turns.failed` and `notice`. `TranscriptFold` folds ops
  that no longer exist, and the cold start reads `GET .../transcript`, a 404
  now ("Unexpected server response (HTTP 404)" in the same run).

This ticket merges the former tickets 196 (chat-socket half), 197 and 198. Each
was written to be checked with fake frames; against a real server none can be
seen working alone, because no scenario passes until the chat receives turns.

The server's own web client (2.8.1 bundle) never reads the latest page over
REST: it subscribes, and the `turns` frame is the conversation. The REST route
only loads older pages (ticket 199). The app does the same.

Probes on a 2.8.1 bench (2026-12-01) add three facts to the doc:

- A failed model request produces `turn.updated` with
  `retry:{attempt, next_attempt, max_attempts, delay_ms, error:{name, message,
  status_code}}`; a later `turn.updated` with neither `step` nor `retry`
  clears it.
- A steer that cuts a streaming reply can leave the partial reply as an ended
  `assistant_message` item instead of withdrawing it with `item.removed`. The
  interrupted turn ends `completed` with `continuation:"turn"`, and the steer
  opens the next turn.
- Two parallel tool calls wait for approval at the same time.

## Description

Build the chat's data flow as `docs/conversation-store.md` describes it; this
ticket is its first step. Do not translate the new frames into the old
`SessionEvent` stream: the classes that reconcile a REST read with a live
stream have no purpose on this protocol.

Connection (`SessionSocket`):

- Answer every `{"type":"ping"}` with `{"type":"pong"}`. Delete the nonce
  parsing, `pongFrame(nonce)`, the `server_hello` case (with its
  `SocketStallWatchdog.onServerHello` call) and the chat's
  `ServerHelloPayload`. The watchdog keeps its 10 s default.
- One connection per open session, owned by the data layer and shared by the
  screens that observe the session: it opens with the first observer and
  closes a few seconds after the last one leaves.
- Send flat `subscribe` commands with a fresh `request_id`. `agent_ids` holds
  the agents being observed; the main agent is always one of them. Observing
  another agent adds it with a second `subscribe`, and it leaves with
  `unsubscribe` (ticket 202 is the first user).
- Match each `response` by `request_id`: `0` subscribed, `40401` ends the
  flow with `DataError.SessionNotFound`, any other code logs and ends the
  attempt. Route task-control replies through the same place.
- Delete the `ack` case, `AckPayload`, the `subscribe_v2` builder, the grade
  map, `transcript_since` and the per-agent watermarks.

State (`data/chat`):

- Keep each observed agent's conversation as state and apply the frames to it
  with one pure function, by the client rules of `docs/server-api.md` →
  Conversation → Live conversation frames and the details listed in the
  design note (rule 1). The types are domain types; the DTOs stop at the
  socket.
- The `turns` frame is the cold open and the reconnect: nothing reads the
  latest page over REST. Keep reading the prompt queue (`GET .../prompts`)
  for queued bubbles.
- Keep the latest `agent`, `usage` (`context` from ticket 210 on), `todo` and
  task state per agent, and the session's pending interactions, as state that
  a screen opened later still receives. `notice` and `turns.failed` are
  events.
- Frames of another agent go to that agent's state. Nothing subscribes one
  before ticket 202.

Rows (`ui/chat`):

- One pure function computes the `ChatItem` rows from a conversation (design
  note, rule 3). Map `user_message` (attachments and skills included; keep
  hiding `<system-reminder>` envelopes), `assistant_message`, `reasoning`
  (skip empty text) and `tool_call` (stage, input, output, display, media,
  error). A `notification` item stays hidden, like the `<notification>`
  message it replaces. `system` items are ticket 201.
- Reuse the row enrichment (`ToolPreview`, `ToolPayload`, `ToolDetailFields`,
  `ToolMedia`, `EditDiffs`, the todo display) and do not enrich an unchanged
  item again.
- Compute the rows off the main thread, at most once per 100 ms while frames
  arrive.

`ChatViewModel`:

- The working state, the retry line (`turn.updated.retry`), the running tool
  and the footer of a turn that stopped early are read from the conversation,
  not tracked from events.
- A sent prompt shows as an echo until an item carries its id in
  `prompt_ids`. A prompt is queued when its ACK says `status:"queued"` or
  when `GET .../prompts` lists it at the cold open; its position comes from
  that list (read it again when needed) and the "Queued #N" mark clears the
  same way. `prompt.upsert` is gone and queue changes are not pushed.
- The collaborators (`SessionPicks`, `ApprovalQueue`, `QuestionWizard`,
  `JobsStore`) are fed from the state instead of from events.
- Show a `notice` (`{level, title, detail?, code?}`) as a dismissible banner,
  never as a row. `turns.failed` shows the load-failure state and keeps the
  subscription.
- Delete `TranscriptFold` and `TranscriptOpsDtos`. `ChatViewModel` stops
  using `TranscriptColdStart`, `SeedGuard`, `DeltaCoalescer`, `HistoryPager`
  and `ChatTimeline`; they stay in the tree for the sub-agent page until
  ticket 202 and receive nothing meanwhile.

## Acceptance criteria

These scenarios pass against the pinned server (they fail on 2.8.1 today):

- [x] `TurnTest#theReplyStreamsIntoTheChat` and `#aToolCallRunsOnceAllowed`.
- [x] `ChatTest`: `#markdownRendersWithoutItsSyntax`,
      `#thinkingShowsApartFromTheAnswer`, `#anAnswerCanBeCopied`,
      `#aPromptCanBeCopied`, `#aPromptSentDuringATurnSteersIt`,
      `#theActivityLineFollowsTheTurn`,
      `#aRetriedModelCallSurfacesThenTheTurnCompletes`,
      `#aTurnFromAnotherClientStreamsInLive` and
      `#aForkFromTheChatOpensWithTheHistory`.
- [x] `SessionsTest` (both), `SessionListTest#aForkFromTheListOpensWithTheHistory`
      and `SettingsTest#theDefaultPermissionModeAppliesToNewSessions`.
- [x] `ApprovalTest` (all five) and `QuestionTest` (all six).
- [x] `ToolTest`, except `#aTurnsFileChangesListOpensBeforeAndAfter` (ticket
      203).
- [x] `ModelTest#theChosenModelAndEffortReachTheModel`.
- [x] `AgentWorkTest#theTodoWidgetFollowsTheAgentsList`,
      `#aBackgroundCommandShowsInTheJobsAndFinishes`, `#aRunningJobCanBeStopped`
      and `#goalToolsShowLeanRows`.
- [x] `SearchTest` (both). They stop today at the chat; if search itself has
      drifted, file a ticket instead of widening this one.
- [x] New `ChatTest` scenario: a prompt another client queued behind a held
      turn shows as "Queued #1" when the session is opened, and becomes an
      ordinary bubble with its reply once the held turn ends.
- [x] New `ChatTest` scenario: a model failure that is not retried (the bench
      scripts enough `httpError` steps to exhaust the retries, or a
      non-retryable status) shows the server's notice as a banner, and the
      banner can be dismissed.
- [x] New `ChatTest` scenario: the app leaves the chat's screen for the
      device's home screen during a turn and comes back after the turn ended:
      the chat shows the reply, once.
- [x] No source references `subscribe_v2`, `server_hello`, `AckPayload`,
      `transcript_since`, `transcript.ops`, `transcript.reset`,
      `TranscriptFold` or `TranscriptOpsDtos`.
- [x] `ChatViewModel.kt` references none of `TranscriptColdStart`,
      `SeedGuard`, `DeltaCoalescer`, `HistoryPager` and `ChatTimeline`.

## Out of scope

- Older pages and the removal of the transcript and `/messages` REST code
  (ticket 199).
- Clearing stale approval and question cards on a re-subscribe (ticket 200).
- Compaction (201), the sub-agent page (202), file history (203), live tool
  output (205), Stop (209), the context ring (210).
- The session-list socket's heartbeat and the global events (ticket 208).
- New row types (a notification row, a fork divider).

## Notes

- `docs/conversation-store.md` is the design; where it and this ticket
  disagree, fix the one that is wrong before coding.
- `docs/server-api.md` → WebSocket (Heartbeat, Commands and responses,
  Subscribing to a session, Reconnecting) and Conversation.
- `item_id` is stable; for a `tool_call` it is the tool-call id.
- After submitting a prompt, `turn.started` and the `user_message` item can
  arrive before the HTTP answer: match the local echo by `prompt_id`, never by
  arrival order.
- A tool result with `media[]` goes through the ticket-184 path. Its scenario
  is still deferred in `docs/e2e-coverage.md`; a Bash call that writes a small
  PNG followed by `ReadMediaFile` would produce one.

## Implementation notes

What was built, following `docs/conversation-store.md`:

- **Data layer (`data/chat`).** `Conversation.kt` holds the domain types
  (`Conversation`, `Turn`, `Item` with one subtype per rendered item type,
  `ItemPatch`, `ConversationFrame`) and the pure reducer `Conversation?.apply`,
  the web client's rules (2.8.1 bundle, `Brt`/`zrt`/`Wrt`): frames before the
  first page are dropped; a page joins older turns by its first `turn_id`;
  headers replace and keep items or insert at their ordinal; `turn.updated`
  writes steps by index and replaces `retry`; deltas append to text fields
  only. `ConversationDtos.kt` + `ConversationMapper` decode the frames (one
  undecodable item or display drops alone). `SessionState.kt` is the state:
  connection status, failure, pending approvals and questions, and per agent the
  conversation, `turns.failed`, `agent` status, `usage`, todos and tasks.
- **`SessionSocket`** is rewritten as the owner of one connection per session,
  held by whoever collects `observe(settings, sessionId, agentId)`: opened on the
  application scope by the first collector, closed 5 s after the last one leaves.
  Bare `ping` → bare `pong`; flat `subscribe` with a fresh `request_id` and
  `agent_ids` (main plus observed agents; another agent is added with a second
  `subscribe` and removed with `unsubscribe` when its last observer leaves —
  unused until 202); each `response` is matched by `request_id` (0 opens, 40401
  ends with `DataError.SessionNotFound`, another code ends the attempt), task
  controls through the same place (`CommandResponse`, renamed from
  `TaskControlResponse`). `notice` frames are a replay-less event flow
  (`observeNotices`). The LRU of left sessions, task controls, task watch and
  output stream keep their behaviour.
- **Rows (`ui/chat/ConversationRows`).** One pure-in-effect function from a
  conversation to `ChatItem` rows; it reuses the row of a `tool_call` whose item
  instance (and turn liveness) did not change. Reasoning shares the row of the
  reply that follows it, under the reasoning's id; empty reasoning is skipped;
  `TodoList` calls, `notification` and `system` items render nothing; a call
  still running in an ended turn reads as an error; the footer of a last turn
  that stopped early comes from its `end_reason` and `error`. The enrichment
  (`enriched`, `turnEndCopy`) moved here from `ChatTimeline.kt`.
- **`ChatViewModel`** is rewritten: it holds the session while started, applies
  what changed in each `SessionState` (conversation, `agent` status → picks,
  compacting and the busy line, usage, todos, tasks → `JobsStore.onTasks`,
  pending lists → `ApprovalQueue.onPending`/`QuestionWizard.onPending`), and
  computes rows on the default dispatcher with `throttleLatest(100 ms)`. The
  working state, retry line and running tool come from the running turn.
  Echoes: the prompts it sent (unless the conversation already carries the id)
  and those `GET .../prompts` lists, read at each start, after a `queued` ACK and
  when a queued prompt starts; dropped when an item's `prompt_ids` carries them.
  `ChatApi.postPrompt` returns `SentPrompt` (id + ACK status); a steer is posted
  then `prompts:steer`ed only when the ACK says `queued`. A notice shows as a
  dismissible banner (`NoticeBanner` in `ChatScreen`, error container for
  errors, "Dismiss notice").
- **Pages.** The job, swarm and sub-agent pages hold the session's connection
  while started (their task controls need it); the page counts, the store's
  keep-alive collection and its socket feed are deleted. `SubagentStreamStore`,
  `ChatTimeline`, `DeltaCoalescer`, `HistoryPager`, `SeedGuard` and
  `TranscriptColdStart` stay and receive nothing until 202.
- **Deleted:** `TranscriptFold`, `TranscriptOpsDtos` (the two entity DTOs the
  REST transcript still decodes moved to `ChatDtos.kt`), `SocketEvent`, the
  reset events, the unused `SessionEvent` variants, `AckPayload`, both
  `ServerHelloPayload`s, `ChatWorkChangedPayload`, the watermarks,
  `TranscriptSyncApi.catchUp` with `TranscriptCatchUp(Data)` (the class is now
  `PromptQueueApi`), `ChatRepository.seedTranscript`/`transcriptWatermark`/
  `getTranscriptCatchUp` and the REST resync of the 40932 recovery (the reopened
  session sends `turns` again). `SocketStallWatchdog` keeps a fixed 10 s
  heartbeat.

Decisions and deviations:

- `turns.failed` is state (`AgentState.loadFailure`, a `DataError.Api`) rather
  than an event, as the web client keeps it: a screen opened later must show
  the failure instead of loading forever. The design note says so now.
- The session-list socket's `server_hello` case went too (a frame that no longer
  exists), because the "no source references `server_hello`" criterion covers the
  whole tree; its heartbeat stays ticket 208's.
- The chat's scroll-to-top paging is removed with `HistoryPager`, not stubbed:
  ticket 199 adds it back on `Conversation.hasMore` (note added there).
  `ChatApi.messages`/`getMessages` stay: `TranscriptColdStart` still compiles
  against them until 202.
- `isCompacting` follows the `agent` frame's `compacting`; the compaction rows,
  the "Context compacted" snackbar (`Effect.CompactionFinished`, deleted) and
  the compaction scenario are ticket 201's.
- A prompt the server ACKs `blocked`/`failed` gets no echo: the draft stays and
  "The server did not run the prompt" shows.
- `SearchTest#aSearchInsideTheSessionFindsItsMessage` searched once; on 2.8.1
  the index lags a new session ("Search index rebuilding", no result), so the
  scenario now searches again until the hit shows, like its global sibling. This
  is index lag, not drift of the search route.
- `user_message` items of every origin render when they hold text or
  attachments; `<system-reminder>` envelopes are stripped by `InternalEnvelopes`.

What the server turned out to do (probed on the 2.8.1 bench, recorded in
`docs/server-api.md`'s verification log): the subscribe `response` carries no
`session_id` and an unknown session answers 40401 alone; a queued prompt has no
item until its turn starts (the running turn ends `continuation:"turn"`, then
the next `turn.started` carries it in `prompt_ids`); an HTTP 400 from the model
is not retried and ends the turn `failed` with a `notice` after `turn.ended`;
`user_message.attachments` are `{kind, file_id, name, media_type?, size?,
ordinal}`; tool `output` is text.

New scenarios (`ChatTest`): `aPromptQueuedElsewhereShowsQueuedThenRunsWhenTheTurnEnds`,
`aModelFailureShowsTheServersNoticeUntilDismissed`,
`aTurnThatEndsWhileTheAppIsAwayShowsItsReplyOnceOnReturn` (the app goes to the
launcher through `App.goHome`, stays away past the connection's 5 s close delay,
and comes back with `App.bringBack`, so the return reconnects).

Not covered by a scenario: a reconnect inside one screen (ticket 200),
`turns.failed` (never observed live), observing an agent other than main
(202), media in a tool result (still deferred in `docs/e2e-coverage.md`), and
`turns.removed` (no undo in the app).

Suite state after this ticket (all classes run in four batches): 69 scenarios,
55 pass, 1 ignored, 13 fail, each named by a later ticket —
`TurnTest#stopEndsTheRunningTurn` (209), five `SessionListTest` scenarios
(207, 208), four `AgentWorkTest` sub-agent and swarm scenarios (202),
`ModelTest#theContextRingShowsTheTurnsUsage` (210),
`ModelTest#compactingTheSessionOpensItsSummary` (201) and
`ToolTest#aTurnsFileChangesListOpensBeforeAndAfter` (203).
`ChatTest#olderHistoryPagesInWhenScrollingUp` passes without paging (see
ticket 199's note).

### Review fixes

Data layer (`review-198-data`):

- R1 fixed: `SessionSocket.reload` (through `ChatRepository.reloadSession`) clears
  the failure and loads again: a new connection for the main agent (the new
  `subscribe` brings its `turns` page), a new `subscribe` for another agent. The
  chat's Retry calls it while it holds the session. A connection started for a new
  holder clears a retained failure before the holder's first value. The chat
  reports a failure once (`reportedFailure`), so a return to the screen does not
  report it again.
- R2 fixed: the backoff resets on the accepted opening `subscribe`, not on the
  socket's open; 40001 and 40930 end the connection for good like 40401, with
  `SessionState.failure = DataError.Api(code, msg)` shown as the load error (the web
  client's final set is `[40001, 40401, 40930]`, read from the 2.8.1 bundle).
- R3 fixed: `ItemPatch` carries `prompt_ids`, `attachments` (files and images) and
  `skills`; a patched user text goes through `InternalEnvelopes.strip`.
- R4 fixed: `user_message.skills` (`{name, args?}`) is decoded; a prompt that
  activated skills shows them as `/skill:<name>` (plus arguments the text does not
  already hold) ahead of its text, and a skill-only prompt now renders, as the web
  client renders `skillActivations`. No scenario activates a skill.
- R5 left: ticket 223 replaces the steer path; noted in its Notes.
- R6 fixed: an undecodable `turns` frame sets the agent's `loadFailure` to
  `DataError.MalformedResponse` (the agent id read from the raw frame); turn items
  decode one by one, so a non-object item drops alone.
- R7 fixed with the smallest change: a session released while held is marked and
  dropped when its connection closes after the last holder lets go. The read-only
  observers (`observeTask`…) still create entries; they are only used by screens
  that hold the session, which the chat releases.
- R8 fixed: the comment.
- R9 left: ticket 210 owns the context frame; noted in its Notes.

UI and scenarios (`review-198-ui`):

- R1 fixed: each queue read drops the echoes that predate it and that the queue no
  longer holds (active or queued) and the conversation does not carry; the queue is
  also read when the last turn ends with a `continuation` other than `turn`.
- R2 fixed with data R1 (Retry reloads; a failure is reported once).
- R3 fixed: "Thinking…" counts from the running turn's `started_at`
  (`UiState.turnStartedAt`); `agentActiveSince` is cleared at each start and serves
  only background work.
- R4 fixed: the banner shows the notice's detail under its title (the code is not
  shown: for the captured notices it repeats what the title and detail say).
- R5 fixed: `ChatRepository.holdSession` holds the connection until cancelled
  without collecting the state; the job, swarm and sub-agent pages use it.
- R6 fixed: the comments the review lists, and the ticket history in
  `TranscriptColdStart`, `SubagentViewModel` and `ChatTest`. The historical
  comments in the untouched parts of `ChatTimeline`, `SubagentStreamStore`,
  `Transcript.kt` and the transcript half of `ChatMessageMapper` are left: tickets
  199 and 202 delete that code.
- R7 fixed: the in-session search matches a result row (`hasClickAction()` and not
  `hasSetTextAction()`) in the condition and the tap. The global search scenario
  waits for the session's title, which the field never holds, so it has no such
  flaw. `SearchTest` passed twice.
- R8 fixed: the away scenario also waits until Stop and "Thinking…" are gone.
- R9 fixed: the queued scenario counts the bubble after both turns ended (Stop
  gone) and a second for the queue read their start triggers.
- R10 fixed: the notice scenario waits for the footer and the end of the turn,
  checks the banner is still up, dismisses it and checks it is gone.

Also: `ModelTest#theChosenModelAndEffortReachTheModel` failed once in these runs
(the tap on "high" missed: the scenario waited on "Thinking", which "Testkit
Thinking" already matched, so the request carried no effort). It now waits for the
effort option before tapping and for the chip to read "effort high" before
sending; it passed in the three runs after.
