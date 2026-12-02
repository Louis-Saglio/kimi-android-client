# Layout & conventions

- `data/network/` — `ApiClient` is the shared HTTP scaffold (URL building,
  401/HTTP/IO → `DataError`, envelope unwrap). Every REST call goes through it;
  never hand-roll `Request.Builder` in a repository. Cancelling the caller of a GET
  aborts its OkHttp call (ticket 185 — `execute()` alone blocks until the response or
  the read timeout, so a cancelled read would still hold its parent); a POST is left
  to finish, since aborting a write mid-flight could drop a prompt the server
  half-received. `SocketStallWatchdog` is the shared stalled-socket detection
  both WebSockets run: one instance per connection, armed at socket open; 30 s of
  inbound silence (three of the server's 10 s pings) unwinds the connection as an
  ordinary failure, so the reconnect loop treats a silently-stalled socket
  exactly like a dropped one.
- `data/chat/` — `ChatRepository` is a thin facade over `ChatApi` (REST verbs),
  `FileHistoryApi` (the turn file-history REST routes —
  `GET .../file-history/changes?turn_number=N` → domain `TurnFileChanges`/`FileChange`;
  `turn_number` is the turn header's engine number (`Turn.turnNumber`), not its
  `ordinal`, and `binary`/`oversize` rows have no comparable content;
  `GET .../file-history/content?turn_number=N&path=<p>&phase=start|end` → domain
  `FileContent?` — null when the file did not exist at that phase, the path
  URL-encoded as the query param),
  `SessionSocket` (the session WebSocket and the state it keeps, modelled on the
  server's web client: one connection per session,
  shared by every screen that collects `observe(settings, sessionId, agentId)`;
  the first collector opens it on the application scope and it closes 5 s after
  the last one leaves, so chat → page → chat costs no reconnect. Each connection
  answers every bare `{"type":"ping"}` with `{"type":"pong"}`, sends one flat
  `subscribe` (`request_id`, `session_id`, `agent_ids`: main plus every other
  agent being observed; a later observer of another agent adds it with a second
  `subscribe`; when its last observer leaves it is parked, still subscribed and
  its state kept, and `unsubscribe` follows 5 s later unless an observer comes
  back) and matches each
  `response` by `request_id`: code 0 opens the session (and resets the
  reconnect backoff), `40401` ends the connection for good with
  `SessionState.failure = DataError.SessionNotFound`, `40001` and `40930` the
  same way with `DataError.Api` (the web client's final codes), any other code
  ends the attempt; task-control replies go through the same place. A drop
  reconnects with backoff and subscribes again; the state stays meanwhile.
  `hold` keeps the connection without receiving the state (the job page of a
  main-agent task), and `reload` loads a failed conversation again (the chat's
  and the sub-agent page's Retry: a new connection for the main agent, a new
  `subscribe` for another).
  A `turns` frame that does not decode is a load failure, not a silent drop. The state is a `SessionState` (`data/chat/SessionState.kt`): the
  connection status, the pending approvals and questions (`interaction`
  frames: `pending` upserts in place, `ended` removes — `ChatMessageMapper.
  toInteraction`; after each accepted `subscribe` the cards the re-sent batch
  does not name close, and a `pending` frame of an id already ended is
  dropped) and one `AgentState` per agent: its `Conversation`, the
  `turns.failed` error, the `agent` frame (`AgentStatus`), the `context` fill
  (only with a positive limit), the `todo` list and the tasks by id (`task`
  replaces one, `task.list` lists the running ones and drops the running ones
  it no longer names; ended tasks stay). The conversation frames
  (`ConversationDtos.kt` → `ConversationMapper` → the domain
  `ConversationFrame`) are applied by the pure `Conversation?.apply` in
  `Conversation.kt`, by the client rules of docs/server-api.md → Conversation;
  frames before the agent's first `turns` page are dropped, a `turns` page keeps
  the older turns it joins by its first `turn_id` (the doc's Reconnecting
  section says to discard them; the web client keeps them, and so does the app:
  a phone reconnects every time it comes back to the foreground), and
  `turns.failed` is kept as the agent's `loadFailure` until the next page, so a
  screen opened after it shows the failure. `notice` frames are events (`observeNotices`), and so is a
  compaction item an `item.ended` frame brings (`observeCompactions`; a page never emits one). The state of left
  sessions is bounded by an LRU: `ChatViewModel.onCleared` →
  `ChatRepository.releaseSession` → `SessionSocket.release` keeps the 5 most
  recently left sessions, so a recent session's ended task still shows on its
  job screen, and drops older ones whole; one still held is dropped when its
  connection closes. The socket also sends
  the flat task controls (`sendTaskControl` — `task.stop`/`task.background`,
  `{type, request_id, session_id, agent_id, task_id}`): a code-0 reply's task is
  recorded before the call returns it, a non-zero code fails with
  `DataError.Api`, no connection or a dropped one fails with `DataError.Network`,
  and no reply in 15 s with `DataError.NoReply` ("The server did not answer"). `watchTask` sends `task.watch` (`since_offset?`,
  `tail_bytes?`), `unwatchTask` `task.unwatch` fire-and-forget, and every
  `task.output` frame is a `TaskOutputChunk` on a hot, replay-less per-session
  flow (`observeTaskOutput` — a watcher subscribes BEFORE sending the watch).
  `observeConnection` is the open connection's id: a watch dies with its
  connection, so a new id tells a watcher to watch again. Approvals and
  questions answer through `.../interactions/{interaction_id}`
  (`ChatApi.postApprovalDecision` maps an `ApprovalDecision` to
  `{"kind":"approval","decision":…}` plus `scope:"session"` or `feedback`;
  `answerQuestion`: `{"kind":"question","answers":{…}}`; `dismissQuestion`:
  `{"kind":"question","dismissed":true}`); the cards close on the `ended`
  frame, never on the POST response),
  `ModelsRepository` (models/config caches; catalog items map their optional
  `upgrade` retirement guidance — ticket 166 — and its `clientConfigs` fetches
  the two named cloud policies, `model_switch_confirm`/`effort_switch_confirm`,
  fresh per chat model-data load — tickets 167/170; `config(settings)` also maps
  the config `models` alias → upstream id map the switch rules match),
  `SessionPrefsStore` (per-session model/effort prefs — server-synced since
  ticket 107: the `agent` frame — `/status` and `agent.status.updated` before
  ticket 177 — writes the session's bound model/effort through to it, so the chip and the prompt send
  path — both store-fed — follow bindings made from any client; a pick made
  locally but not yet sent wins over server reports: `pickModel`/`pickEffort`
  store it with an "unsent" mark that the repository clears once a prompt
  carrying it is accepted, so the guard holds across visits of the chat
  (ticket 227). The store owns its writes: they run on the application scope,
  so a pick made just before leaving the chat lands, and reads and writes take
  one fair mutex, so a read sees every write made before it. A main-agent
  `model.not_configured` notice makes `SessionSocket` delete the stored model
  when it is the alias the notice names (`clearModel`, which also drops its
  unsent mark), so prompts fall back to the server default; `SessionPicks`
  drops it from the chip (ticket 213) — plus the ticket-141
  permission-mode pick, which is deliberately NOT server-synced: the server
  always reports a mode, so write-through would turn follow-the-server
  sessions into stamped ones; the stored pick wins over the report and
  self-heals via the per-prompt `permission_mode` stamp. The `agent` frame's
  `permission_mode` (ticket 177, after 165's live variant) follows the same
  guard for the chip — read-only, never written through; the ViewModel shows
  the stored pick on every start, ahead of the frame. The composer's swarm chip
  (ticket 174; icon-only since 185, like the permission chip — "Swarm mode" in the
  semantics; an M3 `IconToggleButton` since 185 (C7) — Checkbox role, 48 dp target,
  `secondaryContainer` fill for on — next to the model and permission selectors,
  which are borderless M3 `AssistChip`s — so the shared middle zone keeps its
  48 dp targets and the model chip room; the composer's Steer button runs 16 dp
  sides for the same budget) is NOT stored at all: `UiState.swarmMode` seeds from the
  subscribe's first `agent` frame and follows every later one unless an unsent
  toggle is in force (`pendingSwarmPick`, cleared by the send that carries it);
  `ChatApi.postPrompt` ALWAYS sends `swarm_mode` — true and false alike, since an
  omitted field leaves the server's mode unchanged — on sends and steers),
  `ChatMessageMapper` (the prompt queue's content and the `interaction` frame →
  domain, the approval card's summary and plan) and `ConversationMapper` (a
  `tool_call` item's `media[]` → `ToolMedia(fileId, kind)`, its `display` →
  `ToolDisplay`, its `agent_refs` → `AgentRef`; its `output` is text, any other
  JSON value pretty-printed by `ChatMessageMapper.formatDetail`). A tool call's
  raw `input` JsonObject rides `Item.ToolCall` to `ChatItem.ToolActivity.args`,
  and payload-derived display renderings live in
  `data/chat` helpers: `ToolPreview` for the row preview, `ToolDetailFields` for
  the expanded row's generic key/value args table, ticket 118, `ToolPayloads`
  for the typed per-tool payload parse (ticket 119 — `ToolPayload.Edit` first;
  ticket 120 adds `Read`/`Write`, the payload carrying the row chip derivations:
  Read's `lines a–b` range label, Write's line/byte counts; ticket 121 adds `Bash` —
  the first payload that re-skins the row's INLINE expansion (terminal detail block)
  instead of navigating away, the precedent for 122–125; ticket 122 adds
  `Glob`/`WebSearch`/`FetchUrl` — the read-only lookup payloads, also inline-expanding:
  the counted path list with its truncation chip, the markdown-rendered result, and
  the full-URL + note-caption + verbatim content layouts respectively; ticket 123
  adds `Grep` — the same inline expansion, its `/pattern/` preview and scope chip
  on the row, the filter knobs as chips and the result structured per
  `output_mode`; ticket 124 adds the scheduling/task-control payloads —
  `CronCreate` (inline expansion: the full prompt replaces the args table; the
  result is `key: value` prose on the wire, rendered verbatim — docs/server-api.md),
  `CronDelete` (lean, generic), `TaskOutput`/`TaskStop`/`WaitFor` (a carried
  `task_id` links the row to the job screen, the 096 background-Bash treatment) and
  `TaskList` (generic — a task-less `WaitFor` too). `CronList` has no payload: the
  call carries no args, so its row is name-keyed). Ticket 125 closes the 118–125
  arc with the meta tools (`Skill`, `ReadMediaFile`, `ExitPlanMode`, `CreateGoal`,
  `UpdateGoal`, `SetGoalBudget` — `GetGoal`/`EnterPlanMode` carry no payload by
  design): lean tuned rows, nothing navigates away, and the tuning splits exactly
  two ways — `ToolPreview` string keys where a string suffices (Skill's invocation
  preview, SetGoalBudget's "30 minutes" phrasing, CreateGoal's `objective`) and
  payload-read badges/chips on the row where structure is needed (ReadMediaFile's
  image glyph + `crop W×H` badge — the region parses all-or-nothing, so a
  half-specified one earns none —, UpdateGoal's colored status badge replacing the
  preview, ExitPlanMode's fixed "Plan ready for review" label + option-label chips
  above the generic args table). Ticket 135 adds `AgentSwarm` — the swarm call's
  `description` label plus its expected member total (the `items` /
  `resume_agent_ids` count), feeding the swarm card's aggregate. Ticket 157 adds
  the `Agent` spawn row — the one display-driven row (the item's
  `display`, kind `agent_call`, carries
  `agent_name`/`prompt`/`background`): the row titles itself "{agent_name}
  sub-agent", previews the prompt and badges a background spawn. Its link is
  structured: the child is `agent_refs[]`' `child` entry, else the child of the
  task whose `parent_tool_call_id` is the call (`ConversationRows.rows` takes the
  agent's tasks for that), and the task is that entry's `task_id`, else the
  call's own (null on a foreground call), else that task's. The tap opens the
  sub-agent page, foreground or background; a background spawn whose child is
  not known yet opens its task's job screen. `AgentResults` reads the `Agent`
  result's continuation blocks (`resume_hint:`, and a background stub's
  `next_step:`) verbatim, for the spawn row (via `enriched`) and the sub-agent
  page (from its spawning call): the finished sub-agent page (pinned above the dock) and a
  settled spawn row (under the row) show the shared "Next step" section, whose
  Continue pre-fills the chat composer with the hint's suggested
  `Agent(resume="agent-N", prompt="…")` call — from the page, riding a nav result
  on the chat entry's SavedStateHandle. Hint-less results render exactly as before.
  Anything still
  falling back to the plain generic table is by design (unknown/future/MCP tools). `ReadOutputs` (the
  Read output's trailing `<system>…</system>` status block lifted into the file
  screen's caption chip — end-anchored, tolerant fallback; `BashOutputs` does the
  same for the Bash output's `Command failed with exit code: N` trailer — ticket
  121's `exit N` chip; `GlobOutputs` lifts the Glob output's head truncation marker
  into the row's chip and counts the non-blank lines for the "N matches" header,
  `FetchUrlOutputs` lifts the FetchURL output's head note sentence into the row's
  caption — both verified against the 0.39.1 tool source, ticket 122;
  `GrepResultParser` (ticket 123) parses the Grep output per `output_mode` into a
  sealed result (per-file content groups / path list / count entries, the tool's
  notices lifted into captions) — any line failing the mode's grammar degrades
  the whole output to the verbatim block) and
  `EditDiffs` for the unified line-diff model (java-diff-utils Myers on the Edit
  call's old/new strings; rows plus the `+a −b` delta-type counts)), and
  `SessionActivityStore` (`data/sessions/` — process-lifetime
  record of successfully sent prompts/steers; the session list consumes it on
  return to bump those rows, ticket 086 — since ticket 112 no automatic refresh
  follows, so the bump itself is the visible update). New chat
  endpoints belong in a collaborator, not the facade. Background tasks (tickets
  092/179): there is no REST task API since server 2.5.0 — the session socket's
  task frames and controls (above) are the only channel, exposed through
  `ChatRepository.sendTaskControl` and `observeTask`; ticket 180's output
  stream through `watchTaskOutput`/`unwatchTaskOutput`/`observeTaskOutput`/
  `observeSocketConnection`. Domain: `TaskState`/`TaskOutcome`/`TaskControl` in
  `data/chat/Tasks.kt`; `TaskOutputChunk` and the pure `TaskOutputTail` (the
  bounded byte-offset assembly, below) in `data/chat/TaskOutput.kt`.
- `data/sessions/` — `SessionsRepository` (list/get/create/fork/archive/restore/delete REST
  facade; ticket 132 adds `listArchivedSessions` — the v1 list with
  `archived_only=true&exclude_empty=true` and the same `before_id` cursor, rows
  carrying the `archived_at` the live-list mapping drops), the
  `SessionListSocket` (open while the list is visible, it subscribes to nothing:
  it answers the server's pings and turns the global `session`, `config` and
  `invalidated` frames into `SessionListEvent`s. The ViewModel inserts a
  `created` or `restored` session at its `updated_at` position (not appended past
  the last row while older pages remain: the next page starts after it), replaces
  a loaded row in place from an `updated` frame (ids it never loaded are ignored),
  removes the row on `archived` or `deleted`, and turns `config` and `invalidated`
  kind `models` into a `ModelsRepository` cache invalidation, so the next
  models/config read refetches. Row changes made while a load is in flight are
  replayed on its page, so a page built before a frame cannot undo it. The unread
  dot marks a turn that the open socket saw running and then saw end), the 086
  `SessionActivityStore`, and `SessionListCache`
  (ticket 111): the last-known list as one JSON file per server under
  `filesDir/session-list-cache/` (file name = SHA-256 hex of the base URL), so a
  cold start renders before any network traffic. The session-list ViewModel owns
  both sides — a load per server URL, plus one debounced (~500 ms, IO) write-through
  collection covering every mutation path, keyed by the server the rows came from.
  It follows `SettingsRepository.serverUrl`: on a change it drops the rows and every
  load in flight, loads the new server's cache, reloads, and collects that server's
  unread marks. A corrupt file is deleted and treated
  as absent. The list never refreshes itself (ticket 112): ON_START with rows on
  screen only re-opens the socket — refresh is pull-to-refresh, the error state's
  Retry, the visible initial load when the cache is empty, one silent re-sync on
  socket reconnect, or the archived screen's nav-result flag after a restore
  (the list's socket is closed while the archived screen shows, so it misses
  that restore's `session` frame, and a fresh socket collection's first connect
  emits no Reconnected, only a drop within one collection does). The archived screen itself
  (ui/sessions, read-only rows + per-row Restore) mirrors the flat list's
  paging/footer/state idioms; tapping an archived row does nothing. `WorkspaceLabels` (ticket 114) is the pure cwd →
  disambiguated-label function (last path segment, parent segments prepended
  while another cwd labels the same); the flat rows' supporting lines consume it
  via `SessionListViewModel.UiState.workspaceLabels`, the 115 group headers reuse
  it. The grouped view itself (ticket 115) comes from
  `SessionsRepository.listSessionGroups`
  (`/api/v1/sessions?view=by_workspace&group_page_size=5`, one unpaged request,
  each group's sessions mapped like the flat list's, the group's root read from
  its sessions). A group holding fewer rows than its
  server-side `total` gets a show-more footer (ticket 116) paging the rest of the
  workspace through the v1 list (`workspace_id` + `before_id`, `page_size=5` like
  the grouped first page), appends deduped by session id, with a per-group Job
  guard like 010's flat pagination and the flat footer's inline error/retry. Once
  rows beyond the first page are on screen the footer also offers show less, which
  hides the last five rows and cancels any in-flight expansion. Group
  headers fold/unfold their rows on tap (state on `UiState.foldedGroupIds`,
  in-memory only) and carry a new-session button that opens the create dialog with
  the group's cwd pre-selected (`SessionListViewModel.onNewSessionClick(cwd)`).
  The custom folder glyph `ui/common/icons/WorkspaceIcon.kt` (Material Symbols
  path data) marks both the headers and the flat → grouped toggle; the toggle's
  icon is always the mode a tap switches TO, with no tint state. The flat/grouped
  toggle persists in
  `SettingsRepository` (flat default, re-read on every screen start); the live
  socket machinery patches rows by id inside their group (groups never reorder;
  a session inserted into a workspace no group holds gets a new group of one at
  its sorted place, matched on the session's `workspace_id`),
  and the activity bump / create-insert / fork-insert / created-upsert (ticket 129) /
  archive-drop / delete-drop (ticket 151 — final, no undo; a 40401 answer drops the
  row like a success) are mode-aware in the ViewModel; the fork inherits the source's `updated_at` (ticket 127), so
  its insert (ticket 128, from the long-press row dialog) lands at the sorted
  position next to the source, not at the top like create. A first page that
  lacks a session the list inserted in the last 90 s keeps its row
  (`RecentlyAddedSessions`; the server's session index can leave a new
  workspace's sessions out of its list for up to a minute), then reads it
  with `SessionsRepository.findUnarchivedSession` to drop it if it is gone;
  see `docs/server-api.md` → Sessions → List.
- `data/search/` — ticket 146's message search: `SearchApi` posts
  `/api/v1/search` (query + page_size 20, the other request fields riding their
  server defaults; the opaque v2 keyset `page_token` passed back verbatim —
  docs/server-api.md, Search) and maps DTO→domain (`SearchPage`/`SearchHit`,
  the hit's epoch-ms time → Instant, the `index_state.stale`/`degraded` pair
  folded into `SearchPage.indexStale` — the screen's banner signal; `incomplete`
  deliberately unsurfaced). Ticket 147's optional `container: {session_id}`
  request field scopes the search to one session (`source:"live"` then;
  `container.agent_id` is ignored server-side and never sent).
  `SearchRepository` is the thin facade. The screen
  (`ui/search`, `SearchScreen`/`SearchViewModel`, entered globally from the session
  list's top-bar magnifier or scoped from the chat's top-bar magnifier — the scoped
  `Search` route carrying the session id/title, the title slot's placeholder and
  the prompt naming the scope) submits on the IME search action, shows the hit
  rows (role
  icon, session title, snippet, platform-relative time) and pages on scroll with
  the sessions lists' end-reached/footer idioms — the keyset cursor pins the
  index generation, so no client-side dedup exists. A paged request's envelope
  40001 is the documented restart-from-page-one signal (the loaded rows stay up
  during the refetch, then are replaced); a new query cancels in-flight page
  loads and drops the token, so tokens never cross queries. A hit tap opens the
  session through the plain Chat route — or, scoped, just pops back to the chat
  below (every hit is that session's) — jump-to-message is out of scope. A
  server with its global search index off (the 2.5.0 default) answers every
  call with a 50001 whose message starts `global search is disabled`;
  `SearchApi` maps exactly that (`isGlobalSearchDisabled` — code AND prefix, so other
  50001s stay a plain `DataError.Api` with the generic `toUserMessage()` error) to
  `DataError.SearchDisabled` (ticket 185 — the ViewModel never reads wire codes for
  it), which ticket 183's ViewModel turns into the terminal
  `UiState.searchDisabled` state — a phone-level explanation (the shared `EmptyState`
  with its `supportingText` line, ticket 185), no Retry, the query
  field disabled and every request entry point a no-op. There is no probe: both
  magnifier entry points stay visible and the screen explains on first submit.
- `data/attachments/` — `AttachmentStore` owns all platform file I/O (content
  resolver reads capped at 256 MiB — a client-side guard; the server removed
  its own upload cap in 0.31.0, see ticket 059; cache writes;
  FileProvider URIs). Composables never touch `ContentResolver`/`File`.
- Errors: repositories return `Result` + sealed `DataError`; ViewModels map them
  with `toUserMessage()` (kept next to `DataError`). Dropped WebSocket frames
  get a `Log.w` — never swallow silently. A parse that tolerates malformed wire
  input goes through `parseOrNull` (`data/ParseOrNull.kt`, ticket 185), which
  catches only the parsers' failures (`IllegalArgumentException` — kotlinx
  serialization's — and `DateTimeParseException`), never `runCatching`: an
  `Error` or a mapper bug must crash, not turn into a silently dropped frame.
  (Older call sites outside `data/chat`'s socket/fold/mapper/tasks paths still
  use `runCatching`; convert them when touched.) A server condition a screen
  branches on is a typed `DataError` produced in the data layer
  (`SessionNotFound`, `SearchDisabled`), never a code/message decoded in a ViewModel.
  Dispatchers are injected through the `di/AppModule.kt` qualifiers
  (`@MainImmediateDispatcher`, `@DefaultDispatcher`) where a class picks one itself;
  `ApiClient`'s `Dispatchers.IO` predates them.
- `ui/<screen>/` — screen composable + ViewModel. Chat building blocks live in
  `ui/chat/components/` (same package, `internal`; the
  `ModelPickerSheet` doubles as the Settings screen's server-default model/effort
  editor, ticket 109, and the `PermissionPickerSheet` as its server-default
  permission-mode editor, ticket 142).
  `ui/common/` holds shared `StateViews` (loading/error/empty — `EmptyState` takes an
  optional `supportingText`; widen these rather than copying them) and
  `Formatters` — reuse them instead of adding one-off copies. Large tool-payload
  content reaches its detail screen through `ToolContentStore` (ui/chat,
  process-lifetime @Singleton — ticket 119): the row's navigation callback `put`s
  the payload (plus, since ticket 120, the call's output snapshot — the entry type
  is `ToolContentStore.Entry`) under the tool call id, and the screen `consume`s it
  on arrival (the Edit diff screen's ViewModel on init; the 120 file content screen
  has no ViewModel — the destination consumes once into a `remember`),
  and a miss (process death with the screen on top) is the screen's
  missing-content state with back navigation. `CompactionSummaryStore` (ticket
  130) is the same hand-off for a done compaction divider's markdown (`CompactionSummary`
  route — dividerId only — `CompactionSummaryScreen`, no ViewModel): `MarkdownBody`
  in a selectable scroll, the counters the server sent (messages compacted, token
  delta) in the top bar, the divider row chevroned only while a summary exists. First consumer: the Edit call's
  unified diff screen (`EditDiff` route — toolCallId only — plus `EditDiffScreen`/
  `EditDiffViewModel` in ui/chat), opened from parsed Edit rows on the chat and the
  sub-agent page alike; those rows never expand inline and carry the pencil glyph
  (`ui/common/icons/EditIcon.kt`), the `+a −b` stat chip and the replace_all "All"
  badge. Second consumer (ticket 120): the Read/Write file content screen
  (`FileContent` route — `FileContentRoute`/`FileContentScreen(path, content,
  caption?)` in ui/chat, one shared body for both payloads; a Write shows the call's
  content verbatim, a Read the call's OUTPUT verbatim with its line-number
  prefixes, a still-running Read a "Call still running" placeholder), opened from
  parsed Read/Write rows on the chat and the sub-agent page alike; those rows never
  expand inline and carry the document glyph
  (`ui/common/icons/DocumentIcon.kt`), Read's range chip / Write's size chip and the
  mode-append "append" badge. The ticket-122 lookup rows keep the inline expansion
  and carry their own glyphs — magnifier `ui/common/icons/SearchIcon.kt` for Glob
  (generic on purpose: Grep reuses it in 123), globe `GlobeIcon.kt` for WebSearch,
  link `LinkIcon.kt` for FetchURL — with per-tool previews (pattern monospace,
  query prose, host-first shortened URL via ToolRows' `hostFirstUrl`). The cron rows
  (ticket 124) carry the clock `ui/common/icons/ClockIcon.kt` and a "one-shot"
  badge on `recurring: false`. The ticket-125 meta rows close the 118–125 arc with
  the lean treatment: ReadMediaFile gets the one new glyph
  (`ui/common/icons/ImageIcon.kt`) and a `crop W×H` badge — and, since ticket 184,
  any row whose result carries media (`ToolActivity.media`) expands to them: images
  through the user bubble's `HistoryImageThumbnail` + full-screen viewer, bytes via
  the shared `resolveImageBytes` (ChatAttachments.kt — the ticket-104 session-media
  fetch; the chat's `ChatAttachments.imageBytes` and `SubagentViewModel.imageBytes`
  both call it, passing the injected `@DefaultDispatcher` the inline base64 decodes
  on — ticket 185 — and cached in the process-lifetime `ImageBytesCache`, a 16 MiB
  LRU keyed by server/session/file id, so a re-entering thumbnail or the full-screen
  open costs no second download), labelled with `name` and described as "Tool result
  image <name>" (the bubble's "Attached image" is the parameter's default); a video
  is a "▶ name" chip read as "Video <name>", never decoded;
  the collapsed row adds only a small media indicator —, ExitPlanMode the fixed
  "Plan ready for review" label plus option-label chips above the generic args
  table, UpdateGoal a status badge instead of a preview — colored per the
  payload's `badgeColor`, riding the AA-checked container/content pairs (the diff
  palettes' contents ARE `successColor` and the scheme's error; the primary pair
  for `active`) — and Skill/CreateGoal/SetGoalBudget are pure `ToolPreview` tuning
  (invocation preview, objective, "30 minutes"). The diff rows' added/removed palettes are the
  `LocalDiffColors` container/content pairs (the `LocalSuccessColor` extension
  pattern), AA-checked in both themes. The turn file-changes screen (ticket 149 —
  `TurnChanges` route, `TurnChangesRoute`/`TurnChangesScreen` in ui/chat, the
  FileContent route/stateless-screen split; rows badge the change status on those
  same diff palettes and stat the `+a −b` counts in the 119 idiom) is NOT staged
  through the store: it fetches from `FileHistoryApi`, and is entered from the chat
  overflow's "Files changed", which resolves the session's newest main turn at tap
  time: the last turn of the conversation the chat holds. A comparable row's tap opens the
  before/after viewer (ticket 150 — `TurnFileContent` route (session/turn/path,
  nothing staged), `TurnFileContentRoute`/`TurnFileContentScreen` in ui/chat, the
  same route/stateless split): both phases fetch in parallel on open with a
  per-side error/retry, a Before/After segmented toggle (the ModelPickerSheet
  idiom, After the default) switches instantly, and the text rides the 120
  monospace body, extracted as the shared `SelectableCodeBlock`; a null side
  renders "File did not exist yet"/"File deleted" per tab, a `binary: true`
  side a placeholder.
- Chat feature collaborators: a cohesive chat feature gets an `internal` class in
  `ui/chat` (`ChatAttachments`, `QuestionWizard`, `ApprovalQueue`, `SessionPicks`,
  `SendFailureRecovery`, `JobsStore`) owned by the ViewModel. They are fed from
  the session state: `ApprovalQueue.onPending`/`QuestionWizard.onPending` take
  the session's pending lists (the wizard keeps the drafts of a question still
  pending), `JobsStore.onTasks` the main agent's tasks, and `SessionPicks` the
  `agent` frame's model, permission and swarm mode. Collaborators are logic
  holders, NOT second state sources —
  the screen's `UiState`/`Effect` stay in the ViewModel; intents arrive as
  calls (one-line delegates keep the screen-facing API) and updates report back
  through constructor callbacks (a state-transform sink, an effect sink, a
  scope provider). New chat features grow a collaborator from day one instead
  of landing in `ChatViewModel`. `JobsStore` backs the composer jobs pill/sheet
  (`UiState.jobs`, no polling, no REST) from the main agent's tasks in the
  session state. The shared pure mapping
  `TaskState.toBackgroundJob()` keeps only BACKGROUND (`detached:true`) shell
  (→ Bash) and subagent (→ Subagent, `child_agent_id` = the page link) tasks:
  `other` tasks (background questions) and foreground tasks (their waiting tool
  call is their UI) are no jobs; an ended task's outcome maps through
  `toJobStatus()` (killed → Cancelled, completed → Completed, the rest → Failed,
  `timed_out` also setting `Job.timedOut`). Stop is `task.stop` with no
  optimistic flip — the ended state (the reply's, then the frame) turns the
  row Cancelled; an error reply (`40933`, …) or no socket snackbars and changes
  nothing. A `task.background` (the sub-agent page's "To background") replies
  `detached:true`, which is what lists the row. The pill is sticky (ticket 094): visible
  whenever the session has ANY background job (running or terminal — terminal
  rows linger for the session's lifetime), labeled
  `Jobs · finished/total` (finished = completed/cancelled/failed — the Todos
  done/total polarity); deliberate divergence from the web dock, whose pills
  vanish at zero. The pills and their sheets are shared UI:
  `TodoJobsDock` (ui/chat) bundles the pill row, the sheet-open state and the
  sheets (a sub-agent job opens the page of its `child_agent_id`); the chat
  mounts it above the composer, the sub-agent page as its bottom bar — there
  with a null cancel callback only (the sub-agent's own task controls are not
  wired yet): bash rows open the job screen's sub-agent mode, wired exactly
  like the chat's.
  The job screen's main-agent mode (`JobDetailViewModel`) reads the socket's
  task record (`observeTask` — status, timestamps, description, command) and
  stops with `task.stop`; a task this process never saw keeps the route seeds
  with an empty status line. Its Output streams with `task.watch` (ticket 180,
  no poll): while the screen is started and the socket has an open connection,
  one watch per connection (`tail_bytes` 32 KiB; once output is held,
  `since_offset` = its UTF-8 byte end, so a reconnect or ON_STOP→ON_START
  re-entry neither loses nor duplicates). A watch the socket's 15 s control timeout
  fails while the SAME connection stays open is re-sent at once (ticket 185 — no new
  connection id would ever re-watch it; at most 3 re-sends per connection, reset by a
  reply or a new connection); a watch lost with its connection waits for the next
  one. Chunks append into a
  `TaskOutputTail` by BYTE offset (never `String.length`): a chunk ending at or
  before the held end is a duplicate, a straddling one keeps its new bytes, a
  later one opens a segment rendered behind a `[… N bytes missing …]` marker,
  and at most 64 KiB is retained (oldest bytes cut on a character boundary,
  `[… N earlier bytes not shown …]`). The screen holds the session's connection
  while started (`holdSession`), and ON_STOP sends `task.unwatch` before it lets
  go; an ended task unwatches once the watch's first chunk (its
  final tail) is in and is never re-watched. A watch error (`40406`, `50003`)
  stops watching for good: `outputError` above the output (a polite live region —
  it lands while the user watches; `JobOutputBlock` is one root Column carrying the
  caller's weight), which falls back
  to the ended frame's `result_summary`/`error` like a task with no streamed
  text. The sub-agent mode (`JobDetail.ownerAgentId`, a task of a sub-agent)
  observes that agent while started, so its tasks arrive, and shows the task's
  status without output and without Stop; it sends no watch. A task that agent's
  state does not list once its `turns` page is in ended while nobody was
  subscribed (`task.list` lists running tasks only): the page reads "ended ·
  outcome unknown".
  The live activity status line is a computed property, `UiState.activityStatus`:
  null unless the chat works (`isWorking`) or `agentActiveSince` is set (the
  `agent` frame's `running`), then a
  pending approval → "Waiting for approval", a pending question → "Waiting for
  your answer", the running turn's `retry` → "Retrying…", its last running
  `tool_call` (`UiState.runningTool`, since its own `started_at`) → "Running
  X…", a working chat → "Thinking…", else (a busy agent while the chat does not
  work) "Working in background…". The working state, the retry line and the
  running tool are read from the conversation by `ChatViewModel.refreshTurnState`:
  the chat works while its last turn runs, while it ended with
  `continuation:"turn"` (the next turn starts at once; the `agent` frame reads idle
  in between), and while a sent prompt waits for its turn;
  `ActivityStatusLine`
  (ui/chat/components) renders it directly above the composer — spinner leading
  icon, elapsed `mm:ss` ticking from a 1 s ticker that lives only while a status
  is shown.
- Send-path recovery and cloud switch gates (tickets 167–170): the composer's
  model/effort taps go through `ChatViewModel.onModelPicked`/`onEffortPicked`,
  which consult the two client configs fetched with the model data
  (`model_switch_confirm`, `effort_switch_confirm`; `SwitchConfirm.firstMatch`
  over `SessionAge` — `old` once a timeline user message exists, `new`
  otherwise). A match raises a Continue/Cancel dialog
  (`PendingSwitch` in `UiState`); only Continue commits
  (`SessionPicks.selectModel`/`selectEffort`), and Cancel writes nothing.
  A null/disabled config, unknown alias, nonmatching rule, running turn or
  same-value pick commits immediately. The effort sheet additionally shows
  `effortDescriptions[effectiveEffort]` for `managed:kimi-code` models only.
  A send is built once (`ChatRepository.newPrompt` → `PromptRequest`, with its
  `prompt_id`) and kept by the ViewModel until it succeeds: sending the same
  draft again (the snackbar's Retry) reposts the same request on the same route,
  which the server answers with the first acceptance; an edited text or
  attachment list builds a new one. The send failure path (`SendFailureRecovery`)
  keeps the draft and never resubmits automatically: 40927 (the id was used by
  another request) shows without Retry and drops the kept request; 40931 `SESSION_OCCUPIED` names the envelope
  `details.holder.clientDisplayName` (fallback: the server message) and offers
  takeover only on the SECOND consecutive 40931 (`onTakeOverSession` posts
  `sessions/{id}:takeover` once); 40932 `SESSION_STALE` posts `:reload` and asks
  the user to retry (the reopened session sends its `turns` page to every
  subscriber again). The envelope's
  `details` is carried only by `DataError.Api`, for 40931 only.
- Cold open and resume: there is no REST read of the latest conversation. The
  chat collects `ChatRepository.observeSession` while started; the `turns` frame
  after each `subscribe` is the cold open and the resume (it replaces the
  conversation from its first turn on, keeping older turns it joins by
  `turn_id`), and the state of a session stays in memory until the chat is
  left, so a chat back from the background shows its last state until the new
  page lands. `ConversationRows` (ui/chat) computes the `ChatItem` rows from the
  conversation off the main thread, at most every 100 ms while frames arrive,
  reusing the row of a `tool_call` whose item instance did not change; row keys
  are item ids. A prompt shows as an echo until an item carries its id in
  `prompt_ids`: the ViewModel appends echoes for the prompts it sent and for
  those `GET .../prompts` lists (read at each start, after a `queued` ACK, when a
  queued prompt starts and when a turn ends with no turn after it), the queued
  ones marked "Queued #N" by their position in that list; an echo the list no
  longer holds, active or queued, and the conversation does not carry was
  withdrawn and goes. A steer's echo shows at once, marked waiting until the
  server inserts it (it waits for a running tool call to end), and the composer
  lets go of its text; the conversation carrying its prompt id settles it before
  the answer does, and a failure before that removes the echo and puts the text
  back unless the user typed another. A queued bubble's menu offers Cancel
  (`ChatRepository.withdrawQueuedPrompt`, `prompts/{prompt_id}:abort`): no frame
  follows, so the ViewModel drops the echo and its queue position itself, and
  `40402` (started or withdrawn elsewhere) counts as done. A compaction is a `system` item: its row is the done
  divider, which opens the summary; while the main agent's `agent` frame says
  `compacting`, the ViewModel appends the pending divider after the rows, and a
  compaction that ends while the chat is open (`observeCompactions`) shows the
  "Context compacted" snackbar. A `compaction.cancelled` notice shows as a
  snackbar, not as the banner. A `user_message` that activated skills shows them as
  `/skill:<name>` ahead of its text, as the web client does: the server strips
  the skill's instructions from the text. Older turns: when the list nears its
  top, `ChatRepository.loadOlderTurns` has `SessionSocket.loadOlder` read the 20
  turns before the first held one (`GET .../agents/{agent_id}/turns` with
  `before_ordinal`), one read at a time, and prepend them
  (`Conversation.withOlder`, which takes the page's `has_more`); a page read
  while a `turns` frame arrived is dropped. `AgentState.loadingOlder` drives the
  spinner overlay; a failed read leaves the turns as they are and the next
  approach of the top retries, except 40401, which becomes the agent's load
  failure. Not done on purpose: the session list keeps its own connection
  (ticket 208) and no conversation is persisted (a cold open shows the loading
  state until the `turns` frame).
- Sub-agents: a sub-agent page is the chat's data flow with another agent id.
  `SubagentViewModel` collects `observeSession(settings, sessionId, childId)`
  while started, which subscribes the child on the session's connection (and
  opens it, for a page restored alone); the last observer leaving parks it for
  5 s, so a page stopped and started again (rotation, the home screen) shows
  its content at once and keeps its older pages. The child's conversation, `todo` list, own tasks (its dock's
  jobs), `loadingOlder` and `loadFailure` are its `AgentState`; its rows come
  from `ConversationRows` (the child's first `user_message`, `system` origin, is
  its prompt), older turns from `loadOlderTurns` with the child's id. What the
  page reads from the main agent's state (`ui/chat/Subagents.kt`): its
  task (`AgentState.childTasks`, the latest subagent task per `child_agent_id`)
  for the status (running + `phase:"suspended"` → Suspended, else Working;
  ended → Completed, Cancelled for `killed`, Failed otherwise), description,
  background flag (`detached`) and the `task.background` target; the spawning
  call (`Conversation.spawnCallOf`: by `agent_refs`, else by the task's
  `parent_tool_call_id`) for the sub-agent type (`display.agent_name`), the
  continuation blocks and, for a swarm member, the swarm result (an
  `AgentSwarm` call's description and `task_id` are the swarm's: a member's
  title falls back to its result `item`, its task id to its agent id). A child whose
  task this client never saw (`task.list` lists running tasks only) takes its
  status from its own last turn. "To background" shows while the sub-agent
  runs in the foreground with a known task id and sends `task.background`; the
  reply's `detached:true` task hides it. Swarms: `SwarmRosters` lists an
  `AgentSwarm` call's members, derived again only when the call's item instance
  or the tasks it spawned change, and parses its result once per item instance, from its `member` `agent_refs` and the
  tasks it spawned, sorted by `swarm_index` (a member's task id is its agent
  id); a member's ended task is its
  status, else the ended call's `<agent_swarm_result>` (`SwarmResultParser`:
  completed/failed/aborted → Completed/Failed/Cancelled), else its running
  task, else Queued (Cancelled once the call ended); result members
  `not_started` become page-less ghost rows. `SwarmMember.activityLine` is the
  suspend cause while suspended and the result's or error's first line once
  ended. The chat computes `UiState.swarmMembers` with its rows; the swarm
  card's aggregate is `SwarmProgress`; `SwarmViewModel` observes the main
  agent while started (for the roster and the member stops) and holds each
  running member's agent (`ChatRepository.holdSession` with its id) until it
  ends, so a queued or working member's activity line is the last non-blank
  line of its latest reply (`Conversation.lastReplyLine`). The approval and
  question cards name the asking sub-agent by its task's description
  (`UiState.subagentNames`, by `child_agent_id`).
- Streaming: `ChatViewModel` publishes rows at most every 100 ms while frames
  arrive (`throttleLatest`: the first state at once, then the latest), since every
  published list costs a Markdown parse per visible bubble. The sub-agent and
  swarm pages throttle the same way.
- Tests: there are no unit tests and no simulated server. The only suite is
  `app/src/androidTest/.../e2e`: end-to-end scenarios that drive the real app on
  an emulator against a real Kimi Code server (the bench, `e2e/`), whose model is
  Moonshot's scripted fake model. See AGENTS.md for how to run it. Its rules:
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
  - A failed scenario dumps the screen's semantics tree to logcat (tag `E2E`,
    in the run report's `logcat.txt`): read it before guessing.
  - Wait on what the screen shows (`waitForText`, `waitForDescription`) or on
    the bench (`Bench.awaitHold`), never on a fixed sleep. Stopping points in a
    reply are bench holds (`Model.hold`), not timing.
  - Select by semantics first (text, content description); a test tag only
    where no user-visible semantics identifies the node, as an `internal const`
    shared with production — never a duplicated literal.
  - A ticket's acceptance criteria are scenarios: a feature is done when its
    scenarios pass against the server version in `e2e/versions.env`.
