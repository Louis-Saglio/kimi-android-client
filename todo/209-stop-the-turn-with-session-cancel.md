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

- [ ] `TurnTest#stopEndsTheRunningTurn` passes against the pinned server: the
      model request is aborted, the composer returns to Send, and the turn's
      end reads "Cancelled".
- [ ] New scenario: Stop while an approval card is on screen closes the card
      (the server ends the interaction `cancelled`) and the command does not
      run.
- [ ] No source references a session `:abort` path.

## Out of scope

- `include_background`: the app does not send it. Stopping every background
  job is an action of the jobs sheet (ticket 211).
- Withdrawing a queued prompt (ticket 195).
- UI strings.

## Notes

- `docs/server-api.md` → Cancel.
- Stopping a turn does not clear the prompt queue: queued prompts start after
  it.
