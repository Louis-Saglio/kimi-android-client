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
(`TurnEndFooter`) says why the turn stopped, and the composer then takes a
new prompt. After a Stop tap, a lost connection, a server restart or a
provider error, the user has to type the request again.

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

- [x] New scenario: a reply stopped with Stop shows "Continue" under
      "Cancelled"; tapping it makes the model receive a new request with no
      new user text, its scripted reply shows, and no user bubble is added.
      `TurnTest#aStoppedTurnContinuesWithoutANewPrompt`. The "Continue" sits
      beside "Cancelled", on the footer's row, not under it.
- [x] New scenario: a turn that completed offers no "Continue".
      `TurnTest#aCompletedTurnOffersNoContinue`.
- [x] New scenario: a session whose last turn was stopped from another client
      offers "Continue" when opened (the flag comes from the `turns` frame,
      not only from the live end).
      `TurnTest#aTurnStoppedElsewhereOffersContinueWhenOpened`.
- [x] `TurnTest#stopEndsTheRunningTurn` still passes.

## Out of scope

- An automatic retry after a provider error.
- Sending the original prompt again as a new prompt.
- Continuing a sub-agent's turn.

## Notes

- `docs/server-api.md` → Sessions → Continue.
- Live capture on 2.8.0: the interrupted turn read `turn_number:4`, the
  continuation `turn_number:5`, and the earlier turn's items were untouched.

## Implementation notes

What was built:

- `ChatApi.continueSession` posts `{}` to `/api/v1/sessions/{id}:continue`
  and decodes the envelope with `toAckResult()`; `ChatRepository.continueSession`
  delegates and records the session in `SessionActivityStore` on success.
- `Turn.continuable` (`data/chat/Conversation.kt`): ended `interrupted`, or
  `failed` with an `end_reason` other than `blocked`, the server's own rule.
- `ChatItem.TurnEnd.continuable`: `ConversationRows` sets it on the footer of
  the last turn when that turn is continuable and the rows are the main
  agent's (`ConversationRows(offersContinue = true)`, used by `ChatViewModel`
  only; the sub-agent pages keep the default `false`). The flag is derived
  from the conversation, so a `turns` page and a live `turn.ended` give the
  same footer.
- `TurnEndFooter` shows a `TextButton` "Continue" beside the reason;
  `ChatViewModel.onContinueTurn` posts the continue. No echo is added.
- A refused continue (`40940`, `40901`, any failure) sends
  `Effect.ContinueFailed` with the server's message to the existing snackbar
  and re-enables the action.

Decisions:

- The action stays disabled, and the chat counts as working (Stop, the
  activity line), from the tap until a newer turn is the conversation's last
  one, not only while the request is in flight: the `turn.started` of the
  resumed turn can land after the ACK, and the button would otherwise come
  back for that moment. `ChatViewModel.continuedTurnId` holds the stopped
  turn's id; `refreshTurnState` drops it once another turn is last, and a
  failure drops it at once. The trade-off: if the server acknowledged a
  continue and never opened its turn, the chat would stay working until the
  next `turns` page; the bench never did that.
- No turn `kind` is decoded. The server looks at the latest `agent` turn; the
  app looks at the last turn of any kind. They differ only when a `system`
  turn (a completed compaction or a fork boundary) follows a stopped turn,
  and then the app shows no footer at all, as before, so it offers no
  Continue the server would accept. Not worth a field.
- A stopped turn without an `end_reason` (or with one the app does not label)
  shows no footer, so no Continue either. Every `end_reason` the 2.8.1 schema
  lists has a label.

What the server turned out to do (2.8.1 bench; `docs/server-api.md` →
Continue and the verification log): `{"continued":true}`, then a new turn
whose model request carries only a hidden `<system-reminder>` as new user
text ("No new user message was sent. Continue the interrupted work from where
it stopped; do not repeat steps that already completed."), routed by the bench
to the stopped prompt's script. The server also refuses (`40940`) when a
prompt it rejected follows the stopped turn.

Not covered by a scenario: a refused continue reaching the snackbar
(`docs/e2e-coverage.md`, Deferred: the session must turn busy or
non-continuable while the footer still offers Continue, and a prompt from
another client removes the footer first), a `failed` turn's Continue (the
bench's `httpError` is retried ten times before the turn fails), and the
disabled state between the tap and the new turn (too short to observe on the
bench).
