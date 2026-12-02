# Seed pending interactions after subscribe

- **ID:** 200
- **Created:** 2026-11-17
- **Depends on:** 198

## Context

Server 2.6.0 removed the subscribe ack and its
`transcript.reset.snapshot.interactions` list, which the app used to rebuild
its approval and question queues (`SessionEvent.ApprovalsReset` /
`QuestionsReset`). The server now sends every still-pending interaction of the
session as a standalone `interaction` frame right after the subscribe
`response`, before the agent state frames, and it re-sends them all after
every accepted `subscribe`. There is no end-of-batch marker.

The frames that follow a subscribe already add their cards, so a session
opened while it waits for an approval shows it. What is missing is the other
direction: a card answered from another client while the app was disconnected
gets no `ended` frame, so it stays on screen after the reconnect.

2.7.0 also added `GET /api/v1/sessions/{id}/interactions`. An earlier version
of this ticket seeded the queues from it before the socket connects. The
server's web client (2.8.1 bundle) does not call it: the frames after the
`response` are the seed. This ticket follows the same design.

## Description

- On every `response` with `code:0` to a subscribe, empty the session's
  pending interactions (the state ticket 198 keeps, `SessionState`;
  `docs/conventions.md` → `data/chat/`). The pending frames that follow
  rebuild it; the server sends them before any live frame, so emptying there
  cannot drop a live interaction. The approval and question queues follow
  that state, so a card that is not sent again closes.
- Apply `interaction` frames as today (pending adds, ended removes) and
  dedupe by `interaction_id`: a `pending` frame arriving after the `ended`
  frame of the same id must not bring the card back.
- Remove `ApprovalsReset`, `QuestionsReset` and their handlers if anything
  still references them: their producer, the subscribe ack, goes with ticket
  198.
- Bench: a way to answer a session's pending approval as another client
  would.

## Acceptance criteria

- [x] New scenario: a session that another client left waiting for an
      approval shows the card when opened, and Allow runs the command.
- [x] New scenario: with an approval card on screen, the app goes to the
      background, the approval is answered through the bench, and the app
      comes back: the card is gone and the reply shows.
- [x] `ApprovalTest` and `QuestionTest` still pass.
- [x] No source references `ApprovalsReset` or `QuestionsReset`.

## Out of scope

- The REST pending list (`GET .../interactions`).
- The response route and its error codes (unchanged).
- Plan-review rendering (ticket 173, done).

## Notes

- `docs/server-api.md` → Interactions → Notes, and WebSocket → Subscribing to
  a session.
- The second scenario needs the socket to reconnect inside one chat screen. If
  the instrumentation cannot background the app, the bench has to cut the
  app's socket instead (the capability the deferred re-sync scenarios of
  `docs/e2e-coverage.md` also wait for).

## Implementation notes

What was built:

- **`SessionSocket`** rebuilds the pending approvals and questions after every
  accepted `subscribe` (the one that opens a connection and the one that adds
  an agent; not an `unsubscribe`). The `response` opens a re-send batch on
  the connection (`LiveConnection.unconfirmedInteractions`: the ids held at
  that moment). Each `interaction` frame names its id; the first frame that
  is not an `interaction` ends the batch and removes the approvals and
  questions it did not name. The subscription commands awaiting a reply are
  now kinds (`Subscription.Opening`, `AgentAdded`, `Unsubscribe`) instead of
  a boolean, because the batch must not follow an `unsubscribe`.
- **Dedupe by `interaction_id`:** the session remembers the last 256 ended
  ids (as many as the server keeps), and a `pending` frame of one of them is
  dropped. `pending` still upserts in place, so a card sent again neither
  doubles nor moves. `InteractionChange` exposes `interactionId` for all
  three cases.
- `ApprovalsReset` and `QuestionsReset` were already gone with ticket 198's
  `SessionEvent` cleanup and ticket 202's deletion; nothing referenced them.
- **Bench:** `GET /session/<id>/approval` waits until the session has a
  pending approval (→ `{interactionId, action}`); `POST /session/<id>/approval
  {decision?}` answers it through the server's response route, as another
  client would (`Bench.awaitApproval`, `Bench.answerApproval`).
- **Scenarios** (`ApprovalTest`):
  `anApprovalLeftWaitingElsewhereShowsWhenTheSessionOpens` and
  `anApprovalAnsweredElsewhereWhileTheAppIsAwayIsGoneOnReturn`. The second
  failed on the code before the change (the reply showed under a card that
  stayed up) and passes after it.

Decisions and deviations:

- **The cards are not emptied at the `response`.** The ticket asked to empty
  the pending state on the `response` and let the re-sent frames rebuild it.
  The state is a `StateFlow` that the chat collects while frames apply one by
  one, so the chat could see the empty step between them. A card that is
  still pending would then close and open again, and `QuestionWizard.onPending`
  would drop a half-answered question's drafts on every reconnect, and on
  every sub-agent subscribe too. Removing only the ids the batch did not name,
  at the end of the batch, gives the result the ticket asks for without that
  empty step. Ending the batch at the first other frame is safe because the
  server sends `response` and `interaction` immediately, from one synchronous
  block, and never ahead of frames already queued (`docs/server-api.md` →
  Frame ordering).
- **The second scenario reconnects by going to the home screen.** The app
  goes to the launcher, stays away past the connection's 5 s close delay (so
  the answer's `ended` frame reaches no connection of the app), the approval
  is answered through the bench, and the app comes back. The chat
  screen (the same `ChatViewModel`) then opens a new connection and
  subscribes. This is a reconnect inside one chat screen, as the Notes ask,
  and it needs no way for the bench to cut the socket.

What the server turned out to do (bench probe, recorded in
`docs/server-api.md`): after a first `subscribe` the batch is followed at
once by `task.list`, `agent`, `context`, `goal`, `todo` and `turns`. A
`subscribe` that adds no agent sends `response` plus the batch and nothing
else, so its batch ends with the next frame (at the latest the 10 s `ping`);
the app never sends one. The batch covers every agent's interactions,
whatever `agent_ids` names. An approval answered while the app had no
connection simply is not re-sent, with no `ended` frame.

Not covered by a scenario: a question (rather than an approval) answered
elsewhere while away (the same code path), the late `pending`-after-`ended`
dedupe (the server's order never produced it on the bench), and the batch
after an agent-adding `subscribe`.

Suite runs (on this branch): `ApprovalTest` + `QuestionTest` 14/14 pass;
`ChatTest`, `TurnTest`, `AgentWorkTest`, `ToolTest`, `ModelTest`,
`SessionsTest` 39 run with 1 skipped and 3 failing, all three on the
baseline list (`ToolTest#aTurnsFileChangesListOpensBeforeAndAfter` and two
`ModelTest` scenarios); `SessionListTest`, `SearchTest`, `SettingsTest`,
`ConnectionTest` 19 run with 4 failing, all on the baseline list.
