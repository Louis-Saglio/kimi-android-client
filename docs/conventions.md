# Code layout and conventions

How the app is built and the rules its code follows. The wire protocol itself is
in [server-api.md](server-api.md); this file says how the app uses it.

## Layout

Everything is in `app/src/main/java/fr/louissaglio/kimi/android/`:

- `data/network/` — HTTP and WebSocket plumbing shared by every repository.
- `data/chat/` — the session socket and its state, the chat's REST routes, the
  domain model of a conversation, and the pure parsers behind the tool rows.
- `data/sessions/` — the session list: REST, its own socket, the disk cache, the
  unread marks.
- `data/search/`, `data/attachments/`, `data/settings/` — message search, platform
  file I/O, the server URL and token and the app's preferences.
- `di/AppModule.kt` — Hilt bindings and the qualifiers `@ApplicationScope`,
  `@MainImmediateDispatcher` and `@DefaultDispatcher`.
- `navigation/KimiNavHost.kt` — the type-safe routes and the nav graph.
- `ui/<screen>/` — each screen's composable and ViewModel; chat building blocks
  are in `ui/chat/components/` (`internal`). `ui/common/` holds the shared
  loading/error/empty views (`StateViews.kt`), `Formatters.kt` and the custom icons:
  widen them rather than copying them.

## Data layer

- **REST.** `ApiClient` builds URLs, unwraps the `{code, msg, data}` envelope and
  maps 401, HTTP and I/O failures to `DataError`. Every REST call goes through
  it; a repository never builds an OkHttp `Request` itself. Cancelling the
  caller of a GET aborts its call (`execute()` alone would block until the read
  timeout); a POST is left to finish, since aborting a write could drop a prompt
  the server half-received.
- **Errors.** Repositories return `Result`, failing with the sealed `DataError`;
  ViewModels turn it into text with `toUserMessage()`. A server condition a
  screen branches on is a typed `DataError` made in the data layer
  (`SessionNotFound`, `SearchDisabled`, `NoReply`), never a code or message read
  in a ViewModel. `DataError.Api` carries the envelope's `details` for 40931.
- **Tolerant parsing.** A parse that tolerates malformed wire input goes through
  `parseOrNull` (`data/ParseOrNull.kt`), which catches only the parsers' own
  failures: an `Error`, a cancellation or a mapper bug must crash, not turn into
  a silently dropped frame. Use it instead of `runCatching` in new code and in
  code you touch. A dropped WebSocket frame is logged with `Log.w`.
- **Sockets.** Both WebSockets run a `SocketStallWatchdog` from the moment the
  socket opens: 30 s of inbound silence (three of the server's 10 s pings) fails
  the connection like a drop, so a stalled socket reconnects like a dropped one.
  Both answer the server's `{"type":"ping"}` with `{"type":"pong"}`.
- **Dispatchers.** A ViewModel or chat collaborator that moves CPU work off the
  main thread takes the injected `@DefaultDispatcher`; blocking I/O runs on
  `Dispatchers.IO`. Work
  that must outlive a screen (socket connections, preference writes, the
  composer's picks) runs on `@ApplicationScope`.
- **Platform files.** `AttachmentStore` owns content-resolver reads (capped at
  `MAX_PICK_BYTES`, 256 MiB), cache writes and FileProvider URIs. Composables
  never touch `ContentResolver` or `File`.

`ChatRepository` is the chat's facade and error boundary. It delegates to
`ChatApi` (prompts, turn control, interactions, compaction, files),
`FileHistoryApi`, `PromptQueueApi`, `ModelsRepository`, `SessionProfileWriter`
(the composer's picks) and `SessionSocket`, and records successful sends in `SessionActivityStore`. New chat
routes go into one of those collaborators, not into the facade.

## The session socket

`SessionSocket` (`data/chat/`) is the session WebSocket and the state its frames
keep, modelled on the server's web client.

- **One connection per session**, shared by every screen that collects
  `observe(settings, sessionId, agentId)`. The first collector opens it on the
  application scope and it closes 5 s after the last one leaves, so moving
  between a session's screens costs no reconnect. `hold` keeps the connection
  without receiving the state.
- **Subscriptions.** The connection sends one `subscribe` naming the main agent
  and every other agent being observed; a later observer of another agent adds
  it with a second `subscribe`. When an agent's last observer leaves it is
  parked, still subscribed with its state kept, and `unsubscribe` follows 5 s
  later unless an observer comes back.
- **Responses** are matched by `request_id`. Code 0 to the opening subscribe
  opens the session and resets the reconnect backoff; `40401` ends the
  connection for good with `SessionState.failure = DataError.SessionNotFound`,
  `40001` and `40930` with `DataError.Api` (the codes the web client also treats
  as final); any other code ends the attempt. A drop reconnects with backoff
  (1 s doubling to 30 s) and subscribes again; the state stays meanwhile.
- **`reload`** loads a failed conversation again (the Retry of the chat and of
  the sub-agent page): a new connection for the main agent, a new `subscribe`
  for another agent.
- **Release.** `ChatViewModel.onCleared` → `ChatRepository.releaseSession` →
  `SessionSocket.release`: the state of the 5 most recently left sessions is
  kept, so a recent session's ended task still shows on its job screen; older
  ones are dropped whole, and one still held is dropped once let go.

### Session state

`SessionState` (`data/chat/SessionState.kt`) holds the connection status, the
failure, the pending approvals and questions, the session object of the last
global `session` frame about this session, and one `AgentState` per agent.

- **Interactions.** An `interaction` frame `pending` upserts its card in place
  (a re-sent request neither doubles nor moves), `ended` removes it
  (`ChatMessageMapper.toInteraction`). After each accepted `subscribe` the
  server re-sends the pending interactions before any other frame; the cards the
  batch does not name close. A `pending` frame of an id already ended is
  dropped. Cards close on the `ended` frame, never on the answer's POST response.
- **Agents.** An `AgentState` holds the agent's `Conversation`, its load failure
  (`turns.failed`, an undecodable `turns` frame, or a 40401 on an older page;
  kept until the next page so a screen opened later shows it), the `agent` frame
  as `AgentStatus`, the `context` fill (only with a positive limit: never a 0/0
  ring), the `todo` list, the tasks by id and `loadingOlder`.
- **Conversation.** The frames (`ConversationDtos.kt` → `ConversationMapper` →
  `ConversationFrame`) are applied by the pure `Conversation?.apply`
  (`Conversation.kt`) following the client rules of server-api.md →
  Conversation. Frames before the agent's first `turns` page are dropped. A
  `turns` page keeps the older held turns it joins by its first `turn_id`: the
  protocol doc says to discard them, the web client keeps them, and so does the
  app, since a phone resubscribes every time it comes back to the foreground.
  `apply` keeps the instance of every item a frame does not touch; row and
  roster caches rely on it.
- **Tasks.** `task` replaces one task; `task.list` lists the running tasks and
  drops the running ones it no longer names (they ended unseen); ended tasks
  stay. A task control's code-0 reply records its task before the call returns.
- **Events.** `notice` frames and the completed compaction item an
  `item.ended` frame brings are replay-less flows (`observeNotices`,
  `observeCompactions`): a page never emits a compaction event, and a failed
  compaction emits none.

### Tasks over the socket

There is no REST task API: task state and controls ride the session socket,
exposed through `ChatRepository`.

- `sendTaskControl` sends `task.stop` or `task.background`. A non-zero code
  fails with `DataError.Api`, no connection or a dropped one with
  `DataError.Network`, no reply within 15 s with `DataError.NoReply`.
- `watchTaskOutput` sends `task.watch` (`since_offset`, `tail_bytes`); every
  `task.output` frame is a `TaskOutputChunk` on a replay-less per-session flow
  (`observeTaskOutput`), which a watcher must collect BEFORE sending the watch.
  `unwatchTaskOutput` is fire-and-forget.
- A watch dies with its connection: `observeSocketConnection` is the open
  connection's id, and a new id tells a watcher to watch again.

## The chat

### Data flow

There is no REST read of the latest conversation. `ChatViewModel` collects
`ChatRepository.observeSession` while the screen is started; the `turns` frame
after each `subscribe` is both the cold open and the resume, and the session's
state stays in memory until the chat is left, so a chat back from the
background shows its last state until the new page lands. No conversation is
persisted: a cold open shows the loading state until the `turns` frame.

The ViewModel applies only what changed between two `SessionState`s and feeds
the collaborators below. `ConversationRows` (`ui/chat/`) computes the `ChatItem`
rows off the main thread (`@DefaultDispatcher`), at most every 100 ms while
frames arrive (`throttleLatest`: the first state at once, then the latest),
since every published list costs a Markdown parse per visible bubble. It reuses
the row of a `tool_call` whose item instance did not change; row keys are item
ids. The sub-agent and swarm pages throttle the same way.

- **Echoes and the prompt queue.** A prompt shows as an echo until an item
  carries its id in `prompt_ids`. The ViewModel adds echoes for the prompts it
  sent and for those `GET .../prompts` lists; the list is read at each start,
  after a `queued` answer, when a queued prompt starts and when a turn ends with
  no turn after it, since queue changes are not pushed. Queued echoes read
  "Queued #N" by their position in that list. An echo the list no longer holds
  and the conversation does not carry was withdrawn, and goes. A queued bubble's
  Cancel calls `ChatRepository.withdrawQueuedPrompt` (`prompts/{id}:abort`): no
  frame follows, so the ViewModel drops the echo itself, and `40402` (started or
  withdrawn elsewhere) counts as done.
- **Steers.** A steer's echo shows at once, marked waiting until the server
  inserts it (it waits for a running tool call to end), and the composer lets go
  of its text. The conversation carrying its prompt id settles it, whatever the
  request answers; a failure before that removes the echo and puts the text back
  unless the user typed something else.
- **Working state.** `ChatViewModel.refreshTurnState` reads it from the
  conversation: the chat works while its last turn runs, while that turn ended
  with `continuation:"turn"` (the next turn starts at once, and the `agent`
  frame reads idle in between), while a continue waits for its turn and while a
  sent prompt waits for its turn. It also reads the running turn's `retry` and
  its last running `tool_call`.
- **Activity line.** `UiState.activityStatus` is computed: null unless the chat
  works or the `agent` frame says running, then "Waiting for approval", "Waiting
  for your answer", "Retrying…", "Running X…", "Thinking…", or "Working in
  background…" for a busy agent while the chat does not work.
  `ActivityStatusLine` renders it above the composer with an elapsed time that
  ticks only while a status shows.
- **Compaction.** A compaction is a `system` item whose row is the done divider,
  which opens the summary. A failed one (`outcome:"failed"`, an `error`
  object where a tool call's `error` is text) is no divider, since the context
  did not change: its row says "Context compaction failed" ("Auto-compaction
  failed" when the user did not ask for it) over the error's message, and has
  no summary. While the main agent's `agent` frame says `compacting`, the
  ViewModel appends a pending divider after the rows. A compaction that
  completes while the chat is open shows the "Context compacted" snackbar; a
  `compaction.cancelled` notice shows as a snackbar, not as the notice banner.
- **Skills.** A `user_message` that activated skills shows them as
  `/skill:<name>` ahead of its text, as the web client does: the server strips
  the skill's instructions from the text.
- **Session object and worktree.** The top bar's title and root come from
  `GET /api/v1/sessions/{id}` at each start and after a reconnect, one read at
  a time (a newer one cancels the older). The worktree comes from that read and
  from the session socket's `session` frames: a frame or a worktree action's
  answer that arrives while the read is out wins over its answer, and a frame
  retained from before a restart is not shown. A chat opened from a Worktree create starts with the setup
  running (`Chat.preparingWorktree`), so a send before the first read is known
  to be held.
- **Worktree setup.** While it runs, the top bar says "Preparing the
  worktree…" and the activity line "Waiting for the worktree…" until a turn
  starts; once ready, the top bar shows "Worktree · <branch>"; a failed or
  stopped setup says so there. `WorktreeSetupCard`, above the composer, shows
  the running step with Stop setup, and for a failed or stopped setup why
  (failure kind, step, the last lines of git's output), that a held prompt
  waits, and Retry and Continue in the project folder. `onWorktreeAction`
  posts one action at a time (`SessionsRepository.actOnWorktree`); its answer
  counts as a session update like a frame, so it shows unless a frame came
  while it was out, and a stale session read does not override it. A held
  prompt does not count as working while the setup is failed or stopped; it
  runs once Retry reaches `ready` or Continue makes the session `local`. The
  server holds a prompt sent meanwhile on the session, not in its
  queue: `held_prompt` gives it its bubble (keyed by prompt id, so a chat
  opened after the send shows it once); the queue read keeps that echo while
  the setup holds prompts or `held_prompt` names it, and runs again when the
  held prompt goes or the setup stops running. While the worktree holds
  prompts, a send never steers (a steer would skip the hold and run in the
  project directory): it goes to the prompt route, the composer offers Send,
  not Steer, and the server's `40943` refusal shows with the draft kept. A
  held prompt with a `failure` is reported once and its text returns to an
  empty composer.
- **Older turns.** When the list nears its top, `ChatRepository.loadOlderTurns`
  has `SessionSocket.loadOlder` read the 20 turns before the first held one
  (`GET .../agents/{agent_id}/turns?before_ordinal=`), one read at a time, and
  prepend them (`Conversation.withOlder`). A page read while a `turns` frame
  arrived is dropped. A failed read leaves the turns as they are and the next
  approach of the top retries, except 40401, which becomes the agent's load
  failure.

### Sending

- A send is built once (`ChatRepository.newPrompt` → `PromptRequest`, with its
  `prompt_id`) and kept until it succeeds: sending the same draft again (the
  snackbar's Retry) reposts the same request on the same route, which the server
  answers with the first acceptance. An edited text or attachment list builds a
  new one.
- `SendFailureRecovery` keeps the draft and never resubmits by itself. 40927
  (the id was used by another request) shows without Retry and drops the kept
  request. 40931 `SESSION_OCCUPIED` names the lock holder from the envelope's
  `details.holder.clientDisplayName` (else the server message) and offers the
  takeover (`sessions/{id}:takeover`) only on a second consecutive 40931. 40932
  `SESSION_STALE` posts `:reload` and asks the user to retry.
- A prompt or steer carries its id and content only. It is posted once the
  picks made before it are applied (`SessionProfileWriter.awaitWrites`), so it
  runs with them.

### Model, effort, permission mode and swarm mode

`SessionPicks` owns the composer's selectors. A pick is written to the session's
main agent when it is made (`POST …/profile {"agent_config":{…}}`, one field per
write), as the web client does, and every client sees it at once; the prompt body
carries none of them. The `agent` frame is the source of truth for all four
settings; nothing is stored on the device.

- **Writes.** `SessionProfileWriter` runs each write on the application scope, so
  a pick made just before leaving the chat lands. A session's writes go out one
  at a time in the order they were made (one fair mutex per session), and a send
  waits for the writes made before it. `SessionPicks.write` launches undispatched,
  so the write is queued before the pick returns.
- **Shown value.** A pick shows at once. While writes of a setting are
  unanswered, the `agent` frame's value for that setting is not shown, since it
  can predate the write; the other settings still follow the frame. A success
  keeps the pick shown (its frame can come before or after the answer). A failure
  shows "Could not change the …" (`Effect.PickFailed`) and, once no other write
  of that setting is out, returns the selector to the frame's last value. A pick
  made while a turn runs does not change that turn's model: it applies from the
  next turn.
- **Effort on a model switch.** The server keeps the session's `thinking` across
  a model switch, even when the new model does not list it (`off` included), and
  the chip shows the model's default effort for an effort the model does not list
  (`UiState.effectiveEffort`). So a switch to a model whose `support_efforts` do
  not include the session's effort writes the model's `default_effort` in the same
  write (`{"model":…,"thinking":…}`); an effort the new model lists is kept. A
  switch to a model without efforts writes the model alone (the server sets `off`).
- **Missing model.** A frame without `model` shows the server's default model on
  the chip. When `missing_model` names the alias (it left the server's config),
  the server refuses prompts until a model is written: the next send first writes
  the default model (`bindDefaultIfModelMissing`), and the send waits for it.
- **Switch gates.** `onModelPicked`/`onEffortPicked` consult the two cloud
  client configs fetched with the model data (`model_switch_confirm`,
  `effort_switch_confirm`; `SwitchConfirm.firstMatch` over `SessionAge`). A
  match raises a Continue/Cancel dialog (`UiState.pendingModelSwitch`,
  `pendingEffortSwitch`); only Continue commits. No config, an unknown alias, a
  working chat or the same value commits at once. The effort sheet shows the
  effort's description for the managed Kimi provider's models only.

### Feature collaborators

A cohesive chat feature is an `internal` class in `ui/chat/` owned by
`ChatViewModel`: `ChatAttachments`, `QuestionWizard`, `ApprovalQueue`,
`SessionPicks`, `SendFailureRecovery`, `JobsStore`. They are logic holders, not
second state sources: the screen's `UiState` and `Effect` stay in the ViewModel,
intents arrive as calls (one-line delegates keep the screen-facing API), and
updates go back through constructor callbacks (a state transform, an effect
sink, a scope provider). They are fed from the session state:
`ApprovalQueue.onPending` and `QuestionWizard.onPending` take the pending lists
(the wizard keeps the drafts of a question still pending), `JobsStore.onTasks`
the main agent's tasks, `SessionPicks` the `agent` frame. A new chat feature
starts as a collaborator rather than landing in `ChatViewModel`.

Approvals and questions are answered through `.../interactions/{id}`
(`ChatApi.postApprovalDecision`, `answerQuestion`, `dismissQuestion`).

### Background jobs

- `JobsStore` backs the composer's jobs pill and sheet from the main agent's
  tasks: no polling, no REST. `TaskState.toBackgroundJob()` keeps only
  background (`detached`) shell and sub-agent tasks; `other` tasks (a background
  question has its card) and foreground tasks (their tool call is their UI) are
  no jobs. The pill stays while the session has any job, finished ones included,
  unlike the web client's dock: the sheet is the job history and the pill its
  only entry point.
- Stop and Stop all send `task.stop` with no optimistic change: the ended state
  turns the row Cancelled; a failure snackbars and changes nothing. Stop all
  leaves the running turn alone.
- `TodoJobsDock` bundles the todo and jobs pills and their sheets. The chat
  mounts it above the composer, the sub-agent page as its bottom bar without
  the stop actions.
- **Job screen** (`JobDetailViewModel`). For a main-agent task it reads the
  socket's task record (`observeTask`), holds the session while started and
  stops with `task.stop`. Its output streams with `task.watch`: one watch per
  open connection (`tail_bytes` 32 KiB; once output is held, `since_offset` at
  its UTF-8 byte end, so a reconnect or a stop/start neither loses nor duplicates
  bytes). A watch that times out while its connection stays open is re-sent at
  once, at most 3 times per connection. ON_STOP sends `task.unwatch`. An ended
  task unwatches once its final tail is in. A watch error (`40406`, `50003`)
  stops watching for good and shows above the output, which falls back to the
  task's `result_summary` or `error`.
- `TaskOutputTail` assembles chunks by BYTE offset, never `String.length`: a
  chunk ending at or before the held end is a duplicate, a straddling one keeps
  its new bytes, a later one opens a segment behind a `[… N bytes missing …]`
  marker, and at most 64 KiB is kept (oldest bytes cut on a character
  boundary).
- For a sub-agent's task (`JobDetail.ownerAgentId`) the screen observes that
  agent while started and shows the status without output or Stop. A task the
  agent's state does not list once its page is in ended while nobody was
  subscribed (`task.list` lists running tasks only): it reads "ended · outcome
  unknown".

### Tool rows and detail screens

A `tool_call` item's raw `input` rides `Item.ToolCall` to
`ChatItem.ToolActivity.args`; its `output` is text, any other JSON value
pretty-printed (`ChatMessageMapper.formatDetail`); its `display`, `media` and
`agent_refs` map to `ToolDisplay`, `ToolMedia` and `AgentRef`
(`ConversationMapper`). The renderings derived from the payload are pure
functions in `data/chat/`:

- `ToolPayloads` parses a known tool's arguments into a typed `ToolPayload`;
  `ToolPreview` gives the collapsed row's preview; `ToolDetailFields` the
  generic key/value table of the expanded row. A tool without a payload (an
  unknown or MCP tool) gets the generic table on purpose.
- Output parsers lift what the tools print into chips and captions:
  `ReadOutputs`, `BashOutputs`, `GlobOutputs`, `FetchUrlOutputs`,
  `GrepResultParser` (per `output_mode`), `AgentResults.kt` (an `Agent` result's
  `resume_hint:`/`next_step:` blocks) and `SwarmResultParser`. A text that does
  not match the parser's grammar renders verbatim.
- `EditDiffs` builds the unified line diff of an Edit call (java-diff-utils).

Edit, Read and Write rows never expand inline: they open a detail screen. A
large payload reaches it through `ToolContentStore` (a process-lifetime
`@Singleton`): the row's callback `put`s the payload and the output under the
tool call id and the screen `consume`s it on arrival; a miss (process death
with the screen on top) is the screen's missing-content state.
`CompactionSummaryStore` is the same hand-off for a compaction divider's
summary. The turn file-changes screens (`TurnChanges`, `TurnFileContent`) stage
nothing: they read `FileHistoryApi`, by the turn's `turn_number` (the engine's
number, not its `ordinal`). The overflow menu's "Files changed" opens the last
held main turn that has a `turn_number`.

The `Agent` spawn row is display-driven (`display` kind `agent_call`). Its
child is the `agent_refs` `child` entry, else the child of the task whose
`parent_tool_call_id` is the call. A tap opens the sub-agent page; a background
spawn whose child is not known yet opens its task's job screen.

Images in tool results and user bubbles, on the chat and the sub-agent page,
load through `resolveImageBytes` (`ChatAttachments.kt`) and the process-lifetime `ImageBytesCache` (16 MiB LRU
keyed by server, session and file id), so a thumbnail coming back on screen or
the full-screen viewer costs no second download. A video is a chip, never
decoded.

## Sub-agents and swarms

A sub-agent page is the chat's data flow with another agent id.
`SubagentViewModel` collects `observeSession(settings, sessionId, subagentId)`
while started, which subscribes the child on the session's connection (and
opens it, for a page restored alone). The parked-agent delay keeps a page
stopped and started again (rotation, the home screen) showing its content at
once with its older pages. The child's conversation, todo list, tasks,
`loadingOlder` and `loadFailure` are its own `AgentState`; its rows come from
`ConversationRows` (its first `user_message`, of `system` origin, is its
prompt).

What the page reads from the main agent's state (`ui/chat/Subagents.kt`):

- its task, the latest sub-agent task per `child_agent_id`
  (`AgentState.childTasks`): status (`TaskState.subagentStatus`), description,
  `detached` and the `task.background` target. A child whose task this client
  never saw takes its status from its own last turn.
- its spawning call (`Conversation.spawnCallOf`, by `agent_refs`, else by the
  task's `parent_tool_call_id`): the sub-agent type, the continuation blocks
  and, for a swarm member, the swarm result.

"To background" shows while the sub-agent runs in the foreground with a known
task and sends `task.background`; the reply's `detached:true` hides it. A
finished sub-agent's "Next step" section pre-fills the chat composer with the
suggested `Agent(resume=…)` call, through a nav result on the chat entry's
`SavedStateHandle`.

`SwarmRosters` lists an `AgentSwarm` call's members from its `member`
`agent_refs` and the tasks it spawned, sorted by `swarm_index`, derived again
only when the call's item instance or those tasks change. A member's status is
its ended task, else the ended call's `<agent_swarm_result>`, else its running
task, else Queued (Cancelled once the call ended); result members that never
started are page-less ghost rows. `SwarmViewModel` observes the main agent
while started and holds each running member's agent until it ends, so a working
member's activity line is the last line of its latest reply
(`Conversation.lastReplyLine`). The approval and question cards name an asking
sub-agent by its task's description (`UiState.subagentNames`).

## Session list

- **Repository.** `SessionsRepository` is the REST facade: the v1 list
  (`before_id` cursor), the archived list, the grouped list
  (`view=by_workspace&group_page_size=5`, one unpaged request), a group's next
  page (`workspace_id` + `before_id`), create (in the project directory or in
  a new worktree), fork, archive, restore, delete, reload and takeover, the
  worktree actions, and the workspaces with their git branches.
- **Socket.** `SessionListSocket` is open while the list is visible and
  subscribes to nothing: it turns the global `session`, `config` and
  `invalidated` (kind `models`) frames into `SessionListEvent`s. The ViewModel
  inserts an added session at its `updated_at` position (never past the last
  row while older pages remain), replaces a loaded row from an update (ids it
  never loaded are ignored), removes an archived or deleted one, and turns
  `ConfigInvalidated` into a `ModelsRepository` cache invalidation. Row changes
  made while a load is in flight are replayed on its page, so a page built
  before a frame cannot undo it.
- **No self-refresh.** The list refreshes on pull-to-refresh, the error state's
  Retry, the first load when the cache is empty, a socket reconnect (once,
  silently: the server does not replay the gap), and the archived screen's
  nav result after a restore (the list's socket is closed meanwhile and a fresh
  collection's first connect emits no `Reconnected`). ON_START with rows on
  screen only re-opens the socket and applies `SessionActivityStore`'s bumps
  for the sessions the user sent prompts to.
- **Cache.** `SessionListCache` keeps the last-known flat list as one JSON file
  per server (`filesDir/session-list-cache/`, named by the SHA-256 of the base
  URL), so a cold start renders before any network traffic; a corrupt file is
  deleted. The ViewModel is its only writer: one debounced (500 ms) collection
  of its state, keyed by the server the rows came from.
- **Server change.** The ViewModel follows `SettingsRepository.serverUrl`: on a
  change it drops the rows and every load in flight, loads the new server's
  cache, reloads and collects that server's unread marks.
- **Unread dot.** `UnreadSessionsStore` keeps the marks on the device, per
  server: the server has no unread concept. A row is marked when the list's
  socket saw its turn running and then saw it complete; opening the chat clears
  it.
- **Lagging index.** The server's session index can leave a new workspace's
  sessions out of its list for up to a minute. A page that lacks a session the
  list inserted in the last 90 s keeps its row (`RecentlyAddedSessions`), then
  checks it with `SessionsRepository.findUnarchivedSession` and drops it if it
  is gone.
- **Grouped view.** The flat/grouped choice persists in `SettingsRepository`.
  Socket patches, inserts and removals are mode-aware: rows patch in place
  inside their group, groups never reorder, and a session of a workspace no
  group holds gets a new group at its sorted place. A group with fewer rows than
  its `total` pages the rest five at a time; once more than the first page
  shows, it also offers show less. Folding is in memory only
  (`UiState.foldedGroupIds`). `workspaceLabelsFor` turns cwds into labels,
  prepending parent segments while two cwds would read the same.
- **New session.** The dialog's directory field offers the server's workspaces.
  When the field names a known workspace's root, `SessionListViewModel` reads
  its branches (`SessionsRepository.listGitBranches`); for a git repository the
  dialog offers Environment Local (the default) or Worktree, and for Worktree a
  source branch (default the repository's current branch); for a directory
  that is not one it says "The current project is not a Git repository." A
  directory the server has no workspace for offers nothing, and a failed read
  is tried again at the next edit naming that workspace. Create opens the chat
  at once in every case.
- A fork inherits its source's `updated_at`, so it lands next to its source; a
  created session lands at the top. A delete is final, and a 40401 answer drops
  the row like a success.
- **Delete with the worktree.** For a session with a worktree directory
  (`SessionWorktree.hasDirectory`: a `path`, and the setup not given up for the
  project folder), the delete confirmation offers "Also remove its worktree"
  (on) and "Also delete branch <name>" (off, and disabled while the worktree
  stays, since the server deletes the branch only with it), and the request
  carries both (`WorktreeCleanup`). Another session gets `{}`. When the answer
  is not what was asked (`kept_in_use`, `failed`, a branch kept), a long
  snackbar says so (`Effect.WorktreeNotRemoved`); the row goes in every case.

## Search

`SearchApi` posts `/api/v1/search` (`page_size` 20) and passes the opaque
`page_token` back verbatim; a `container.session_id` scopes the search to one
session. The keyset token pins the index generation, so there is no client-side
dedup; a 40001 on a paged request restarts from page one, keeping the loaded
rows on screen until the new page replaces them. A new query cancels the page
loads in flight. `index_state.stale`/`degraded` become the screen's stale-index
banner. A server with global search off answers a 50001 whose message starts
`global search is disabled`; `SearchApi` maps exactly that (code and prefix) to
`DataError.SearchDisabled`, which the screen shows as a terminal explanation
with no Retry. There is no probe: the entry points always show.

## Tests

There are no unit tests and no simulated server. The only suite is
`app/src/androidTest/.../e2e`: end-to-end scenarios that drive the real app on
an emulator against a real Kimi Code server (the bench, `e2e/`) whose model is
Moonshot's scripted fake model. [AGENTS.md](../AGENTS.md) says how to run it;
[e2e-coverage.md](e2e-coverage.md) maps the scenarios. Its rules:

- A scenario is a user story: the steps it is about go through the UI only
  (taps, typing), and it asserts on what the screen shows or on what the model
  received (`Bench.requestStates`). It never reaches into ViewModels or
  repositories.
- Its starting point is set up the short way: server state (sessions, their
  history, other clients' prompts, workspaces) through the bench
  (`Bench.createSession`, `Bench.sendPrompt`, `Bench.createDirectory`), and the
  screen through the app's own links (`App.openSession`, `kimi-code://…`). Only
  the scenario about a flow (creating a session from the list…) taps through it.
- The app behaves as for a user: what another client changed shows only where
  the app would notice it (socket events, pull to refresh), so a scenario
  refreshes like a user would rather than expecting a magic update.
- Each scenario scripts the model for its own prompt, keyed by the test's
  unique `marker` in the prompt text (the bench routes a model request by the
  latest prompt of its conversation), and uses its own session. Scenarios
  never depend on one another's order or leftovers.
- A failed scenario dumps the screen's semantics tree to logcat (tag `E2E`, in
  the run report's `logcat.txt`): read it before guessing.
- Wait on what the screen shows (`waitForText`, `waitForDescription`) or on the
  bench (`Bench.awaitHold`), never on a fixed sleep. Stopping points in a reply
  are bench holds (`Model.hold`), not timing.
- Select by semantics first (text, content description); a test tag only where
  no user-visible semantics identifies the node, as an `internal const` shared
  with production, never a duplicated literal.
- A ticket's acceptance criteria are scenarios: a feature is done when its
  scenarios pass against the server version in `e2e/versions.env`.
