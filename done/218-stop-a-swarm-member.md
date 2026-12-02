# Stop a swarm member

- **ID:** 218
- **Created:** 2026-12-01
- **Depends on:** 202, 209

## Context

Found by the end-to-end suite (`AgentWorkTest#aSwarmMemberCanBeStopped`,
`@Ignore`d). On server 2.5.3, a running member's Stop on the swarm roster
(ticket 137) shows "Server unreachable" after the session socket's 15 s
control timeout, and the member keeps running.

The app sends a `task.stop` for the member's task
(`SwarmViewModel.onStopMember` → `sendTaskControl`). Probes on a 2.8.1 bench
(2026-12-01) show that this is not the way to stop a member:

- `task.stop` on a member's task (`agent_id:"main"`, the task id of the
  member's `task` frame) answers `response` `code:0` with the task still
  `running`, and nothing stops: eight seconds later the member's model
  request was still held, and once released it completed normally.
- The same `task.stop` on a single sub-agent's task, foreground or
  background, kills it (`task` ended, `outcome:"killed"`, the model request
  aborted).
- `POST /api/v1/sessions/{id}:cancel` with `{"agent_id":"<the member's
  agent id>"}` answers `{"cancelled":true}`: the member's task ends
  `killed`, its model request is aborted, and the swarm finishes with the
  other members' results.

The 2.8.1 web client has no "stop a member" action to compare with; it uses
`:cancel` with an `agent_id` to stop a side-chat agent.

## Description

- `ChatApi.cancelTurn` (ticket 209) takes an optional agent id, sent as
  `agent_id`.
- `SwarmViewModel.onStopMember` cancels the member's agent (`agent_refs[]
  .agent_id` / the task's `child_agent_id`) through it instead of sending
  `task.stop`. The button stays disabled until the member's ended `task`
  frame arrives; `cancelled:false` re-enables it.
- A control that gets no reply within the timeout says so ("The server did
  not answer"), not "Server unreachable".

## Acceptance criteria

- [x] `AgentWorkTest#aSwarmMemberCanBeStopped` passes against the pinned
      server with its `@Ignore` removed: the held member's model request ends
      `aborted` and the swarm finishes.
- [x] `AgentWorkTest#aSwarmShowsItsMembersAndTheirProgress` still passes.
- [x] The "A swarm member can be stopped" row of `docs/e2e-coverage.md` is ✅
      and its gap is removed.

## Out of scope

- Stopping the whole swarm (the turn's Stop does it).
- Stopping a single sub-agent from its page.

## Notes

- `docs/server-api.md` → Cancel, and Sub-agents → Swarm members.
- The 2.5.3 symptom (no reply at all) was not investigated further: the app
  follows the latest server only.

## Implementation notes

- **Data.** `ChatApi.cancelTurn` and `ChatRepository.cancelTurn` take an optional
  `agentId`, sent as `agent_id` (omitted for the main agent, whose body stays `{}`),
  and now return the server's `cancelled` flag (`Result<Boolean>`): the swarm page
  acts on `false`. The chat's Stop ignores the flag, as before.
- **Swarm page.** `SwarmViewModel.onStopMember` cancels the member's agent
  (`SwarmMember.agentId`, which is the member's `agent_refs[].agent_id` or its
  task's `child_agent_id`) instead of sending `task.stop`. The member stays in
  `stoppingMemberIds` (Stop disabled) until the roster shows it ended; `cancelled:false`
  removes it at once; a failure removes it and shows the snackbar.
- **No reply.** A WebSocket control with no `response` within the 15 s control
  timeout fails with the new `DataError.NoReply`, shown as "The server did not
  answer", instead of `DataError.Network` ("Server unreachable"). A connection that is
  missing or drops mid-request stays `Network`. The job page's watch re-send on a
  timeout keys on "not `Api` and the same connection", so it is unchanged.
- **Scenario.** `AgentWorkTest#aSwarmMemberCanBeStopped` lost its `@Ignore` and
  passes unchanged: `bench.log` shows the held member's request `aborted` and the
  swarm's result `completed: 1, aborted: 1`, then "The swarm is done".
- **Server (2.8.1 bench):** as the ticket's probes describe; no deviation.
- **Not covered by a scenario:** `cancelled:false` re-enabling Stop (the member must
  end between the tap and the request), a `:cancel` failure on the swarm page, and the
  "The server did not answer" message (the bench always answers controls).
