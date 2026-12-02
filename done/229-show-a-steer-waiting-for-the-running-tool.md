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

- [x] `ChatTest#aSteerSentWhileACommandRunsLandsAfterItsResult` asserts the
      pending bubble and an empty composer while the command runs, then one
      bubble and the reply after it.
- [x] `ChatTest#aSteerWhoseAnswerIsLostIsRetriedWithoutASecondTurn` and
      `ChatTest#aSendWhoseAnswerIsLostIsRetriedWithoutASecondTurn` pass.

## Notes

- The echo design is in `ChatViewModel.onSend` (`PromptEcho`, `UnsentPrompt`)
  and `SendFailureRecovery`.

## Implementation notes

**What was built**

- `ChatViewModel.onSend` splits into `send` (the `/prompts` path, unchanged) and
  `steer`. A steer adds its echo at once with `ChatItem.UserMessage.steerWaiting`
  (caption "Waiting for the current step to finish" in `UserBubble`, in place
  of the queue position or the time), takes its text and chips out of the
  composer (the text only when the field still holds it) and keeps them in
  `PendingSteer` until the request settles.
- Settling (`settleLandedSteer`, from `onConversation`): the conversation
  carrying the steer's prompt id ends the send at once (Steer enabled again,
  picks and occupancy streak reset as on an ACK); the answer that comes later
  is ignored, failure included. An ACK first only clears the waiting mark.
- A failure before the conversation carries the steer drops the echo and puts
  the text and chips back when the composer is empty; `SendFailureRecovery`
  then offers Retry as before, and Retry reposts the same `PromptRequest` to
  `/steer`. If the steer's user message arrives after such a failure, the
  restored draft is cleared (when unchanged) and the kept request forgotten.
- A `refused` ACK on a steer is handled as a failure without Retry state (the
  request is forgotten), as on a send.
- `loadPromptQueue` never withdraws a waiting steer's echo, and a waiting echo
  shows no queue position (and so no Cancel).
- Bench: `POST /drop` takes `refuse: true` (the proxy cuts the connection
  before the request reaches the server) and `GET /drop` reads the count
  without stopping (`Bench.refuseRequests`, `Bench.droppedAnswers`).
- Scenarios (`ChatTest`): `aSteerSentWhileACommandRunsLandsAfterItsResult`
  asserts the waiting bubble and the empty composer while the gated command
  runs (still waiting a second later), then one bubble, no waiting caption and
  the reply after the command. `aSteerWhoseAnswerIsLostIsRetriedWithoutASecondTurn`
  now expects the composer to let go at once and the steered reply to show
  while the answers are dropped; it taps Retry only if one is offered.
  New `aSteerThatFailsGoesBackToTheComposer`: the bench refuses `/steer`, the
  text comes back with no bubble and Retry, Retry lands it once.

**Decisions and deviations**

- One steer at a time: while a steer waits, the field is editable and empty,
  but Steer (and Attach) stay disabled through `isSending`. The web client
  also serializes steers per session. A second steer can be typed meanwhile
  and sent once the first lands.
- "Unless the user typed something else": a draft is put back only into an
  empty composer (no text, no chips). If the user typed another draft, it
  stays, and the snackbar's Retry sends what the composer holds, as a new
  prompt: the failed steer's text is then lost. Not covered by a scenario.
- The lost-answer scenario changed meaning. With `/steer` the server answers
  only once the steer has landed, so the steer's `user_message` and the lost
  answer race; on the bench the user message wins (both runs logged no
  "failure arrived before" line, 4–5 answers dropped). Under this ticket's
  rule (the conversation carrying the id is success) no Retry is then offered,
  so the scenario can no longer wait for Retry: it waits for the steered reply
  and the drops, taps Retry only if shown, and asserts one bubble, an empty
  composer, no duplicate reply and one steer for the model. The failure path
  itself moved to the new refused-steer scenario, which is deterministic.
- The rule "conversation carrying the id = success" applies to steers only.
  A send to `/prompts` whose answer is lost still keeps its text and offers
  Retry even when its turn already started (ticket 194's scenario asserts
  exactly that); unifying both was left out of this ticket.
- The 10-minute read timeout stays: past it a steer whose user message never
  arrived fails, comes back to the composer and offers Retry, which waits on
  the same server-side steer (no double run). The message is the generic
  network one.

**What the server does**

Nothing new against `docs/server-api.md`: on the bench a mid-stream steer
lands at once and its `user_message` reaches the app before the `/steer`
answer; behind a gated command the request stays open until the command ends.

**Not covered by a scenario**

- Text typed while a steer waits, then the steer failing.
- Stop pressed while a steer waits for a tool.
- A steer past the 10-minute read timeout.
- The failure-before-user-message order of the lost-answer race (the
  scenario handles it but the bench has not produced it).

