# Conversation store: design for the move to server 2.8

This is a plan, not a description of the code: tickets 198, 199 and 202 build
it. When they are done, what is still true here moves into
`docs/conventions.md` and this file is deleted.

## Why a new design

The chat was built on the 2.5 transcript protocol, which had two sources for
the same conversation: a REST read when the chat opens and an op stream
afterwards. Most of the chat's core exists to reconcile them:

- `TranscriptColdStart`, `SeedGuard`, the resume watermarks and the resume
  check decide which source is newer;
- `ChatTimeline` keeps "committed" and "live" rows apart and heals one from
  the other, and every turn end refetches the history;
- `SubagentStreamStore` does all of it again for each sub-agent, and adds a
  protocol of its own (one feeder at a time, keep-alive collection, page
  counts) because the socket is a flow that only one screen may collect.

Server 2.6 removed the cause. An agent's conversation is one list of turns
holding items, the `turns` frame delivers it after every subscribe, and each
later frame says how to change it (`docs/server-api.md` → Conversation → Live
conversation frames). A sub-agent is an agent like the main one. Porting the
new frames onto the old events would keep all the reconciling code alive for
nothing, so the core is rebuilt instead.

The server's own web client (2.8.1 bundle) is the model: one reducer
`(conversation, frame) → conversation` over `{turns, hasMore}`, one entry per
session and agent that counts its holders and subscribes the agent while it
has any, rows computed from the turns, and notifications batched every 50 ms.

## The design in five rules

### 1. The data layer holds state; frames are applied to it

`data/chat` keeps, for each agent of an open session, what the server keeps:

| State | Fed by | Rule |
| --- | --- | --- |
| Conversation: `turns`, `hasMore` | `turns`, `turn.*`, `item.*`, `turns.removed`, older REST pages | the client rules of the doc, one pure function |
| Agent status: running, compacting, model, effort, permission and swarm mode | `agent` | latest frame wins |
| Context fill | `context` | latest frame wins |
| Todos | `todo` | latest frame wins |
| Tasks | `task.list`, `task`, command replies | as today (`SessionSocket` already keeps them) |

and for the session: the pending interactions (`interaction` frames) and the
connection status. `notice` is an event. `turns.failed` is kept as the agent's
load error until the next `turns` page, as the web client keeps it: a screen
opened after it must still show the failure rather than wait forever.

The conversation types (`Conversation`, `Turn`, `Item` with one subtype per
item type) are domain types: DTOs stop at the socket, as today. The reducer is
a pure function with no Android or coroutine dependency.

Details the reducer must get right (each is what the web client does):

- Frames that arrive before the agent's first `turns` page are dropped: the
  page holds their effect.
- `turn.started` and `turn.ended` replace the header of a held turn and keep
  its items; a turn that is not held is inserted at its `ordinal`. Every
  other frame for a turn that is not held is ignored.
- A `turns` frame replaces the conversation from its first turn on. Turns
  older than that stay when that first turn is already held, matched by
  `turn_id`, which is never reused; otherwise everything is replaced. This is
  also the rule after a reconnect. The doc's Reconnecting section says to
  discard every local turn; the web client keeps the older pages it can join
  this way, and so does the app: a phone reconnects every time the app comes
  back to the foreground, and the reader must not lose their place.
- `turn.updated` writes `step` by index and replaces `retry`, so a frame
  without `retry` clears it.
- `item.delta` appends to a text field only.
- A streamed reply can end with `item.removed` or stay as an ended item with
  the text so far; both are plain applications of the rules.

### 2. One connection per open session, shared by its screens

Today the socket belongs to whoever collects it. In the new design a singleton
in `data/chat` owns one connection per session and every screen of that
session (chat, sub-agent page, swarm page, job page) observes its state.
Observing is holding:

- the connection opens with the first observer and closes a few seconds after
  the last one leaves, so going from the chat to a page and back costs no
  reconnect;
- the main agent is always subscribed; a child is added to the subscription
  while something observes it and removed (`unsubscribe` with its id) after;
- a restored sub-agent page works alone: observing its agent opens the
  connection.

This replaces the socket gate, `chatCollectionStarted`/`Stopped`, the
keep-alive collection and the page counts. State is replayed to a late
observer, which events could not do. The job, swarm and sub-agent pages hold
the connection while they are started, which keeps their task controls working
before they observe an agent of their own.

The state of a session stays in memory until the chat is left (today's
`release`), so a chat coming back from the background shows its last state
until the new `turns` frame replaces it.

### 3. Rows are computed, never patched

`ui/chat` gets one pure function from a `Conversation` to the list of
`ChatItem` rows, used by the chat and by the sub-agent page. It replaces
`ChatTimeline`. There is no live tail, no healing and no refetch at the end of
a turn: a turn that ended is the same turn with `status:"ended"`.

- Row keys are `item_id`s, which are stable while an item streams.
- The existing enrichment is reused (`ToolPreview`, `ToolPayload`,
  `ToolDetailFields`, `EditDiffs`, `ToolMedia`, the todo display). An item
  that did not change must not be enriched again: cache by item instance.
- What the ViewModel derives today from events comes from the same
  conversation: a turn is running when the last turn is; the retry line is
  that turn's `retry`; the running tool is its executing `tool_call` (with
  its own `started_at`); the footer of a turn that stopped early is its
  `outcome` and `end_reason`.
- Rows that are not in the conversation yet belong to the ViewModel: a sent
  prompt shows as an echo until an item carries its id in `prompt_ids`, a
  queued prompt until then too. They are appended to the computed rows, not
  written into the conversation.
- Streaming must not recompose per token (ticket 065's requirement: every
  published list costs a Markdown parse). Compute the rows off the main
  thread from the latest state, at most once per 100 ms while frames arrive.
  This is one operator on a flow and replaces `DeltaCoalescer`.

### 4. Feature logic keeps its collaborators

`ChatViewModel` keeps one `UiState` and its collaborators (`SessionPicks`,
`ApprovalQueue`, `QuestionWizard`, `JobsStore`, `ChatAttachments`,
`SendFailureRecovery`). They are fed from the state above instead of from
events: a change of the agent status calls the same `onServerModel`, a change
of the pending interactions updates the two queues. Their guards (an unsent
pick wins over the server's report) stay as they are.

### 5. A sub-agent page is the chat's flow with another agent id

The page observes its agent: its conversation, status, todos and tasks come
from the store, its rows from the same function. What `SubagentStreamStore`
assembles from several sources is read where the server puts it:

| Need | Source |
| --- | --- |
| A spawn's child, task, position in a swarm | the `tool_call` item's `agent_refs` |
| A child's status, description, model, background flag | the main agent's `task` frames (`child_agent_id`, `parent_tool_call_id`, `swarm_index`) |
| The sub-agent type and prompt | the spawning call's `input` |
| A finished swarm's members | the `AgentSwarm` result, as today |

`SubagentStreamStore` is deleted, not ported.

## What each ticket does with it

- **198** (done) builds the connection (`SessionSocket`), the state
  (`SessionState`, `AgentState`) and the reducer (`Conversation?.apply`) for
  any agent id, the row function (`ConversationRows`), and moves the main chat
  onto them. It deletes `TranscriptFold`, `TranscriptOpsDtos`, the store's
  keep-alive collection and the chat's use of `TranscriptColdStart`,
  `SeedGuard`, `DeltaCoalescer`, `HistoryPager` and `ChatTimeline`. Those five
  stay in the tree for the sub-agent page only, which receives nothing until
  202.
- **199** (done) adds "load the page before the first held turn" to the state
  (`SessionSocket.loadOlder`, `Conversation.withOlder`, `AgentState.loadingOlder`:
  one read at a time, prepended, dropped if a `turns` frame arrived meanwhile),
  hooks the chat's scroll-to-top to it and deletes the `/messages` read. The
  sub-agent page calls the same function with the child's id in 202.
- **200**, **201**, **205** and **210** are small changes to the state or to
  the row function.
- **202** moves the sub-agent, swarm and job pages onto the store and deletes
  `SubagentStreamStore`, `ChatTimeline`, `DeltaCoalescer`, `HistoryPager`,
  `SeedGuard` and `TranscriptColdStart`.

## Not in this design

- The session-list socket stays a second connection (ticket 208).
- No local persistence of conversations: a cold open shows the loading state
  until the `turns` frame.
- REST commands (send, steer, cancel, approve) keep going through `ChatApi`.
