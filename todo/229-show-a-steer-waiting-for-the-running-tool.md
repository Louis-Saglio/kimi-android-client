# Show a steer waiting for the running tool

- **ID:** 229
- **Created:** 2026-12-02
- **Depends on:** 223

## Context

The composer steers through `POST /api/v1/sessions/{id}/steer` (ticket 223).
On a busy session the server answers that request only once the steer lands:
at once during streamed text, but during a running tool call only when the
tool ends (`docs/server-api.md` → Steer → Steer message content; verified on
the 2.8.1 bench, 2026-12-02). Until the answer, the app keeps the text in the
composer with Steer disabled and shows no bubble: nothing tells the user that
the steer was received and waits for the tool, which can run for minutes.

Two consequences:

- The field stays editable while the steer is in flight; the ACK then clears
  it, so text the user typed meanwhile is lost.
- Past the steer's 10-minute read timeout the composer offers Retry for a
  steer the server still holds (Retry waits on the same steer, so nothing runs
  twice, but the failure message is wrong).

The server's web client shows the steer at once as an optimistic message with
a phase: "Sending steer…", then "Waiting for the previous step to finish,
then inserting your input", then accepted (`kimiWeb.steerPhase` in the
bundle).

## Description

- While a steer request is in flight, show the steer as a pending bubble (its
  prompt id is the user message id, so the conversation's `user_message`
  replaces it) with a waiting label, and free the composer.
- A failed steer puts the text back in the composer (unless the user typed
  something else meanwhile) and drops the pending bubble; Retry still reposts
  the same `PromptRequest` to `/steer`.
- Treat the conversation carrying the prompt id as success even before the
  answer arrives.

## Acceptance criteria

- [ ] `ChatTest#aSteerSentWhileACommandRunsLandsAfterItsResult` asserts the
      pending bubble and an empty composer while the command runs, then one
      bubble and the reply after it.
- [ ] `ChatTest#aSteerWhoseAnswerIsLostIsRetriedWithoutASecondTurn` and
      `ChatTest#aSendWhoseAnswerIsLostIsRetriedWithoutASecondTurn` pass.

## Notes

- The echo design is in `ChatViewModel.onSend` (`PromptEcho`, `UnsentPrompt`)
  and `SendFailureRecovery`.
