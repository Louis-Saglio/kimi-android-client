# Stop all background jobs from the jobs sheet

- **ID:** 211
- **Created:** 2026-11-19
- **Depends on:** 198

## Context

A session's background work (background `Bash` commands and background
sub-agents) outlives the turn that started it. The jobs sheet lists it and
stops it one job at a time. With several jobs running, for example after a
turn that went wrong, there is no single action to stop them all.

This ticket was first written as "Stop also stops the background work":
since server 2.7.0, `POST /api/v1/sessions/{id}:cancel` takes
`include_background:true` and then stops every detached task with the turn.
That design was dropped on review (2026-12-01):

- the Stop button only shows while a main turn runs, so it is not there when
  only background work remains;
- during a later turn it would also stop work the user wants to keep, such as
  a dev server started several turns earlier;
- the server's web client (2.8.1 bundle) never sends the flag.

The action belongs where the background work is shown: the jobs sheet.

Probes on a 2.8.1 bench (2026-12-01), with two background commands running:

- `task.stop` on each of them, with `agent_id:"main"`, answers `response`
  `code:0` and each task ends `killed`. It works the same while a main turn
  runs, and that turn is not touched: its model request stays open and it
  finishes normally.
- `:cancel {"include_background":true}` on a session with no running turn
  answers `{"cancelled":true}` and ends both tasks `killed`. During a turn it
  stops the turn too, which is why this ticket does not use it.
- Either way the agent is told: each stopped job reaches it as a
  `notification` item ("Background process killed") in a turn of its own, and
  the agent then answers once.

## Description

- The jobs sheet shows a "Stop all" action when two or more jobs are running.
  With one running job, the row's own Stop is enough.
- Tapping it asks for confirmation, naming the number of running jobs
  ("Stop 3 running jobs?"). Nothing is sent before the user confirms.
- On confirmation, send `task.stop` for every running job (`JobsStore`, the
  control the row's Stop already uses). Each row flips when its ended `task`
  frame arrives, as today.
- The running turn, if any, is not stopped: the composer's Stop button is the
  way to do that.
- If some controls fail, say so once ("Could not stop 2 jobs"), not once per
  job. The jobs that did stop stay stopped.

## Acceptance criteria

- [ ] New `AgentWorkTest` scenario: a turn starts two background commands
      that never end; the jobs sheet offers "Stop all"; after confirming, both
      jobs read "cancelled" and the pill reads "Jobs · 2/2".
- [ ] New `AgentWorkTest` scenario: while a turn is held after starting two
      background commands, "Stop all" stops both jobs and the turn keeps
      running: the composer still offers Stop, and the reply shows once the
      turn is released.
- [ ] New `AgentWorkTest` scenario: cancelling the confirmation leaves both
      jobs running.
- [ ] `AgentWorkTest#aRunningJobCanBeStopped` still passes, and its sheet,
      with one running job, shows no "Stop all".

## Out of scope

- `include_background` on the composer's Stop (dropped, see Context).
- Stopping a swarm's members: they are not jobs, and `task.stop` does not
  stop them (ticket 218).
- Background execution while the app is closed.

## Notes

- `docs/server-api.md` → WebSocket → Commands and responses (`task.stop`) and
  Cancel.
- The turns the agent takes after the jobs are stopped show in the chat like
  any other; a `notification` item stays hidden (ticket 198).
