# Stop a swarm member

- **ID:** 218
- **Created:** 2026-12-01
- **Depends on:** none

## Context

Found by the end-to-end suite (`AgentWorkTest#aSwarmMemberCanBeStopped`,
`@Ignore`d until this ticket). On server 2.5.3, tapping a running member's Stop
on the swarm roster (ticket 137) shows "Server unreachable" after about 15 s —
the session socket's `CONTROL_TIMEOUT_MILLIS` — and the member keeps running:
the fake model's request for it is never aborted. Sending a single sub-agent to
the background through the same `sendTaskControl` path works
(`AgentWorkTest#aForegroundSubAgentCanBeSentToTheBackground`).

Unverified hypothesis: the server never answers the `task.stop` the app sends
for a member — wrong `agent_id` (members' tasks may not belong to `main`), or a
control the server does not accept for swarm members.

## Description

- Capture the frames of a member stop from the 2.5.3 web client (or the
  server source) and align `SwarmViewModel.onStopMember` with them.
- A control that gets no reply must not read as "Server unreachable": say the
  server did not answer.

## Acceptance criteria

- [ ] `AgentWorkTest#aSwarmMemberCanBeStopped` passes with its `@Ignore`
      removed: the held member's model request ends `aborted` and the swarm
      finishes.
- [ ] A control timeout shows a message that names a timeout, not an
      unreachable server.

## Out of scope

- Stopping the whole swarm.

## Notes

- `docs/e2e-coverage.md` → Gaps found while covering.
