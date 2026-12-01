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

Follow `docs/conversation-store.md` (rules 2 and 5): the page is the chat's
data flow with another agent id, and `SubagentStreamStore` is deleted, not
ported.

- The sub-agent page observes its agent in the ticket-198 state. Observing
  subscribes the child on the session's connection, and the last observer
  leaving sends `unsubscribe` with `agent_ids:[<child>]`. The child's `turns`
  frame is the page's content, for a running and for a finished sub-agent. A
  page restored alone opens the connection itself.
- Its rows come from the ticket-198 row function; its todos, its own tasks
  and its status from the child's state; older turns from ticket 199's "load
  older" with the child's id.
- What the store assembled is read where the server puts it. The `Agent` row
  finds its child in `agent_refs[].agent_id` and its task in
  `agent_refs[].task_id` (a foreground call's own `task_id` is null), falling
  back to the `task` frame whose `parent_tool_call_id` is the call. A child's
  status, description, model and background flag are the main agent's `task`
  frame for it. A call without `agent_refs` still renders.
- The swarm card and the swarm page read the members' `task` frames from the
  main agent's state (`parent_tool_call_id`, `swarm_index`) and the
  `AgentSwarm` item's `agent_refs`. A finished swarm's members still come
  from its result.
- The job page of a task owned by a sub-agent observes that agent's tasks.
- The approval and question cards name the asking sub-agent from the same
  `task` frames.
- Delete `SubagentStreamStore`, `ChatTimeline`, `DeltaCoalescer`,
  `HistoryPager`, `SeedGuard`, `TranscriptColdStart`, `ChatApi.transcript`
  with its DTOs (`TranscriptData`, `TranscriptItemDto`, `TranscriptStepDto`,
  `TranscriptFrameDto`, `TranscriptAgentDto`), the roster and the
  `transcript.reset` child announcement.
- Keep the pages' UX (rows, task dock, spawn chips, Continue, To background).

## Acceptance criteria

These `AgentWorkTest` scenarios pass against the pinned server:

- [ ] `#aSubAgentOpensItsLivePage`
- [ ] `#aFinishedSubAgentOffersToContinueIt`
- [ ] `#aForegroundSubAgentCanBeSentToTheBackground`
- [ ] `#aSubAgentsApprovalNamesTheAskingSubAgent`
- [ ] `#aSwarmShowsItsMembersAndTheirProgress`
- [ ] No source references `/transcript`, `TranscriptAgentDto`, `applyRoster`,
      `transcript.reset`, `SubagentStreamStore`, `ChatTimeline`,
      `DeltaCoalescer`, `HistoryPager`, `SeedGuard` or `TranscriptColdStart`.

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
