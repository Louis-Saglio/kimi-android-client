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

- [ ] New scenario: a session that another client left waiting for an
      approval shows the card when opened, and Allow runs the command.
- [ ] New scenario: with an approval card on screen, the app goes to the
      background, the approval is answered through the bench, and the app
      comes back: the card is gone and the reply shows.
- [ ] `ApprovalTest` and `QuestionTest` still pass.
- [ ] No source references `ApprovalsReset` or `QuestionsReset`.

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
