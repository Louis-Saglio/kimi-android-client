# Stop background work with the turn

- **ID:** 211
- **Created:** 2026-11-19
- **Depends on:** 209

## Context

Since server 2.7.0 (commit `b9574579`), `POST /api/v1/sessions/{id}:cancel`
takes an optional `include_background` flag. With `true`, the call also stops
every **detached** task of the targeted agents and still answers
`{"cancelled":true|false}`; each task ends with a `task` frame
`status:"ended"`, `outcome:"killed"`. Detached tasks are background
sub-agents and background Bash commands alike.

The idea of this ticket: a background `Agent` survives the end of the turn
that started it, and the Stop button (`:cancel {}`) does not reach it. Sending
`include_background:true` on every Stop makes one tap stop all of the
session's work. The jobs sheet keeps its per-job Stop for surgical control.

**To confirm before implementing** (review of 2026-12-01):

- The Stop button only shows while a main turn runs. Once a turn has ended
  and only background work remains, the composer is back to Send (ticket 215),
  so the case that motivated this ticket has no Stop button to tap. The flag
  only changes a Stop tapped during a later turn.
- In that case it also kills what the user may want to keep, for example a
  dev server the agent started in the background several turns earlier.
- The server's web client (2.8.1 bundle) never sends the flag: its Stop is
  `:cancel` without a body.

An alternative that keeps the intent without the side effect: a "Stop all"
action in the jobs sheet, which is where background work is shown.

## Description

As first written (pending the confirmation above):

- `ChatApi.cancelTurn` (ticket 209) takes `includeBackground: Boolean` and
  adds `"include_background": true` to the body.
- The chat's Stop passes `true` unconditionally.
- The jobs sheet's per-job `task.stop` is unchanged.

## Acceptance criteria

- [ ] New scenario: a turn starts a background command that never ends, then
      keeps working; Stop ends the turn and the job reads as stopped in the
      jobs sheet.
- [ ] `TurnTest#stopEndsTheRunningTurn` still passes (no background work).
- [ ] `AgentWorkTest#aRunningJobCanBeStopped` still passes (one job stopped
      from the sheet, the turn untouched).

## Out of scope

- Cancelling one sub-agent from its page (`agent_id` on `:cancel`).
- Background execution while the app is closed.

## Notes

- `docs/server-api.md` → Cancel.
