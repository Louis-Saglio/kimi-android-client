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

- [x] `#aSubAgentOpensItsLivePage`
- [x] `#aFinishedSubAgentOffersToContinueIt`
- [x] `#aForegroundSubAgentCanBeSentToTheBackground`
- [x] `#aSubAgentsApprovalNamesTheAskingSubAgent`
- [x] `#aSwarmShowsItsMembersAndTheirProgress`
- [x] No source references `/transcript`, `TranscriptAgentDto`, `applyRoster`,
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

## Implementation notes

What was built (the design of `docs/conversation-store.md`, rules 2 and 5):

- **Data.** `Item.ToolCall.agentRefs` (`AgentRef`: agent id, `child`/`member`
  role, swarm index, task id) from the item's `agent_refs`, in `ItemDto`,
  `ConversationMapper` and `ItemPatch` (an `item.updated` sets it).
  `ChatRepository.observeSession` and `reloadSession` take an agent id: observing
  a child subscribes it on the session's connection (opening it for a page
  restored alone) and its last observer sends `unsubscribe`, which
  `SessionSocket` already did.
- **`ui/chat/Subagents.kt`** (pure): `SubagentStatus` (moved), `SwarmMember`,
  `AgentState.childTasks` (latest subagent task per `child_agent_id`),
  `TaskState.subagentStatus`, `Conversation.subagentStatus` (a child's own last
  turn), `Conversation.spawnCallOf` (by `agent_refs`, else the task's
  `parent_tool_call_id`), `swarmMembers`/`swarmMembersByCall`.
- **Sub-agent page.** `SubagentViewModel` collects the session with the child's
  id while started, throttled like the chat (100 ms, default dispatcher): rows
  from `ConversationRows` over the child's conversation (its prompt is the
  child's first `user_message`, so no seeded bubble), todos and jobs from the
  child's state, older turns through `loadOlderTurns(…, childId)`, Retry through
  `reloadSession(…, childId)`. Status, description and background flag from
  the main agent's task, the sub-agent type and Continue's hint from the
  spawning call; a swarm member's ended call result settles it like the swarm
  page. "To background" is unchanged (`task.background`); the reply's
  `detached:true` hides it.
- **Chat.** `ConversationRows.rows(conversation, tasks)` links an `Agent` row to
  its child and task from `agent_refs` (falling back to the task whose
  `parent_tool_call_id` is the call; the fallback is part of the row cache key);
  the result-text parsing of `agent_id:`/`task_id:` is deleted (`agentTaskIdOf`
  too). The rows pipeline also computes `UiState.swarmMembers`; `subagentNames`
  (the approval and question badges) are the children's task descriptions.
  "Files changed" takes the conversation's last turn instead of reading
  `/transcript`.
- **Swarm page.** `SwarmViewModel` observes the main agent while started and
  builds the roster with `swarmMembers`; the stop stays `task.stop` (ticket 218).
- **Job page** of a sub-agent's task observes that agent while started and
  shows the task from its state (status only, as before).
- **Deleted:** `SubagentStreamStore`, `ChatTimeline`, `DeltaCoalescer`,
  `HistoryPager`, `SeedGuard`, `TranscriptColdStart`, `ChatApi.transcript`,
  `ChatRepository.getTranscript`, `Transcript.kt` (only `PendingApprovalRequest`
  survives, in its own file), the transcript DTOs (`TranscriptData`,
  `TranscriptItemDto`, `TranscriptStepDto`, `TranscriptFrameDto`,
  `TranscriptAgentDto`, `TranscriptOriginDto`, `TranscriptApprovalRequestDto`,
  `InteractionEntityDto`, `PromptEntityDto`), `SessionEvent`,
  `AgentScopedEvent`, `PromptStatus`, `ToolOutput`, the transcript half of
  `ChatMessageMapper` (`toolOutput`, `toolRendering`, `preview`, `agentCall`,
  the entity mappers), `subagentIdForTask` and the `@StreamCoalesceWindowMillis`
  binding.

Decisions and deviations:

- **A background spawn row opens the sub-agent page**, not its job page, once its
  child is known (always, with `agent_refs`); the job page stays the target of a
  background row whose child is not known yet. The acceptance scenario
  `#aFinishedSubAgentOffersToContinueIt` taps "Open sub-agent" on a background
  spawn, and the page (prompt, rows, Continue) is the richer view.
- **Status precedence:** a terminal task frame, else (swarm member) the ended
  call's result, else a running task frame, else the child's own last turn. The
  last one covers a child that ended before this client subscribed:
  `task.list` lists running tasks only.
- **The approval card names the sub-agent by its spawn description** (the task
  frame's `description`, "Asker …"), no longer by the sub-agent type first: no
  task frame carries the type. The scenario now checks the name
  (`"Sub-agent · Asker <marker>"`), not only the "Sub-agent" badge.
- **A working swarm member's activity line is gone**: it was the member's last
  streamed line, which the main agent's state does not carry. Filed as ticket
  226. Suspended and ended lines still show.
- **`docs/conversation-store.md` is deleted**, as it says once 198, 199 and 202
  are done: what is still true moved into `docs/conventions.md` (`data/chat/`,
  cold open, the new "Sub-agents" bullet), and `AGENTS.md` and ticket 200 point
  there.
- `#aFinishedSubAgentOffersToContinueIt` scrolls the spawn row into view before
  tapping: with the row's "Next step" section and the turn's replies, the row
  sits above the list's top under the app bar (the failure dump put the icon at
  y = 74 px), and the tap hit the bar.
- `#aSubAgentOpensItsLivePage` now also opens the page again after leaving it,
  which proves `unsubscribe` and a fresh `subscribe` of the child on the same
  connection send its conversation again.

What the server turned out to do (2.8.1 bench, recorded in
`docs/server-api.md` → Sub-agents and the verification log): agent ids are
counted per server process, not per session; the `agent_refs` update arrives
before the child's `task` frame; a swarm member's task id is its agent id and
its ref has no `task_id`; the `AgentSwarm` item's `task_id` follows the last
member to spawn and names nothing useful; the child's `turns` page opens with
its prompt as a `system`-origin `user_message`; a subscribe naming an agent the
session lacks answers `code:0` then `turns.failed` 40401 (now observed live);
a sub-agent's approval is an `interaction` frame stamped with the child's id.

Not covered by a scenario: a page restored alone after process death, the job
page of a sub-agent's own task, a nested sub-agent (spawned by a sub-agent; its
task is in its parent's tasks, so its page takes its status from its own
turns), a child that failed to load (`turns.failed`), a swarm reopened from
history (members from the result), ghost members, and the spawn-row fallback to
the task frame (the `agent_refs` update always came first).

Suite runs on the final tree: `AgentWorkTest`, `ApprovalTest`, `QuestionTest`,
`TurnTest`: 25 run, 1 ignored (`#aSwarmMemberCanBeStopped`, ticket 218), all
pass. `ChatTest`, `ToolTest`, `ModelTest`, `SearchTest`, `SessionsTest`: 28 run,
3 fail, all on the baseline list (`ModelTest#theContextRingShowsTheTurnsUsage`
210, `#compactingTheSessionOpensItsSummary` 201,
`ToolTest#aTurnsFileChangesListOpensBeforeAndAfter` 203: it now reaches the
Turn 0 screen and fails on the server's `turn_number` rename instead of on the
deleted `/transcript` read). `SessionListTest`, `SettingsTest`,
`ConnectionTest`: 17 run, the 4 baseline `SessionListTest` failures (207, 208).
A from-scratch compile prints the 21 warnings ticket 225 lists, none new.

### Review fixes

- R1 fixed: `SessionSocket` parks a sub-agent when its last observer leaves (still
  subscribed, state kept) and unsubscribes it 5 s later (`CLOSE_DELAY_MILLIS`, the
  connection's own delay) unless an observer comes back; a parked agent counts as
  subscribed for the reconnect's `agent_ids`, `reload` and older-page reads.
  `#aSubAgentOpensItsLivePage` leaves for the home screen for 1 s and checks for
  1.5 s after the return that the page never loses its content (with the delay set
  to 0 the step fails: "the page lost its content on return"), then reopens the page
  6 s after leaving it, through a fresh `subscribe`.
- R2 fixed: a swarm member's page takes neither the description nor the `task_id`
  of the `AgentSwarm` call: its title falls back to the swarm result's `item`, its
  task id to its agent id (equal on 2.8.1); the swarm roster does the same.
- R3 fixed: `SwarmRosters` derives a call's members again only when its item
  instance or its spawned tasks change and parses a swarm result once per item
  instance; the chat, the swarm page and the sub-agent page use it.
- R4 fixed: `ChatMessage` keeps only what a queued prompt holds (no `role`, no
  thinking or tool parts), its comment says so, `ChatEvents.kt` is now `Agents.kt`
  (agent id, spawning tool names, `AgentCallDisplay`), and `MANAGED_KIMI_PROVIDER`
  moved next to `ServerModel`.
- R5 fixed: the sub-agent page passes the child's tasks to `ConversationRows`, and
  its row cache keys on them too.
- R6 fixed: the job page of a sub-agent's task reads "ended · outcome unknown" when
  that agent's state no longer lists the task once its `turns` page is in, instead
  of waiting forever or keeping a stale "running". No scenario covers it.

Runs after the fixes: `AgentWorkTest`, `ApprovalTest`, `QuestionTest`, `TurnTest`:
25 run, all pass, 1 ignored. `ChatTest`, `ToolTest`, `SearchTest`, `SessionsTest`,
`ModelTest`: 28 run, the same 3 baseline failures (tickets 201, 203, 210).
