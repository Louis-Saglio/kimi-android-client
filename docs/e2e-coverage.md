# End-to-end coverage

What the end-to-end suite (`app/src/androidTest/.../e2e`, see
[conventions](conventions.md#tests)) proves the app does against a real Kimi Code
server, feature by feature: one row per scenario, with the class that holds it.
Every scenario runs against the server version pinned in `e2e/versions.env`
(Kimi Code 2.9.0); a feature is covered when its scenarios pass there. Ticket
numbers point to `done/`.

Status: ✅ covered · ❌ written, fails (a bug, with its ticket) · ⬜ to write. Scenarios not written yet are under Deferred, with the reason.

## Connection and settings

| Scenario | Tickets | Status |
|---|---|---|
| The server token connects | 003, 018 | ✅ `ConnectionTest` |
| A wrong token is reported as such | 003, 018 | ✅ `ConnectionTest` |
| An unreachable server is reported as such | 003 | ✅ `SettingsTest` |
| The server's default model applies to new sessions | 109 | ✅ `SettingsTest` |
| The server's default permission mode applies to new sessions | 142 | ✅ `SettingsTest` |
| A default model changed in another client applies to sessions created in the app, and Settings shows it | 110, 208 | ✅ `SettingsTest` |

## Session list

| Scenario | Tickets | Status |
|---|---|---|
| A session created from the list opens its chat | 008, 028 | ✅ `SessionsTest` |
| A session started in a new worktree of a git repository says the worktree is being prepared; the prompt sent meanwhile stays shown after the queue read, a second prompt is refused with its text kept (never steered into the project folder), the held prompt still shows when the chat is opened again; once ready it runs once and the branch shows | 234 | ✅ `SessionsTest` |
| A folder that is not a git repository says so and offers no worktree, and its session is created as before | 234 | ✅ `SessionsTest` |
| A worktree setup the bench makes fail shows the failure, its step and git's output, and that the prompt sent during the setup waits; Continue in the project folder runs that prompt once there | 235 | ✅ `SessionsTest` |
| A failed worktree setup holds a prompt sent after the failure; Retry once the bench removed the cause reaches the branch and runs the prompt once | 235 | ✅ `SessionsTest` |
| A running worktree setup is stopped from the chat, says it stopped, and Retry reaches the branch | 235 | ✅ `SessionsTest` |
| An existing session opens with its history | 004, 005 | ✅ `SessionsTest` |
| Rows show title, workspace and relative date | 004, 113, 114 | ✅ `SessionListTest` |
| An untitled session is named after its workspace folder, in its row and in the chat's top bar | 206 | ✅ `SessionListTest` |
| Long-pressing a row reveals its full name | 117 | ✅ `SessionListTest` |
| The list pages in older sessions | 010 | ✅ `SessionListTest` |
| Grouped by workspace, with per-group "show more" | 115, 116, 207 | ✅ `SessionListTest` |
| A turn running in another client shows a spinner, then an unread dot | 087, 145 | ✅ `SessionListTest` |
| A session waiting for an approval shows the badge | 016 | ✅ `SessionListTest` |
| A stopped last turn shows the interrupted badge | 159 | ✅ `SessionListTest` |
| A session created, archived or deleted elsewhere updates the list | 105, 126, 129 | ✅ `SessionListTest` |
| A session restored elsewhere reappears in the list without a refresh | 208 | ✅ `SessionListTest` |
| A session created elsewhere shows at the top of a list showing its top, without scrolling | 219 | ✅ `SessionListTest` |
| A session created elsewhere leaves a scrolled list's rows in place | 219 | ✅ `SessionListTest` |
| An old session restored elsewhere leaves no gap in the older pages | 208 | ✅ `SessionListTest` |
| On a server with its default session index, a session created elsewhere in a new folder keeps its row through a pull to refresh while the server's list leaves it out | 224 | ✅ `SessionListTest` |
| In the grouped view, a session created from the app in a new folder shows under a new group at once | 230 | ✅ `SessionListTest` |
| On a server with its default session index, a session created elsewhere in a new folder keeps its group through a pull to refresh while the server's grouped answer leaves it out | 230 | ✅ `SessionListTest` |
| A turn read in the chat while it ends leaves no unread dot | 208 | ✅ `SessionListTest` |
| After the server is changed in Settings with the list open, a turn ending elsewhere shows its unread dot | 228 | ✅ `SessionListTest` |
| Archive a session, find it in Archived, restore it | 131, 132 | ✅ `SessionListTest` |
| A session just created reads as now, never "In …", while the device's clock lags the server's by half a minute | 113, 220 | ✅ `SessionListTest` |
| A session just archived reads as now, never "In …", while the device's clock lags the server's by half a minute | 113, 220 | ✅ `SessionListTest` |
| Delete a session | 151 | ✅ `SessionListTest` |
| Delete a worktree session with its worktree and branch: the options default to remove the worktree and keep the branch; the bench reports both gone | 236 | ✅ `SessionListTest` |
| Delete a worktree session without its worktree: the branch option is off and disabled; the bench reports the directory and branch still there | 236 | ✅ `SessionListTest` |
| Delete a worktree session while another session works in its directory: the server keeps the worktree and the list says so | 236 | ✅ `SessionListTest` |
| Fork a session from the list | 128 | ✅ `SessionListTest` |
| Search messages across sessions | 146 | ✅ `SearchTest` |

## Chat

| Scenario | Tickets | Status |
|---|---|---|
| The reply streams into the chat | 005, 006 | ✅ `TurnTest` |
| Stop ends the running turn and its end says why it stopped | 009, 155, 209 | ✅ `TurnTest` |
| The session title shows in the top bar | 026 | ✅ `ChatTest` |
| Markdown renders without its syntax | 020, 021 | ✅ `ChatTest` |
| Thinking shows apart from the answer | 005 | ✅ `ChatTest` |
| Older history pages in when scrolling up | 043, 199 | ✅ `ChatTest` |
| Copy an answer | 024, 039 | ✅ `ChatTest` |
| Copy a prompt; an ordinary prompt's menu offers no Cancel | 024, 039, 195 | ✅ `ChatTest` |
| A prompt sent during a turn steers it | 014, 154, 223 | ✅ `ChatTest` |
| A steer sent while a command runs shows at once as a bubble marked waiting, with the composer empty, until the command ends; then it shows as one bubble whose reply follows the command's result | 223, 229 | ✅ `ChatTest` |
| A steer whose answer is lost still lands: the composer stays empty, the steered reply shows, the steer has one bubble and the model got it once (a Retry, offered only when the failure beats the steer's user message, repeats it harmlessly) | 223, 229 | ✅ `ChatTest` |
| A steer that never reaches the server comes back to the composer with no bubble and offers Retry; after Retry it lands once | 229 | ✅ `ChatTest` |
| From a steer until the steered reply shows, the composer never offers Send | 215 | ✅ `ChatTest` |
| A send whose answer is lost keeps the text and offers Retry; after Retry the reply shows, the prompt has one bubble and the model got it once | 194 | ✅ `ChatTest` |
| A stopped reply offers Continue; tapping it resumes the turn: the model gets a request with no new user text, its reply shows, no user bubble is added | 214 | ✅ `TurnTest` |
| A completed turn offers no Continue | 214 | ✅ `TurnTest` |
| A session whose turn was stopped from another client offers Continue when opened | 214 | ✅ `TurnTest` |
| A retried model call surfaces, then the turn completes | 058 | ✅ `ChatTest` |
| The activity line follows the turn | 148 | ✅ `ChatTest` |
| Search inside the session | 147 | ✅ `SearchTest` |
| Fork the session from the chat | 127, 133 | ✅ `ChatTest` |
| A turn from another client streams in live | 005, 060 | ✅ `ChatTest` |
| A prompt another client queued shows "Queued #1", then runs as an ordinary bubble | 154, 198 | ✅ `ChatTest` |
| A queued prompt cancelled from its bubble's menu goes, and the model never receives it | 195 | ✅ `ChatTest` |
| Cancelling the first of two queued prompts leaves the second as "Queued #1" | 195 | ✅ `ChatTest` |
| A model failure that is not retried shows the server's notice until dismissed | 198 | ✅ `ChatTest` |
| A turn that ends while the app is on the home screen shows its reply once on return | 048, 198 | ✅ `ChatTest` |

## Approvals and permission modes

| Scenario | Tickets | Status |
|---|---|---|
| A tool call runs once allowed | 007, 069, 171 | ✅ `TurnTest` |
| A denied command does not run, and the model is told | 007 | ✅ `ApprovalTest` |
| A denial's message reaches the model in the tool result | 221 | ✅ `ApprovalTest` |
| A command allowed for the session runs again, in a later turn, without a card | 221 | ✅ `ApprovalTest` |
| Parallel tool calls ask one after the other | 007, 171 | ✅ `ApprovalTest` |
| "Never Ask" runs commands without asking | 141 | ✅ `ApprovalTest` |
| The permission mode stays with the session | 141, 165, 227, 237 | ✅ `ApprovalTest` |
| A plan review card shows the plan; approving it ends planning | 173 | ✅ `ApprovalTest` |
| Stop while an approval card is up closes the card; the command does not run | 209 | ✅ `ApprovalTest` |
| A sub-agent's approval names the asking sub-agent | 139, 156, 202 | ✅ `AgentWorkTest` |
| A session another client left waiting for an approval shows the card when opened; Allow runs the command | 200 | ✅ `ApprovalTest` |
| An approval answered elsewhere while the app is away is gone on return, and the reply shows | 200 | ✅ `ApprovalTest` |

## Questions

| Scenario | Tickets | Status |
|---|---|---|
| The chosen option reaches the model | 015, 035, 172 | ✅ `QuestionTest` |
| Several options can be chosen in a multi-select question | 090 | ✅ `QuestionTest` |
| A free-text answer reaches the model | 015 | ✅ `QuestionTest` |
| A dismissed question tells the model | 015 | ✅ `QuestionTest` |
| The question card minimizes and comes back from its row | 088 | ✅ `QuestionTest` |
| An answered question reads back as answered | 089 | ✅ `QuestionTest` |

## Tool calls

| Scenario | Tickets | Status |
|---|---|---|
| A Bash row shows its description, then its output | 022, 023, 095, 121, 153 | ✅ `ToolTest` |
| Bash output streams live: a running call's row shows the last lines printed so far | 025, 205 | ✅ `ToolTest` |
| Consecutive tool calls group into one card | 037 | ✅ `ToolTest` |
| An Edit opens its diff | 119 | ✅ `ToolTest` |
| A Write opens the file content | 120 | ✅ `ToolTest` |
| A Read opens what was read | 120 | ✅ `ToolTest` |
| Glob and Grep show their results | 122, 123 | ✅ `ToolTest` |
| Goal tools show lean rows | 124, 125 | ✅ `AgentWorkTest` |
| A turn's file changes list, with before/after | 149, 150 | ✅ `ToolTest` |
| A turn after a compaction lists its file changes (its `turn_number` differs from its `ordinal`) | 203 | ✅ `ToolTest` |

## Model, effort, context

| Scenario | Tickets | Status |
|---|---|---|
| The chosen model and effort reach the model request | 017, 031, 032, 038, 107, 108 | ✅ `ModelTest` |
| A model picked just before leaving the chat stays with the session | 227, 237 | ✅ `ModelTest` |
| A switch to a model that does not list the session's effort runs with the model's default effort, the one its chip shows | 239 | ✅ `ModelTest` |
| A model and effort picked without sending anything are the session's already: another client opening it reads them | 237 | ✅ `ModelTest` |
| A pick whose write never reaches the server shows "Could not change the model" and the chip returns to the session's model | 237 | ✅ `ModelTest` |
| A session whose model the server's config dropped shows the notice and the default model on its chip; the next prompt reaches the default model | 198, 213, 237 | ✅ `ModelTest` |
| A model switch the cloud policy names shows its hint and warning and waits for Continue; the next prompt reaches the new model | 167, 212 | ✅ `ModelTest` |
| An effort change in a session with a message shows the effort policy's hint before it applies | 170, 212, 239 | ✅ `ModelTest` |
| The context ring shows the turn's usage | 041, 053, 161 | ✅ `ModelTest` |
| An opened session shows its context fill before any prompt | 210 | ✅ `ModelTest` |
| The context ring's dialog lists what fills the context (system prompt, tool definitions, messages, tool results), largest first | 216 | ✅ `ModelTest` |
| The context dialog of a second session never shows the first session's rows | 216 | ✅ `ModelTest` |
| Compact from the menu: the pending divider, then the snackbar and the divider; the summary opens | 056, 130, 181, 201 | ✅ `ModelTest` |
| A session compacted before it opened shows the divider with its counters; the summary opens | 201 | ✅ `ModelTest` |
| Compact on a session without a message shows the server's 40910 message | 201 | ✅ `ModelTest` |
| A compaction that fails clears the pending divider, says it did not finish and adds a "Context compaction failed" row with the server's message, no divider; the row is still there, after the reply before it, when the session is opened again | 201, 233 | ✅ `ModelTest` |

## Todo list, background jobs, sub-agents

| Scenario | Tickets | Status |
|---|---|---|
| The todo widget follows the agent's list | 042, 178 | ✅ `AgentWorkTest` |
| A background command shows in the jobs pill and sheet; its job screen streams its output until it ends | 092, 094, 096, 097, 162, 179, 180 | ✅ `AgentWorkTest` |
| A job stops from the sheet, which offers no Stop all for one running job | 096, 211 | ✅ `AgentWorkTest` |
| Stop all, confirmed, stops every running job from the sheet | 211 | ✅ `AgentWorkTest` |
| Stop all during a turn stops the jobs and the turn keeps running | 211 | ✅ `AgentWorkTest` |
| Cancelling Stop all's confirmation stops nothing | 211 | ✅ `AgentWorkTest` |
| A sub-agent spawn row opens its live page, which keeps its content across a trip to the home screen and loads again once left | 044, 045, 157, 182, 202 | ✅ `AgentWorkTest` |
| A finished sub-agent's page offers Continue with its resume call | 158, 202 | ✅ `AgentWorkTest` |
| A foreground agent can be sent to the background | 138, 202 | ✅ `AgentWorkTest` |
| A turn that leaves a background sub-agent running frees the composer while the jobs pill shows it; its completion opens a turn that replies | 215 | ✅ `AgentWorkTest` |
| Swarm mode on, a swarm shows its members, their progress and a working member's last line | 134–136, 140, 174, 202, 226 | ✅ `AgentWorkTest` |
| A swarm member can be stopped | 137, 218 | ✅ `AgentWorkTest` |

## Deferred

| Scenario | Tickets | Why |
|---|---|---|
| Attach files and see them in history | 033, 034, 059, 063, 160 | Needs the system file picker; to drive with UiAutomator. |
| Images from `session_media` | 104, 184 | Needs a tool that returns media (a Bash call that writes a small PNG, then `ReadMediaFile`, would do). |
| Stalled socket, session-lock takeover | 152, 168, 169 | Need the bench to cut the server. The bench can restart it (`Bench.restartServer`, ticket 213) and drop the answers to chosen requests or refuse them (`Bench.dropAnswers`, `Bench.refuseRequests`, tickets 194, 229); cutting the WebSocket is still missing. Returning from the background, which reconnects inside one chat screen, is covered (`ChatTest`, `ApprovalTest`). |
| Model-upgrade guidance | 166 | Needs a Kimi account's model metadata (`upgrade` in the catalog). The effort descriptions of 170 show for the managed Kimi provider only, which the bench does not have. |
| "Search is disabled" explained | 183 | The bench enables search for the search scenarios; needs a second server without it. |
| A refused Continue (`40940`, `40901`) shows the server's message | 214 | The session must turn busy or non-continuable while the footer still offers Continue; a prompt from another client opens a turn, which removes the footer first. |
| An automatic compaction that fails reads "Auto-compaction failed" | 233 | The bench cannot make the server compact on its own; the label follows the item's `trigger` (anything but `manual`). |
| A held prompt whose release fails is reported, and its text comes back to the composer | 234 | The bench cannot make a release fail: a server restart during the setup leaves it `stopped` with the prompt still held, not failed. |
| A worktree action the server refuses (`40943`) shows its message | 235 | The card offers only the actions that fit the setup's state; a refusal needs another client to act between the frame and the tap. |
| A worktree removal that fails on delete shows git's output, and a branch kept though asked to go says so | 236 | The server forces the removal (a dirty worktree goes too); a failure needs git itself to fail, and the branch is kept only for a worktree without one. |
| Fetch, conflict and disk-full failures read their own title and details | 235 | The bench repository has no remote and the app sends no `use_remote` or `include_local_changes`; only `create_failed` can be made. |

## Gaps found while covering

Behaviour the suite cannot show yet, each with its ticket.

| Gap | Ticket |
|---|---|
| The bench cannot show the chat staying at work between two chained turns: the server sends `turn.ended` (`continuation:"turn"`) and the next `turn.started` within a millisecond, and the app never renders the state between them, so `ChatTest`'s steered-turn scenario passes without that rule too. It guards the composer from the steer to the steered reply | 215 |
