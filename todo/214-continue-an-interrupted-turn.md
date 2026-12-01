# Continue an interrupted turn

- **ID:** 214
- **Created:** 2026-11-25
- **Depends on:** 198, 209

## Context

Server 2.8.0 (kap-server commit `b695ed92`, the `session_continue`
capability) added `POST /api/v1/sessions/{id}:continue`. It resumes the main
agent's latest turn when that turn ended `interrupted`, or `failed` with an
`end_reason` other than `blocked`. The request has no body and answers
`{"continued":true}`. The resumed work is a new `agent` turn opened by a
hidden system reminder, so no `user_message` item appears: the model carries
on from the previous turn's context. A session with no such turn answers
`40940`; a busy one `40901`. The server's web client offers the action.

The app can stop a turn but not restart it. The early-stop footer
(`TurnEndFooter`, fed by `ChatTimeline.onTurnEnded`) says why the turn
stopped, and the composer then takes a new prompt. After a Stop tap, a lost
connection, a server restart or a provider error, the user has to type the
request again.

## Description

- `ChatApi.continueSession(settings, sessionId): Result<Unit>` posts
  `/api/v1/sessions/{id}:continue` with an empty JSON body and decodes the
  envelope like the other fire-and-forget actions (`toAckResult()`).
  `ChatRepository.continueSession` delegates and records the session in
  `SessionActivityStore` on success, like `sendPrompt`.
- `ChatItem.TurnEnd` gets a `continuable` flag, set when the session's latest
  turn ended `interrupted`, or `failed` with an `end_reason` other than
  `blocked`. The footer then shows a "Continue" action. Only the latest turn
  offers it.
- Tapping it posts `:continue`. The action is disabled while the request is
  in flight. The new turn arrives on the conversation frames: add no local
  user bubble.
- A `40940` or `40901` answer shows the server message in the existing
  snackbar and leaves the action in place.

## Acceptance criteria

- [ ] New scenario: a reply stopped with Stop shows "Continue" under
      "Cancelled"; tapping it makes the model receive a new request with no
      new user text, its scripted reply shows, and no user bubble is added.
- [ ] New scenario: a turn that completed offers no "Continue".
- [ ] New scenario: a session whose last turn was stopped from another client
      offers "Continue" when opened (the flag comes from the `turns` frame,
      not only from the live end).
- [ ] `TurnTest#stopEndsTheRunningTurn` still passes.

## Out of scope

- An automatic retry after a provider error.
- Sending the original prompt again as a new prompt.
- Continuing a sub-agent's turn.

## Notes

- `docs/server-api.md` → Sessions → Continue.
- Live capture on 2.8.0: the interrupted turn read `turn_number:4`, the
  continuation `turn_number:5`, and the earlier turn's items were untouched.
