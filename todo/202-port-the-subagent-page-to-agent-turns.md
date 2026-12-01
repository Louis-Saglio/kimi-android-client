# Port the sub-agent page to per-agent turns

- **ID:** 202
- **Created:** 2026-11-17
- **Depends on:** 198, 199

## Context

Server 2.6.0 removed the per-agent transcript
(`GET .../transcript?agent_id=agent-0` is a 404) and the transcript roster
(`agents[]`). A sub-agent's conversation is now an agent like the main one:
a `subscribe` naming it in `agent_ids` delivers its `task.list`, `agent`,
`context` and `turns` frames, then its live `turn.*` / `item.*` frames,
stamped with its `agent_id`. Older pages come from
`GET .../agents/{agent_id}/turns`. The spawning tool call carries structured
links: `agent_refs:[{agent_id, role:"child"|"member", swarm_index?, task_id?}]`
and `task_id`. Since 2.6.3 each swarm member's `task` frame also reaches the
main feed, with `parent_tool_call_id` (the `AgentSwarm` call) and
`swarm_index`.

`SubagentScreen`, `SubagentViewModel` and `SubagentStreamStore` are built on
the transcript route, the roster and `transcript.reset`: they show nothing on
2.8.1.

The server's web client (2.8.1 bundle) subscribes to a child when its view
opens and sends `unsubscribe` with that agent id when it closes; it reads
older pages over REST and never the latest one.

## Description

- Opening a sub-agent page sends `subscribe` for that agent on the session's
  connection (ticket 198's builder takes the agent ids); closing it sends
  `unsubscribe` with `agent_ids:[<child>]`. The child's `turns` frame is the
  page's content, for a running and for a finished sub-agent.
- Route frames by `agent_id` into the sub-agent store and fold them with the
  ticket-198 fold.
- Page older turns with ticket 199's `ChatApi.turns` and the child's id.
- Replace `applyRoster` with the structured links: the `Agent` row finds its
  child in `agent_refs[].agent_id` and its task in `agent_refs[].task_id` (a
  foreground call's own `task_id` is null), falling back to the `task` frame
  whose `parent_tool_call_id` is the call. A call without `agent_refs` still
  renders.
- The swarm card and roster read the members' `task` frames from the main
  feed (`parent_tool_call_id`, `swarm_index`) and the `AgentSwarm` item's
  `agent_refs`.
- Remove `TranscriptAgentDto`, the roster branch and the `transcript.reset`
  child announcement.
- Keep the page's UX (rows, task dock, spawn chips, Continue, To background).

## Acceptance criteria

These `AgentWorkTest` scenarios pass against the pinned server:

- [ ] `#aSubAgentOpensItsLivePage`
- [ ] `#aFinishedSubAgentOffersToContinueIt`
- [ ] `#aForegroundSubAgentCanBeSentToTheBackground`
- [ ] `#aSubAgentsApprovalNamesTheAskingSubAgent`
- [ ] `#aSwarmShowsItsMembersAndTheirProgress`
- [ ] No source references `/transcript`, `TranscriptAgentDto`, `applyRoster`
      or `transcript.reset`.

## Out of scope

- Stopping a swarm member (ticket 218).
- Swarm UI layout changes.
- The jobs widget's task frames (unchanged since 2.5.0).

## Notes

- `docs/server-api.md` → Sub-agents, Conversation, and WebSocket → Commands
  and responses (`subscribe` adds agents; agents already received do not get
  `turns` again).
- Two id namespaces: `task_id` is the task, `child_agent_id` the agent. For a
  swarm member both read the same (`agent-0`) on the 2.8.1 bench.
