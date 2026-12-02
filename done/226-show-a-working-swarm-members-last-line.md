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

- [x] `AgentWorkTest#aSwarmShowsItsMembersAndTheirProgress` also checks that
      the held member's row shows the start of its streamed reply ("Still")
      before the hold is released.
- [x] `AgentWorkTest` passes against the pinned server.

## Out of scope

- Stopping a member (ticket 218).
- Swarm UI layout changes.

## Notes

- `ui/chat/Subagents.kt` → `swarmMembers` builds the rows; `SwarmViewModel`
  observes the session.
- On the 2.8.1 bench a member's task id equals its agent id.

## Implementation notes

- **Swarm page.** `SwarmViewModel` (`ui/chat/SwarmScreen.kt`) still collects the
  main agent's session state while started. On each roster it holds every running,
  non-ghost member's agent id, one child coroutine of the page's session job per
  member (`ChatRepository.holdSession(settings, sessionId, agentId)`). It cancels a
  member's hold once that member is no longer running, and every hold when the page
  stops. The member's state arrives in the same `SessionState` the page already
  collects, so the roster reads it from there.
- **Activity line.** `Conversation.lastReplyLine()` (`ui/chat/Subagents.kt`) is the
  last non-blank line of the latest `assistant_message` that has one, trimmed. The
  page sets it as a Queued or Working member's `activityLine`. Suspended and ended
  members keep their lines from the task and the result (the suspend cause, the
  result's first line).
- **Data.** `SessionSocket.hold` and `ChatRepository.holdSession` take an optional
  agent id: holding a sub-agent subscribes it and parks it on release, exactly as
  `observe` does, without a flow of state nobody reads. The job page's call is
  unchanged (main agent).
- **Decisions.** A Queued member (named by `agent_refs` before its `task` frame) is
  observed too: it may already stream. A suspended member stays observed, since it
  goes back to work. The line is set in the page's view model, not in
  `SwarmRosters`: the chat's swarm card does not observe members, and its rows do
  not show activity lines.
- **What the server does (2.8.1 bench).** The scenario holds the member after its
  first chunk ("Still "), and only then opens the page. The row showed "Still", so
  subscribing a member mid-reply gets its running turn in `turns` with the text
  streamed so far. This is recorded in `docs/server-api.md` (Sub-agents → Swarm
  members, and the verification log).
- **Scenario.** `#aSwarmShowsItsMembersAndTheirProgress` now waits for "Still"
  before it releases the hold. With the app code stashed, the scenario fails at
  that wait: the dump shows the held row as "Working, Swarm … #1 (coder)" with no
  line. With the change, it passes.
- **Not covered by a scenario.** A line changing as the member streams on (the
  bench holds the reply mid-stream), the unsubscribe once a member ends or the page
  stops, and a member's line after a reconnect.
- **Suite runs.** The two swarm scenarios passed (2 of 2). Then `AgentWorkTest`,
  `ApprovalTest`, `QuestionTest`, `TurnTest` and `ToolTest` ran together: 45 run,
  all pass. A forced Kotlin recompile prints the 17 warnings ticket 225 lists, none
  new.
