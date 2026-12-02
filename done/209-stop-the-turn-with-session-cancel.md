# Stop the turn with `POST :cancel`

- **ID:** 209
- **Created:** 2026-11-19
- **Depends on:** 198

## Context

Server 2.7.0 (commit `b9574579`) removed the `:abort` action:
`POST /api/v1/sessions/{id}:abort` answers `40001 "unsupported action: …"`.
The replacement is `POST /api/v1/sessions/{id}:cancel` with an optional body
`{agent_id?, include_background?}`, answering `{"cancelled":true|false}`;
`false` means there was nothing to stop.

The chat's Stop button calls `ChatApi.abortPrompt` → `:abort`, so on 2.8.1 it
shows a server error and the turn keeps running.

## Description

- Replace `ChatApi.abortPrompt` with `cancelTurn(settings, sessionId)`: post
  `{}` to `/api/v1/sessions/{id}:cancel` and decode `{cancelled}`. Rename the
  repository method the same way.
- `cancelled:false` is a success (the turn had already ended). Other failing
  envelopes go to the existing snackbar.
- The teardown still comes from the conversation: the step and the turn end
  `interrupted`, the turn with `end_reason:"user_cancelled"`. Stop does no
  local teardown.

## Acceptance criteria

- [x] `TurnTest#stopEndsTheRunningTurn` passes against the pinned server: the
      model request is aborted, the composer returns to Send, and the turn's
      end reads "Cancelled".
- [x] New scenario: Stop while an approval card is on screen closes the card
      (the server ends the interaction `cancelled`) and the command does not
      run.
- [x] No source references a session `:abort` path.

## Out of scope

- `include_background`: the app does not send it. Stopping every background
  job is an action of the jobs sheet (ticket 211).
- Withdrawing a queued prompt (ticket 195).
- UI strings.

## Notes

- `docs/server-api.md` → Cancel.
- Stopping a turn does not clear the prompt queue: queued prompts start after
  it.

## Implementation notes

- `ChatApi.cancelTurn` posts `{}` to `/api/v1/sessions/{id}:cancel` and decodes
  `{"cancelled": …}` into the new `CancelData` DTO; `cancelled:false` is a success.
  A non-zero envelope or an answer without `data` is a failure, which the chat shows
  in the snackbar as before. `ChatRepository.abortPrompt` became `cancelTurn`, and
  `ChatViewModel.Effect.AbortFailed` became `StopFailed`. `onStop` does no local
  teardown: the turn's end, the "Cancelled" footer and the closed approval card all
  come from the conversation and the `interaction` frames.
- Decision: `cancelTurn` returns `Result<Unit>`, not the `cancelled` flag: nothing in
  the app acts differently on it (the ticket makes both values a success), so
  exposing it would be a value nobody reads.
- New scenario `ApprovalTest#stoppingTheTurnClosesTheApprovalCardAndTheCommandDoesNotRun`:
  Stop while the approval card is up; the card closes, the composer returns to
  Send and the turn reads "Cancelled". A follow-up prompt then proves the command
  never ran: the model's next request carries the stopped call's result
  (`"…ERROR: Tool execution failed.…Aborted before command started"`, from
  `bench.log`), not `ran-42`.
- What the server does (2.8.1 bench): as `docs/server-api.md` → Cancel describes;
  the result of a call stopped at its approval is recorded there.
- `SessionListTest#aStoppedLastTurnShowsTheInterruptedBadge` (in the baseline's
  failing list, named by no ticket) passes now: its Stop was the only broken step.
- Not covered by a scenario: a `:cancel` failure reaching the snackbar (the bench
  cannot make the route fail).
