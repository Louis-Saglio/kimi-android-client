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

Connection (`SessionSocket`):

- Answer every `{"type":"ping"}` with `{"type":"pong"}`. Delete the nonce
  parsing, `pongFrame(nonce)`, the `server_hello` case (with its
  `SocketStallWatchdog.onServerHello` call) and the chat's
  `ServerHelloPayload`. The watchdog keeps its 10 s default.
- Send one flat `subscribe` per connection with a fresh `request_id`. Build
  `agent_ids` from a parameter, default `["main"]` (ticket 202 adds children).
- Match the `response` by `request_id`: `0` subscribed, `40401` ends the flow
  with `SocketEvent.Failed(DataError.SessionNotFound)`, any other code logs
  and ends the attempt. Route task-control replies through the same place.
- Delete the `ack` case, `AckPayload`, the `subscribe_v2` builder, the grade
  map, `transcript_since` and the per-agent watermarks.
- On a reconnect, subscribe again and replace the local turns with the fresh
  `turns` frame.

Conversation:

- Replace `TranscriptFold` with a fold that keeps turns and items per agent
  and maps them to the existing `ChatItem` rows. Apply each frame as the doc's
  client rule says (`docs/server-api.md` → Conversation → Live conversation
  frames): `turns` replaces the agent's conversation, `turn.started`/
  `turn.ended` replace the header and keep the items, `item.started`/
  `item.ended` replace or append by `item_id`, `item.updated.set` merges
  shallowly, `item.delta` appends to `text`, `input_text` or `output`,
  `item.removed` and `turns.removed` remove.
- The `turns` frame is the cold open: stop reading the latest page from
  `GET .../transcript` and `GET .../messages`. Keep reading the prompt queue
  (`GET .../prompts`) for queued bubbles.
- Prompt lifecycle: `prompt.upsert` is gone and queue changes are not pushed.
  A prompt is queued when its ACK says `status:"queued"` or when the cold
  open's `GET .../prompts` lists it; its position comes from that list (read
  it again when needed). The "Queued #N" mark clears when the prompt's
  `user_message` item arrives (`prompt_ids` holds its id).
- Drive the retry status line from `turn.updated.retry`.
- Show a `notice` (`{level, title, detail?, code?}`) as a dismissible banner,
  never as a timeline row. `turns.failed` shows the load-failure state and
  keeps the subscription.
- Map item types: `user_message` (attachments and skills included; keep
  hiding `<system-reminder>` envelopes), `assistant_message`, `reasoning`
  (skip empty text), `tool_call` (stage, input, output, display, media,
  error). A `notification` item stays hidden, like the `<notification>`
  message it replaces. `system` items are ticket 201.
- Reuse the row enrichment (`ToolPreview`, `ToolDetailFields`, `ToolMedia`,
  `EditDiffs`, the todo display) instead of deriving it again.
- Frames of another `agent_id` go to the sub-agent store (ticket 202).

## Acceptance criteria

These scenarios pass against the pinned server (they fail on 2.8.1 today):

- [ ] `TurnTest#theReplyStreamsIntoTheChat` and `#aToolCallRunsOnceAllowed`.
- [ ] `ChatTest`: `#markdownRendersWithoutItsSyntax`,
      `#thinkingShowsApartFromTheAnswer`, `#anAnswerCanBeCopied`,
      `#aPromptCanBeCopied`, `#aPromptSentDuringATurnSteersIt`,
      `#theActivityLineFollowsTheTurn`,
      `#aRetriedModelCallSurfacesThenTheTurnCompletes`,
      `#aTurnFromAnotherClientStreamsInLive` and
      `#aForkFromTheChatOpensWithTheHistory`.
- [ ] `SessionsTest` (both), `SessionListTest#aForkFromTheListOpensWithTheHistory`
      and `SettingsTest#theDefaultPermissionModeAppliesToNewSessions`.
- [ ] `ApprovalTest` (all five) and `QuestionTest` (all six).
- [ ] `ToolTest`, except `#aTurnsFileChangesListOpensBeforeAndAfter` (ticket
      203).
- [ ] `ModelTest#theChosenModelAndEffortReachTheModel`.
- [ ] `AgentWorkTest#theTodoWidgetFollowsTheAgentsList`,
      `#aBackgroundCommandShowsInTheJobsAndFinishes`, `#aRunningJobCanBeStopped`
      and `#goalToolsShowLeanRows`.
- [ ] `SearchTest` (both). They stop today at the chat; if search itself has
      drifted, file a ticket instead of widening this one.
- [ ] New `ChatTest` scenario: a prompt another client queued behind a held
      turn shows as "Queued #1" when the session is opened, and becomes an
      ordinary bubble with its reply once the held turn ends.
- [ ] New `ChatTest` scenario: a model failure that is not retried (the bench
      scripts enough `httpError` steps to exhaust the retries, or a
      non-retryable status) shows the server's notice as a banner, and the
      banner can be dismissed.
- [ ] No source references `subscribe_v2`, `server_hello`, `AckPayload`,
      `transcript_since`, `transcript.ops`, `transcript.reset`,
      `TranscriptFold` or `TranscriptOpsDtos`.

## Out of scope

- Older pages and the removal of the transcript and `/messages` REST code
  (ticket 199).
- Clearing stale approval and question cards on a re-subscribe (ticket 200).
- Compaction (201), the sub-agent page (202), file history (203), live tool
  output (205), Stop (209), the context ring (210).
- The session-list socket's heartbeat and the global events (ticket 208).
- New row types (a notification row, a fork divider).

## Notes

- `docs/server-api.md` → WebSocket (Heartbeat, Commands and responses,
  Subscribing to a session, Reconnecting) and Conversation.
- `item_id` is stable; for a `tool_call` it is the tool-call id.
- After submitting a prompt, `turn.started` and the `user_message` item can
  arrive before the HTTP answer: match the local echo by `prompt_id`, never by
  arrival order.
- A tool result with `media[]` goes through the ticket-184 path. Its scenario
  is still deferred in `docs/e2e-coverage.md`; a Bash call that writes a small
  PNG followed by `ReadMediaFile` would produce one.
