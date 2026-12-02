# Show a working swarm member's last line on the swarm page

- **ID:** 226
- **Created:** 2026-12-02
- **Depends on:** 202

## Context

Ticket 136 gave each swarm roster row a one-line activity: while the member
works, the last non-blank line of its latest reply; while suspended, the
suspend cause; once ended, the first line of its result. The working line came
from the sub-agent stream store, which received every member's frames.

Ticket 202 deleted that store. The swarm page now reads the main agent's state
only (the `AgentSwarm` call and the members' `task` frames), which carries no
member's reply, so a working member's row shows no activity line. The
suspended and ended lines still show.

A member's conversation reaches the app only while something observes that
member's agent id (`ChatRepository.observeSession(settings, sessionId,
agentId)` subscribes it, docs/server-api.md → Sub-agents).

## Description

- While the swarm page is started, observe each running member's agent id as
  well as the main agent, and show the last non-blank line of the member's
  latest `assistant_message` as its activity line while it works.
- Stop observing a member once it ended, and every member when the page stops.

## Acceptance criteria

- [ ] `AgentWorkTest#aSwarmShowsItsMembersAndTheirProgress` also checks that
      the held member's row shows the start of its streamed reply ("Still")
      before the hold is released.
- [ ] `AgentWorkTest` passes against the pinned server.

## Out of scope

- Stopping a member (ticket 218).
- Swarm UI layout changes.

## Notes

- `ui/chat/Subagents.kt` → `swarmMembers` builds the rows; `SwarmViewModel`
  observes the session.
- On the 2.8.1 bench a member's task id equals its agent id.
