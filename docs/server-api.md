# Kimi Code server wire protocol (core loop)

Wire protocol of the HTTP+WebSocket server embedded in the `kimi` binary, as used
by Kimi Code Web. Documented and verified against the live server on 2026-12-04
(server version `2.9.0`; since 2.6.0 the WebSocket has no handshake, since
2.7.0 `/meta` publishes `kimi_agent_protocol_version` instead of `backend`,
since 2.8.0 sessions name their project root and environment, turn headers
carry `continuation`, and the server exposes `:continue`, agent `:close` and
the context-inspection routes, and since 2.9.0 a session can run in its own
git worktree and a failed compaction is a conversation item).

Scope: core loop + user interaction: auth check, sessions, the conversation
(turns and items), prompts,
steer, interactions (approvals and questions, their pending list and the
session wait), cancel, WebSocket events, file attachments,
tool-result media, sub-agents (foreground lifecycle + background task store),
todos, the tools catalog, context inspection, the client-configs proxy and the
session-rating rules, plus
the workspace list used by the mobile create-session flow. Explicitly skipped:
`fs:*`, terminals, cron, goals' write path, providers, skills, plugins, the
SSH hosts plane, remote environments, side-chat UI and the feedback service
(2.8.0; its routes are summarised in the drift block only, as they are
desktop/web product feedback).

Every core-loop endpoint below was executed against the live server unless
its paragraph says **source-derived**. The exact commands are shown with each
section. Secrets are redacted (`<token>`).

**Protocol history:** this document previously described server `2.8.1`
(verified 2026-11-26; see git history), `2.8.0`
(verified 2026-11-25; see git history), `2.7.3`
(verified 2026-11-23; see git history), `2.7.2`
(verified 2026-11-20; see git history), `2.7.0`
(verified 2026-11-19; see git history), `2.6.3`
(verified 2026-11-17; see git history), `2.5.3`
(verified 2026-11-13; see git history) and the withdrawn `2.6.0` revision
(verified 2026-11-12; see git history). Before that it described `2.5.2`
(verified 2026-11-06; see git history), `2.5.1`
(verified 2026-11-05; see git history), `2.5.0`
(verified 2026-11-04; see git history), `2.4.1`
(verified 2026-10-30; see git history), `2.4.0`
(verified 2026-10-28; see git history), `2.3.3`
(verified 2026-10-28; see git history), `2.3.1`
(verified 2026-10-23; see git history), `2.3.0`
(verified 2026-10-22; see git history), `2.2.0`
(verified 2026-10-14; see git history), `2.1.1`
(verified 2026-09-24; see git history), `2.0.2`
(verified 2026-09-19; see git history), `2.0.1`
(verified 2026-09-18; see git history), `2.0.0`
(verified 2026-09-17; see git history), `0.43.1`
(verified 2026-09-15; see git history), `0.43.0`
(verified 2026-09-14; see git history), `0.42.0`
(verified 2026-09-09; see git history), `0.41.0`
(verified 2026-09-04; see git history), `0.40.1`
(verified 2026-09-02; see git history), `0.39.1`
(verified 2026-08-28; see git history), `0.39.0`
(verified 2026-08-27; see git history), `0.38.0`
(verified 2026-08-20; see git history), `0.37.2`
(verified 2026-08-18; see git history), `0.36.1`
(verified 2026-08-14; see git history), `0.36.0`
(verified 2026-08-13; see git history), `0.35.0`
(verified 2026-08-12), `0.34.0`
(verified 2026-08-06), `0.33.0`
(verified 2026-08-05), `0.32.0`
(verified 2026-08-05), `0.31.1`
(verified 2026-07-31), `0.31.0`
(verified 2026-07-30), `0.29.2`
(verified 2026-07-27/28), `0.29.1` before that, `0.29.0`
before that, `0.28.1` before
that, `0.27.0` before that, and `0.23.3` before that.

The 2.6.x line was withdrawn once and is back. Upstream published `2.6.0` on
2026-11-12, then `2.6.1` (2026-11-13 07:11 UTC) and `2.6.2` (17:20 UTC); the
stable channel the installer follows (`https://code.kimi.com/kimi-code/latest`)
was re-pointed to `2.5.3` at 18:53 UTC that day and the nightly job installed
`2.5.3`. Upstream published `2.6.3` on 2026-11-17 at 15:15 UTC, and the nightly
job installed it and restarted the server at 19:23 UTC. This revision
therefore reinstates the 2.6 conversation protocol, now verified against
`2.6.3`.

**Drift notes for 2.10.0 (not migrated yet; the rest of this document still
describes 2.9.0, and the 2.9.1 notes below still apply).** The drift from
2.9.1 to 2.10.0 is **one removed route the app uses (global and in-session
message search), a fix that ends the session list's index lag, and additive
fields (client kind and visibility on sessions and workspaces); no frame or
field the app reads changed shape**. Reviewed through a local diff of the two
release tags (246 commits, 2649 files): `packages/kap-server/src`, its
published contract (`packages/kap-server/schema/contract.txt`, shape names
normalised), `packages/agent-core-v2` and `apps/kimi-code/CHANGELOG.md`
(2.10.0). The unchanged end-to-end suite against 2.10.0 (2026-12-11): 123
scenarios, **4 failures** (the two `SearchTest` scenarios and the two
`SessionListTest` index-lag scenarios), no "Dropping undecodable" in logcat.
Live verification used the end-to-end bench on server `2.10.0` started by
hand, with the testkit fake model.

- **Message search is gone** (commit `827dc5f`, PR 4845; verified live).
  `POST /api/v1/search` no longer exists, global or scoped to a session
  (`container.session_id`): Fastify answers a plain 404 with no envelope.
  Verbatim, with and without a `container`:

  ```
  HTTP/1.1 404 Not Found
  {"message":"Route POST:/api/v1/search not found","error":"Not Found","statusCode":404}
  ```

  The `[database]` keys `global_search`, `search`, `search_sync_session_cap`,
  `search_sync_debounce_ms` and their environment variables
  (`KIMI_CODE_GLOBAL_SEARCH`, `KIMI_CODE_SEARCH_WORKER`, …) are ignored, with
  a config warning naming each one that is still set. The 50001 "global
  search is disabled" answer is gone with the route. The web client sends no
  message search on either version; its only text search left is the
  session list's `query` (below). **App impact (breaks):** both search
  screens (across sessions, from the session list; inside a session, from the
  chat) show "Unexpected server response (HTTP 404)" with a Retry that fails
  the same way, where a server with search off used to show "Search is
  disabled on this server" (seen in the failure dumps of
  `SearchTest#aSearchAcrossSessionsOpensTheMatchingSession` and
  `#aSearchInsideTheSessionFindsItsMessage`).
- **Session list text filter** (unchanged route, now the only search;
  verified live). `GET /api/v1/sessions?query=<text>` keeps the sessions
  whose title or last prompt contains the text, case-insensitively, in the
  flat and the `view=by_workspace` answers. It does not look into replies or
  earlier prompts: on the bench, a session titled "Otter notes" whose prompt
  was `walrus-prompt please` and whose reply mentioned "narwhal" matched
  `query=otter` and `query=walrus`, not `query=narwhal`.
- **The session index no longer drops a new folder's session** (commit
  `b9dcf32`, PR 6021, "keep sessions created during a session index rebuild";
  the minidb index is also replaced by one on `node:sqlite`, commit
  `827dc5f`; verified live). With the default index (`[database] base =
  true`, still a valid key), a session created in a new folder stays in
  `GET /api/v1/sessions`: on the bench, 10 sessions each in a new folder,
  the list polled every 0.5 s for 20 s after each, never missed one; and the
  two scenarios that wait for the drop (10 attempts each, with the filler
  workspaces that made it happen about one attempt in two on 2.9.x) saw
  none. **App impact:** none that breaks. The app's guard for the lag
  (`RecentlyAddedSessions`, the 90 s keep and its
  `findUnarchivedSession` check) now has no server behaviour to answer, and
  the two scenarios that need the lag fail with "the server listed all of 10
  sessions created in new folders".
- **Client kind and visibility on sessions and workspaces** (verified live;
  frames source-derived from the contract). Session objects (list, get,
  create, the `session` global event) and workspace objects (`GET
  /api/v1/workspaces`, the `workspace` global event) gain optional
  `client_kind` (`desktop`, `desktop/rc`, `cli`, `cli/web`, `cli/rc`,
  `vscode`, `acp`: the client that created it) and `visibility` (a list of
  `desktop`, `cli`, `vscode`, `acp`: the clients whose lists show it). The
  server reads the caller's kind from the header `x-kimi-caller-client-kind`,
  else from how it was started: `kimi web` is `cli`, and its HTTP callers
  count as `cli/web`. A session the app creates on the bench:

  ```json
  {"id":"session_f58101e9-…","title":"Probe A","client_kind":"cli/web","visibility":["desktop","cli"],"activity":"idle","last_turn_outcome":"completed"}
  ```

  The session list, the workspace list, its `session_count` and the worktree
  inventory now leave out what is not visible to the caller's kind
  (source-derived): on a `kimi web` server, sessions and projects created
  from VS Code or an ACP editor are hidden; sessions from the terminal CLI,
  the desktop app and the web or this app all show, and sessions without
  `visibility` (made before 2.10.0) show everywhere. On the bench a list with
  `x-kimi-caller-client-kind: vscode` returned none of the web-created
  sessions. New routes `GET /api/v1/sessions:importable?target=…` (sessions
  of other client kinds hidden from `target`, grouped by directory, cursor
  paged) and `POST /api/v1/sessions:import {ids, target}` (adds `target` to
  their visibility) serve the desktop app's import flow. **App impact:**
  none; the app sends no client-kind header and ignores the new fields.
- **Smaller changes** (source-derived unless said). `GET
  /api/v1/workspaces/{id}/git/branches` adds an optional
  `worktree_unavailable_reason` (`not_git_repo`, `repo_subdirectory`,
  `invalid_git_metadata`, `empty_repo`, `git_unavailable`,
  `git_check_failed`) next to `is_repo:false`; the web client keeps its one
  message "The current project is not a Git repository." and uses the reason
  only internally. `GET`/`POST /api/v1/config` gain an optional
  `update_channel` (`latest`, `canary`, `stable`). `POST
  /api/v1/oauth/logout` accepts `reason:"revoked"`, and OAuth workspace names
  may be empty. A session created with a `title` now gets a custom title and
  keeps its `updated_at`. A `session` event for an archive carries the closed
  session's facts (no running activity). Stopping a prompt right after
  sending it (`…/prompts/{id}:abort` before the turn starts) cancels it
  instead of letting it run later. The conversation feed now builds deltas
  and `retry` from the engine's loop events (`llm.delta.part`, `llm.retry`):
  the frames the app reads keep their shape, and the suite's streaming,
  retry and steer scenarios pass. `/meta` is unchanged apart from the
  version (same `capabilities`, same experimental flags).

**Drift notes for 2.9.1 (not migrated yet; the rest of this document still
describes 2.9.0).** The drift from 2.9.0 to 2.9.1 is **one behaviour change
on the wire: a tool call whose arguments are invalid is now a failed
`tool_call` item instead of a hidden retry; no route, frame, field or enum
changed shape**. Reviewed through a local diff of the two release tags
(60 files): nothing under `packages/kap-server` changed (its published
contract included), and the web bundle differs only in its build stamp
(date and commit strings). The three changes are in `packages/core` and
`packages/agent-core-v2` (`apps/kimi-code/CHANGELOG.md`, 2.9.1). The
unchanged end-to-end suite passed against 2.9.1 (2026-12-09: 123 scenarios,
0 failures, no "Dropping undecodable" in logcat). Live verification used the
end-to-end bench on servers `2.9.1` and `2.9.0` with the testkit fake model,
side by side, the model scripted to send three Bash calls in a row: one with
truncated JSON arguments (`{"command": "echo hi`), one with blank arguments
and one with `{}` (missing `command`).

- **Invalid tool-call arguments become a failed tool call** (commit
  `4de5b72`, PR 6070; verified live). On **2.9.0** the server hid such a call:
  `item.started` (`stage:"input"`), then `item.removed`, the step ended
  `outcome:"failed"`/`finish_reason:"error"`, and a `turn.updated` `retry`
  named the problem before the model was asked again (the turn's steps
  re-used index 1):

  ```json
  {"type":"item.removed","turn_id":"t_2e1b989097d5","item_id":"call_0_0",…}
  {"type":"turn.updated","turn_id":"t_2e1b989097d5","step":{"index":1,"outcome":"failed","started_at":"2026-12-09T04:37:01.188Z","ended_at":"2026-12-09T04:37:01.217Z","finish_reason":"error"},…}
  {"type":"turn.updated","turn_id":"t_2e1b989097d5","retry":{"attempt":1,"next_attempt":2,"max_attempts":10,"delay_ms":0,"error":{"name":"invalid_tool_arguments","message":"Tool call \"Bash\" was not executed because its arguments were invalid: Tool arguments are not valid JSON. Generate a new tool call with valid arguments."}},…}
  ```

  On **2.9.1** the call stays in the conversation: `item.started`
  (`stage:"input"`), `item.updated` `set:{stage:"executing", input:{}}`, then
  `item.ended` with **`outcome:"failed"`**, **`input:{}`** whatever the model
  sent, and the reason as the usual `error` string; the step ends
  `outcome:"completed"`, `finish_reason:"tool_use"`, no `retry` is sent, and
  the model receives the same text as the call's result and goes on. Verbatim
  (session id trimmed):

  ```json
  {"type":"item.ended","turn_id":"t_c6afb3405651","item":{"type":"tool_call","item_id":"call_0_0","step_index":1,"status":"ended","created_at":"2026-12-09T04:36:28.015Z","name":"Bash","input":{},"started_at":"2026-12-09T04:36:28.015Z","outcome":"failed","error":"Invalid args for tool \"Bash\": Tool arguments are not valid JSON: Unterminated string in JSON at position 20 (line 1 column 21)\n\nReceived arguments:\n{\"command\": \"echo hi\n\nUpdate the arguments and call the tool again.","ended_at":"2026-12-09T04:36:28.016Z"},"session_id":"session_959f…","agent_id":"main"}
  ```

  The `error` text is `Invalid args for tool "<name>": <issue>\n\nReceived
  arguments:\n<what the model sent, cut at 2000 characters>\n\nUpdate the
  arguments and call the tool again.`; for a schema failure the issue reads
  like `must have required property 'command'` and the received arguments are
  the parsed object, pretty-printed. The turns page holds the same failed
  items after a reload, so they survive it. The `invalid_tool_arguments`
  error kind is gone from the engine: a `retry` whose `error.name` is
  `invalid_tool_arguments` no longer exists (the other retries, e.g. HTTP
  503, are unchanged). **App impact:** none that breaks. The app already
  renders a failed tool call: on 2.9.1 the Bash row reads "Bash ✗" with no
  description (the input is `{}`), its tool group reads "N tool calls ·
  error" even though the turn recovered, and expanding the row shows `{}`
  then the error text (checked on the emulator with a throwaway scenario,
  2026-12-09). On 2.9.0 such a call left no row, since the server removed
  the item. The app has no code for `invalid_tool_arguments`.
  Covered by the pin ticket (240), which adds a scenario for it.
- **Unknown provider fields kept per model** (commit `b2f47b8`, PR 5871;
  engine-internal). Extension fields an OpenAI-compatible provider adds to
  assistant content parts and tool calls (e.g. Gemini thought signatures) are
  stored under a `passthrough` key and replayed only to the same endpoint and
  model. The agent state snapshot (`state-manifest.d.ts`) gained an optional
  `passthrough` on text and think parts; no conversation item carries it.
- **Tool parameter schemas normalised** (commit `2d03874`, PR 6078;
  engine-internal). A tool registered without a top-level `type` gets
  `type:"object"` and empty `properties`, so MCP tools with empty schemas no
  longer fail strict providers. Source-derived: the tools catalog (`GET
  /api/v1/tools`) may show `{"type":"object","properties":{}}` for such a
  tool where it showed the raw schema; the app does not read tool
  parameters.

The drift from 2.8.1 to 2.9.0 is **additive on the wire: one new item
outcome (a failed compaction), per-session git worktrees, two agent-frame
fields, a UI-preferences store, and deprecations on the prompt body; no route,
frame or field the app uses was removed or reshaped**. Reviewed through the
GitHub API and a local diff of the two release tags (250 commits):
`packages/kap-server/src`, its published contract
(`packages/kap-server/schema/contract.txt`) and `apps/kimi-code/CHANGELOG.md`.
The unchanged end-to-end suite passed against 2.9.0 (2026-12-04: 112
scenarios, 0 failures). Live verification used the end-to-end bench on server
`2.9.0` with the testkit fake model.

- **A failed compaction is now a conversation item** (commit `e74f1428`;
  verified live). When a compaction's model request fails, the server opens a
  `system` turn holding one `system`/`compaction` item with
  **`outcome:"failed"`** and an **`error`** object, ends the turn, then sends
  the two notices it already sent before. The same item is in the turns page
  afterwards, so it survives a reload. Frames in Compact → WebSocket sequence;
  item shape in Conversation → Items. The web client renders it as "Context
  compaction failed" ("Auto-compaction failed" for an automatic one) with the
  error's details. **App impact:** the app decodes an item's `error` as text
  (a tool call's) or as an object (a compaction's) and shows the failed item
  as a "Context compaction failed" row with the error's `message` (ticket
  233).
- **Per-session git worktrees** (commits `48de2e11`, `a9787719`, `9304e3b2`,
  `afd95a25`; verified live). The session object gained an optional
  **`worktree`** (Sessions → List); `POST /api/v1/sessions` accepts
  **`worktree:{source_branch, include_local_changes?, use_remote?}`** and
  holds a prompt sent while the setup runs (Sessions → Create); `POST
  …:delete` takes `{remove_worktree?, delete_branch?}` (Sessions → Delete).
  New routes: `GET /api/v1/workspaces/{id}/git/branches` →
  `{is_repo, head_branch?, dirty, remotes[], branches:[{name, committed_at,
  remote_ref?, remote?, remote_source?}]}` (verified:
  `{"is_repo":true,"head_branch":"main","dirty":false,"remotes":[],"branches":[{"name":"main","committed_at":"2026-12-04T04:39:51.000Z"}]}`);
  `POST /api/v1/sessions/{id}/worktree:retry|cancel|use_local|recreate`
  (each returns the updated session; verified for the first three, Sessions
  → Worktree actions); `GET
  /api/v1/worktrees` (verified: one item `{path, name, repo_root,
  workspace_id, workspace_name, branch, origin:"product", sessions:[{id,
  title, archived, busy}]}`), `POST /api/v1/worktrees:inspect|remove|lookup`.
  New error codes in Response envelope. **App impact:** the new-session
  dialog offers a worktree for a git repository and the chat follows the
  setup (Sessions → Create, Workspaces → Git branches; ticket 234); the chat
  stops a running setup and retries or gives up a failed or stopped one
  (Sessions → Worktree actions; ticket 235); deleting a session asks
  whether to remove its worktree and branch (Sessions → Delete; ticket 236).
- **Agent frame: `missing_model` and `profile_revision`** (commit `f89a339b`;
  WebSocket → Session frames). The app reads `missing_model` (a send on such
  a session first writes the default model); neither client reads
  `profile_revision`.
- **Prompt body: per-prompt settings deprecated** (commit `f89a339b`). The
  published schema marks `model`, `thinking`, `permission_mode`, `plan_mode`,
  `swarm_mode`, `goal_objective` and `goal_control` of `POST …/prompts` and
  `…/steer` as deprecated; they are still accepted and applied (the suite's
  model, effort, permission and swarm scenarios pass). The web client's main
  composer sends none of them (only `prompt_id`, `content`, `metadata`,
  `skills`; its side chat still does) and writes picks through `POST
  …/profile`. **App impact:** the app sends none of them either and writes
  each pick through `POST …/profile` when it is made (ticket 237).
- **Errors carry `provider_error_code`** (source). The error object of turns,
  turn pages and the failed-compaction item gained an optional
  `provider_error_code` (the provider's own code).
- **UI preferences** (commits `5eb183d9`, `cdff1c8b`). `GET|PATCH
  /api/v1/ui-preferences` and `POST /api/v1/ui-preferences:import` keep the
  web client's sidebar order, pins and onboarding state; every connection
  receives a global **`ui_preferences`** frame on change (WebSocket → Global
  events); error codes `40942` (type mismatch) and `41306` (too large). Web
  layout state only; the app ignores the frame.
- **Config: nested `experimental`, warnings** (commits `a731006e`,
  `262d0ce4`). `experimental` in `GET|POST /api/v1/config` and in the global
  `config` frame is now `{cli?:{<flag>:bool}, desktop?:{<flag>:bool}}`
  instead of a flat map. Both gained `warnings:[{domain?, message}]` naming
  invalid `config.toml` sections; a new connection receives one `config`
  frame with them when the config has any (WebSocket → Global events).
- **`/meta`** (commit `a731006e`; verified live). Gained
  `experimental_beta`, `experimental_features[]` and three experimental
  flags; `wait_for` is no longer on by default (Meta). The app reads none of
  these.
- **Projects follow git checkouts** (commit `e6b16c44` and the
  workspace→project renames). Directories of one git repository, its
  worktrees included, belong to one project. `POST /api/v1/sessions` accepts
  a `workspace_root` inside the workspace or in another checkout of the same
  repository (Sessions → Create). `POST /workspaces/{id}/primary` on an
  implicit workspace answers `40941`.
- **Smaller changes, no app impact:** the `:undo` refusal's data gained
  snake-case `requested_count`/`undoable_count` (the camel-case keys stay,
  deprecated); capability installs moved to `POST
  /capabilities/{id}:install|:request-permissions`; `GET
  /oauth/workspaces` and `POST /oauth/workspaces/switch` (business
  workspaces); providers gained `display_name`; plugins gained `managed`;
  session warnings may include `managed-policy-fallback`.
- **Engine behaviour, wire-invisible:** MCP tools load on demand by default
  (`357a3118`; the tools catalog's content may differ); a compaction sends the
  whole history (`2def6b44`); turning swarm mode on no longer injects a
  reminder into the conversation (`ccbe111d`); organization policy files
  (`7e16ccdd`); deleted sessions stay out of refreshed lists (`fdd8d24`).
  The web bundle moved from `dist-web/` to `web-dist/` in the npm package
  (`6954ab68`).
- **Session list index lag still there.** With the server's default index
  (`[database] base = true`), a session created in a new folder was listed,
  then gone 0.5 s later, in 2 runs of 3 (polled for 20 s): same behaviour as
  2.8.1, which the app already handles (Sessions → List).

The drift from 2.8.0 to 2.8.1 is **none on the wire**: the patch release
touches one provider client and one engine tool-lifecycle filter, and no
frame, route, field or enum changed shape. The nightly job's
`pending-changelog.md` covered 2.8.0→2.8.1 (4 commits), reviewed through the
GitHub API: `4849d86d` aborts Google GenAI requests and forwards streamed
usage (`packages/core/src/llm/builtin/protocol/google-genai/`), `0a9c794c`
unloads only previously declared dynamic tools in the tool-select service
(`packages/agent-core-v2/src/agent/toolSelect/toolSelectService.ts`),
`2ad500f9` adds changeset notes and `62402f17` is the release commit. No file
under `packages/kap-server` or the agent-core-v2 wire definitions changed.
Live verification used server `2.8.1`, started
`2026-11-26T19:23:24.034Z`.

- **Google GenAI: request abort and streamed usage** (commit `4849d86d`;
  engine/provider-internal). The Google provider now passes its abort signal
  into `generateContent`/`generateContentStream` and reports usage as soon as
  a chunk carries it, even without a finish reason. Wire-visible only as more
  accurate `context`/step usage on Google-backed models; this server's
  configured providers are DeepSeek and Kimi, so nothing changes here.
- **Tool-select unloads only previously declared dynamic tools** (commit
  `0a9c794c`; engine-internal). The lifecycle-announcement shaper now filters
  each removed tool name against the set this session declared, so a removal
  announcement for a tool the session never had keeps its original text. It
  shapes model-facing messages only; no tool item, catalog or frame shape
  changed.
- **App impact: none.** The core-loop shapes below were re-probed live on
  2.8.1 and match 2.8.0: `/meta` (same 10 capabilities, 4 flags, 18 features,
  `home_dir`), the session object (including `workspace_root`/
  `environment_id`), flat/grouped lists, create/get/`:wait`/`:continue`/
  `:fork`/`:archive`/`:restore`/`:delete`/`:reload`/`:takeover`, one full
  prompt round-trip (`turn.*`, `item.*`, `task`, `todo`, `context`, `agent`,
  `session` frames; `turn.ended.continuation:"none"`), steer (queue +
  `prompts:steer` → next-turn opener), cancel + `:continue` (interrupted
  turn, then a fresh agent turn), questions (pending list, answer, dismiss),
  approvals (manual Bash), `:compact` with `{}` and `{"instruction":…}`
  (system turn, counters, both `40910`s), foreground/background sub-agents
  (`task` frames, `agent_refs`, the completion turn), the `TodoList`
  contract, files (upload/download/`Range`/delete, image prompt →
  `session_media`), the context routes (summary/items/detail/`40403`),
  `:btw`/`:close` (`40939` on main), child-agent turns, workspaces, search
  (`50001`), title generation (`40923`), rating (`{"appearance":null}`),
  and `/status`, `/snapshot`, `/tasks`, `/messages`, `/questions`,
  `/approvals`, `/goal` and `/api/v2/sessions` all 404. Two content
  observations, not shape: with `?session_id=` the tool catalog resolves
  **32 tools (27 builtins + 5 MCP)** — the kiln MCP server published no tools
  in this run — while the bare route answered `[]` because the most recent
  session was cold; and an answer map keyed by question text (instead of the
  item id) flattens to the raw `option_id` (see Interactions). No breakage
  ticket and no improvement ticket: 2.8.1 adds no client capability.

The drift from 2.7.3 to 2.8.0 is **four additive surfaces (session naming,
`:continue`, context inspection and side-channel agent close), one new turn
field, and `/meta` bookkeeping; no existing frame, route body or enum changed
shape**. The nightly job's `pending-changelog.md` covered 2.7.3→2.8.0 (117
commits), reviewed through the GitHub API. The protocol-bearing commits are
`13b09d99` (sessions name their project root and environment), `b695ed92`
(`POST /sessions/{id}:continue`), `638fd94b` and `ca71dc29` (context usage and
the session context-inspection routes), `ba2491ca` and `ecc92e33` (`turn.ended`
replaces `loopEnd` with `continuation`), `f9ee8bbf` (agent `:close` and the
`agent_close` capability), `cafb392f` (session frames report the current pending
interaction), `314a6bd9` and `253212d2` (the `subagent_fork` and `tool-select`
experimental flags are gone), and `c0e9faf0` (statically read-only Bash
commands are approved without an interaction). Live verification used server
`2.8.0`, started `2026-11-25T19:23:26.999Z`.

- **Sessions name their project root and environment** (commit `13b09d99`;
  verified live). The session object gained optional **`workspace_root`** and
  **`environment_id`**; `cwd` is still present but marked deprecated in the
  wire schema. A local session reads `workspace_root` equal to `cwd` and
  `environment_id:"local"`:

  ```json
  {"id":"session_d112f970-2354-4696-8f2e-397104211917",
   "workspace_id":"wd_spike_6baf4c130e63","workspace_root":"/path/to/project",
   "cwd":"/path/to/project","environment_id":"local","title":"drift 2.8.0 probe",
   "created_at":"2026-11-25T19:25:18.650Z","updated_at":"2026-11-25T19:25:18.650Z",
   "activity":"idle","pending_interaction":"none","archived":false}
  ```

  `POST /api/v1/sessions` accepts a top-level **`workspace_root`** in place of
  the legacy `cwd`/`metadata.cwd`; when more than one spelling is sent they
  must agree, and a mismatch answers `40001` (verified live:
  `"cwd: cwd (/x) must equal workspace_root (/y)"`). The legacy
  `metadata.cwd` create body still works and still derives the workspace.
  `GET /api/v1/sessions/{id}/environment` answers
  `{workspace_id, environment_id, cwd?}` and `GET .../environments` lists
  `{environments:[{environment_id,type:"local"|"ssh"|"docker"|"command",
  status,connect_error?}]}` — both unchanged; a local session reads
  `{"workspace_id":"wd_…","environment_id":"local"}` and one
  `{"environment_id":"local","type":"local","status":"ready"}` entry.
- **`:continue` resumes an interrupted or failed turn** (commit `b695ed92`;
  verified live; the `session_continue` capability). `POST
  /api/v1/sessions/{id}:continue` takes **no body** and answers
  `{"continued":true}`. It is accepted only when the latest main-agent turn
  ended `interrupted`, or `failed` with an `end_reason` other than `blocked`;
  otherwise it answers the new **`40940`** `"session … has no interrupted or
  failed turn to continue"`. A busy session answers **`40901`**. The resumed
  work starts a fresh `agent` turn (verified live: the interrupted turn was
  `turn_number:4`, the continuation `turn_number:5`); it injects a hidden
  system-reminder user message, so **no visible `user_message` item is
  appended** and the turn opens directly with the model's next output.
  `:continue` on a session whose last turn was itself a cancelled
  continuation is accepted again.
- **Context inspection routes** (commits `638fd94b` and `ca71dc29`; verified
  live). Three read-only routes, no WebSocket frame:
  - `GET /api/v1/sessions/{id}/context/summary` (optional `agent_id` query) →
    `{session_id, agent_id, captured_at (epoch ms), model?, tokens:{used,max?},
    groups:[{role,count,tokens}]}`. `role` groups are `system`, `definition`
    (one per tool), `user`, `reminder`, `assistant`, `tool` and `compaction`;
    `tokens.used` is the measured count when the session has one, otherwise a
    scaled estimate.
  - `GET /api/v1/sessions/{id}/context/items?agent_id?&role=…&offset=&limit=`
    → `{summary, tools:[<item>], items:[<item>], total, has_more}`. `role`
    may be repeated, one value per param; `limit` is 1–500 (default 100). An
    item is
    `{id, role, segment?("thinking"|"reply"|"tool_call"), name?, sequence?,
    preview, tokens, has_media}`. Tool definitions ride `tools` separately and
    only appear in `items` when `role=definition` is requested.
  - `GET .../context/items/{item_id}` (optional `agent_id` query) → the same item without
    `preview`, plus `parts[]` (`{kind:"text"|"think"|"definition"|"function"|
    "media", text?, name?, tokens?, data?}`) and `raw` (the engine message or
    tool object, with encoded media redacted). Ids are `system`, `tool-<n>`
    and `message-<index>[-part-<n>|-call-<n>]`; an unknown item answers
    **`40403`** `"Context item not found: …"` (verified live), an unknown
    session `40401`.
- **`turn.ended` gains `continuation`** (commits `ba2491ca`, `ecc92e33`;
  verified live). Every turn header may now carry
  `continuation:"turn"|"background"|"none"`, replacing the engine's internal
  `loopEnd` boolean. Live: a turn that ended because a steered prompt opened
  the next turn read `continuation:"turn"`; a turn whose background sub-agent
  was still running read `continuation:"background"` (and the session frame
  read `activity:"background"`, `last_turn_outcome:"completed"`); an ordinary
  finished turn, and a turn that failed before the model answered, read
  `continuation:"none"`. The same field rides `turn.started` (absent there)
  and the REST turns page.
- **Close a side-channel agent** (commit `f9ee8bbf`; verified live; the
  `agent_close` capability). `POST /api/v1/sessions/{id}/agents/{agent_id}:close`
  closes a `btw` side-chat agent and answers `{"closed":true}`. The main agent
  answers the new **`40939`** `"Agent \"main\" is not a side-channel agent and
  cannot be closed"`; an already-closed or unknown agent `40401`; an unknown
  action `40001` (`"unsupported action: agent-2:nope"`). Start a side chat
  with `POST /api/v1/sessions/{id}:btw` → `{agent_id}` (unchanged).
- **`/meta` bookkeeping** (verified live). `capabilities` gained
  `agent_close` and `session_continue` (10 entries) and the payload gained
  **`home_dir`** (the server's home directory, an absolute path).
  `experimental_flags` lost **`subagent_fork`** (commit `314a6bd9` removed the
  experimental subagent context forking) and **`tool-select`** (commit
  `253212d2` legalized deferred tools in the resolver), leaving four flags:
  `notify_user`, `wait_for`, `prompt_prediction`, `tower`. The 18-entry
  `features` list is unchanged.
- **Session frames report the pending interaction** (commit `cafb392f`;
  verified live). Every `{"type":"session","change":"updated"}` frame now
  carries the session's current `pending_interaction`, recomputed when the
  frame is sent. The live approval and question probes saw
  `pending_interaction:"approval"`/`"question"` on the session frame that
  accompanied the interaction, instead of a stale `"none"` — clients that
  upsert the session object no longer need a REST poll to clear a pending
  badge.
- **Read-only Bash is approved without an interaction** (commit `c0e9faf0`;
  observed live). In `permission_mode:"manual"`, a statically read-only Bash
  command (`echo …` was probed) ran without a pending `approval` interaction;
  a mutating command (`rm -rf …`) still raised one with the usual
  `{tool_name,action,tool_input_display,expires_at}` request. A client that
  waits for an approval card before a tool's output must not assume every
  manual-mode Bash call produces one.
- **Engine-internal, wire-invisible** (reviewed, no client change):
  `9dadda17` labels user media with its local session path and materializes
  steered media (the wire still shows the `session_media` attachment and the
  text part; the path stays in the model-facing message and the compaction
  summary); `1ef139e6` delivers subagent model choices through a system
  reminder (no session-field change); `16550990` records measured tool
  durations in engine attributes (no `duration_ms` appears on `tool_call`
  items); `c7d3576d`, `17613196`, `a3de86aa`, `701bb530` and `94927667` are
  conversation-fold/loop internals.
- **App impact: none new breaking.** The session object, conversation, prompts,
  steer, cancel, compact, interaction, todo, sub-agent and file shapes above
  were re-probed live and match 2.7.3 byte-for-byte apart from the additive
  fields. The app's pre-existing 2.7 drift (tickets 197–213) is unchanged; the
  new fields only extend it. Improvement tickets from this run: 214
  (`:continue`), 215 (`continuation`), 216 (context breakdown), 217
  (`workspace_root` on create).

The drift from 2.7.2 to 2.7.3 is **one additive REST surface (feedback), one
model-recovery fix and one additive tool-state family; no core-loop frame,
route body or existing enum changed**. The nightly job's `pending-changelog.md` covered
2.7.2→2.7.3 (6 commits). Only `2348f531` (sessions whose saved model became
unavailable), `fce3af9e` (feedback routes and reply attribution) and
`f81c924b` (MCP OAuth tool state) change server-visible behaviour; the rest
is desktop/web UI, engine-internal MCP probing and CI. Live verification used
server `2.7.3`, started `2026-11-23T19:23:56.698Z`.

- **`/meta` gains `feedback`** (commit `fce3af9e`; verified live). The
  capability list is 8 entries now: `websocket`, `file_upload`, `feedback`,
  `fs_query`, `mcp`, `tasks`, `interactions_list`, `session_wait`.
  `features` stays 18 and `experimental_flags` is unchanged. Verbatim
  (`features` trimmed to 5 of 18):

  ```json
  {"code":0,"msg":"success","data":{
    "kimi_agent_protocol_version":"1.0.0","server_version":"2.7.3",
    "product":"kimi-code-cli",
    "capabilities":{"websocket":true,"file_upload":true,"feedback":true,
                    "fs_query":true,"mcp":true,"tasks":true,
                    "interactions_list":true,"session_wait":true},
    "server_id":"01M84XTVK0MZ6G16J4HHSMR892",
    "started_at":"2026-11-23T19:23:56.698Z",
    "open_in_apps":[],"dangerous_bypass_auth":false,
    "experimental_flags":{"notify_user":false,"wait_for":true,
                          "prompt_prediction":false,"subagent_fork":false,
                          "tower":false,"tool-select":false},
    "features":[{"name":"skill","state":"Active","meta":{}},
                {"name":"btw","state":"Active","meta":{}},
                {"name":"promptPrediction","state":"Active","meta":{}},
                {"name":"dateChange","state":"Active","meta":{}},
                {"name":"plan","state":"Active","meta":{}}]},
   "request_id":"01M84XTV…"}
  ```

- **New feedback routes** (same commit; source-derived, only the `40001`
  validation envelope probed live: submitting feedback sends data to Kimi's
  service, which this probe does not do). `POST /api/v1/feedback` takes a
  discriminated union: a global report
  `{kind:"global", source:"sidebar"|"command", category:"bug"|"suggestion"|
  "other", content (1–2000 chars), session_id?, client?:"desktop"|"web",
  upload_session?, upload_logs?}` or a reply rating `{kind:"turn",
  session_id, turn_id, reply_id?, rating:"up"|"down", client?}`; it answers
  `{feedback_id}`. `PATCH /api/v1/feedback/{feedback_id}` adds details
  (`{kind:"details", reasons:[…], content?, upload_session?}`) or cancels
  (`{kind:"cancel"}`). `POST /api/v1/feedback/{id}/attachments?kind=media|
  diagnostics` takes one multipart `file` (images ≤10 MiB, video ≤100 MiB,
  diagnostics zip ≤500 MiB) and answers `{upload_id}`;
  `POST /api/v1/feedback/{id}/attachments/session` exports and uploads the
  named session (`{session_id, host_id?}`); `POST
  /api/v1/feedback/session-archives` prepares an expiring session-only zip
  (`{file_id, size}`, 24 h TTL). Validation failures answer `40001`, a
  missing or wrong bearer token `40101`, an unknown session/turn `40401`, an
  oversized attachment `41301`, and a rejected feedback record the new
  **`40936`** (`feedback_rejected`). There is no WebSocket feedback event.
  The client enum is `desktop`|`web` only: an Android caller is recorded as
  `desktop` unless it claims `client:"web"`, so this surface is out of scope
  for the app. `GET /api/v1/client-configs/feedback_form` is now a registered
  config (verified live):
  `{version:1, reply_reasons:{negative:[{id,label:{zh,en}}…],
  positive:[…]}, learn_more_url?:{en,zh}}`.
- **A session whose saved model was removed opens again** (commit `2348f531`;
  source-derived from the 2.7.3 conversation contract test, because probing it
  needs a config edit and a server restart). The session loads its history and
  the main agent's `agent` frame omits `model`/`thinking`. After the `turns`
  page the server sends one warning notice, once per subscribe:
  `{"type":"notice","level":"warning","title":"<the removed alias>",
  "code":"model.not_configured", …}`. A prompt that does not override the
  model runs on the configured default; the session's stored alias stays as
  it was. This is the first `notice` sent at subscribe time (all earlier ones
  were turn-time). Verified live on 2.8.1 (2026-12-02, verification log).
- **Turn-end model attribution stays engine-internal** (commit `fce3af9e`).
  The engine's `TurnEnded` payload gained optional
  `replyModel:{provider,model}` and
  `modelSteps:[{step,role:"step"|"subagent",model,provider,isKfc,requestId?}]`;
  `packages/kap-server` consumes them for the feedback rating and never adds
  them to the conversation. A live `turn.ended` frame on 2.7.3 still carries
  only the turn header (`turn_id`, `ordinal`, `kind`, `status`,
  `turn_number`, `started_at`, `steps`, `usage?`, `outcome`, `ended_at`,
  `duration_ms`, `error?`). No client change.
- **MCP OAuth tool state** (commit `f81c924b`; additive). A built-in MCP auth
  call carries `display:{kind:"generic",summary,detail:{kind:"mcp_oauth",
  serverName}}`. While it waits, the tool item's `fields` map gains
  `"mcp.oauth.authorization_url":{waitId,serverName,authorizationUrl,
  expiresAt}`; a reconnect sets `fields["mcp.oauth.reconnecting"]:true`. A
  failed flow ends with `note:"mcp.oauth.cancelled"|"mcp.oauth.expired"|
  "mcp.oauth.reconnect_failed"` and no longer appends the authorization URL
  to the error output. The URL is dropped from the item when the call ends.
  No frame or route shape changed; the app has no MCP auth surface.
- **App impact: none breaking.** The session/list/conversation/prompt/steer/
  cancel/compact/interaction/todo/sub-agent/file shapes above were re-probed
  unchanged. The one app-visible addition is the `model.not_configured`
  warning: the app decodes no `notice` frame today, so ticket 198 will surface
  it as a banner, and improvement ticket 213 clears the stale per-session
  model so the next prompt stops carrying the dead alias.

The drift from 2.7.0 to 2.7.2 is **a patch release with one durability
guarantee, one fork-slicing fix and no wire-shape change — plus several
route/field corrections the previous revision of this document missed (two of
them from 2.7.0's `b9574579`, the rest stale text from older revisions)**.
The nightly job's `pending-changelog.md` covered 2.7.0→2.7.2 (11 commits);
only `07e61204` touches `packages/kap-server`. `170c729e` and `f0ea8ac1`
change `packages/agent-core-v2` — the latter adds engine events that
kap-server does not forward. Live verification used server `2.7.2`, started
`2026-11-20T19:23:54.093Z`.

- **`:wait` is durable now** (commit `07e61204`; answer shape unchanged,
  verified live). `POST ...:wait` flushes every agent's wire records and the
  session metadata before it answers `timed_out:false`, so a server that
  crashes right after the reply restarts with the same turns. The body, the
  `timeout_ms:0` fast path and the 40401 family are unchanged: a busy probe
  with `timeout_ms:0` answered `timed_out:true` in 69 ms, and a 15 s wait
  blocked ~4.9 s until the turn ended, after which `GET .../turns` held the
  ended turn.
- **Fork slicing normalizes legacy steer records** (commit `170c729e`;
  behavior only). `:fork` now normalizes legacy turn-steer records before it
  slices the source history, so `turn_index` forks of sessions written by
  older binaries keep the restored turn ids aligned. The fork answer and the
  copied turns are unchanged; a live `{"turn_index":0}` fork copied the
  source turn with the same `turn_id` and ordinal.
- **New `loop.drained` / `loop.idle` engine events** (commit `f0ea8ac1`;
  `packages/agent-core-v2` plus the new optional `loopLifecycleEvents` field
  on the SDK session status; source-derived): shape
  `{type:"loop.drained"|"loop.idle", generation, time?}`. **They are not
  forwarded by `packages/kap-server`'s WebSocket transport** — no such frame
  exists on `/api/v1/ws`, so clients of this server never see them.
- **Doc corrections found live (the first two are 2.7.0's `b9574579`,
  missed last run):**
  - `POST /api/v1/client_configs` is **gone**; the route is now
    `GET /api/v1/client-configs/{name}` (verified live; the old path is a
    plain HTTP 404). The `{name, config}` payloads are unchanged.
  - `GET|PATCH /api/v1/sessions/{id}/goal` are **gone** (plain 404s;
    `POST .../goal` hits the action catch-all as `40001 "unsupported action:
    goal"`). The `goal` WS frame still exists and still carries the goal.
  - A system turn (compaction) **omits `turn_number`** instead of sending
    `null`; treat an absent key as null.
  - An answered `single` question flattens to the **option label**
    (`{"Coffee or tea?":"Coffee"}`); the 2.7.0 capture of
    `{"Coffee or tea?":"opt_0_0"}` was an anomaly. The value is informational.
  - A corrupted session-list `page_token` answers **`40922`**
    (`page_token is corrupted; discard it and restart from the first page`),
    not the `40001` the previous revision recorded.
  - Older stale text: `POST /api/v1/workspaces/{id}/add-dir` (gone before
    2.6.3) and `POST /api/v1/mcp/servers/{id}:restart` (gone in 2.7.0) are
    plain 404s; `GET /api/v1/mcp/servers` returns a bare array of
    `{name, config, source, origin, mutable}`, not `{servers:[…]}`.
- **App impact: one breakage.** `ModelsRepository.fetchClientConfig` still
  POSTs `/api/v1/client_configs`, a 404 now, so the `model_switch_confirm`
  gate and the `effort_switch_confirm` descriptions silently disappear
  (`getOrNull()` → null). Ticket 212 moves the call to the GET route. No
  other app-visible drift: sessions, conversation, tasks, interactions,
  todos, files and compaction are byte-identical to 2.7.0.

The drift from 2.6.3 to 2.7.0 is **a session- and transport-level refactor
around an unchanged conversation protocol: turns, items, the interaction
frame, task frames, the prompt ACK and the file routes are byte-identical to
2.6.3, while the session object, every global push, one state frame and
several routes changed**. The nightly job's `pending-changelog.md` covered
2.6.3→2.7.0 (72 commits). The protocol-bearing commits are `f538d534`
(sessions and MCP converged onto `/api/v1`; the `/api/v2` session table is
gone), `2f33641b` (compact session state, unified global events, snake_case
contracts), `b9574579` (deprecated routes removed: session abort became
cancel, `/messages` was deleted, both `/goal` routes and the old
`client_configs` POST went with it — the last two missed by the first
revision of this drift report, corrected under 2.7.2 above), `84439d5f`
(agent-to-agent `:wait`, the pending
interactions list and `/kap.md`), `baa7b4bc` (`product` and
`kimi_agent_protocol_version` in `/meta`) and `13d363e1` (SSH hosts:
`event.host.changed`, `hosts=include`, out of scope here). `482936af` adds
prompt prediction behind a flag that is off on this server. Live verification
used server `2.7.0`, started `2026-11-19T19:23:54.427Z`.

- **The session object is compact now.** `busy`, `main_turn_active`,
  `last_turn_reason`, `agent_config`, `usage`, `permission_rules`,
  `message_count` and `metadata.cwd` are gone. The same object is served by
  list, create, get, fork, archive's restore answer and reload — verbatim
  from a fresh create:

  ```json
  {"id":"session_cea6…","workspace_id":"wd_spike_…","cwd":"/path/to/project",
   "title":"drift 2.7.0 probe","created_at":"2026-11-19T19:25:42.967Z",
   "updated_at":"2026-11-19T19:25:42.967Z","activity":"idle",
   "pending_interaction":"none","archived":false}
  ```

  `cwd` is top-level; `metadata` now carries only custom keys. `activity` is
  `"idle"`/`"turn"`/`"background"` — `background` means no main turn is
  running but detached tasks/sub-agents still are. `last_turn_outcome` is
  `"completed"`/`"interrupted"`/`"failed"` and is absent until the session's
  first ended turn. A live session adds `last_prompt`; an archived one adds
  `archived_at` and `archived:true`; `git` is optional (`{branch?,
  pull_request?:{number,state,url}}`, only with `include=git`). The token
  counters are gone, not just dead: the real counts ride the conversation's
  turn/step usage.
- **One list route.** `GET /api/v1/sessions` absorbed the v2 table:
  `view=flat|by_workspace`, `group_page_size`, `sort`
  (`updated_at_desc` default | `updated_at_asc` | `created_at_desc`),
  `archived=false|true|all`, `has_prompt`, `busy`, repeated `activity`,
  `updated_after`/`updated_before` (ISO), `workspace_id` (repeated),
  `include=git`, `fields=id,archived` (the only projection; `page_size` up to
  10000), `page_size`, `page_token`, `page`, `before_id`, `after_id`,
  `include_archive`, `exclude_empty`, `archived_only`, `hosts=include`. The
  flat answer stays `{items, total, has_more, next_page_token?}`; the grouped
  answer is `{groups:[{workspace_id, sessions, total, host_id?}], total,
  has_more, next_page_token?}` — note the group key is `workspace_id`, there
  is no nested `workspace` object, and timestamps are ISO strings (the v2
  epoch-ms shape is gone). `GET /api/v2/sessions` and the v2 batch routes are
  plain 404s (verified live); batch archive/restore live at
  `POST /api/v1/sessions:archive`/`:restore` with the same body and results.
- **`GET .../messages` is gone** (commit `b9574579`; verified live — plain
  HTTP 404). The per-agent turns route is the only conversation read model:
  bubbles and the live chat both come from
  `GET .../agents/{agent_id}/turns` plus the `turns`/`turn.*`/`item.*`
  frames. There is no flattened main-agent history route any more.
- **`:abort` became `:cancel`** (same commit; verified live). `POST
  /sessions/{id}:abort` now answers `40001 "unsupported action: …:abort"`
  (the `{tail}` catch-all, not a 404). The replacement is `POST
  /sessions/{id}:cancel` with optional `{agent_id?, include_background?}`,
  answering `{"cancelled":true|false}`; `include_background:true` also stops
  every detached task of the targeted agents. The turn teardown is unchanged:
  step `interrupted`, turn `interrupted`/`end_reason:"user_cancelled"`.
- **Global events are flat and unified** (commit `2f33641b`; verified live).
  The envelope wrapper (`session_id:"__global__"`, `timestamp`, `payload`) is
  gone; every push is a flat frame with `event_created_at`:
  `{"type":"session", change:"created"|"updated"|"archived"|"restored"|
  "deleted", session:{…}}`, `{"type":"workspace", change, workspace}`,
  `{"type":"config", config, warnings?}` and
  `{"type":"invalidated", kind:"models"|"plugins"}`. `session.meta.updated`
  and `event.session.work_changed` are folded into `session`/`updated`: the
  frame carries the full session object, including `activity`,
  `pending_interaction`, `last_turn_outcome` and `last_prompt`.
  `event.model_catalog.changed` no longer carries `changed`/`unchanged`/
  `failed` — models simply read as invalidated. `event.capability.changed`
  and the new `event.host.changed` keep their own type names. Verbatim from
  the live turn: a `session`/`updated` with `activity:"turn"` at turn start
  and one with `activity:"idle"`, `last_turn_outcome:"completed"` at the end.
- **`usage` is renamed `context`** (same commit; verified live). The frame is
  otherwise identical: `{type:"context", session_id, agent_id,
  event_created_at, context_tokens, max_context_tokens?}`. The `agent` frame
  gained `status:"ended"` in its enum; `idle`/`running` are unchanged.
- **New `GET /api/v1/sessions/{id}/interactions`** (commit `84439d5f`;
  verified live): `{"items":[<pending interaction>…]}`, each item
  `{interaction_id, session_id, agent_id, created_at, tool_call_id?,
  kind:"approval"|"question", request}`. Ended interactions are not listed.
  The WS `interaction` frame is unchanged and still re-sent for every pending
  one after each accepted `subscribe`.
- **New `POST /api/v1/sessions/{id}:wait`** (same commit; verified live):
  body `{timeout_ms?}` (default 15000, max 60000), answering `{session,
  pending_interactions, timed_out}`. It returns immediately when the session
  is not in a main turn or has a pending interaction; otherwise it waits
  until one of those happens or the timeout expires. `timeout_ms:0` is a
  non-blocking snapshot (`timed_out:true` only if a live session is busy).
- **`/meta` changed shape** (commit `baa7b4bc` and `2f33641b`; verified
  live): `kimi_agent_protocol_version:"1.0.0"` and `product:"kimi-code-cli"`
  are new, `backend` is gone. `capabilities` now reads `{websocket,
  file_upload, fs_query, mcp, tasks, interactions_list, session_wait}` —
  `terminal` is gone, the last two are new. `experimental_flags` gained
  `prompt_prediction` (`false` here). `features` has 18 entries
  (`promptPrediction` is new).
- **Smaller drift:** the workspaces list gained `kind`, `additional_dirs`,
  `created_at` and `session_count` (additive); `:fork`, `:archive`,
  `:restore`, `:delete`, `:reload`, `:takeover` and `:compact` still ride the
  `{tail}` action route with unchanged bodies; title generation still answers
  `40923`; global search is still `50001`; the tools catalog still reads 36
  entries (27 builtins + 9 MCP, `ReadMediaFile` present); the models catalog
  still has 12 entries; config still reads `deepseek/deepseek-v4-flash` at
  effort `max` in `auto` mode. `/api/v1/kap.md` is new (a 16 KB agent guide).
- **Interaction answers already took the discriminated union on 2.6.3** —
  `{kind:"single",option_id}`, `{kind:"multi",option_ids}`,
  `{kind:"other",text}`, `{kind:"multi_with_other",option_ids,other_text}`,
  `{kind:"skipped"}` — and still do; the ended frame flattens
  `response.answers` to the chosen option id (`{"Coffee or tea?":"opt_0_0"}`).
  No drift here.
- **App impact.** The chat was already cut off at 2.6.0 (tickets 196–203 and
  205); 2.7.0 adds session/global/route breakage on top: the session row's
  `busy`/`last_turn_reason`/`metadata.cwd` decode as defaults (206),
  the grouped view's `/api/v2/sessions` is 404 (207), both sockets listen for
  global event types that no longer exist (208), the Stop button calls the
  removed `:abort` (209), the `usage` frame rename leaves the context ring at
  zero (210). Ticket 199 loses its "keep `/messages`" clause; 200 can seed
  from the new REST list; 204 was superseded by 208 (its restore frame is
  now `session`/`change:"restored"`); 195's running-prompt delegation is
  `:cancel`. The new `include_background` cancel option is left unused
  (ticket 211 stops background jobs with `task.stop` instead).

The drift from 2.5.3 to 2.6.3 is **the breaking conversation rewrite the
withdrawn 2.6.0 revision described, plus one server-side addition since 2.6.0:
swarm members' background tasks now reach the session task feed**. The nightly
job's `pending-changelog.md` covered 2.5.3→2.6.3 (127 commits). The 2.6.0→2.6.3
slice is 28 commits, and exactly one touches `packages/kap-server`'s wire code:
`a27bd82d` ("forward swarm member task events",
`src/transport/ws/v1/sessionTaskFeed.ts`). The rest is agent-core work
(compaction token counting, replay cost, task-notification restore,
swarm/sub-agent quiescence, model-stream validation, provider usage fixes).
The protocol-bearing 2.6.0 commits are `1dd55786` (conversation turns and
items), `725194d7` (drops the WS handshake and acks), `961b90f9`/`13590cde`
(file history takes `turn_number`), `1424092e` (tool calls link to their task),
`aa125382` (stopped tool calls end `interrupted`), `881e61b4` (a manual
compaction while another runs is `40910`), `b9c18978` (auth/Tower error codes,
no stack traces), `795a214d` (`event.session.restored`), `c87878a7`/`afadca24`
(session create applies `agent_config` and binds the main agent),
`f72dc7e1`/`8fc5e22f` (the `wire.version_too_low` reader-version guard, error
code `40930`) and `b263e80f` (the ported agent-loop runtime core). Live
verification used server `2.6.3`, started `2026-11-17T19:23:56.275Z`.

- **The transcript protocol is gone.** No `transcript.reset`, no
  `transcript.ops`, no op union, no `seq`/`transcript_since` cursor. A session
  subscription now streams a **conversation of turns and items** (see
  Conversation and WebSocket → Session frames): `turns`, `turn.started`,
  `turn.ended`, `turn.updated`, `item.started`, `item.ended`, `item.updated`,
  `item.delta`, `item.removed`, `turns.removed`, `turns.failed` and `notice`.
  Turns and items are built from the agent's persisted records, so REST pages,
  the `turns` frame and a reload after a server restart show the same ids.
- **New REST read model: `GET /api/v1/sessions/{id}/agents/{agent_id}/turns`**
  (verified live, 2.6.0 and 2.6.3): `{turns, has_more}`, newest page by
  default, `before_ordinal` and `page_size` (1–200, default 50) to page older.
  This replaces `GET .../transcript` for every read. `GET .../transcript`,
  `.../transcript/ops`, `.../transcript/user-messages` and `.../transcript/plan`
  are plain Fastify HTTP 404s now (all verified live). `/messages` is unchanged
  and is still the flattened main-agent history (newest-first, `role` filter,
  `GET .../messages/{id}`).
- **No WS handshake, no acks.** `server_hello`, `client_hello` and the `ack`
  frame are gone (commit `725194d7`; verified live). The socket opens straight
  into global events; commands are flat frames with a `request_id` and get one
  `response`:
  `{"type":"response","request_id":"s1","code":0}`. `subscribe` and
  `unsubscribe` replace `subscribe_v2`/`unsubscribe_v2`; `subscribe` takes
  `{request_id, session_id, agent_ids?}` (`agent_ids` defaults to `["main"]`)
  and has no transcript grade or `transcript_since`. An unknown session now
  answers the response with `40401` instead of an ack `not_found`; a malformed
  subscribe answers `40001`; a command without a readable `request_id` closes
  the socket with `1008` (source-derived on 2.6.3: `wsConnectionV1.ts` closes
  before dispatch, though websocat does not surface the close while its stdin
  stays open). A `subscribe_v2` frame is an unknown type and is silently
  ignored (verified live).
- **The heartbeat is a bare ping/pong.** The server sends `{"type":"ping"}`
  every 10 s and expects `{"type":"pong"}`: no `nonce`, no payload. Any
  well-formed inbound frame resets the timer; 20 s of silence closes with
  `1001` (`heartbeat timeout`). Re-verified on 2.6.3: a socket that ponged every
  3 s received pings at +10, +20 and +30 s and stayed open; a silent socket
  received the +10 s ping and then nothing, because the server closed it before
  the next one. The Android app currently answers only a ping with a `nonce`,
  so it will not pong at all.
- **A subscription now delivers state first, conversation last.** After the
  `response`, the server sends the session's pending `interaction` frames, then
  per newly received agent `task.list`, `agent`, `usage`, `goal`, `todo`, and
  finally `turns` (the latest page, running turn included). The old
  `transcript.reset.snapshot.interactions` is gone; the pending interactions are
  now the standalone frames only. A second `subscribe` for the same session
  re-sends **all** pending interactions (verified live with a pending question:
  two pending frames for one interaction).
- **Compaction is a `system` turn.** `:compact` sets `compacting:true` on the
  `agent` frame; the result arrives as `turn.started` + `item.ended` (type
  `system`, `kind:"compaction"`) + `turn.ended`, all with `kind:"system"`. On
  2.6.3 the system `turn.started` already carries `status:"ended"`,
  `outcome:"completed"` and `turn_number:null`; the item carries `trigger`,
  `instruction?`, `summary` and, when the engine reported them,
  `tokens_before`/`tokens_after`/`compacted_count`. A first `{}` compaction on
  a long session omitted all three counters; the following
  `{"instruction":…}` compaction on the same session carried
  `tokens_before:24419`, `tokens_after:23825`, `compacted_count:23`. A
  failed/cancelled compaction pushes a `notice` with
  `code:"compaction.cancelled"` instead. No `context.spliced`, no
  `compaction.*` frames (verified live).
- **Steer cuts the turn and opens a new one.** On 2.6.x a direct `:steer` or a
  `prompts:steer` during a running turn interrupts the active step
  (`outcome:"interrupted"`, `finish_reason:"interrupted"`), ends the turn
  `completed`, and the steered text opens the next turn as a `user_message`
  with `placement:"opener"`. Live 2.6.3 probes: a direct steer mid-text-stream
  interrupted step 1 and removed the partial streamed item with
  `item.removed` before `turn.updated`; a direct steer during a `sleep` tool
  call waited for the tool, ended the turn at the step boundary and opened the
  next turn the same way; a queued prompt steered by id produced the same
  shape. No `placement:"steer"` item was observed. The schema still allows a
  mid-turn `placement:"steer"` merge; treat both.
- **File-history queries take `turn_number`.** `GET .../file-history/changes`
  and `.../content` now require `turn_number` (the turn's engine number, see
  Turns). The old `turn_id` alias was dropped: `?turn_id=20` answers `40001`
  `"turn_number: Invalid input"` (verified live where `?turn_number=20` answers
  `code:0`). `phase` is `start`|`end`; a missing `phase` defaults to `start`.
- **Sub-agents gained structured links.** A `tool_call` item now carries
  `agent_refs:[{agent_id, role:"child"|"member", swarm_index?, task_id?}]` and
  `task_id` once the call runs as a task; a sub-agent's own turns are read with
  `GET .../agents/{agent_id}/turns` and streamed by subscribing with
  `agent_ids:["main","agent-0"]` (verified live). A stopped tool call now ends
  `outcome:"interrupted"` with the output produced so far in `error` (commit
  `aa125382`). **2.6.3:** the swarm fix forwards each member's task to the
  main session feed: an `AgentSwarm` with two members produced four `task`
  frames on the main subscription, each with `kind:"subagent"`,
  `child_agent_id`, `parent_tool_call_id` (the swarm call),
  `swarm_index:1|2`, `phase:"working"` and later `outcome:"completed"`. The
  `AgentSwarm` item's `agent_refs` carry `role:"member"` and the same
  `swarm_index`. Observed nuance: a foreground `Agent` call's ended item has
  `task_id:null` while `agent_refs[0].task_id` names the task; the background
  call's ended item carries both.
- **Session create applies `agent_config` and binds the main agent** (commits
  `c87878a7`/`afadca24`; verified live): `agent_config.model` is bound before
  the session is returned, `agent_config.profile` picks the profile (fixed
  afterwards), and the reserved metadata keys `goal`, `parent_session_id`,
  `child_session_kind` are dropped. The response's `agent_config.model` is the
  bound model, not `""`.
- **`event.session.restored` is broadcast** when an archived session is
  restored (commit `795a214d`; verified live on 2.6.0 and 2.6.3). Archive and
  delete were already broadcast; restore was silent before.
- **New error code `40930` `WIRE_VERSION_TOO_LOW`** (commits
  `f72dc7e1`/`8fc5e22f`): a session journal written by a newer wire reader
  cannot be read by this binary; the public message says to upgrade Kimi Code.
  Auth and Tower errors are now mapped to their codes and Error2 envelopes no
  longer carry `stack` (commit `b9c18978`; re-verified: the 40910 and 40001
  envelopes of this run had no `stack`).
- **New routes and fields seen live but not consumed by the app:** `:undo`
  (`{turn_id}` → `{removed_turn_ids}`, plus the `turns.removed` frame, verified
  live), `:btw` (returns `{agent_id}`), `GET .../children`, `GET
  .../title/generate` (`40923` here), `GET .../environment(s)`, `POST
  .../export` (a ZIP stream), and `GET .../messages/{message_id}` with `40403`
  for an unknown id. `GET .../messages?role=user` filters **after** the page is
  sliced, so a filtered page can be empty with `has_more:true` (verified live:
  `page_size=3&role=tool` returned zero items with `has_more:true`; the param
  is `page_size`, not `limit`).
- **Content drift, not shape:** `/meta` still reports 5 flags and 17 features;
  `GET /api/v1/config` still reads
  `default_model:"deepseek/deepseek-v4-flash"`, `thinking.effort:"max"`,
  `default_permission_mode:"auto"`; the models catalog still has **12
  entries**; the tools catalog reads **36 entries, 27 builtins + 9 MCP**
  (`ReadMediaFile`, `Skill` and `select_tools` present). A session object's
  `usage` counters and `message_count` read **all zeros even after many turns**
  (content drift observed on 2.6.3; do not rely on them). The managed
  `kimi-code/k3` alias still fails after the POST with `provider.auth_error`:
  the turn ends `failed`/`end_reason:"error"` and the server now also pushes a
  `notice` frame (`level:"error"`, `code:"provider.auth_error"`, the message as
  `title`, a JSON string in `detail`). `deepseek/deepseek-v4-flash` completes.
- **App impact: the chat is cut off again.** The app still speaks the 2.5
  transcript protocol: `SessionSocket` sends `subscribe_v2` (ignored now),
  reads `server_hello`/`ack`/`transcript.*` (none exist), and pongs only when a
  `nonce` is present (the server closes after 20 s); `TranscriptColdStart` and
  `TranscriptSyncApi.catchUp` call `/transcript` and `/transcript/ops` (404); `TranscriptFold`,
  `TranscriptSyncApi` and the transcript DTOs decode a protocol that no longer
  exists; the turn-changes screen sends `turn_id` (40001); `SubagentScreen` and
  the compaction UI are built on transcript shapes. Tickets 196–203 cover the
  migration and the file-history parameter; 204 and 205 cover the new
  capabilities (restored-session events, live tool output). Tickets 194 and 195
  are re-scoped to 2.6.3.

The drift from 2.5.2 to 2.5.3 is **small and steer-shaped: one new REST route
(`POST /api/v1/sessions/{id}/steer`), a new steer execution model that
interrupts the active LLM step instead of waiting for it, append-only steer
history, and a `reset` transcript op that now reaches the wire — no route,
frame type or field was removed, and nothing the Android app parses breaks**.
The nightly job's `pending-changelog.md` covered 2.5.2→2.5.3 (5 commits).
The protocol-bearing commit is `e1912c80` ("improve same-turn steer
interactions"): the new direct-steer route in `routes/prompts.ts`, the
`steerIfActive` path through `agent-core-v2`'s loop, turn and prompt-channel
state machines, and the projection change in `agent/loop/projection.ts`; the
API-surface snapshot gains exactly that route. `1b5359d0` ("prune divergent
live transcript steps") makes the transcript service emit a whole-agent
`reset` op when the cold history omits live steps or frames. `c50a55bf` is
Windows-only, `e3c3a120` the web-dist sync and `5af9942e` the release commit.
Live verification used server `2.5.3`, started `2026-11-10T19:23:55.224Z`.

- **New route `POST /api/v1/sessions/{id}/steer`** (commit `e1912c80`;
  verified live 2026-11-10 — see Steer → Steer message content): the body is
  the prompt-submission schema (`content`, `agent_id`, `prompt_id`,
  `skills`, `model`, `thinking`, `permission_mode`, `disabled_tools`, …) and
  the success data is the same `{prompt_id, user_message_id, status,
  content, created_at}`. On an idle session it behaves exactly like the
  prompt POST (fresh turn, ACK `status:"running"`); on a busy session it
  queues and steers in the same request, with no separate submit-then-steer
  round trip. Errors are the prompt POST's (`40401` unknown session with
  `stack`, `40001` invalid/empty `content`, idempotency `40927`, media
  `40407`, the `40931`/`40932` session-conflict family). The ACK reads
  `status:"running"` even when the prompt is actually queued and steered —
  the transcript's `prompt.upsert` is the truth.
- **Steer now interrupts the active LLM request** (same commit; verified
  live). A text/thinking stream is cut at the next drain boundary: the
  current step's `step.upsert` becomes `state:"interrupted"` with the new
  **`endReason:"steered"`**, the steered message lands as a user-role text
  frame in a **new step of the same turn** (`promptIds`, `origin.kind:
  "user"`), the turn stays `running` and later completes normally. A steer
  that arrives while a tool call is streaming is held until that tool
  finishes (the `turn.steer` gate refuses a streaming tool call), then the
  same same-turn continuation happens. There is no `turn.ended` on this
  wire, so no `reason:"steered"` frame; the turn header never leaves
  `running` until its final completion.
- **Steer history is append-only** (same commit; verified live). The message
  projection no longer merges an in-turn user message into the preceding
  user message (`canMergeUserMessage` excludes `origin.inTurn`), so
  `GET .../messages` lists the steered message as its own `role:"user"`
  entry with its own id, instead of folding its text into the prompt
  bubble. The transcript already carried it as a separate frame; only
  history changes.
- **`transcript.ops` carries `reset` ops now** (commit `1b5359d0`; verified
  live). When an ended turn's live transcript has steps or frames the cold
  history omitted (routinely: a steered step, an empty thinking frame), the
  transcript service replaces the agent's transcript with one op:
  `{"op":"reset","agentId":"main","snapshot":{"items":[<full turns with
  steps and frames>],…}}`, followed by the usual heal ops. The op was
  already in `packages/transcript`'s union; 2.5.3 is the first release
  observed emitting it (on every completed turn of this run, plain and
  steered, main and child agents).
- **`steerIfActive` no longer requires a tracked prompt** (source-derived
  from the same commit): the skill-activation and direct-steer paths steer
  whenever a turn is active (`activeTurnId !== undefined`), so an untracked
  turn (background continuation, skill activation mid-turn) accepts a steer
  too. Live, a skill activation during a streaming step produced an
  internal empty-content prompt entity with `status:"completed"` and
  `steeredAt` next to the active prompt's `steeredAt`.
- **App impact: none breaks — one improvement ticket.** The app's
  two-request steer (`POST /prompts` then `prompts:steer`) still works, but
  it can lose the steer to a race (the prompt stays queued and runs as a
  later turn while the UI reports failure) and needs the extra round trip;
  ticket 223 (filed as 185) moves it onto the direct route. The `reset` op is dropped by
  `TranscriptFold` (unknown op) — harmless because a turn's ops are pruned
  on `turn.upsert` completion and the chat refetches history on turn end;
  `endReason:"steered"` is not read by the app (it only maps the
  `interrupted` state). No breakage ticket.

Everything else re-verified unchanged live on 2.5.3 (see the verification
log): auth 401s, `/meta` (5 flags, 17 features, same capabilities), config,
models (12), tools (36 = 27 builtins + 9 MCP), sessions create/get/list/
profile/fork (`turn_index`)/reload/takeover/archive/restore, the v2 session
table, messages (newest-first; the image rewrite to `session_media` +
`name`), the full prompt round-trip, the `prompts:steer` queued flow, abort
(interrupted step with `endReason:"aborted"`, cancelled turn, the
`interruption` marker plus the undo reminder, aborted prompt), both
compaction bodies (the `started` marker echoes `instruction` when one was
sent; `tokensAfter` matches the following `usage` frame; both `40910`s with
`stack`), questions (answer → `answered`, re-answer `40902`, dismiss →
`dismissed`, unknown `40404`, the removed `/questions` route 404s),
approvals (approve → `approved`, re-answer `40902`), foreground/background
sub-agents (`task` frames with `kind:"subagent"`, `child_agent_id`,
`detached` true/false; child `transcript.reset` + `agent` frames; REST
`/tasks` 404), the `TodoList` write and read contracts
(`display:{"kind":"todo_list"}`), files (upload/download/`Range` 206/
delete → `40407`; session media 200 and surviving the upload's delete), the
`task.watch`/`task.stop`/`task.unwatch` frames, WS
hello/`subscribe_v2`/ack, unknown-session `not_found`, malformed `code:1`,
`transcript_since` resume, `unsubscribe_v2`, search (`50001`, still
disabled) and session rating (`{"appearance":null}`).

The drift from 2.5.1 to 2.5.2 is **engine-internal — no route, WebSocket frame
type, request field, response shape or enum changed** (verified live
2026-11-06). The nightly job's `pending-changelog.md` covered 2.5.1→2.5.2
(3 commits): `7b906ea3` ("defer same-name tool updates") is the only code
change and touches `packages/agent-core-v2` only (MCP service, tool registry,
tool-select, tool contract); `packages/kap-server` and the wire definitions are
untouched, `ef10107d` is the web-dist sync and `1c142a00` the release commit.
Live verification used server `2.5.2`, started `2026-11-06T19:23:39.783Z`.

- **Same-name MCP tool updates are pinned for the running session** (commit
  `7b906ea3`; verified live 2026-11-06). When an MCP server re-registers a
  tool under a name the session already publishes, the active schema and
  executor stay in place for that session; instead of a remove+add the model
  gets a reminder, once per service instance: `Tool "<name>" has an update,
  but the update is not applied in this session. Continue using the currently
  registered version.` The reminder is a user-role injection, so if it fires
  it reaches the wire as the usual `<system-reminder>` message with
  `metadata.origin:{"kind":"injection","variant":"tool_update_pending"}`
  (source-derived from `features/reminder/reminderService.ts`; not triggered
  here — this server's MCP tool sets do not change mid-session). The tools
  catalog stays at **36 entries — 27 builtins + 9 MCP**. The app strips
  `<system-reminder>` envelopes from user text, so the new variant would
  render exactly like the existing date/permission reminders — additive and
  harmless.
- **Content drift, not shape:** `/api/v1/meta` still reports 5 flags and 17
  features; `GET /api/v1/config` still reads
  `default_model:"deepseek/deepseek-v4-flash"`, `thinking.effort:"max"`,
  `default_permission_mode:"auto"` and the same 3 providers; the models
  catalog still has **12 entries**; the tools catalog reads **36 entries —
  27 builtins + 9 MCP** (`ReadMediaFile` present). The managed `kimi-code/k3`
  alias still fails after the POST with `provider.auth_error` (step
  `interrupted`/`endReason:"error"`, turn `failed` with the subscription
  message); `Kimi Platform/kimi-k3` completed a turn live.
- **App impact: none — no breakage ticket, no improvement ticket.** Every
  shape the app parses is byte-identical to 2.5.1; the outstanding 2.5.0
  migration tickets (171–184) are unchanged.

Everything else re-verified unchanged live on 2.5.2 (see the verification
log): auth 401s, `/meta`, config, models, tools, session create/get/list/
profile, the v2 session table, fork (`turn_index` accepted, and the
`event.session.created` broadcast), archive/restore, goal and warnings,
messages (newest-first; image attachments keep the `session_media` + `name`
rewrite), the full prompt round-trip (prompt.upsert → turn.upsert → undo
marker → step.upsert → frame.upsert/append → completed step/turn/prompt; a
synchronous Bash call emits `task` running/ended frames with
`detached:false`), steer (queued → completed with `steeredAt`; the steered
text as a user-role frame with `promptIds` in the same turn), abort
(interrupted step, cancelled turn, interruption marker, aborted prompt; idle
`:abort` → `{"aborted":true}`), both compaction bodies (`{}` and
`{"instruction":…}`, instruction echoed in the `started` marker; `tokensAfter`
equal to the following `usage` frame; both `40910`s with `stack`), questions
(pending/ended `interaction` frames, `interaction.upsert`, answer →
`outcome:"answered"`, re-answer `40902`, dismiss → `outcome:"dismissed"`,
unknown → `40404`), approvals (manual Bash, pending/ended `interaction`
frames; `40902` on a re-answer), foreground and background sub-agents
(`transcript.reset` and `agent` frames for `agent-0`/`agent-1`, `task` frames
with `kind:"subagent"`, `child_agent_id` and `detached` true/false; no
`subagent.*` frames; REST `/tasks` → 404), the `TodoList` write contract and
read query (`input:{}` → `Current todo list:` output,
`display:{"kind":"todo_list","items":[…]}`), files (upload/download/`Range`
206/delete → `40407`; session media 200 and surviving the upload's delete),
the `task.watch`/`task.stop` control frames (byte-offset `task.output`,
`response` carrying the task), WS hello/`subscribe_v2`/ack, unknown-session
`not_found`, malformed `code:1`, `transcript_since` resume (from seq 197 the
server sent batches 198–200 then the ack, with no `transcript.reset`; a
future cursor falls back to `transcript.reset`), `unsubscribe_v2`, search
still `50001`, transcript `/ops` + `/user-messages` + `/plan`, and session
rating (`{"appearance":null}`).

The drift from 2.5.0 to 2.5.1 is **small and additive on the core loop: media
tool results carry structured `session_media` parts again, and session lists
hide sessions whose workspace was deleted; no route, frame type or field was
removed**. The nightly job's `pending-changelog.md` covered 2.5.0→2.5.1 (5
commits). The protocol-bearing commits are `6dad2c8d` ("preserve session media
in tool results" — `services/messages/messageProjection.ts` and the transcript
cold fold in `packages/transcript/src/history/groupTurns.ts`) and `b4e4a84f`
("hide sessions of deleted workspaces" — `routes/sessions.ts`,
`routes/v2/sessions.ts`, new `services/workspaceVisibility.ts`); `2af56d29`
is Kimi-provider request serialization (omit empty system tool content) and
`2391a77f`/`1b02030d` are the web bundle and the release commit. Live
verification used server `2.5.1`, started `2026-11-05T19:23:54.678Z`.

- **Media tool results are structured `session_media` parts again** (commit
  `6dad2c8d`; verified live 2026-11-05). The 2.5.0 document recorded media
  tool results as hidden behind a `notice` frame; 2.5.1 projects daemon file
  references (`kimi-file://…`) to the same `session_media` shape user images
  use, inside the tool frame's **`output` array** — identical on the live
  `transcript.ops` stream, the warm REST transcript and
  `GET .../messages` history (cold-fold parity is source-derived from the
  same commit's `groupTurns.ts` change). Verbatim `ReadMediaFile` result for a 1×1
  png (tool frame, trimmed):

  ```json
  {"kind":"tool","frameId":"t1.1.ReadMediaFile_0_731303c4",
   "toolCallId":"ReadMediaFile_0_731303c4","name":"ReadMediaFile","state":"done",
   "input":{"path":"/path/to/project/one.png"},
   "output":[
     {"type":"text","text":"<image path=\"/path/to/project/one.png\">"},
     {"type":"image","source":{"kind":"session_media","file_id":"f_13df9359…"}},
     {"type":"text","text":"</image>"}]}
  ```

  The history projection carries the same array as
  `{"type":"tool_result","tool_call_id":"ReadMediaFile_0_731303c4","output":[…]}`.
  `GET /api/v1/sessions/{id}/media/{file_id}` serves the bytes (verified live,
  200). Only daemon refs are structured: base64/data URLs, `https` media and
  audio stay on the text path (`audio_url` is never mapped, and an audio-only
  cold result stays text). The projection emits `name` when the daemon ref
  carries one; `ReadMediaFile` here supplied none. The Android app decodes
  tool `output` as `JsonElement` and pretty-prints arrays, so nothing breaks;
  it can now show the image instead of JSON.
- **Session lists hide sessions of deleted workspaces** (commit `b4e4a84f`;
  verified live 2026-11-05). `GET /api/v1/sessions` and
  `GET /api/v2/sessions` — flat, `view=by_workspace` and the
  `fields=id,archived` projection — skip every session whose `workspace_id`
  is not a registered workspace or one of its aliases. A deleted workspace's
  sessions disappear from the list, its group disappears from
  `view=by_workspace`, and `total`/`has_more` count only the visible set; the
  session itself stays readable: `GET /api/v1/sessions/{id}` still answers
  `code:0` with its `metadata.cwd` (verified: create a workspace + session,
  delete the workspace, list → 0 occurrences, get → normal session object).
  List filtering only — no shape change. The app never creates or deletes
  workspaces, so it is unaffected.
- **Content drift, not shape:** `/api/v1/meta` still reports 5 flags and 17
  features; `GET /api/v1/config` still reads
  `default_model:"deepseek/deepseek-v4-flash"`, `thinking.effort:"max"`,
  `default_permission_mode:"auto"` and the same 3 providers; the models
  catalog still has **12 entries**; the tools catalog reads **36 entries —
  27 builtins + 9 MCP** on the checked sessions (`ReadMediaFile` present).
  The Kimi provider is usable through its platform alias:
  `Kimi Platform/kimi-k3` completed turns live. The managed `kimi-code/k3`
  alias was re-probed and still fails after the POST with
  `provider.auth_error` (step `interrupted`/`endReason:"error"`, turn
  `failed`, prompt `failed`) — a subscription state, not a protocol change.
- **App impact: none — no breakage ticket.** The tool-output arrays decode
  into the app's existing `JsonElement` fields, the session-list filter is
  server-side, and no event type or route changed. One improvement ticket:
  **184** renders `ReadMediaFile` results instead of pretty-printing them.

Everything else re-verified unchanged live on 2.5.1: auth, `/meta`, config,
models, tools, session create/get/list/profile, the v2 session table,
messages (newest-first; image attachments keep the `session_media` + `name`
rewrite), the full prompt round-trip (prompt.upsert → turn.upsert → undo
marker → step.upsert → frame.upsert/append → completed step/turn/prompt; a
synchronous Bash call emits `task` running/ended frames with
`detached:false`), steer (queued → completed with `steeredAt`; the steered
text as a user-role frame with `promptIds` in the same turn), abort
(interrupted step, cancelled turn, interruption marker, aborted prompt; idle
`:abort` → `{"aborted":true}`), both compaction bodies (`{}` and
`{"instruction":…}`, instruction echoed in the `started` marker; the empty-
and busy-session `40910`s with `stack`; `tokensAfter` equal to the following
`usage` frame), questions (pending/ended `interaction` frames,
`interaction.upsert`, answer → `outcome:"answered"`, re-answer `40902`,
dismiss → `outcome:"dismissed"`), approvals (manual Bash, pending/ended
`interaction` frames), foreground and background sub-agents (`transcript.reset`
and `agent` frames for `agent-0`/`agent-1`, `task` frames with
`kind:"subagent"`, `child_agent_id` and `detached` true/false; no
`subagent.*` frames), the `TodoList` write contract and read query
(`input:{}` → `Current todo list:` output), files
(upload/download/`Range`/delete → `40407`; session media 200), WS
hello/`subscribe_v2`/ack, the unknown-session `not_found` and malformed
`code:1` acks, and `transcript_since` resume (from seq 55 the server sent
batches 56–60 then the ack, with no `transcript.reset`).

The drift from 2.4.1 to 2.5.0 is **a breaking rewrite of the WebSocket layer
plus the removal of three core REST routes — the session stream the Android app
is built on no longer exists in its old form**. The nightly job's
`pending-changelog.md` covered 2.4.1→2.5.0 (69 commits). The protocol-bearing
commits are `8535bd79` (`subscribe_v2` becomes the only session subscription;
the raw `subscribe`/`unsubscribe` path, the seq/epoch journal, cursor replay,
`resync_required`, agent filters and legacy-event suppression are deleted),
`ebc2a9f9` (the REST task API is dropped; `task.list`/`task` frames and the
`task.watch`/`task.stop`/`task.background` control frames replace it),
`011b1d41` (`agent`/`usage`/`goal`/`todo` frames; `GET /status` removed) and
`e24e1e19` (fork by `turn_index`). The rest is engine, TUI, plugin-marketplace,
remote-environment and web-bundle work. Live verification used server `2.5.0`,
started `2026-11-04T19:23:46.695Z`.

- **One session subscription: `subscribe_v2`.** The old
  `{"type":"subscribe","payload":{"session_ids":[…]}}` frame is now **silently
  ignored** — no ack, no error, no events (verified live: a socket that sent it
  received nothing while the same session ran a turn). `subscribe_v2` takes ONE
  session and a per-agent transcript grade:
  `{"type":"subscribe_v2","id":"c1","payload":{"session_id":"session_…",
  "transcript":{"*":"delta"},"transcript_since":{"*":30}}}`. The ack is
  `{"type":"ack","id":"c1","code":0,"msg":"success","payload":{"accepted":
  ["session_…"],"not_found":[]}}`; an unknown session answers `code:0` with it
  in `not_found`, and a malformed payload answers `code:1` `"invalid
  subscribe_v2 payload"` (not `40001`). There is no multi-session subscribe:
  one frame per session. `unsubscribe_v2` takes `{session_id, agent_ids?}` and
  acks with the session id in `accepted`.
- **The seq/epoch event journal is gone.** No session event carries `seq` or
  `epoch` any more, `resync_required` no longer exists, and there is no
  server-side replay of turn events. Resume state is the per-agent
  **`transcript_since`** map (see Transcript protocol); omitted, the server
  sends a fresh `transcript.reset`. Global events were never replayed.
- **The per-turn event family is gone.** `turn.started`, `turn.ended`,
  `assistant.delta`, `thinking.delta`, `tool.call.*`, `tool.progress`,
  `tool.result`, `context.spliced`, `prompt.submitted`/`queued`/`started`/
  `completed`/`aborted`, `agent.created`/`disposed`, all `subagent.*`,
  `task.started`/`terminated`, `background.task.*`, `compaction.*`,
  `event.approval.*`, `event.question.*` and `permission.approval.*` were
  **all removed from the wire** (zero such frames in every 2.5.0 capture).
  Their content now rides the transcript op stream (text/thinking/tool frames,
  turn/step state, markers) and the new flat state frames below.
- **New flat session frames** (sent only to `subscribe_v2` subscribers of that
  session, one per agent): `task.list`, `task`, `agent`, `usage`, `goal`,
  `todo`, `interaction`, plus `transcript.reset`/`transcript.ops` and the
  watch-only `task.output`. See WebSocket → Session frames for shapes and
  verbatim captures. A newly spawned sub-agent announces itself on the same
  connection with its own `transcript.reset` (`agent_id:"agent-0"`, `seq:0`),
  `agent` and, when applicable, the other state frames; no `subagent.*`
  event marks the spawn — the main agent's `task` frame with
  `child_agent_id` does.
- **Two session events are now app-level pushes to every connection**:
  `session.meta.updated` and `event.session.work_changed` arrive without any
  subscription (verified live on a socket that sent nothing but `pong`). The
  other global events (`event.session.created|archived|deleted`,
  `event.workspace.*`, `event.config.*`, `event.model_catalog.*`) keep their
  old payloads but lose `seq`/`epoch`. This is why the app's session-list
  socket still works while its chat socket sees nothing.
- **REST removals.** `GET /api/v1/sessions/{id}/status`,
  `GET /api/v1/sessions/{id}/snapshot` and every `/api/v1/sessions/{id}/tasks…`
  route are plain Fastify 404s now (verified live, GET and POST). The snapshot's
  data moved to `GET .../transcript` (turns, interactions, attachments,
  prompts, agents roster, `seq`) plus the flat frames; `/status` moved to the
  `agent` + `usage` frames. The `/approvals` and `/questions` routes were
  already gone in 2.4.0 and stay gone; `POST .../{tail}` catch-all answers
  `40001 "unsupported action: …"` for those words instead of 404.
- **Compaction is a transcript marker now.** No `compaction.started`/`.completed`
  frames. The `transcript.ops` stream carries `marker.upsert` items with
  `marker:"compaction"`: `{phase:"started",agentId,trigger}` and
  `{phase:"completed",agentId,result:{summary,compactedCount,tokensBefore,
  tokensAfter,keptUserMessageCount}}`, plus an `undo` marker carrying the
  summary message (`origin.kind:"compaction_summary"`) and the continuation
  injection. REST `:compact` itself is unchanged, including both `40910`s.
- **Steer, abort and prompts are prompt/turn ops.** A prompt is a
  `prompt.upsert` entity (`status` `running`/`queued`/`completed`/`aborted`/
  `blocked`/`failed`, optional `steeredAt`); a steer flips the queued prompt to
  `completed` with `steeredAt`, marks the active prompt `steeredAt`, and the
  steered text lands as a user-role text frame carrying `promptIds`. An abort
  sets the step `state:"interrupted"`, the turn `state:"cancelled"`, the prompt
  `status:"aborted"`, and splices the interruption reminder via an `undo`
  marker. REST `:abort`, `:steer` and the prompt POST are unchanged.
- **Interactions survive, but only on a subscription.** The flat `interaction`
  frame is unchanged in shape and still never journaled; it is now delivered
  only to connections that subscribed with `subscribe_v2`, and the pending
  list is re-sent TWICE after the ack: first inside
  `transcript.reset.snapshot.interactions`, then as standalone `interaction`
  frames. The transcript also carries an `interaction.upsert` op (full state)
  and `GET .../transcript` returns `interactions` + `pending_interactions`
  (replacing the snapshot's `pending_approvals`/`pending_questions`).
- **Todos are a real frame now.** `todo` carries the agent's full list
  (`items:[{title,status}]`) and fires on every change, including undo. The
  `TodoList` tool contract (`{"todos":[{status,title}]}` full-list writes)
  is otherwise unchanged and its transcript tool frame now also carries
  `display:{"kind":"todo_list","items":[…]}`.
- **Tasks: REST gone, frames in.** `task.list` (all running tasks when an
  agent joins) and `task` (full state on every change) use
  `{task_id,kind:"shell"|"subagent"|"other",status:"running"|"ended",
  outcome?,phase?,detached,description?,child_agent_id?,
  parent_tool_call_id?,swarm_index?,command?,started_at?,ended_at?,
  result_summary?,error?,state_reason?,model?,thinking?}`. `task.watch`
  streams `task.output` chunks by UTF-8 byte offset; `task.stop` and
  `task.background` replace REST `:cancel` and `:detach`. All four are flat
  control frames (fields beside `type`, `request_id` instead of `id`) with a
  `{type:"response",request_id,code,msg?,task?}` reply.
- **Global search is off by default** (commit `be89803b`):
  `POST /api/v1/search` now answers `50001 "global search is disabled; set
  [database] global_search = true or KIMI_CODE_GLOBAL_SEARCH=1 to enable it"`.
  The Android search screen surfaces that message as a full-screen error.
- **Fork by turn.** `POST ...:fork` accepts optional `turn_index` (a completed
  engine turn id, gaps allowed) and now **broadcasts `event.session.created`**
  for the fork — a fork made by another client appears live in the session
  list (the old doc said forks were dropped server-side).
- **Prompt history is awaited before acceptance** (commit `b5f14f7e`): a POST
  against a cold session waits for the agent's persisted history to load
  before enqueueing; the HTTP response simply arrives a little later.
- **Provider state, not protocol:** a `kimi-code/k3` prompt is still accepted
  by the POST (`code:0`, `status:"running"`) and fails ~2 s later with
  `provider.auth_error` ("Your current subscription does not have access to
  Kimi Code right now…"). In the 2.5.0 representation there is **no standalone
  `error` frame and no `turn.ended`**: the step's `step.upsert` reads
  `state:"interrupted"`, `endReason:"error"`, `endMessage:"[provider.auth_error] …"`;
  the turn's `turn.upsert` reads `state:"failed"` with an `error` message; the
  prompt's `prompt.upsert` reads `status:"failed"`. The checks in this run
  used `deepseek/deepseek-v4-flash`.
- **Content drift, not shape:** tools catalog reads **36 entries — 27 builtins
  + 9 MCP** (`ReadMediaFile` back); models catalog **12 entries**; `/meta` still
  5 flags and 17 features; `GET /api/v1/config` still
  `default_model:"deepseek/deepseek-v4-flash"`, `thinking.effort:"max"`,
  `default_permission_mode:"auto"`.
- **App impact: the chat is completely cut off.** `SessionSocket` sends the
  now-ignored `subscribe`, so no transcript, prompt, tool, interaction, task,
  compaction or sub-agent frame reaches the app; `SnapshotSync` and
  `ChatViewModel` call `/snapshot` and `/status`, both 404; the jobs store and
  its detail screen call `/tasks`, 404; the approval and question routes were
  already dead (tickets 171/172); search now fails by default. The session
  list's socket still receives the global `session.meta.updated` /
  `event.session.work_changed` / lifecycle events, so the list screen keeps
  updating. Tickets 175–183 cover the migration; 171/172/173 are updated for
  the removed snapshot.

The drift from 2.4.0 to 2.4.1 is **engine-only: no route, WebSocket event,
request field, response shape or enum changed** (historical note: 2.5.0 below
removed the `/status`, `/snapshot` and `/tasks` routes this section still
mentions as live; treat them as 2.4.1-era).
request field, response shape or enum changed**. The nightly job's
`pending-changelog.md` covered 2.4.0→2.4.1 (4 commits, 140 changed files);
none touches `packages/kap-server/src` or the wire definitions — the changes
are `packages/agent-core-v2` tool/prompt code and the prebuilt web bundle.
Live verification used server `2.4.1`, started `2026-10-30T19:23:52.832Z`.

- **Read now caps one call at about 25k tokens** (commit `9140ea0d`:
  `DEFAULT_MAX_CHARS_LIMIT` 500k → 100k; configurable with `[read]
  max_chars`): a 210,000-character file read on 2.4.1 returned **99,613
  characters** ending mid-file, where 2.4.0 would return the whole file. The
  truncation notice (`Next Read: …`) rides the model-facing `note`, **not the
  wire** — `tool.result` carried only `output`, with no `note` field and no
  `<system>` block, so the app's file-content screen shows the shorter
  extract unchanged. Content drift, not shape.
- **Edit/Write results gained a model-facing `note`** (same commit family,
  `editTool.ts`/`writeTool.ts`): `<system>The change is applied; there is no
  need to Read the file back to check it.</system>`. Live capture confirms
  the wire `tool.result` output is unchanged (`Replaced 1 occurrence in …`,
  `Wrote 10 bytes to …`) and carries no `note` — engine→LLM only.
- **The compaction summary prefix** (see Compact) reads on both 2.4.0 and
  2.4.1: "Do not redo work it reports as done or re-run checks it reports as
  passed; check anything it marks as unverified before relying on it." The
  earlier quote in this document ("Treat it as notes, not proof…") was
  stale. The `result` block, splice message keys and
  `compaction_continuation` injection are unchanged; the app keys the
  summary divider on `origin.kind:"compaction_summary"`, so the wording is
  cosmetic.
- **Steer ordering nit** (observed 2026-10-30): `prompt.steered` →
  `turn.step.completed` → `context.spliced` (the steered message) →
  `turn.steer` → the next `turn.step.started` in the same turn. `turn.steer`
  can therefore arrive *after* the splice rather than before step
  completion; payload shapes are unchanged and `prompt.completed` still
  carries the original active prompt id.
- **`kimi-code/k3` still fails on this server's subscription, but not at the
  POST** (verified live 2026-10-30, same envelope on 2.4.0): the prompt POST
  answers `code:0` with `status:"running"`, then the turn fails ~4 s later —
  `turn.ended {"reason":"failed","error":{"code":"provider.auth_error",
  "message":"403 Your current subscription does not have access …"},
  "interruptReason":"error"}`, a standalone `error` frame with the same
  object, and `prompt.completed {"reason":"failed"}`.

Everything else re-verified unchanged live on 2.4.1: `/meta` (5 flags,
17 features, same capabilities), config (`default_model`
`deepseek/deepseek-v4-flash`, thinking `max`, permission `auto`, 3 providers,
`read:{}`, no `disable_feedback_survey`/`auto_session_title` keys), the
12-model catalog item shape, the tools catalog (empty before a session runs,
then 35 = 26 builtins + 9 MCP, `ReadMediaFile` absent), session
create/get/list/status/snapshot/messages, the v2 session table (flat and
`by_workspace`), workspaces, search, the full prompt round-trip
(`agent.created` when the agent is cold, then `prompt.submitted` →
`session.meta.updated` → `turn.started` → `event.session.work_changed` →
`context.spliced` → `prompt.started` → steps/deltas → `turn.ended` →
`prompt.completed`), the TodoList write contract, steer, abort (mid-approval
→ `outcome:"cancelled"`; idle `{"aborted":true}`), both compaction bodies and
both `40910`s, approvals and questions on the `interaction` frame + response
route, foreground/background sub-agents (`subagent.*`/`task.*`, REST
`/tasks` list/get/`:cancel`, the snapshot roster), files
(upload/download/`Range`/session media/delete → `40407`, prompt file/image
rewriting), and WS hello/subscribe/ack, cursor replay and future-cursor
`resync_required`. **App impact: none — no ticket.**

The drift from 2.3.3 to 2.4.0 is **breaking for the interaction surface and
additive elsewhere: approvals and questions moved onto a single flat
`interaction` WebSocket frame and a single response route, while both old
event families and all five old routes were removed; nothing else the app
parses changed**. The nightly job's `pending-changelog.md` covered
2.3.1→2.4.0 (49 commits); the post-2.3.3 slice is 10 commits, of which
exactly two touch `packages/kap-server`'s protocol: `461c6e92` (interaction
frames) and `78b72fe4` (`swarm_mode` applied on prompt submission). The rest
is engine/TUI/web-bundle/CI work. Live verification used server `2.4.0`,
started `2026-10-28T19:23:50.157Z`.

- **Approvals and questions now arrive as one flat `interaction` frame**
  (commit `461c6e92`; verified live 2026-10-28 — verbatim captures in
  Interactions). It carries no `seq`, `timestamp`, or `payload` wrapper and
  is **never journaled or replayed**: `{type:"interaction", session_id,
  agent_id, event_created_at, interaction_id, status:"pending"|"ended",
  outcome?, ended_at?, tool_call_id?, kind:"approval"|"question", request,
  response?}`. An approval's `request` is
  `{tool_name, action, tool_input_display?, expires_at}`; a question's is
  `{questions[]}` with the same item shape as before. The ended frame adds
  `outcome` (`approved`/`rejected`/`cancelled`, or
  `answered`/`dismissed`/`cancelled`) and an approval `response`
  (`{decision, scope?, feedback?, selected_label?}`); an answered question's
  `response` is `{answers:{<question text>: <flattened answer>}}`. The server
  **re-sends every pending interaction right after each accepted
  `client_hello` / `subscribe` / `subscribe_v2` ack**, so clients rebuild the
  pending list from the frames that follow the ack instead of polling.
- **The legacy v2 `permission.approval.requested` / `.resolved` frames are
  still delivered** (camelCase, unchanged; verified live) and still carry the
  same `approval_<uuid>` id. The `event.approval.*` / `event.question.*`
  families are **gone** — zero such frames occurred in this run's captures.
- **One response route replaced five** (same commit): `POST
  /api/v1/sessions/{id}/interactions/{interaction_id}` with
  `{kind:"approval", decision, scope?, feedback?, selected_label?}` or
  `{kind:"question", answers?|dismissed:true, method?, note?}`. Success is
  `{outcome, ended_at}`. `GET .../approvals`, `GET .../questions`,
  `POST .../approvals/{id}`, `POST .../questions/{id}` and
  `POST .../questions/{id}:dismiss` are **removed** (all answer plain Fastify
  HTTP 404s, verified live). Error codes: unknown id → **`40404`
  `interaction … not found`** (was `APPROVAL_NOT_FOUND`/`QUESTION_NOT_FOUND`);
  already ended → **`40902` `interaction … has ended`** (was
  `APPROVAL_ALREADY_RESOLVED`/`QUESTION_DISMISSED`); a `kind` mismatch or
  missing `kind` → `40001`. The old successful-dismiss `40909` is gone —
  dismissal is `code:0` with `outcome:"dismissed"`.
- **`swarm_mode` on the prompt POST is applied now** (commit `78b72fe4`;
  verified live): `{"swarm_mode":true}` enters swarm mode before the prompt is
  enqueued, `false` exits it, and `GET .../status` reflects the change
  (`swarm_mode:true`→`false` across the two probes). Up to 2.3.3 the field was
  accepted by the schema and silently ignored; `POST .../profile`'s
  `agent_config.swarm_mode` was, and remains, the other way to set it. The
  app has no swarm-mode control today (ticket 140 was closed when the field
  was dead) — ticket 174 revives that toggle on the now-live field.
- **Plan mode is user-only and every plan is reviewed** (commit `0325b755`,
  engine behavior; verified live): entering plan mode through
  `POST .../profile {"agent_config":{"plan_mode":true}}` and prompting an
  `ExitPlanMode` call produced an approval whose `tool_input_display` reads
  `{"kind":"plan_review","plan":"<markdown>","path":"<plan file>"}` (verbatim
  capture in Interactions). The agent can no longer enter plan mode by
  itself, and `auto` no longer approves plans silently.
- **Idle sessions are reclaimed** (commit `366fafbf`): a session idle for 30
  min unloads from memory and resumes transparently on the next REST/WS
  access; `KIMI_CODE_SESSION_IDLE_RECLAIM_MS` overrides the timeout. A cold
  session reports not-busy with no pending interaction (same rule the session
  object always had for unloaded sessions), so the wire is unchanged.
- **Question history maps engine cancellations to `cancelled`** (same
  interaction commit): the transcript interaction entity now ends a
  turn-cancelled question as `cancelled`, not `answered` (REST transcript
  only; the live frame for an abort was observed as `dismissed` — see
  Interactions).
- **Content drift, not shape:** the tools catalog reads **35 entries — 26
  builtins plus 9 MCP tools** (`ReadMediaFile` absent); the models catalog
  still has **12 entries**; `GET /api/v1/config` still reads
  `default_model:"deepseek/deepseek-v4-flash"`, `thinking.effort:"max"`,
  `default_permission_mode:"auto"`, and no `disable_feedback_survey` /
  `auto_session_title` keys. `/api/v1/meta` is unchanged apart from
  `server_version`/`started_at` (same 5 flags, same 17 features).
- **Provider state, not protocol:** a `kimi-code/k3` prompt still fails
  immediately with `provider.auth_error` / HTTP 403 ("Your current
  subscription does not have access to Kimi Code right now") — the same
  envelope documented on 2.3.3. The checks below used
  `deepseek/deepseek-v4-flash`.

Everything else re-verified unchanged live on 2.4.0: the session
create/get/list/status/snapshot shapes, `40401` envelopes, `:reload`,
`:takeover`, `:archive`/`:restore`, `:delete` plus the global
`event.session.created`/`deleted` frames, the full prompt round-trip (the
documented skeleton on DeepSeek, no `streaming` phase), prompt queueing and
steer (`prompt.queued`, `prompt.steered`, `turn.steer` with the
`inTurn:true` origin and id reuse), running and idle `:abort` (approval abort
→ `outcome:"cancelled"`; question abort → `dismissed`), both compaction
bodies and both `40910`s, files (upload with sniffed `media_type`, download
200, `Range` 206, prompt `session_media` rewrite, delete, media survival),
the TodoList write contract, foreground and background sub-agents with the
`subagent.*`/`task.*` sequence, REST `/tasks`, WS hello/subscribe/ack and
cursor-resume (including future-cursor `resync_required`), the v2 session
table, workspaces and global search. **App impact: the app cannot see live
approvals or questions, cannot answer them, and its question poll now 404s —
tickets 171 (approvals) and 172 (questions) restore both on the new frame;
ticket 173 brings the plan text the mandatory plan review now requires, and
ticket 174 revives the swarm-mode toggle the now-live prompt field unblocks.
No other breakage.**

The drift from 2.3.1 to 2.3.3 is **additive-only on the wire: no route or
WebSocket event was added or removed, while both registered client configs
changed shape and `effort_switch_confirm` was added; nothing breaks the
Android app**. The nightly job's `pending-changelog.md` fetch worked this
time. The GitHub compare reports 13 commits between the tags. Only one
client-facing protocol file changed in `packages/kap-server`
(`src/services/clientConfigs.ts`, commits `f895f305` and `0051ef10`); the
remaining changes are engine prompts, swarm gating, TUI dialogs, and the web
bundle. Live verification used server `2.3.3`, started
`2026-10-26T19:23:51.707Z`.

- **`model_switch_confirm` rules gained `session_type`, wildcards, and
  `warning`** (commit `f895f305`, verified live 2026-10-28): every rule now
  requires `session_type: "old" | "new" | "all"`. `from` and `to` accept the
  literal `*` wildcard, and a rule may carry `warning: {en?, zh?}` next to
  `hint`. The live config is enabled and now publishes one `new`-session
  price warning for `k3.1-pro-highspeed`, one `old`-session warning for the
  same model, and one `old`-session rule for the other K3.1 targets. The
  capture is in Client configs. Rules without `session_type` are
  dropped by the server-side parser. Ticket 167 was updated for the new
  shape; the app has no client-config consumer yet, so there is no decode
  break.
- **New client config `effort_switch_confirm`** (commit `0051ef10`, verified
  live 2026-10-28): registered alongside `model_switch_confirm`. It carries
  `descriptions: {enable, items: {low?, high?, max?: {en?, zh?}}}` and
  `confirm: {enable, rules}` using the same rule shape as the model config.
  The live response enables descriptions for all three efforts and one
  `old`-session, wildcard-to-wildcard confirmation rule. See Client configs
  for the verbatim payload. Ticket 170 consumes it in the app's effort row.
- **Engine and TUI behavior, no wire-shape change:**
  - `AgentSwarm` now runs only while swarm mode is on, and only the user can
    turn swarm mode on (commits `c9a48369`/`f36c127a`/`fd2e2c7e`). A call
    made while it is off returns an error tool result and starts no
    subagents; a rejected call with no spawned members is hidden from the
    transcript. The model is also told to launch `Agent` subagents only when
    the user, `AGENTS.md`, or a skill asks for them.
  - The TUI prints a static high-usage warning when `/swarm` activates swarm
    mode (commit `07a34fe9`). This is local TUI prose, not a server event.
  - The remaining TUI changes merge duplicate permission notices and update
    model-switch dialog copy. None changes REST or WebSocket payloads.
- **Content drift, not shape:** the catalog still has **12 models**, with
  `kimi-code/k3.1-pro-highspeed` now displayed as "K3.1 Pro Highspeed 2x
  Usage Cost" and `default_effort:"high"` on both K3.1 entries. The
  server-wide default model moved to **`deepseek/deepseek-v4-flash`** (1M
  context) from `kimi-code/k3-256k`. The initialized tool catalog reads
  **36 entries: 27 builtins plus 9 MCP tools**; `ReadMediaFile` is absent
  again. `GET /api/v1/config` still has `thinking.effort:"max"`,
  `default_permission_mode:"auto"`, and no `disable_feedback_survey` or
  `auto_session_title` keys.
- **Provider state, not protocol:** a `kimi-code/k3` prompt under the
  managed provider failed immediately with
  `provider.auth_error` / HTTP 403 "Your current subscription does not have
  access to Kimi Code right now" (verbatim error frames captured in the
  verification log). The core-loop checks below then used the server's
  configured `deepseek/deepseek-v4-flash` model and completed normally.
  This is an account subscription state; the error envelope and turn
  failure shapes are unchanged.

Everything else re-verified unchanged live on 2.3.3: `/api/v1/meta` (same 5
flags and 17 features, only `server_version` and `started_at` differ), the
config projection, the models catalog shape, sessions create/get/list/status/
snapshot (`last_seq:1`, `as_of_seq:2` on a fresh session), `40401` without
`stack` on the get path, `:reload` on an idle and an unknown session, a full prompt
round-trip (the documented skeleton, now on
DeepSeek), the TodoList write contract, prompt queueing plus `prompt.steered`
and the deferred steered turn after abort, running and idle `:abort`, both
compaction bodies with `tokensAfter` matching post-compact `/status`, both
`40910`s with `stack`, questions (pending poll, answer, re-answer `40902`,
dismiss `40909`, re-dismiss `40902`), the manual approval round-trip
(`tool_call_id` rejected `40404`, approval resolved), file upload/download/
`Range`/delete and session-media survival, foreground and background
sub-agents with task cancel (`40904` on re-cancel), `/tasks`, session rating
(`evaluate` returns `{"appearance":null}`), `:takeover` on an idle session,
WS hello/subscribe/ack/cursor replay, future-cursor `resync_required`, and
the global `event.session.deleted` on session deletion. **App impact: none.
Ticket 167 was updated for the new model-switch schema, ticket 170 was added
for effort guidance, and no breakage ticket was needed.**

The drift from 2.3.0 to 2.3.1 is **additive-only on the wire — one new route
(`POST :takeover`), one optional field on the 40931 holder
(`clientDisplayName`) with a matching message-text change, and one env
switch (`KIMI_CODE_SESSION_LOCK`); the workspace-trust decoupling is a
behavioral fix on unchanged shapes. Nothing breaks the Android app**. The
nightly job's `pending-changelog.md` fetch worked this time (4 upstream
commits between the annotated tags, reviewed in full via the GitHub API —
`packages/kap-server` touched in four files: the takeover action in
`routes/sessions.ts`, its schema in `protocol/rest-session.ts` and
`openapi/transforms.ts`, and the trust resolver in `routes/workspaces.ts`;
the API-surface snapshot gained exactly the one route; no route or WS event
type removed). The client-facing wire changed in exactly these places:

- **New route `POST /api/v1/sessions/{id}:takeover`** (commit `c569bab5`;
  verified live 2026-10-23 — see Sessions → Takeover): evicts the occupancy
  lock another process holds, so a write that failed with 40931 can be
  retried. Idle → `{"taken_over":true}` (a no-op success); unknown → `40401`
  (with `stack`, unlike the get-session path's); held by a live CLI turn →
  the lock file is deleted and the retried prompt runs. The CLI-side flow
  this serves (retry first, offer takeover on a repeated 40931) is ported to
  the app by ticket 169.
- **40931 holder gained `clientDisplayName`** (commit `0e3980e7`; verified
  live 2026-10-23 — verbatim envelope in the Occupancy-lock section): the
  lock file and the `details.holder` echo carry the optional display name
  ("Kimi Code CLI" / "Kimi Code Desktop" / "Kimi Code for VS Code" /
  "Kimi Code Web" — the embedded server's own holds read "Kimi Code Web"),
  and the 40931 `msg` names it when known ("This session is in use by
  another Kimi Code CLI instance. …" — was a fixed "another Kimi Code
  process" sentence). `code`, `details.sessionId` and the rest of the holder
  block are unchanged — additive on an envelope the app maps generically.
- **Zombie-occupancy fix** (same commit `c569bab5`; observed live): a lock
  whose holder pid is dead (now including zombie-state processes, checked
  via `ps`) no longer blocks — observed mid-probe: a CLI that took the lock
  and immediately crashed out left the file behind, and the next server
  prompt reclaimed the session and ran. Also first-time itemization: the
  create route itself briefly holds a server-side lock (holder
  `clientDisplayName:"Kimi Code Web"`), released as soon as the session goes
  idle — matches the 2.3.0 note that an idle session's lock file is gone.
- **Workspace trust decoupling** (commit `c569bab5`; wire shapes unchanged):
  `GET|POST .../trust` / `:untrust` now read/write a standalone trust store
  instead of materializing the workspace runtime — they no longer fail when
  the runtime environment is unavailable. The round-trip re-verified live
  (false → trust → true → untrust → false, all `{"trusted":…}` envelopes).
- **Config/content drift (not shape):** the models catalog reads **12
  entries** — `kimi-code/k3.1-pro` ("K3.1 Pro", 1048576 ctx,
  `default_effort:"max"`) and `kimi-code/k3.1-pro-highspeed` are new; no
  item publishes `upgrade`. The `model_switch_confirm` client config is
  **populated now** (`enable:true`, rules gating k3*/kimi-for-coding* →
  k3.1-pro* switches, bilingual hints — verbatim capture in Client configs;
  it was `config:null` on 2.3.0), so ticket 167's gate is live. Tools
  catalog: 36 entries on a fresh session (27 builtins + 9 MCP), consistent
  with the documented fresh/initialized split.
- **Wire-invisible here:** `KIMI_CODE_SESSION_LOCK=0` disables the lock
  server-wide (env switch), the workspace-trust runtime decoupling's
  internals (trust store, MCP-config recovery), the TUI occupancy dialogs,
  and the web-dist sync (`c445cae0`).

Everything else re-verified unchanged live on 2.3.1 (see the verification
log): `/api/v1/meta` (only `server_version` differs — same 5 flags, same 17
features), the config projection (`default_model` `kimi-code/k3-256k`,
`thinking.effort` `"max"`, `default_permission_mode` `"auto"`; no
`disable_feedback_survey`/`auto_session_title` keys), sessions create/get/list
(`last_seq` `1` on a fresh detail, `0` on the list), `40401` without `stack`
on the get path, `/status`, the snapshot (top-level keys, real
`session.usage`, busy `in_flight_turn` with `thinking_text`/`running_tools`/
`current_prompt_id`), messages history (newest-first), prompts POST + ACK
(`prompt_id` == `user_message_id`, `status` `running`/`queued`), the full
prompt round-trip skeleton (`prompt.submitted` → `session.meta.updated` →
`turn.started` with `promptId` → `context.spliced` → `prompt.started` →
steps/deltas → `turn.step.completed` → `turn.ended` with `traceId` →
`work_changed` → `prompt.completed`; no `streaming` phase), prompt queueing +
steer (`prompt.queued` `queueLength`, single-steer id reuse, `prompt.steered`
before `turn.steer` with the `inTurn:true` origin), mid-run and idle `:abort`
(`turn.step.interrupted` `aborted` → `turn.ended` `cancelled`/
`user_cancelled` → interruption splice → `prompt.aborted`; idle
`{"aborted":true}`), compact with `{"instruction":…}` (instant ACK,
instruction echo in `compaction.started`, wholesale `context.spliced`,
`compaction.completed` with the full `result` block, `tokensAfter` 30415) and
both `40910`s with `stack` (empty + busy), the questions flow end-to-end
(pending poll, answer → `resolved:true`, dismiss → `40909` +
`dismissed:true`, re-dismiss AND answer-after-dismiss → `40902`, the
`event.question.*` frames with `agent_id`), the manual-approval round-trip
(`approval_<uuid>` ≠ `tool_call_id`, `tool_call_id` POST → `40404`,
`approved` → both resolved frames), files (upload with sniffed
`media_type:"image/png"`, the `session_media` projection with `name` in the
ACK AND history, download 200, `Range` 206, delete → `{"deleted":true}`,
`40407` at HTTP 404 after delete), the TodoList contract (verbatim
`{"todos":[{status,title}]}` full-list writes in history `tool_use` parts),
foreground + background sub-agent lifecycles (`subagent.spawned` with
`taskId`/`model`/`thinkingEffort:"max"`, `subagent.started`/`completed`,
`task.started` → `background.task.started`), REST `/tasks` list (all the
0.39.0/0.36.1 fields incl. `run_in_background`/`agent_id`/`subagent_type`/
`parent_tool_call_id`), the workspaces list, global search (`index_state`
intact), the v2 grouped session table, the lifecycle events
(`event.session.created`, `:delete` → `{"deleted":true}` +
`event.session.deleted` with camelCase `sessionId` on the `__global__`
envelope), and WS hello/subscribe/ack/cursor-resume (`protocol_version: 2`,
`heartbeat_ms` 10000; replay from seq 2 re-delivered 3–15 in order before the
ack; future-seq cursor → standalone `resync_required` `epoch_changed` then
the ack listing it; the heartbeat-timeout silence re-observed — frames stop
~30 s in when pongs go unanswered, and a 5 s pong feeder keeps the socket
alive indefinitely). **App impact: none — both 2.3.1 changes are additive on
payloads the app parses defensively. One improvement ticket filed (169 —
offer `:takeover` on a repeated 40931, naming the holder from
`clientDisplayName`); ticket 167's context updated (its gate is live now); no
breakage tickets.**

The drift from 2.2.0 to 2.3.0 is **additive-only on the wire — three new
routes (`:reload`, `/rating`, `/client_configs`), two new error codes
(`40931` occupied / `40932` stale) riding a new cross-process session lock,
one optional model-catalog field (`upgrade`), one optional field on
`event.model_catalog.changed` (`retired_default`), and one config key
(`disable_feedback_survey`); nothing breaks the Android app**. The nightly
job's `pending-changelog.md` fetch failed again (missing tag or network), so
the 33 upstream commits between the tags were enumerated from a blobless
clone of the public repo (both annotated tags confirmed) and the 20 commits
touching `packages/kap-server`/`packages/agent-core-v2` reviewed in full
(the server's own API-surface snapshot gains exactly these three routes; no
route or WS event type removed). The client-facing wire changed in exactly
these places:

- **Cross-process session occupancy lock** (commit `df0ff3c5` — the
  release's biggest change; verified live 2026-10-22): a session now has a
  lock file under `~/.kimi-code/locks/sessions/<id>.lock` while a process
  works it, content `{version, token, pid, hostname, startedAt,
  clientIdentity}`. A write against a session another process holds fails
  with the new **40931 `SESSION_OCCUPIED`** — verbatim envelope, captured by
  holding the session with a `kimi -p` CLI turn and then POSTing a server
  prompt:

  ```json
  {"code":40931,"msg":"This session is in use by another Kimi Code process. Stop the session in that process or exit it, then try again.","data":null,"request_id":"01M5JKEA2ESGF2Y6C2W9FHGVEY","stack":"Error2: …","details":{"sessionId":"session_074efb5c-…","holder":{"version":1,"token":"368178:b549243e-…","pid":368178,"hostname":"host.example","startedAt":1792699474275,"clientIdentity":"kimi_code_cli"}}}
  ```

  Note the top-level **`details`** envelope field — the error transport
  already carried one on Zod `40001`s; 2.3.0 exposes it on Error2
  envelopes for 40931/40932 only. The lock is held only while a turn runs: an idle
  session's lock file is gone, and after the CLI exited the same prompt POST
  succeeded. The sibling code **40932 `SESSION_STALE`** fires when the
  session's on-disk state moved under the holder — but kap-server wraps
  prompt submit, skill activation and `:compact` in `reloadOnStale`: the
  server closes+resumes the session and **retries internally, so those
  routes never return 40932** (verified live: a `kimi -p` CLI turn appended
  a turn to the session, then a server prompt POST answered `code:0` and ran
  normally; the compact route's busy-40910 stack trace visibly passes
  through `reloadOnStale`). Only `:undo` still surfaces 40932 after
  reloading (not probed — the app has no undo). The WS error-code enum
  (`kimiErrorCodeSchema`) gained `session.occupied` (registered retryable)
  and `session.stale`. The Android error boundary preserves both codes as
  `DataError.Api` — no decode breakage; ticket 168 adds the recovery UX.
- **New route `POST /api/v1/sessions/{id}:reload`** (commit `18c6d642`;
  verified live 2026-10-22 — see Sessions → Reload): closes+resumes the
  session server-side (config/plugins/workspace catalogs reload; engine
  change notifications then ride the session stream as ordinary messages).
  Idle → `code:0` with the standard session DTO; busy (turn or compaction in
  flight) → **40901** `Session "…" cannot be reloaded while a turn is
  running` (with `stack`).
- **New route `POST /api/v1/sessions/{id}/rating`** (commit `ce0834a8`;
  verified live 2026-10-22 — see Session rating): the CLI/web feedback
  surveys over REST — request union `{op:"evaluate",turn_id}` /
  `{op:"shown"|"respond"|"abandon",appearance_id,…}`; every `evaluate` probe
  here answered `{"appearance":null}` (four turn-id spellings, no error —
  an unknown or non-latest turn id is not an error). No WS involvement.
- **New route `POST /api/v1/client_configs`** (commit `3f80896a`; verified
  live 2026-10-22 — see Client configs): server-proxied cloud client
  configs, `{"name":"…"}` → `{"name", "config": <object>|null}`. The one
  registered name, `model_switch_confirm`, answered `config:null` here (the
  gate is off for this server); an unregistered name answers the same
  `config:null`.
- **Model-migration metadata** (commit `0327e8e9`; schema-derived — the
  live catalog publishes neither): catalog items may carry optional
  **`upgrade: {model, migration_markdown, retirement_at?}`** (the
  replacement alias plus user-facing migration Markdown), and
  `event.model_catalog.changed` may carry optional **`retired_default:
  {from, to, from_display_name}`** (fired when the server's default model
  was retired and auto-migrated). None of the 10 live catalog items has
  `upgrade`; no `retired_default` frame observed. Tickets 166/167 consume
  these.
- **Config key `disable_feedback_survey`** (same rating commit; GET and
  PATCH schemas): **absent from this server's GET projection when unset** —
  verified live, no key in `data` (same pattern as `auto_session_title`).
- **WS event-state eviction on close/archive** (commit `5710c549`;
  source-derived, probed live): the broadcaster drops per-session WS event
  state (and the on-disk session event journal) when a session closes or is
  archived. Live on 2.3.0: an archived session answers subscribe with
  **`not_found`** (pre-existing behavior), and after `:restore` a
  cursor-resume from seq 200 **still replayed 201–230 in order before the
  ack** — the eviction does not break journal replay on this deployment.
  The replay also re-observed **`agent.disposed`** frames (payload `{type,
  agentId, sessionId}`, no `time`) firing when the engine tears the main
  agent down (the stale-reload and the archive each produced one) — an
  engine-lifecycle event the app already ignores.
- **Error-mapping additions** (the lock commit): `session.fork_active_turn`
  → 40901, `compaction.unable` → the 40910 family, `file.not_found` →
  40407, skill not-found/name/type errors → their own codes,
  `validation.failed` → 40001 — paths that previously fell through to
  50001. No live trigger exercised; all are envelopes the app already maps
  generically.
- **Content drift (not shape):** the tools catalog reads **37 entries on an
  initialized agent — 28 builtins + 9 MCP** (2.2.0 had 36/27:
  `ReadMediaFile` is back in the catalog; `select_tools` present as before);
  `NotifyUser` still gated off. Plugin skills register under qualified
  `pluginId:skillName` names (commit `3f0857eb` — the skills routes are out
  of scope). The v2 session table's `activity.model` read `null` (not `""`)
  for one never-opened session — a value nuance; the field stays optional.
- **Wire-invisible here:** the default-workspace saga (`47002256`/
  `e5e56bc5` added routes plus error 40930, `83c7909be` reverted the lot
  within the release — net zero; the released tags skip 40930), the unified
  upstream `/models` schema parse (`9f0693be` — managed-catalog contents
  derive from `limit.context`/`modalities`/`reasoning`/`tools.dynamic_load`
  now; the REST item shape is unchanged), MCP `default_deferred` config
  (`f28c51c0`), `dangerous_command_guard=false` now suppressing all built-in
  guard ask policies (`6e7cc909` — the guard stays on here), tool-prose
  tweaks (`e4c99a3b`/`da5918c0`/`85077a41`), hooks running in the session
  cwd (`c1459a61`), Gemini thinking-level mapping (`20b59915`/`b2603264`),
  remote-control tunnel chunking (`ef727e51` — out of scope), and
  TUI/vscode/dist/CI churn.

Everything else re-verified unchanged live on 2.3.0 (see the verification
log): `/api/v1/meta` (only `server_version` differs — same 5 flags, same 17
features), the config projection (`default_model` `kimi-code/k3-256k`,
`thinking.effort` `"max"`, `default_permission_mode` `"auto"`), the models
catalog (10 entries, same item shape), sessions create/get/list (`last_seq`
`1` on a fresh detail, `0` on the list), `40401` without `stack`, `/status`,
the snapshot (top-level keys, real `session.usage`, busy `in_flight_turn`
with `running_tools`, the completed roster entry with `output_preview`),
messages history (newest-first; the steered message keeping the queued
prompt's id; the `date_change`/`permission_mode` injections), prompts POST +
ACK (`prompt_id` == `user_message_id`, `status` `running`/`queued`), the
full prompt round-trip skeleton (no `streaming` phase), prompt queueing +
steer (single-steer id reuse, `prompt.steered` before `turn.steer`, the
`inTurn:true` origin), mid-run and idle `:abort` (full interrupted sequence
with the `ownerPromptId` interruption splice), compact with `{}` and
`{"instruction":…}` (instant ACK, instruction echo, wholesale splice with
the id-less `compaction_summary` + `compaction_continuation`, `tokensAfter`
30205 == post-compact `context_tokens`, both `40910`s with `stack`), the
questions flow end-to-end (pending poll with `agent_id`, answer →
`resolved:true`, re-answer `40902`, dismiss `40909` + `dismissed:true`,
re-dismiss `40902`, all three `event.question.*` frames), the
manual-approval round-trip (`approval_<uuid>` ≠ `tool_call_id`,
`tool_call_id` POST → `40404`, both resolved frames), files (upload with
sniffed `media_type`, the `session_media` projection with `name` in the ACK
AND history, download 200, `Range` 206, delete → `40407` at HTTP 404, the
media copy surviving the upload's delete), the TodoList contract (verbatim
`{"todos":[{status,title}]}`), foreground + background sub-agent lifecycles
(`subagent.spawned` with `taskId`/`model`/`thinkingEffort:"max"`,
`subagent.completed` with `resultSummary`/`usage`/`contextTokens`,
`task.started` → `background.task.started` → `task.terminated` →
`background.task.terminated`), REST `/tasks` list (all the 0.39.0/0.36.1
fields), the per-agent transcript (steps carry `usage` + `llmTiming`), the
turn file-history routes (`{changes[], recorded}`, no `enabled`), the tools
catalog, the workspaces list, global search (`index_state` intact), the v2
grouped session table, the lifecycle events (`event.session.created`,
`event.session.deleted` with camelCase `sessionId` on the `__global__`
envelope), and WS hello/subscribe/ack/cursor-resume (`protocol_version: 2`,
`heartbeat_ms` 10000; replay from seq 12 re-delivered 13–16 in order before
the ack; future-seq cursor → standalone `resync_required` `epoch_changed`
then the ack listing it; the heartbeat-timeout silence re-observed — frames
stop ~30 s in when pongs go unanswered). **App impact: none — every 2.3.0
change is additive on payloads the app parses with `ignoreUnknownKeys`, or
self-heals server-side. The three improvement tickets this release warrants
were filed by this drift run's earlier session (166 — consume the model
catalog's `upgrade`; 167 — honor `model_switch_confirm`; 168 — recover chat
sends from stale/occupied sessions); no breakage tickets.**

The drift from 2.1.1 to 2.2.0 is **additive-only on the wire —
`agent.status.updated` gained a `permission` variant that fires when the
session's permission mode changes, history text parts gained an optional
`meta` object, and the interruption injection's origin gained
`ownerPromptId`; everything else is engine behavior or out of scope, and
nothing breaks the Android app**. The upstream diff between the two tags
(36 commits, reviewed via the GitHub API; `packages/kap-server` touched in
five files — `prompts.ts`, `start.ts`, `coreEventMap.ts`,
`transcriptService.ts`, plus the remote-control and fs-list routes)
touched the client-facing wire in exactly these places:

- **`agent.status.updated` gained an optional `permission` field** (commit
  `a940f2ff` — "publish permission mode changes on agent.status.updated";
  verified live 2026-10-14): the event now fires when the session's
  permission mode changes (a `POST .../profile` write, or the engine's own
  goal-start mode set), carrying the new mode next to the usual usage
  block. Verbatim 2.2.0 frame, captured on a
  `POST .../profile {"agent_config":{"permission_mode":"manual"}}` write
  (usage buckets trimmed):

  ```json
  {"type":"agent.status.updated","seq":90,"volatile":true,
   "payload":{"type":"agent.status.updated","time":1792006993469,"agentId":"main",
              "permission":"manual",
              "usage":{"byModel":{"kimi-code/k3":{"inputOther":16013,"output":1763,
                                                 "inputCacheRead":202240,"inputCacheCreation":0}},
                       "total":{...},"currentTurn":{...}},
              "contextTokens":30317,"maxContextTokens":1048576,"model":"kimi-code/k3",
              "sessionId":"session_..."}}
  ```

  The reverse write (`"auto"`) produced the twin frame. The app decodes
  `agent.status.updated` with `ignoreUnknownKeys` and handles `permission`
  since ticket 165: the chat permission chip follows the frame live, under
  the ticket-141 guard (a stored local pick wins).
- **History text parts gained an optional `meta` object** (commit
  `06ebfc82` — UserPromptSubmit hook output folded into the prompt
  message; source-derived, **not observed live** — this server runs no
  UserPromptSubmit hooks and the run's prompts activated no skills):
  `text` parts may now carry `meta: {source, contentType?, activationId?}`
  marking skill-activation blocks and hook-injected text, and the
  kap-server prompt snapshot projection filters those parts by
  `meta.source` instead of the old positional prefix-slice (sessions with
  hook injections no longer shift turns or lose replies). On a hook-less
  server the wire is byte-identical; the app's `ContentPartDto` ignores
  unknown fields — no ticket.
- **The interruption injection's origin gained `ownerPromptId`** (commit
  `e3bf50c0` — remove the interruption reminder when its turn is undone;
  verified live 2026-10-14 in `GET .../messages`): the reminder's
  `metadata.origin` now reads
  `{"kind":"injection","variant":"interruption","ownerPromptId":"msg_..."}`
  — the link the TUI undo path needs. Additive; the app reads only
  `origin.kind`/`variant` off injections — no ticket.
- **WaitFor capped at 90 s** (commit `20a2cea7`; engine behavior, wire
  shape unchanged): longer timeouts are rejected, repeated waits are
  discouraged, and a new incoming prompt ends the wait immediately (the
  0.43.0 steer-interrupts-WaitFor rule generalized). WaitFor result prose
  may differ; the app never parses it — no ticket.
- **Behavioral — auto permission mode suppresses `AskUserQuestion`**
  (first live observation 2026-10-14; pre-existing engine behavior made
  visible by the config flip below): a session running `auto` permission
  mode receives a model-facing reminder not to call `AskUserQuestion` —
  this run's cake-or-pie prompt under `auto` completed without ever
  surfacing a question, and the same prompt after switching the session to
  `manual` surfaced the full questions flow. The questions wire contract
  itself is unchanged (see the re-verification list) — auto sessions
  simply produce no questions to answer.
- **Config drift (not shape):** `default_permission_mode` reads
  **`"auto"`** (was `"yolo"` on every previous verification) — fresh
  sessions now start in auto mode (see the suppression above); a fresh
  session's `/status` `permission` reads `"auto"`, `max_context_tokens`
  still 262144. `default_model` still `kimi-code/k3-256k`,
  `thinking.effort` still `"max"`. The models catalog still reads 10
  entries with the same item shape.
- **Tools-catalog content drift** (server/model-state, not the release's
  wire): **36 entries on an initialized agent — 27 builtins + 9 MCP
  tools** (2.1.1 had 28/37: `ReadMediaFile` is out of the catalog again);
  `NotifyUser` still gated off (`notify_user: false`). See Tools.
- **Wire-invisible here:** the opt-in NotifyUser progress display
  (`0a3a2fba`/`7091138f`/`4fbe0654` — flag `notify_user: false`;
  kap-server's host identity gained an engine-internal `uiCapabilities`
  declaration), tower deterministic orchestration (`c9f01f07`/`09af3b48` —
  flag `tower: false`), the remote-control device management + deletion
  routes (`c69bd6c5`/`c1ec3725` — out of scope), `fs:list`
  `allow_ignored_globs` (`5b936697` — fs routes out of scope),
  forked-subagent agent-type parity and the prompt-cache-probe fork
  report (`f0bc988b`/`fed19d24` — engine-internal), the media-tools
  restore after session resume (`419aced0`), in-flight video-upload
  cancellation (`c15638b0`), mid-turn progress notes (`7091138f` —
  model-facing prose), the kaos MCP executor removal (`cbd75404` — config
  validation), per-model survey overrides (`eec9bbd9` — TUI),
  `KIMI_CODE_TRUST_WORKSPACE` + trust summaries (`1f6f0b1f`/`395d5372`),
  `KIMI_CODE_LLM_HEADERS_TIMEOUT_MS` (`c151d5a3`), the max-tokens omission
  fix (`21406fb4` — engine↔LLM), cron clearing at fork (`f409caa2`),
  `kimi app` desktop launch (`242ac230`), and TUI/CI churn.

Everything else re-verified unchanged live on 2.2.0 (see the verification
log): `/api/v1/meta` (only `server_version` differs — same 5 flags, same
17 features), the config projection, the models catalog (10 entries),
sessions create/get/list (`last_seq` `1` on a fresh detail, `0` on the
list), `40401` without `stack`, `/status`, the snapshot (top-level keys,
real `session.usage`, busy `in_flight_turn` with `running_tools`, empty
pending/roster lists, `messages` as `{items, has_more}`), messages history
(newest-first), prompts POST + ACK (`prompt_id` == `user_message_id`), the
full prompt round-trip skeleton (no `streaming` phase; the `date_change`
AND `permission_mode` injections), prompt queueing + steer (the 2.0.1
message-identity set intact — single-steer id reuse, `prompt.steered`
before `turn.steer`), mid-run and idle `:abort` (full interrupted
sequence; idle `{"aborted":true}`), compact with `{}` and
`{"instruction":...}` (instant ACK, instruction echo, wholesale splice
with the id-less `compaction_summary` + `compaction_continuation`,
`tokensAfter` == post-compact `context_tokens`, both `40910`s with
`stack`), the questions flow end-to-end (pending poll with `agent_id`,
answer → `resolved:true`, re-answer `40902`, dismiss `40909` +
`dismissed:true`, re-dismiss `40902`, all three `event.question.*`
frames), the manual-approval round-trip (pending poll with `agent_id`,
`tool_call_id` POST → `40404`, `approved` → both resolved frames), files
(upload with sniffed `media_type`, download 200, `Range` 206, delete →
`40407` at HTTP 404, the `session_media` projection with `name` in the ACK
AND history, the media copy surviving the upload's delete), the TodoList
contract (verbatim `{"todos":[{status,title}]}`), foreground + background
sub-agent lifecycles (`subagent.spawned` with
`taskId`/`model`/`thinkingEffort:"max"`, `subagent.completed` with
`resultSummary`/`usage`/`contextTokens`, the cancel sequence verbatim —
`subagent.cancelled` → `task.terminated` `"killed"` →
`background.task.terminated` → `task.notified` `"task.killed"` with the
"Wall time:" prefix), REST `/tasks` list/get `with_output`/`:cancel`
(`40904` on an already-finished task), the v2 grouped session table
(`groups[]`, `activity.model`), the per-agent transcript (completed steps
carry `usage` + `llmTiming`), the tools catalog (36 entries), the
lifecycle events (`event.session.created` at seq 1,
`event.session.deleted` with camelCase `sessionId`), and WS
hello/subscribe/ack/cursor-resume (`protocol_version: 2`, `heartbeat_ms`
10000; replay from seq 290 re-delivered 291+ in order before the ack;
future-seq cursor → standalone `resync_required` `epoch_changed` then the
ack listing it; the heartbeat-timeout close re-observed — pings at +10 s
and +20 s, close before +30 s). **App impact: none — every 2.2.0 change
is additive on payloads the app parses with `ignoreUnknownKeys`, or
engine-internal. One improvement ticket filed (165 — consume the new
`permission` variant to keep the chat permission chip in sync live).**

The drift from 2.0.2 to 2.1.1 is **additive-only on the wire — transcript
steps renamed `timing` to `llmTiming` and now carry `usage` (cold fold
included), `subagent.*` lifecycle events became durable journal records (they
now ride the cursor-resume replay), task notifications gained a "Wall time:"
prose prefix, and the config grew an `auto_session_title` boolean; nothing
breaks the Android app**. The upstream diff between the two tags (28 commits,
reviewed via the GitHub API; `packages/kap-server` touched in five files —
`rest-config.ts`, the transcript service trio, `start.ts`) touched the
client-facing wire in exactly these places:

- **Transcript steps: `timing` → `llmTiming`, plus `usage`** (commit
  `b428bfd0` — "include step timing and usage in cold-folded steps";
  verified live 2026-09-24): every step of a warm transcript now carries
  `usage:{inputOther,output,inputCacheRead,inputCacheCreation}` and
  `llmTiming:{llmFirstTokenLatencyMs,llmStreamDurationMs}` where 2.0.2
  shipped `timing` (same inner shape). The **cold fold now projects both
  too** (source-derived: `foldFacts.ts` reads them off the journaled
  `context.append_message` records — 2.1.1-written journals carry them
  because sealed assistant messages now record usage/timing — and
  `groupTurns.ts` ships them on cold steps). Verbatim 2.1.1 warm step
  (frames trimmed):

  ```json
  {"kind":"step","stepId":"t0.1","turnId":"t0","ordinal":1,"state":"completed",
   "usage":{"inputOther":10967,"output":300,"inputCacheRead":15360,"inputCacheCreation":0},
   "llmTiming":{"llmFirstTokenLatencyMs":4217,"llmStreamDurationMs":6019},
   "frames":[…]}
  ```

  The app parses only `kind`/`stepId`/`turnId`/`ordinal`/`state`/`frames`
  off steps (`TranscriptStepDto`) — no ticket.
- **`subagent.*` events are durable now** (commit `895e9d9b` — swarm member
  restore; verified live 2026-09-24): `subagent.spawned`/`started`/
  `completed`/`failed`/`cancelled` persist to the session journal, so a
  **cursor-resume replay now delivers them** (a resume from seq 50 replayed
  `subagent.spawned`/`started`/`cancelled` verbatim at seqs 68/69/84 — up
  to 2.0.2 they were live-only, and the app healed misses from REST
  `/tasks` + the roster). Same shapes, no new fields; the app parses the
  events already, so the gain is automatic — no ticket. The same commit's
  transcript fold marks a `running` sub-agent task whose member agent is
  not live as **`state:"lost"`** in the transcript `tasks[]`
  (`markLostSubagentTasks`; the app never reads transcript `tasks`).
- **Task notifications gained a "Wall time:" prose prefix** (commit
  `0dc4d4fb`; verified live 2026-09-24): `task.notified`'s `body` and the
  `<notification>` history XML now open with `Wall time: N.NNN seconds`
  (verbatim: `"body":"Wall time: 14.559 seconds\nBackground agent sleep
  was stopped by user.…"`), and the task tools (`TaskList`/`TaskOutput`/
  `TaskStop`/`WaitFor`) prepend the same header to their output text. The
  app never parses `task.notified`, strips `<notification>` envelopes, and
  links task rows from tool-call args — invisible. **The same header on
  model-facing tool results is engine→LLM only** (the context projector
  prepends it to Agent/AgentSwarm/Bash/FetchURL/Glob/Grep/WebSearch/MCP
  results): verified live ABSENT from the wire — WS `tool.result.output`
  and history `tool_result.output` are byte-identical to 2.0.2, and the
  background `task_id:` stubs still head their results, so the app's
  first-line stub parsers stay safe.
- **New config boolean `auto_session_title`** (commit `6a52dd78`; the REST
  schema accepts it on GET/POST `/api/v1/config`; upstream doc: "Whether
  clients may automatically generate session titles"): **absent from this
  server's GET projection when unset** (verified live — no key, and titles
  generate by default; `session.meta.updated` re-verified). The app reads
  only `default_model`/`thinking.effort`/`providers` off config — no
  ticket.
- **Behavioral, wire shape unchanged:** forked sessions without an
  explicit title now inherit the source's `titleKind` instead of resetting
  to `replaceable` (`994287ac` — the app never forks); cold transcript
  reads drain the live wire first (`drainLiveWire` — fresher cold reads);
  the `[tools]` config hot-reloads (`toolPolicyService`); a wireCache
  stack overflow on large journals is fixed (`6a214b85`).
- **Wire-invisible here:** tower protocol invariants + mission token usage
  (`f7012aa2`/`65ae3e36` — flag `tower:false`), the
  `KIMI_CODE_REPEAT_BREAKER` env switch (`a54e6f6a`), telemetry plugin
  reporting (`0523bafb`), MCP OAuth `offline_access` (`e796bb5d`),
  remote-control region picking (`b3212fd9` — out of scope), the
  trust-boundary hardening add-then-revert pair (`6451f1e0`/`929403b6`),
  the filesystem-watch default off-then-on pair (`f17a22eb`/`c7dd8412`),
  CLI startup perf (`bb96d807`), and TUI/web-bundle churn.

Everything else re-verified unchanged live on 2.1.1 (see the verification
log): `/api/v1/meta` (only `server_version` differs), the config projection,
sessions create/get/list (`last_seq` `1` on a fresh detail, `0` on the
list), `40401` without `stack`, `/status`, the snapshot (top-level keys,
real `session.usage`, busy `in_flight_turn`, the `pending_approvals` item
with `agent_id`, empty roster once terminal), messages history
(newest-first), prompts POST + ACK (`prompt_id` == `user_message_id`), the
full round-trip skeleton (no `streaming` phase), prompt queueing + steer
(the 2.0.1 message-identity set intact — a single steer reuses the queued
id), mid-run and idle `:abort`, compact (instruction echo, wholesale splice
with the id-less `compaction_summary` + `compaction_continuation`,
`tokensAfter` == post-compact `context_tokens`, both `40910`s with
`stack`), the questions flow end-to-end (pending poll with `agent_id`,
answer → `resolved:true`, dismiss → `40909`, re-answer/re-dismiss `40902`,
all `event.question.*` frames), the manual-approval round-trip
(`tool_call_id` POST → `40404`, `approved` → both resolved frames, the
snapshot item), files (upload, download 200, `Range` 206, delete → `40407`
at HTTP 404, the `session_media` projection with `name` in the ACK AND
history, the media copy surviving the upload's delete), the TodoList
contract (verbatim `{"todos":[{status,title}]}`), foreground + background
sub-agent lifecycles (spawned with `taskId`/`model`/`thinkingEffort:"max"`,
completed with `resultSummary`/`usage`/`contextTokens`, the cancel sequence
verbatim), REST `/tasks` list, the v2 grouped session table, the models
catalog (10 entries), the lifecycle events (`event.session.created` at seq
1, `event.session.deleted` with camelCase `sessionId`), and WS
hello/subscribe/ack/cursor-resume (`protocol_version: 2`, `heartbeat_ms`
10000; replay before the ack; future-seq cursor → standalone
`resync_required` `epoch_changed` then the ack listing it; the
heartbeat-timeout close re-observed). Tools-catalog content drift (host MCP
config, not the release): 37 entries on an initialized agent, 36 on a fresh
one — the same 28/27 builtins, 9 MCP tools (tavily lost `tavily_feedback`,
back to 5; kiln 4). **App impact: none — every 2.1.1 change lands on
payloads the app either never parses (transcript step extras,
`task.notified`, the notification XML) or parses defensively (`subagent.*`
events, whose new durability it exploits for free). No tickets filed.**

The drift from 2.0.1 to 2.0.2 is **additive-only on the v2 surface — the
interaction payloads (approvals and questions) gained an `agent_id` field
everywhere they appear — plus one removal the app never used: the v3
protocol is gone**. The upstream diff between the two tags (12 commits,
reviewed via the GitHub API) touched the client-facing wire in exactly these
places:

- **`agent_id` on approval wire items** (commit `2cedfaf1` — "deliver
  session-level interaction events past agent filters"; verified live
  2026-09-19): the snapshot `pending_approvals` items and the legacy
  `event.approval.requested` frame now carry a required **`agent_id`**
  (`"main"` for the main agent, the asking sub-agent's id otherwise) — in
  addition to the camelCase `agentId` stamp the WS frame already had. This
  also retro-fills ticket 139's gap: the REST/snapshot read path now names
  the asking agent too. Verbatim 2.0.2 frame:

  ```json
  {"type":"event.approval.requested","seq":67,
   "payload":{"type":"event.approval.requested","agentId":"main","sessionId":"session_...",
              "approval_id":"approval_58b631f8-2537-4ed6-bdca-b3f06be56c71","session_id":"session_...",
              "agent_id":"main","turn_id":2,"tool_call_id":"tool_aTSHHtVv3uhqcac3axTAXWBV",
              "tool_name":"Bash","action":"Running: rm -rf /path/to/project/approval-probe-2",
              "tool_input_display":{"kind":"command","command":"rm -rf /path/to/project/approval-probe-2",
                                    "cwd":"/path/to/project","language":"bash"},
              "created_at":"2026-09-19T19:33:50.309Z","expires_at":"2026-09-20T19:33:50.309Z"}}
  ```

- **`agent_id` on question wire items** (same commit; optional in the
  schema, present on every 2.0.2 live capture): the
  `/questions?status=pending` items, the snapshot `pending_questions` items,
  and the `event.question.requested` frame carry it too. Verbatim 2.0.2
  pending-poll item:

  ```json
  {"question_id":"question_be59fa0e-0fe6-4437-b407-29cc6b7dd723","session_id":"session_...",
   "questions":[{"id":"q_0","question":"Cake or pie?",
                 "options":[{"id":"opt_0_0","label":"Cake"},{"id":"opt_0_1","label":"Pie"}],
                 "header":"Dessert","allow_other":true}],
   "created_at":"2026-09-19T19:32:06.261Z","agent_id":"main","turn_id":1,
   "tool_call_id":"tool_5gF7ty3rd1ssoctEgV3yoPuQ"}
  ```

- **Interaction events bypass agent filters** (same commit): a WS subscribe
  carrying an `agent_ids` filter still receives the session-level
  `event.approval.*` / `event.question.*` frames. The app subscribes
  unfiltered — invisible to it.
- **The v3 protocol is removed** (commit `2502d215` — a revert of the 0.43.0
  addition, which had only ever shipped unused): `WS /api/v3/ws` refuses the
  handshake and `GET /api/v1/sessions/{id}/history` answers a plain Fastify
  404 (both verified live 2026-09-19). The v2 endpoint is byte-untouched
  (`server_hello` still numeric `protocol_version: 2`, subscribe/ack/cursors
  re-verified). The app never used v3 — see the updated v3 section below.
- **Behavioral, wire shape unchanged:** an unconsumed steer that seeds the
  next turn no longer records a `turn.steer` (`97212596` — in-turn consumed
  steers still do; re-verified live 2026-09-19 with a single-prompt steer:
  `prompt.steered` (`messageId` == the queued prompt's id) → `turn.steer`
  with the 2.0.1 message-identity set, unchanged); turn ids are floored at
  the wire-wide max and cold transcripts fold over the active branch
  (`9df7a9cc` — transcript/catch-up internals); compaction pre-shrinks
  history to the effective model window (`88a7d932` — the
  `compaction.started` → `context.spliced` → `compaction.completed` sequence
  is unchanged, re-verified live 2026-09-19 with both `{}` and
  `{"instruction":"..."}` triggers).

Everything else spot-checked unchanged live on 2.0.2 (see the verification
log): `/api/v1/meta` (only `server_version` differs), session
create/get/list, `/status` (`permission`/`plan_mode`/`swarm_mode`/
`context_usage` fields all present), messages history (`items` newest-first
with `has_more`), the snapshot's top-level keys, the questions flow
end-to-end (pending poll, answer → `resolved:true`, dismiss → `40909` +
`dismissed:true`, all `event.question.*` frames), the approval round-trip
(pending poll, `{"decision":"approved"}` → `resolved:true`,
`event.approval.resolved` + the `permission.approval.resolved` v2
duplicate), abort, WS hello/subscribe/ack and the heartbeat-timeout close.
One error-schema observation: the approvals POST `40001` for a bad decision
now lists `"approved"|"rejected"|"cancelled"` as the valid enum (the doc has
only ever exercised the first two). **App impact: none — every 2.0.2 change
is additive on payloads the app parses with `ignoreUnknownKeys`, or removes
a protocol the app never used. No tickets filed.**

The drift from 2.0.0 to 2.0.1 is **additive-only — `turn.ended` gained an
optional `traceId`, and the steer frames gained a message-identity set
(`messageId` on `prompt.steered`; `messageId`/`promptIds`/`turnId` and an
`inTurn:true` origin on `turn.steer`; the spliced steered message and history
carry that same id and origin). A single steer now reuses the queued prompt's
own id as the steered message's id; a multi-prompt steer still mints a fresh
ULID for the merged message. Nothing breaks the Android app — it ignores both
steer events entirely and reads only `reason` off `turn.ended`**. The upstream
diff between the two tags (21 commits, reviewed via the GitHub API) touched
the client-facing wire in exactly these places:

- **`turn.ended` gained optional `traceId`** (commit `3cc6b2a3` — the turn
  trace id, carried for rating-survey telemetry; verified live 2026-09-18 —
  every `turn.ended` of this run's round-trips carried it, main and sub-agent
  turns alike). Verbatim frame:

  ```json
  {"type":"turn.ended","seq":26,
   "payload":{"type":"turn.ended","time":1789760155505,"turnId":0,"reason":"completed",
              "durationMs":14175,"traceId":"365206127174fa1a7979ea31f2e51554",
              "agentId":"main","sessionId":"session_..."}}
  ```

  The app's `TurnEndedPayload` reads only `reason` — no ticket.
- **Steer message-identity pairing** (commits `53e5e3fc`, `60f2a632`,
  `73ebe9ab`; verified live 2026-09-18 — see Steer and the verbatim frames in
  WebSocket): `prompt.steered` gained **`messageId`**; `turn.steer` gained
  **`messageId`**, **`promptIds`** and **`turnId`**, and its origin now reads
  `{"kind":"user","inTurn":true}`; the `context.spliced` steered user message
  carries that same `messageId` as its `id` plus the `inTurn:true` origin,
  and so does message history. **A single steer reuses the queued prompt's
  own id** as `messageId` (`60f2a632` — observed `prompt.steered`
  `promptIds:["msg_01M2V0F8B40WBPS5J5QC2RPZJ9"]` with
  `messageId:"msg_01M2V0F8B40WBPS5J5QC2RPZJ9"`, and the spliced message
  carries that same id); **a multi-prompt steer mints a fresh ULID** for the
  merged message (`promptIds` lists both queued ids, `messageId` is a third,
  fresh one). The event sequence is unchanged since 2.0.0: `prompt.steered` →
  the current step runs to `turn.step.completed` → `context.spliced` →
  `turn.steer` → a new `turn.step.started` in the same turn → `turn.ended` →
  a single `prompt.completed` with the **original** prompt id. The app
  ignores `prompt.steered`/`turn.steer` entirely, never local-echoes a sent
  prompt (history is splice-driven, so the single-steer id reuse cannot
  duplicate anything), and `MessageOriginDto` reads only `kind` — no ticket.
- **Provider config/catalog fields** (commits `c5ad17f0`, `92c3c59b` —
  source-reviewed; these routes are out of scope here): provider config
  responses may carry an optional **`api_key_env`** (the name of an env var
  holding the credential), and the models.dev catalog provider items gained a
  required-nullable **`base_url`**. The app never calls the provider-catalog
  routes and reads `data.providers` with `ignoreUnknownKeys` — no ticket.
- **Behavioral, wire shape unchanged:** yolo permission mode now
  auto-approves bash commands the analyzer cannot parse (`86e08208` —
  dangerous verdicts still ask); session `:delete` no longer hangs while a
  turn is shutting down (`e3f48a22`); the search index sync caps at 500
  sessions per cycle (`5108cad9` — perf; `/api/v1/search` is a route the app
  never calls).
- **Undo behavior change** (TUI-only; source-derived from the upstream
  `sessions.test.ts` diff, not probed live): an `:undo` count of 2/3 reaching
  into a steered turn now answers `40911` instead of partially undoing. The
  app has no undo.
- **Wire-invisible here:** `7dc253c5` restores thinking for the openrouter
  reasoning dialect (engine↔LLM `reasoningKey` — verified absent from this
  run's WS frames), `f233f9de`/`5acc863a`/`1fddc16e`/`910aba27` touch tool
  prose and system-prompt text only, `a80fe31c` is workspace watchers,
  `b0d0a80c`/`bbcdde0b` telemetry plumbing, `c1047a6b` CLI print mode, and
  `25dd4ce9`/`00bd3c22`/`caf7d4e2` are CLI/docs/CI churn.

Everything else re-verified unchanged live on 2.0.1 (see the verification
log): auth 401s (missing + wrong token), `/api/v1/meta` (5 flags, 17 features
— only `server_version` differs), the models catalog (10 entries), config
(`default_model` `kimi-code/k3-256k`, `thinking.effort` `"max"`,
`default_permission_mode` `"yolo"`), sessions create/get/list (`last_seq` `1`
on a fresh detail, `0` on the list), `40401` without `stack`, `/status`, the
snapshot (top-level keys, real `session.usage`, the sub-agent roster), the
full prompt round-trip skeleton (no `streaming` phase), the questions flow
end-to-end (pending poll, answer → `resolved:true`, re-answer/re-dismiss
`40902`, dismiss `40909` + `dismissed:true`, all three `event.question.*`
frames), the manual-approval round-trip (`approval_<uuid>` split,
`tool_call_id` POST → `40404`, both resolved frames, the snapshot item),
files (upload, download 200, `Range` 206, delete, `40407` at HTTP 404 after
delete, the `session_media` projection with `name` in the ACK and history,
the media copy surviving the upload's delete), the TodoList contract
(verbatim `{"todos":[{status,title}]}`), foreground + background sub-agent
lifecycles (verbatim `subagent.cancelled`, unchanged shape), REST `/tasks`
list/get `with_output`, the v2 grouped session table, the v3 spot-check (WS
hello `protocol_version:"3"` + `/history` `{messages, has_more}`), the
lifecycle events (`event.session.created` at seq 1, `event.session.deleted`
with camelCase `sessionId`), WS hello/subscribe/ack/cursor-resume
(`protocol_version: 2`, `heartbeat_ms` 10000; replay before the ack;
future-seq cursor → standalone `resync_required` `epoch_changed` then the ack
listing it), compact (instruction echo, wholesale splice with the id-less
`compaction_summary` + `compaction_continuation`, `tokensAfter` 31496 ==
post-compact `context_tokens`, both `40910`s with `stack`), and the
transcript's steered frames keeping `promptIds`. **App impact: none — every
2.0.1 change is additive on payloads the app either ignores wholesale or
parses with `ignoreUnknownKeys`. No tickets filed.**

The drift from 0.43.1 to 2.0.0 is **additive-only for the core loop — one new
WS event (`subagent.cancelled`), one new prompt-POST field (`metadata`), one
event-order swap (`prompt.steered` before `turn.steer`), and one
routinely-present optional step field (`llmClientBlockedMs`); nothing breaks
the Android app, which ignores unknown event types and fields**. The upstream
diff between the two tags (29 commits, reviewed via the GitHub API) touched
the client-facing wire in exactly these places:

- **New WS event `subagent.cancelled`** (commit `7d174ac9` — subagent scope
  LRU + the new event; verified live 2026-09-17 — see Sub-agents): payload
  `{type, time, subagentId, agentId:"main", sessionId}`. Verbatim frame:

  ```json
  {"type":"subagent.cancelled","seq":25,
   "payload":{"type":"subagent.cancelled","time":1789673862080,
              "subagentId":"agent-0","agentId":"main","sessionId":"session_..."}}
  ```

  It fires on REST `:cancel` of a running foreground AND background sub-agent
  — previously cancels produced no terminal `subagent.*` event at all.
  Observed sequences: foreground cancel → `prompt.aborted` →
  `subagent.cancelled` → the Agent `tool.result` (`status: failed`,
  `stop_reason: cancelled`, `isError:true`); background cancel →
  `subagent.cancelled` → `task.terminated` (`status:"killed"`) →
  `background.task.terminated` → a task-origin notification turn +
  `task.notified` (`notificationType:"task.killed"`). After a cancel the
  snapshot `subagents` roster entry reads
  `"status":"cancelled","subagent_phase":"cancelled"` — `cancelled` is a new
  live-observed roster phase enum value (see the snapshot roster) — and REST
  `/tasks/{id}` shows `status:"cancelled"`. **The Android data layer already
  parses `subagent.cancelled` defensively and maps roster phase `"cancelled"`
  — no ticket.**
- **Prompt POST `metadata` field** (commit `41eac5d2`; verified live
  2026-09-17 — see Prompts): an arbitrary client JSON object accepted in the
  prompt POST body; echoed on the HTTP ACK as `data.metadata`; rides
  `prompt.submitted`/`prompt.queued` as `clientMetadata:[<metadata>]`, the
  `context.spliced` origin, history `metadata.origin.clientMetadata`, and the
  transcript prompts[] / user-turn origin payloads. Absent everywhere when not
  sent. Additive; the app sends none and ignores unknown fields — no ticket.
- **Steer event order swap** (commit `2bb6e12c`; verified live 2026-09-17 —
  see Steer): `prompt.steered` now precedes `turn.steer` (observed seq 42 then
  43; was the reverse since 0.43.0). Everything else about steer is unchanged
  (`queueLength` on `prompt.queued`, the fresh-ULID splice, same-turn
  continuation, `prompt.completed` with the original prompt id). The app
  treats both frames as order-insensitive notifications — no ticket.
- **`turn.step.completed` now routinely carries `llmClientBlockedMs`**
  (schema-optional since 0.43.1; first live observation this run — every step
  frame of this run's round-trips carried it, e.g. `"llmClientBlockedMs":47`).
  Additive; ignored — no ticket.
- **Doc correction (not 2.0.0 drift):** the legacy `GET /api/v1/files/{id}`
  route answers **HTTP 404** with body `{"code":40407,"msg":"file not found"}`
  for a deleted file — this doc previously claimed an HTTP-200 envelope. The
  route source is identical at tags 0.43.1 and 2.0.0; the old claim was wrong
  (verified live 2026-09-17 — see Files). The media download route behaves
  the same (HTTP 404 + `40407`).
- **Tools catalog content drift** (server-config only, not wire shape): 38
  tools on an initialized agent (28 builtins incl. `ReadMediaFile` + 10 MCP —
  tavily gained `tavily_feedback`, kiln has 4); 37 on a fresh never-prompted
  session (27 builtins + 10 MCP). See Tools.
- **Wire-invisible here:** image uploads now ride to the LLM as file refs
  (`5653c739` — engine↔LLM internal; the prompt-side `session_media`
  projection re-verified byte-identical), kosong gained optional media names
  (`540133f0`), four transcript-projection fixes landed (`1c7e996a`,
  `cafd9b5a`, `0cf413f7`, `bd061789` — history rendering internals), and the
  remaining commits are wire-invisible refactors.

Everything else re-verified unchanged live on 2.0.0 (see the verification
log): auth 401s (missing + wrong token), `/api/v1/meta` (5 flags, 17 features —
only `server_version` differs), the models catalog (10 entries, same content),
config (`default_model` `kimi-code/k3-256k`, `thinking.effort` `"max"`,
`default_permission_mode` `"yolo"`), sessions create/get/list (`last_seq`
real on the detail path — `1` fresh; list still `0`), `40401` envelopes
without `stack`, `/status` (fresh session `thinking_level` `""`,
`max_context_tokens` 262144), the full snapshot (top-level keys, real
`session.usage`), the full prompt round-trip skeleton (`session.meta.updated`
→ `prompt.submitted` → `turn.started` with `promptId` → `context.spliced` →
`prompt.started` → steps → `tool.*` → `turn.ended` → `prompt.completed`; no
`streaming` phase; the `date_change` injection), mid-run and idle `:abort`,
compact with `{"instruction":…}` (instant ACK, instruction echo, wholesale
splice with `compaction_summary` + `compaction_continuation`, `tokensAfter`
== post-compaction `context_tokens`, both `40910`s), the questions flow
end-to-end (pending poll, answer, dismiss `40909`, re-answer/re-dismiss
`40902`, the `multi_select` omission rule), the manual-approval round-trip
(`approval_<uuid>` split, `tool_call_id` POST → `40404`, both resolved
frames), files (upload with sniffed `media_type`, download 200, `Range` 206,
delete, the image `session_media` projection with `name`, the media copy
surviving the upload's delete), the TodoList contract, foreground +
background sub-agents (full lifecycles: `subagent.spawned` with
`taskId`/`model`/`thinkingEffort:"max"`, `subagent.completed` with
`resultSummary`/`usage`/`contextTokens`), REST `/tasks` list/get
`with_output`, the v2 grouped session table, the v3 spot-check (WS hello
`protocol_version:"3"` + `/history` `{messages, has_more}`), the session
lifecycle events (`event.session.created` at seq 1, `:delete` →
`event.session.deleted` with camelCase `sessionId`), and WS
hello/heartbeat/subscribe/ack/cursor-resume (`protocol_version: 2`,
`heartbeat_ms` 10000; replay before the ack; future-seq cursor → standalone
`resync_required` `epoch_changed` then the ack listing it). **App impact:
none — the Android data layer already parses `subagent.cancelled` defensively
and maps roster phase `"cancelled"`; prompt `metadata`, the steer order swap
and `llmClientBlockedMs` are all ignored safely (`ignoreUnknownKeys`). No
tickets filed.**

The drift from 0.43.0 to 0.43.1 is **nil for the core loop — one behavioral
search fix on a route the app never calls, everything else engine-internal
or out of scope**. The upstream diff between the two tags (14 commits, most
of it TUI/web-bundle/oauth churn) changed the client-facing wire in exactly
one place:

- **Indexed search results are now verified against session sources**
  (commit `1336be38`; verified live 2026-09-15 — see Search): hits whose
  source session no longer exists are filtered at query time. A throwaway
  session's unique token was findable via container search while the
  session lived; after `:delete` the token never surfaced in the global
  index across two refresh cycles, while a live session's identical token
  was indexed and found normally (user + assistant hits). The
  request/response shapes and `index_state` are unchanged (`stale:true`
  observed across the refresh cycles; no multi-page token walk this run).
  **The Android app never calls `/api/v1/search` — no ticket.**
- **Wire-invisible here:** the session event bus was sharded by agent id
  (`f2486241` — the v1 broadcaster file and the bus publish path are
  byte-identical between the tags; this run's capture re-observes the
  documented sub-agent `prompt.completed` frames), swarm cancellation no
  longer crashes the CLI (`82ec469e`), a tower-mode roster identity fix
  (`0725ef1c` — the `tower` flag is `false` here), a
  `[secondary_model].default_effort` config validation (`513e71ed`), the
  managed-usage OAuth payload moved to the quota model (`bb0c66a1` — the
  `/oauth` routes are out of scope), and the pi-tui re-baseline
  (`486dcd26`) plus web-dist sync (`26a28419`).
- **First-time live itemizations this run** (all additive, all predate
  0.43.1 in the engine source — recorded because earlier runs did not call
  them out): the compact splice's trailing `compaction_continuation`
  injection (see Compact), a single-select question item carrying
  `"multi_select":false` verbatim from the model's tool input (the
  omission rule is input-dependent — see Questions), and a cross-turn
  question re-resolve answering `40405` where a same-turn one answers
  `40902` (see the verification log).

Everything else re-verified unchanged live on 0.43.1 (see the verification
log): auth 401s (missing + wrong token), meta (5 flags, 17 features —
byte-similar apart from `server_version`), models catalog (10 entries, same
content), config (`default_model` `kimi-code/k3-256k`, `thinking.effort`
`"max"`, `default_permission_mode` `"yolo"`), sessions create/get/list
(`last_seq` real on the detail path — `1` fresh; list still `0`), `40401`
envelopes without `stack`, both compact `40910`s with `stack`, `/status`,
the full snapshot (top-level keys, real `session.usage` omitting
`total_cost_usd`/`turn_count`, busy `in_flight_turn` with `running_tools`,
empty pending/roster lists), messages history (newest-first), prompts POST
+ ACK (`prompt_id` == `user_message_id`), one full prompt round-trip (the
documented skeleton, no `streaming` phase), prompt queueing + steer
(`prompt.queued` `queueLength`, `turn.steer` `{input, origin}`,
`prompt.steered`), mid-run `:abort` (full interrupted sequence) plus idle
`:abort` `{"aborted":true}`, compact with `{"instruction":…}` (instant ACK,
instruction echo, wholesale splice, `tokensAfter` == post-compaction
`context_tokens`, the persisted `compaction_summary` message), the
questions flow end-to-end (`question_<uuid>` ≠ `tool_call_id`, pending
poll, `single` answer → `{"resolved":true}`, dismiss `40909`,
re-dismiss/re-answer `40902`, all three `event.question.*`), the
manual-approval round-trip (`approval_<uuid>` ≠ `tool_call_id` on all
surfaces, `tool_call_id` POST → `40404`, `approved` → both resolved frames,
snapshot `pending_approvals` item), files upload/download/`Range`
206/delete/`40407` plus the image `session_media` projection with `name` in
the ACK echo AND history, the upload-id reuse, and the media copy surviving
the upload's delete, foreground + background sub-agents (full lifecycles:
`subagent.spawned` with `taskId`/`model`/`thinkingEffort:"max"`,
`subagent.started`/`completed`, `task.started` → `background.task.started`
→ `task.terminated` → `background.task.terminated`, mid-turn notification
splice + `task.notified`, REST `/tasks` list with all the
0.39.0/0.36.1 fields), the TodoList contract
(`{"todos":[{status,title}…]}` verbatim), the tools catalog (37 entries on
an initialized agent — 28 builtins incl. `ReadMediaFile` + 9 MCP; 36 on a
fresh never-prompted session, the documented liveness caveat), the v2
grouped session table, the v3 protocol spot-check (`WS /api/v3/ws` hello +
`GET .../history`), the session lifecycle events (`event.session.created`
on the new session's own stream, `:delete` → `{"deleted":true}` + global
`event.session.deleted`), and WS hello/heartbeat/subscribe/ack/
cursor-resume (10 s pings; replay from seq 236 re-delivered 237+ in order
before the ack; future-seq cursor → standalone `resync_required` then the
ack listing it). **App impact: no breakage, no new tickets.**

The drift from 0.42.0 to 0.43.0 is **small for the core loop — one removed WS
phase kind (`streaming`), one removed error code (`40903`), one new event type
(`turn.steer`), and an additive opt-in v3 protocol** the app does not use. The
upstream diff between the two tags (38 commits, much of it agent-core-v2
loop/LLM-pipeline refactoring and web-bundle churn; `packages/kap-server`
gained the v3 transport + history service (`64505e36`) and the
prompt-queue/error-surface rework (`46233953`)) touched the client-facing
wire in exactly these places:

- **New opt-in v3 protocol** (commit `64505e36`; verified live 2026-09-14 —
  see WebSocket → The v3 protocol): a separate flat-entity WS endpoint
  `WS /api/v3/ws` (hello `{"type":"hello","protocol_version":"3",...}` —
  note the string version and the `hello` frame type) and a new history
  route `GET /api/v1/sessions/{id}/history` serving the same flat entity
  messages (`{messages, has_more, in_flight?}`). **Fully additive: the
  `/api/v1/ws` v2 protocol is untouched** (`server_hello` still
  `protocol_version: 2`; subscribe/ack/cursor-resume re-verified
  byte-identical). The app uses neither — no ticket; it is a potential
  future migration target (the flat entities match the app's consumption
  style better than v1's nested events).
- **`agent.status.updated` lost the `streaming` phase kind** (commit
  `56ed9549`, "remove AgentActivityView and project v1 agent phase at
  kap-server edge"; verified live 2026-09-14 — zero `streaming` phases
  across this run's full round-trips, deltas streaming throughout; the
  phase stays `running` while tokens stream): the phase is now projected
  at the kap-server edge from domain events (`LegacyActivityTracker`, with
  dedup); the remaining kinds are `idle`/`running`/`tool_call`/`retrying`/
  `awaiting_approval`/`interrupted`/`ended`. **The app only consumes the
  model/usage variant (token counts, ticket 041) and never modeled the
  phase kinds — no ticket.**
- **`:abort` on an idle session no longer errors** (commit `46233953`;
  verified live 2026-09-14): the `40903` `prompt.already_completed` code
  is removed from the error enum and both prompt routes — aborting an
  idle session (or an already-completed prompt) now answers
  `{"code":0,"data":{"aborted":true}}` instead of
  `{"code":40903,"data":{"aborted":false}}`. The same commit **removed the
  prompt-POST auth prechecks**: `AUTH_PROVISIONING_REQUIRED`,
  `AUTH_TOKEN_MISSING`, `AUTH_TOKEN_UNAUTHORIZED` and
  `AUTH_MODEL_NOT_RESOLVED` are no longer returned at submit time — auth
  failures surface inside the turn stream instead. The app references none
  of these codes — no ticket.
- **New WS event `turn.steer`** (first live capture 2026-09-14 — the type
  sat in the v1 broadcaster's forward list since 0.42.0 but was never
  observed on the wire before; the engine now emits it when a steer is
  applied to the turn, from the prompt-queue fold `46233953`): fires right
  before `prompt.steered`, carrying `{input: [<content parts>], origin:
  {"kind":"user"}}` (see Steer). The rest of the steer sequence is
  unchanged. Additive; the app ignores unknown frames — no ticket.
- **`GET .../messages` omits hidden thinking summaries** (commits
  `2d4d799a`/`cd0d4a1d`; verified live 2026-09-14 that kimi-code/k3
  thinking parts project exactly as before): the v1 history fold now
  filters `think` content parts flagged `hidden` — the OpenAI-compat
  `reasoning_details` summary duplicates that rode next to
  `reasoning_content`. The app treats thinking parts as optional — no
  ticket.
- **AI session titles graduated** (commit `6126472c`): the
  `auto_session_title` experimental flag is **gone from `/meta`** (5 flags
  now — see Meta) and title generation is always on; no new WS event (the
  existing `session.meta.updated` broadcast is reused). No live title
  rewrite observed this run — both throwaway sessions kept their
  first-prompt titles with `isCustomTitle:false`. The app already handles
  `session.meta.updated` — no ticket.
- **`40401` envelopes dropped `stack`** (verified live 2026-09-14 on both
  a deleted-session get and a never-existed-session get; the `40910`
  compact errors still carry `stack` — the error transport is unchanged,
  the session-not-found error instance simply no longer has one captured).
  The app maps envelope codes and never reads `stack` — no ticket.
- **New injection origin variant `date_change`** (verified live
  2026-09-14): the date-change reminder is a whole-message
  `<system-reminder>` user injection carrying
  `origin: {"kind":"injection","variant":"date_change","disclosure":
  {"kind":"date","renderGeneration":1,"localDate":"2026-09-14","timeZone":"UTC"}}`
  — spliced live on the session's first turn of the day and persisted in
  history (verbatim capture in Messages). The app's tag-based envelope
  stripper covers it — no ticket.
- **Foreground Agent tool-result prose gained lines** (verified live
  2026-09-14): a `stop_reason: completed` line after `status:` and a
  trailing `resume_hint:` block (the background result's `task_id:`-first
  text is byte-similar to 0.42.0). Tool prose, not wire shape — the app
  links background tasks from the tool-call args, not the result text.
  No ticket.
- **Behavioral, shapes unchanged:** steer now interrupts a pending
  `WaitFor` tool wait early (`5e452fc2` — the WaitFor `tool.result`
  arrives immediately on steer, then the normal steer flow); `rm -rf`
  whose operands all sit under `/tmp`/`/temp` no longer triggers the
  dangerous-command approval (`565093f7`); turn/step id generation was
  centralized (`68f8984a` — same id formats in the same payload
  locations); the model-catalog runtime rewire (`27b7349e`) and the
  event-sourced human-agent/wire-persistence rework (`aad4a7df`/
  `7d7e8de8`) are wire-invisible; task notifications are suppressed before
  loop quiescence on remove (`221d112f`) and late task settlement stays
  silent after teardown (`c250a31d`). The loopback-only debug xstate
  stream `WS /api/v1/debug/ws` (`6299cfda`) is **not registered on this
  deployment** (verified live — handshake refused).
- **Config drift (not shape):** `default_model` reads `kimi-code/k3-256k`
  again (was `kimi-code/kimi-for-coding` on 0.42.0) — a fresh model-less
  session's `/status` `max_context_tokens` stays **262144**;
  `thinking.effort` is still `"max"`. `loop_control` may now carry
  `compaction_max_attempts` (int ≥1, default 5 — commit `775a6c35`;
  absent here). The models catalog still reads 10 entries, with content
  churn: `kimi-code/kimi-for-coding` is now "K2.8 Preview" with
  `max_context_size: 1048576` and gained `support_efforts`/
  `default_effort: "max"` (see Models); the new `dynamically_loaded_tools`
  capability string (commit `9296e687`) rides on `kimi-for-coding`, `k3` and
  `k3-256k` here, and MCP server configs may gain an optional `deferred`
  flag (not observed here).

Everything else re-verified unchanged live on 0.43.0 (see the verification
log): auth 401s (missing + wrong token), `40401` envelopes (sans `stack`
now, above), v1 sessions create/get/list (`last_seq` real on the detail
path — `1` fresh, `217` after this run's turns; list still `0`),
`/status`, the full snapshot (top-level keys, real `session.usage`
omitting `total_cost_usd`/`turn_count`, busy `in_flight_turn` capture,
oldest-first message page, empty pending/roster lists), messages history
(newest-first; media parts with `name`; the `date_change` injection),
prompts POST + ACK (`prompt_id` == `user_message_id`), one full prompt
round-trip (`session.meta.updated` → `prompt.submitted` → `turn.started`
with always-on `promptId` → `context.spliced` → `prompt.started` →
steps/deltas → `tool.call.started`/`tool.progress`/`tool.result` →
`turn.ended` → `prompt.completed` — no `streaming` phase anywhere),
prompt queueing + steer (`prompt.queued` `queueLength`, the new
`turn.steer`, `prompt.steered`, fresh-ULID splice, `prompt.completed` with
the original id), `:abort` (`{"aborted":true}`, `turn.step.interrupted` →
`turn.ended` `cancelled`/`user_cancelled` → interruption-reminder splice →
`prompt.aborted`), compact with `{"instruction":…}` (instant empty ACK,
instruction echo in `compaction.started`, wholesale `context.spliced` —
summary message still without an `id` key, the 0.42.0 prefix sentence
intact —, `compaction.completed` with the full `result` block,
`tokensAfter` == post-compaction `context_tokens`; both `40910`s with
`stack`), the questions flow end-to-end (`question_<uuid>` + distinct
`tool_call_id`, pending poll, `single` answer → `{"resolved":true}`,
dismiss `40909`, re-answer/re-dismiss `40902`, all three
`event.question.*`), the manual-approval round-trip (`approval_<uuid>` ≠
`tool_call_id` on all three surfaces, `tool_call_id` POST → `40404`,
`approved` → both resolved frames, snapshot `pending_approvals` item),
files upload (sniffed `media_type`)/download/`Range` 206/delete/`40407`
after delete, the image `session_media` projection with `name` in the ACK
echo AND history plus the byte-identical session-media route, foreground +
background sub-agents (full lifecycles: `subagent.spawned` with
`taskId`/`model`/`thinkingEffort:"max"`, `subagent.started`/`completed`,
`task.started` → `background.task.started` → `task.terminated` →
`background.task.terminated`, `task.notified`, the mid-turn notification
splice AND the idle-path task-origin notification turn — both captured),
REST `/tasks` list/get `with_output` (all the 0.39.0/0.36.1 fields;
a running foreground sub-agent listed with `run_in_background:false`),
the TodoList contract (`{"todos":[{status,title}…]}` verbatim), the v2
grouped session table (`groups[]`, `activity.model`), the tools catalog
(37 entries — 28 builtins + 9 MCP, `NotifyUser` still gated off), the
session lifecycle events (`event.session.created` on the new session's own
stream, `:delete` → `{"deleted":true}` + global `event.session.deleted`),
and WS hello/heartbeat/subscribe/ack/cursor-resume (replay from seq 212
re-delivered 213–217 in order before the ack; future-seq cursor →
standalone `resync_required` then the ack listing it).

The drift from 0.41.0 to 0.42.0 is **small for the core loop — one new
capability (session deletion), one new global WS event, additive fields
elsewhere**. The upstream diff between the two tags (55 commits, much of it
the agent-core-v2 human-layer absorption (`485594f6`), the legacy
agent-core v1 removal (`bb16383a`), and web-bundle churn; the
`packages/protocol` package itself was **deleted** — `9188d03c` relocated
its wire types into `packages/agent-core-v2`, so that folder is the
ground-truth reference from 0.42.0 onward) touched the client-facing wire
in exactly these places:

- **Session deletion is exposed now** (commit `fa87d040`; verified live
  2026-09-09 — see Sessions → Delete): `POST /api/v1/sessions/{id}:delete`
  answers `{"code":0,...,"data":{"deleted":true}}`; unknown session →
  `40401` (with `stack`); the bare `DELETE` HTTP method still answers plain
  404. A **new global WS event `event.session.deleted`** rides the
  `__global__` envelope exactly like `event.session.archived` — payload
  `{workspace_id, agentId, sessionId}` with the real id camelCase
  (verbatim capture in WebSocket → Global events). Deleted sessions drop
  off the list and answer `40401` on get. **The Android app's session-list
  socket handles both removal events since ticket 126: an archived or
  deleted row leaves the list live, without a manual refresh.**
- **Media attachment names are preserved** (commit `baf17a8f`; verified
  live 2026-09-09): image/video content parts in the prompt ACK echo AND
  `GET .../messages` history now carry an optional **`name`** — verbatim
  live capture: `{"type":"image","source":{"kind":"session_media","file_id":"f_…"},"name":"one.png"}`
  (both surfaces). Additive; the app decodes with `ignoreUnknownKeys` and
  does not display attachment names — no ticket.
- **HEIC/HEIF/BMP acceptance is not reachable via the upload flow**
  (commit `80480c01`, engine-side for Kimi models; verified live
  2026-09-09): the upload sniffer still returns
  `application/octet-stream` for a BMP, so an `image` part referencing the
  upload is rejected up front with `40001` (`file f_… is
  application/octet-stream, not an image`) — the same caveat as video
  since 0.29.0. No wire shape change. `ReadMediaFile` is **back in the
  tools catalog** on this server (28 builtins now — see Tools).
- **`/meta` flags graduated and features churned** (commits `f0434f2d`,
  `e831fd1e`, `55685c58`; verified live 2026-09-09): `experimental_flags`
  reads only 6 entries — `remote-control`, `persistence_minidb_readmodel`,
  `search_worker` and `secondary-model` are **gone** (graduated/removed),
  `notify_user` is **new** (`false` here — gates the new `NotifyUser`
  tool, which is therefore NOT advertised in the tools catalog).
  `features` reads 17 entries — **`contextBudget` is gone** (the context
  budget reminders were removed, `55685c58`) and **`notify` is new**.
  The app reads only `code`/`msg` off `/meta` — no ticket.
- **Compaction** (commit `f12d59e0`; verified live 2026-09-09): the splice
  prefix gained a final sentence — "**The summary records which earlier
  requests were already addressed.**" (full verbatim capture in Compact);
  the summarizer instruction file was reworded (note → summary, the
  first-person handoff framing dropped — content, not wire); compaction
  resumption is anchored on the latest user message (behavioral). All
  shapes and the WS sequence unchanged.
- **Behavioral, shapes unchanged:** deduplication of repeated tool-call
  ids in the loop (`00265b09`/`ccf3d5d6`), text-delta merging across empty
  reasoning parts (`73ff2bf6`), event-journal writes stop after server
  close (`c1cac343`), skill-root watching (`fb0353a8`). The huge
  human-layer/loop-facade refactor (`485594f6`) is invisible on the wire —
  the full round-trip skeleton fired in the documented order.
- **Invisible here / out of scope:** the remote-control runtime toggle API
  (`48f5dc97` — remote control is out of scope), the legacy agent-core v1
  removal (`bb16383a`), the v2-turn-boundary SDK fix (`f1e91527`), the
  updater zstd manifest (`f8c606e7`).
- **Config drift (not shape):** `default_model` reads
  `kimi-code/kimi-for-coding` again (was `kimi-code/k3-256k` on 0.40.1) —
  a fresh model-less session's `/status` `max_context_tokens` is back to
  **262144**; `thinking.effort` is still `"max"`; the models catalog still
  reads 10 entries. A new `database` config section appeared (the minidb
  graduation, `f0434f2d`) — the app consumes none of it.

Everything else re-verified unchanged live on 0.42.0 (see the verification
log): auth 401s (missing + wrong token) and `40401` envelopes with
`stack`, v1 sessions create/get/list (`last_seq` real on the detail path —
`147` after this run's turns, list still `0`), `/status`, the full
snapshot (top-level keys, real `session.usage` omitting
`total_cost_usd`/`turn_count`, busy `in_flight_turn` capture, empty
pending/roster lists), messages history (incl. the new media `name`),
prompts POST + ACK, prompt queueing + steer (`{"steered":true}`,
`prompt.steered` frame), `:abort` (`{"aborted":true}` + `prompt.aborted`),
compact (both bodies, the WS sequence, the empty-session `40910` with
`stack`), the questions flow end-to-end (`question_<uuid>` + distinct
`tool_call_id`, pending poll, `single` answer), the manual-approval
round-trip (the `approval_<uuid>` split intact, `tool_call_id` POST still
`40404`, both resolved frames), files upload/download/`Range` 206/delete +
`40407`, foreground + background sub-agents (full lifecycles,
`model`/`thinking_effort` `"max"` throughout), REST `/tasks` list/get, the
TodoList contract (`{"todos":[{status,title}…]}` verbatim), the v2
grouped session table, the tools catalog, and WS
hello/heartbeat/subscribe/ack/cursor-resume (replay re-delivered 58–132 in
order before the ack; future-seq cursor → standalone `resync_required`
then the ack).

The drift from 0.40.1 to 0.41.0 is **small for the core loop — nothing the
app parses broke**. The upstream diff between the two tags (30 commits, most
of it telemetry/CLI/TUI/web-bundle churn; `packages/protocol` untouched, the
`packages/kap-server` diffs are one line dropping the file-history
experimental gate plus a logger/boot fix) touched the client-facing wire in
exactly these places:

- **`/meta`:** `experimental_flags` **dropped `file_history`** (the feature
  graduated — commit `eba23edb` removed the gate) and `features` reads 19
  entries: **`staleGuard` is gone** (feature removed, commit `a0209469`),
  **`contextBudget` is new** (commit `b199e332` — the model gets a
  context-budget reminder; no wire-visible event observed, the context was
  nowhere near the limit this run). Verified live 2026-09-04. The app reads only
  `code`/`msg` off `/meta` — no ticket.
- **The turn file-history routes are live now** (same commit `eba23edb`;
  verified live 2026-09-04 — see the Files section): no flag, and the
  current response schema has **no `enabled` field** — `{changes[],
  recorded}` only. The Android app never calls these routes.
- **Background questions survive turn end** (commit `523d35b5`; verified
  live 2026-09-04 — see Questions): an `AskUserQuestion` call with
  `background: true` stays pending after its turn ends (up to 0.40.1 it was
  cancelled at turn end), the session reads `busy: true` /
  `main_turn_active: false` / `pending_interaction: "question"` while it
  waits, and the answer is delivered as a **task-origin notification turn**
  (`task.terminated` with core kind `question`, `task.notified`
  "Background question answered", `turn.started` origin
  `{"kind":"task","taskId":"question-…",…}`) — the full background-task
  delivery path. REST `/tasks` lists it with wire kind **`tool`**. The
  background-question tool-result text shrank to
  `task_id:`/`status:`/`next_step:` lines (prose, not protocol).
- **Repeat-breaker settle reasons on sub-agent tasks** (commit `b6b9b374`;
  schema-level, not triggered live): a sub-agent stopped by the
  repeat breaker settles `completed` with a `stopReason` ("stopped by the
  repeat breaker after issuing the same tool call repeatedly; its output is
  a handoff, not a finished result") on `task.terminated`'s `info` — the app
  already decodes optional `stopReason` there. The upstream wire manifest
  also gained optional **`stopReason` on `turn.ended`** (forced stops only —
  every live `turn.ended` this run, completed and cancelled alike, omitted
  it), and the engine tracks a `stopCode` per sub-agent task that **no
  kap-server projection serves** (checked the 0.41.0 REST/snapshot/task
  sources — engine-internal state only).
- **Transcript: `triggerPromptId` is gone from sub-agent internal turns**
  (verified live 2026-09-04 — a regression from the 0.40.1 projection,
  presumably the `runAgentTurn` rewrite in `b6b9b374`): main-agent user
  turns still carry it, `system_trigger/subagent` turns no longer do. The
  app decodes the field nowhere — no ticket.
- **Behavioral, shapes unchanged:** the dangerous-command guard no longer
  applies in **auto** permission mode (commit `b184b314` — the policy
  returns early when the mode is `auto`; dangerous/unanalyzable commands run
  ungated there). Manual and yolo keep the 0.40.1 ask behavior. Expect
  *fewer* `event.approval.requested` frames in auto — the app already
  handles both.
- **Config drift (not shape):** the models catalog gained two
  `Kimi Platform/*` entries (10 total: 4 `kimi-code/*`, 2 `Kimi Platform/*`,
  4 `deepseek/*`) — provider-side content, not protocol.

Everything else re-verified unchanged live on 0.41.0 (see the verification
log): auth 401s, meta otherwise, v1 sessions list/create/get (`last_seq`
real on the detail path — a fresh session reads `1` now, `20` after turns;
the list still emits `0`), `/status`, the full snapshot (top-level keys,
real `session.usage`, `in_flight_turn` busy capture, running roster entry),
messages history, prompts POST + ACK, one full prompt round-trip, prompt
queueing + steer (`steeredAt` provenance + `promptIds` text frames intact),
`:abort`, compact (both bodies, the WS sequence, both `40910`s with
`stack`), the questions flow end-to-end (foreground surface/poll/answer/
dismiss + the background lifecycle above), the manual-approval round-trip
(the `approval_<uuid>` split intact; `tool_call_id` POST still `40404`),
files upload/download/`Range`/delete + path attachments, foreground +
background sub-agents, REST `/tasks` list/get, the TodoList contract, the v2
grouped session table, and WS hello/heartbeat/subscribe/ack/cursor-resume
(both the replay and the refused-cursor paths).

The drift from 0.39.1 to 0.40.1 is **small and additive for the core loop —
nothing the app parses broke**. The upstream diff between the two tags (56
commits, much of it CLI/vscode/web-bundle churn; `packages/protocol` touched
in exactly one schema line; the `packages/kap-server` diffs are the new
routes below, the `last_seq` one-liner, and DI-refactor churn) touched the
client-facing wire in exactly these places:

- **`GET /api/v1/sessions/{id}` reports the real event watermark in
  `last_seq`** (commit `0f39b2cf`; verified live 2026-09-02): a fresh
  session's first get already reads `"last_seq": 4`, a session after two
  turns reads `20` — up to 0.39.1 the field was hardcoded `0` on every read
  path. The **list endpoint still emits `0`** (the fix wires only the detail
  path; fork/child responses too). The app never reads `last_seq` (its WS
  resume cursor comes from the snapshot's `as_of_seq`) — no ticket.
- **New route `POST /api/v1/workspaces/{id}/add-dir`** (commit `a23ff563`;
  verified live 2026-09-02 — shapes and all three error paths in the
  Workspaces section). The app only ever lists workspaces — no ticket.
- **Transcript prompt-identity additions** (commits `cbe0a77f`/`58b74cfe`;
  all verified live 2026-09-02 — see Transcript): every turn carries
  optional **`triggerPromptId`** (the prompt record id that opened the
  turn); user-role text frames gained optional **`origin`**
  (`{"kind":"user"}`, schema also allows `skillActivations` provenance —
  not triggered); `prompts[]` entities gained **`steeredAt`**, and the
  steered-into prompt's `content` now shows the steered text (steer
  provenance). Cold replays can additionally mark steps
  `state:"interrupted"` with `endReason`/`endMessage` (commits `742e1197`/
  `9e881528` made the step-interrupt and prompt-resolution records durable —
  schema/projection only, not triggered live). All additive; the app decodes
  none of these fields.
- **WS `turn.started` now always carries `promptId`** (same prompt-identity
  work; verified live 2026-09-02 on a plain prompt with no client-sent
  `prompt_id`: `"promptId":"msg_01M1HT2N…"` rides next to `origin`/`prompt`).
  Up to 0.39.1 the field appeared only when the submitter had sent
  `prompt_id` (and was absent in the 0.38.0 live capture). The app decodes
  only `agentId` from this payload — no ticket.
- **File-store "file not found" moved `40406` → `40407`** (verified live
  2026-09-02): `GET /api/v1/files/{id}` on a deleted file AND the
  session-media route on an unknown id both answer
  `{"code":40407,"msg":"file not found"}` (the session-media route keeps its
  plain-HTTP-404 transport; the legacy route its HTTP-200 envelope; neither
  carries `stack`). `40406` survives for unknown **tasks**
  (`"task … does not exist in session …"`, verified live). The app maps the
  binary 404 without reading the envelope code — no ticket.
- **`/meta`:** `experimental_flags` gained **`file_history: false`** (the
  experimental turn-level file-history snapshots, commit `650d12f6` — two
  flag-gated routes, source-derived shapes in the Files section) and
  **`secondary-model` flipped to `true`** (graduated out of experimental,
  commit `971a8b24`; a default, config can still override). `features`
  gained **`fileHistory`** (18 entries here). All additive; the app reads
  only `code`/`msg` off `/meta`.
- **`agent_config` gained optional `tower_base`** (string, min 1 — the
  release's only `packages/protocol` change, commit `c3bf6f9d` tower-mode
  rework): accepted and echoed wherever `agent_config` rides (session
  create/get/list, the agent-config route). Source-derived — not sent or
  observed live (the `tower` flag is `false` here). The same commit reworded
  the `SESSION_TOWER_MODE_INVALID` error message (code unchanged).
- **Behavioral, shapes unchanged:** dangerous bash commands now require
  approval in **all** permission modes (commit `4b9888b7`; new config key
  `permission.dangerous_command_guard`, default `true`) — expect
  `event.approval.requested` in yolo/auto where turns previously ran
  straight through. (**0.41.0 amendment, commit `b184b314`:** the guard no
  longer applies in **auto** mode — the policy returns early there, so
  dangerous/unanalyzable commands run ungated; manual and yolo keep the ask
  behavior. Verified in the upstream source.) The CLI's permission-mode
  rename (commit `08a2fb00`) is **labels-only** —
  the wire enum stays `manual`/`yolo`/`auto` (verified in the upstream
  schema; this server's `/status` still reports `"permission":"yolo"`).
  The label mapping, recorded once here and referenced from `/status`:
  `manual` = "Always Ask", `yolo` = "Ask When Needed", `auto` = "Never Ask"
  — non-positional (`yolo` is the middle option).
- **Config drift (not shape):** `default_model` reads `kimi-code/k3-256k`
  (fresh-session `/status` `max_context_tokens` is back to **262144**), and
  `thinking.effort` is `"max"` — so `thinking_level`, the
  `agent.status.updated` `thinkingEffort`, and every sub-agent
  `thinking_effort` field read `"max"` where the 0.39.x captures read
  `"high"`/`"low"`. Values, not protocol.
- **Invisible here:** the agent-runtime DI refactor (`15bf5855` — same
  routes/shapes), session forking without materializing the target
  (`9c37feb4`), and the remote-control relay env override (`55b422aa` —
  remote control is out of scope).

Everything else re-verified unchanged live on 0.40.1 (see the verification
log): auth 401s, meta, models catalog (27 builtins), v1 sessions
list/create/get, `/status`, the full snapshot (top-level keys, real
`session.usage`, `in_flight_turn`, pending-approval/question items, running
roster), messages history, prompts POST + ACK, one full prompt round-trip,
prompt queueing + steer (WS sequence + transcript projection), `:abort`,
compact (both bodies, the WS sequence, both `40910`s with `stack`), the
questions flow end-to-end, the manual-approval round-trip (the 0.39.0 id
split intact; `tool_call_id` POST still `40404`), files
upload/download/`Range`/delete + path attachments, foreground + background
sub-agents, REST `/tasks` list/get/`:cancel`, the TodoList contract, the v2
grouped session table, `event.config.changed` on a real config write, and
WS hello/heartbeat/subscribe/ack/cursor-resume (both the replay and the
refused-cursor paths).

The drift from 0.39.0 to 0.39.1 is **additive for the core loop — the one
breaking change is on a route the app does not call** (`/api/v1/auth`). The
upstream diff between the two tags (11 commits, mostly web-bundle and CLI
churn) touched the client-facing wire in exactly these places:

- **`GET /api/v1/auth` broke its shape** (commit `2bf7ed22`; verified live
  2026-08-28): the summary now reads
  `{"models_ready":true,"providers_count":2,"managed_provider":{"name":"managed:kimi-code","status":"authenticated"}}`
  — the `ready` and `default_model` fields are **gone** (config values come
  from `/config` alone; upstream flags it BREAKING). **The Android app never
  calls `/api/v1/auth`** (its credential check is `/meta`) — no ticket.
- **Server-local path attachments** (commit `4e7738b7`; every behavior below
  verified live 2026-08-28 — see Prompts and Files):
  - The image/video `source` union gained a 5th kind
    `{"kind":"path","path":"<server-local absolute path>"}`, and the `file`
    content part now takes **either** `file_id` (with `name`/`media_type`/
    `size` as before) **or** `path` (all three metadata fields optional —
    the daemon fills `name` from the basename, `media_type` defaults to
    `application/octet-stream`, `size` from stat). Both or neither → `40001`
    "exactly one of file_id or path is required".
  - Validation: a relative path → `40001` "attachment path must be absolute:
    …" (an Error2 envelope — it **carries `stack`**, unlike Zod `40001`s); a
    missing path → **`40407`** "file not found: …" (a new code on this
    route, distinct from the file store's `40406`). The sensitive-file check
    did NOT reject `/path/to/server.token` (attached without
    complaint — do not rely on it).
  - A `path` **file** part rewrites to the same `Attached file "…"` notice
    text as uploads, but referencing the **original path in place** (no copy
    under `<sessionDir>/attachments/`); a `path` **image** is read,
    compressed if needed, and saved into the session-media store — the ACK
    echo and history project it as `session_media` exactly like an upload.
  - **Every** prompt file attachment (path or uploaded `file_id`) is now
    recorded on the prompt origin: the ACK echo and the history user message
    carry `metadata.origin: {"kind":"user","attachments":[{"name",
    "mediaType","size","path"}]}` (camelCase; `path` is the original path
    for `path` parts, the materialized `<sessionDir>/attachments/…` copy for
    uploads), and the WS `turn.started` origin carries the same
    `attachments` array. `turn.started.promptAttachments` is still NOT
    emitted live (the schema gained a `kind:"file"` variant, but the field
    never fired on any capture).
  - The transcript's global `attachments[]` now includes typed **file**
    entries — `{attachmentId, mediaType, name, size}` with **no `source`**
    (media entries keep `source:{kind:"session_media",fileId}`); attachment
    ids are inconsistent (`att_1` on the turn-0 entry, `t2.att1` later) —
    treat them as opaque.
- **Session list/get `agent_config.model` is real now** (commit `2bf7ed22`;
  verified live): a live session's v1 object serves its bound model
  (`"kimi-code/k3"`) instead of the hardcoded `""`; cold sessions keep `""`.
  The v2 table's `activity` gained a `model` field (`""` when unset). The
  app reads `agent_config.model` (ModelsRepository falls back to
  `default_model` when empty) — an improvement, no ticket.
- **`event.config.changed` and `event.model_catalog.changed` are actually
  delivered now** (commit `2bf7ed22`; `event.config.changed` verified live):
  both were published internally but never forwarded to WS clients before.
  Every config write pushes a global `event.config.changed` frame
  (`session_id:"__global__"`) with camelCase `changedFields` (e.g.
  `["thinking"]` — was the raw snake_case request keys, a breaking change
  for that event) and a **full config projection** with credentials redacted
  to `has_api_key` (providers/models/services). `event.config.warning`
  (delivered since 0.32.0) is now registered in the schema unions.
  `event.config.changed`/`event.model_catalog.changed` are handled since
  ticket 110 (models/config cache invalidation); `event.config.warning`
  stays unknown-frame territory the app ignores.
- **Invisible/behavioral:** the cold transcript now folds only user-origin
  steers by content (`dc6028dc` — the live projection is unchanged; not
  observed); a resumed session reminds the model once about background tasks
  killed by the previous app exit (`23921e9f` — engine-internal); the config
  response schema is now passthrough (no client-visible change).
- **Config drift (not shape):** `default_model` reads `kimi-code/k3` again
  (it was `deepseek/deepseek-v4-pro` since 0.37.2), so a fresh model-less
  session's `/status` `max_context_tokens` is back to **1048576**.

Everything else re-verified unchanged live on 0.39.1 (see the verification
log): auth 401s, v1 sessions list/create/get, `/status`, the full snapshot,
messages history, prompts POST + ACK, one full prompt round-trip, prompt
queueing + steer, `:abort`, compact (both bodies, the WS sequence, both
`40910`s), the questions flow end-to-end, the manual-approval round-trip
(the 0.39.0 id split intact; `tool_call_id` POST still `40404`), files
upload/download/`Range`/delete, foreground + background sub-agents, REST
`/tasks`, the TodoList contract, and WS
hello/heartbeat/subscribe/ack/cursor-resume.

The drift from 0.38.0 to 0.39.0 is **additive everywhere — no break for the
app**. The upstream diff between the two tags (66 commits, much of it the
agent-runtime refactor and web-bundle churn) touched the client-facing wire
in exactly these places:

- **Approval ids split from tool-call ids** (the interaction/agent-runtime
  refactors — `9a715820`/`4e16f2a8`; the route/service files are unchanged —
  verified live 2026-08-27): `permission.approval.requested` now carries a
  dedicated **`id: "approval_<uuid>"`**, the legacy
  `event.approval.requested` carries it as `approval_id`, and the
  `awaiting_approval` phase's `approval.approvalId` — all **distinct from the
  `tool_call_id`/`toolCallId`** (they were equal up to 0.38.0, same split as
  questions in 0.38.0). `POST .../approvals/{id}` now accepts **only** the
  `approval_<uuid>` id — posting the `tool_call_id` answers
  `{"code":40404,"msg":"approval tool_… not found"}` (verified live).
  **The Android app keys everything off the legacy `approval_id` field, so
  the split is transparent to it** — no ticket.
- **REST `/tasks` objects gained `run_in_background`** (commit `6595955b`):
  a boolean on every task, list and get, running and terminal
  (`false` on a running foreground sub-agent, `true` on background ones).
  `parent_tool_call_id` is now also emitted on `kind:"bash"` (process) tasks
  when set (commit `692bb0a4`), not only on subagent ones.
- **New task action `:detach`** (commit `692bb0a4`):
  `POST /api/v1/sessions/{id}/tasks/{task_id}:detach` converts a running
  **foreground** task into a background one →
  `{"detached":true,"status":"running"}`; already-background or terminal
  tasks answer `{"detached":false,"status":<current>}` (both verified live).
  The detach resolves the foreground `Agent` tool call immediately
  (`tool.result` stub: "note: The user moved this subagent to the
  background."), emits `task.started` + `background.task.started` for the
  task (foreground tasks have no `task.*` frames until detached), and the run
  then lives the full background lifecycle (`task.terminated`, notification
  turn). See the Tasks section. The app detaches from the sub-agent page's
  overflow ("To background", ticket 138).
- **`/status` gained `tower_mode`** (boolean; the new tower mode, commits
  `0f44537c`/`d3b27cc7`, flag `tower: false` here) next to
  `plan_mode`/`swarm_mode`. Additive; the app decodes none of the mode flags.
- **New WS event `prompt.started`** (the prompt-entities work, commit
  `2f124693`): fires when a submitted prompt actually starts executing —
  `{"type":"prompt.started","promptId":"msg_…","agentId":"main",…}`. Also
  correction: **`prompt.submitted` and `prompt.queued` exist since at least
  0.38.0** (present in the 0.38.0 broadcaster source; this document wrongly
  claimed `prompt.submitted` did not exist — the round-trip skeleton was last
  byte-verified on 0.31.0). `prompt.submitted` echoes the submission
  (`promptId`/`userMessageId`/`status`/`content`); `prompt.queued` carries
  `queueLength`. All additive; the app ignores them.
- **Transcript gained a top-level `prompts` array** (commit `2f124693`):
  prompt entities `{promptId, status, userMessageId, content, createdAt,
  finishedAt}` for the session's turn-opening inputs. Prompts compacted out
  of history vanish from it. Additive; the app doesn't decode it.
- **Steered messages now project as live user frames in the transcript**
  (commit `5634cb55`): the steered text appears as a
  `{"kind":"text","role":"user","text":…,"promptIds":["msg_…"]}` frame inside
  the running turn's next step (`promptIds` is new on text frames). Only the
  **main** agent's transcript is affected (steer targets the active main
  turn), and the app only renders sub-agent transcripts — no visible change.
- **Pending-question transcript entities carry the wire question shape**
  (commit `b3f08b68`): `interactions[]` question entries' `request` is now
  the full `event.question.requested` payload (stable `q_N`/`opt_N_M` ids,
  `question_id`, `tool_call_id`, `created_at`) instead of the raw
  `AskUserQuestion` tool input. Transcript `tasks[]` entities gained optional
  `model`/`thinkingEffort` (commit `2f124693`). The app decodes neither.
- **Sub-agent transcript turns now carry the orchestrator's `prompt`**
  (commit `f143130c`; verified live: `git-context` prefix + task text on
  `origin.system_trigger/subagent` turns) — previously the task text was not
  in the transcript turns at all. Additive.
- **The tools catalog now lists MCP tools** (the unified MCP management
  plane, commit `d723cc47`): entries with `source:"mcp"` and a new
  `mcp_server_id` field ride alongside the 27 builtins (36 here — count is
  server-config-dependent). New routes `GET /api/v1/mcp/servers` and
  `POST /api/v1/mcp/servers/{id}:restart` (see the Tools section). The app
  never calls the catalog.
- **`/meta` `experimental_flags` gained `subagent_fork: false`,
  `remote-control: false`, `tower: false`**; `features` gained `skill`,
  `cron`, `interaction`, `reminder` (17 entries). All additive.
- **Invisible here:** the `Agent` tool gained a `fork` parameter
  (`f6736d7c`, flag-gated) and `AgentSwarm` a `timeout_ms` (`496bb6ce`) —
  input schemas are not on this wire; oversized tool outputs now spill to
  files engine-internally (`4b044926` — no transcript/history shape change);
  prompt attachments fall back to a `kimi-file://` URL when the session-media
  projection is unavailable (`75c94c4a` — the verified upload round-trip
  still projects `session_media`); undone turns are dropped from the live
  transcript projection (`c4885860` — the app has no undo); the WS fs-watch
  moved to the engine service (`09858919` — `fs:*` is out of scope).

Everything else re-verified unchanged live on 0.39.0 (see the verification
log): auth 401s, v1 sessions list/create/get, `/status`, the full snapshot,
messages history, prompts POST + ACK, one full prompt round-trip, prompt
queueing + steer (WS sequence byte-similar, transcript projection called out
above), `:abort`, compact (both bodies, the WS sequence, both `40910`s), the
questions flow end-to-end (surface/poll/answer/dismiss + all three events;
the answer body's `kind`-tagged union predates 0.39.0 — the legacy
`{"selected":[…]}` shape is rejected with `40001`), the approvals round-trip
(the id split above), files upload/download/session-media/delete + the
`session_media` attachment projection, foreground + background sub-agents,
REST `/tasks` list/get/`:cancel`/`:detach`, the TodoList contract, WS
hello/heartbeat/subscribe/ack/cursor-resume, the tools catalog, and
`event.session.archived`.

The drift from 0.37.2 to 0.38.0 is **small, mostly additive — with one
behavioral break for the app** (the question-id split below). The upstream
diff between the two tags (38 commits) touched the
client-facing wire in exactly these places:

- **`/meta` gained `features`** (commit `cb8a7e5f`, "expose engine feature
  list on /api/v1/meta"): a `[{name, state, meta}]` list of the engine's
  feature units (all `"Active"` here — `btw`, `plan`, `externalHooks`,
  `goal`, `todo`, …). Additive; the app ignores it. `experimental_flags`
  also gained **`wait_for: true`** (the new `WaitFor` tool's switch).
- **`GET /api/v2/sessions` gained a workspace-grouped view** (commit
  `15da8460`): new params `meta.has_prompt` (`true` = the v1
  `exclude_empty` equivalent), `view=flat|by_workspace`, and
  `group.page_size` (1–100, default 5; only valid with the grouped view).
  Under `view=by_workspace` the page becomes `{groups:[{workspace,
  sessions[], total}], total, has_more, next_page_token}` — see the v2
  section. The Android app uses it since ticket 115 (the grouped-by-workspace
  session list).
- **New global WS event `event.session.archived`** (commit `15da8460`):
  fires on both the live and the cold archive path, no subscription needed;
  the envelope `session_id` is the global watermark `__global__` and the real
  session id rides in the payload as camelCase `sessionId`:
  `{"type":"event.session.archived","session_id":"__global__",...,"payload":{"type":"event.session.archived","workspace_id":"wd_…","agentId":"main","sessionId":"session_…"}}`
  (verified live 2026-08-20 via `POST /api/v2/sessions:archive`). There is no
  session-deleted event. The Android app handles it since ticket 105: the list
  socket reads the payload `sessionId` (the `__global__` envelope would fail the
  unsubscribed-session filter) and the session list drops the row live.
- **Snapshot `session.usage` is real now** (commit `4ff06f17`, "serve real
  session usage in snapshot"): the all-zero placeholder served since 0.32.0
  is gone — after a turn the snapshot reports the actual
  `input_tokens`/`context_tokens`/…. In the same commit the usage schema made
  **`total_cost_usd`, `context_limit`, and `turn_count` optional**: the
  snapshot's usage omits `total_cost_usd` and `turn_count` (the list/create/get
  session object still emits all eight fields). The snapshot `session` also
  gained **`agent_config: {model}`** (`""` when unset). See the Snapshot
  section. The app defaults every usage field, so omission decodes fine; it
  still takes the live context fill from `/status` + `agent.status.updated`.
- **`/status` `context_usage` is now optional** (same commit): omitted when
  the context limit is unknown, like `max_context_tokens` since 0.34.0. The
  app doesn't decode `context_usage` at all.
- **`turn.started` gained optional `promptAttachments`** (commit `38a5a934`):
  `[{kind:"image"|"video"|"audio", fileId}]` — the session-media references
  carried by the prompt, for transcript attachment projection. Schema-derived;
  **not observed live on 0.38.0** — a prompt whose image resolved to
  `session_media` still emitted `turn.started` without the field (and without
  `promptId`). Additive either way; the app ignores it.
- **`question_id` split from `tool_call_id`** (one of the 0.38.0
  interaction/agent-domain refactors — the route/service files are unchanged;
  verified live 2026-08-20): pending questions and `event.question.requested`
  now carry a dedicated `question_<uuid>` `question_id` plus a **distinct**
  `tool_call_id` (they were equal before). The answer/dismiss routes keyed on
  `question_id` work unchanged — **but the app's question wizard correlated a
  pending question with its transcript tool row via the old equality, so the
  row tap no longer reopens the card** — ticket 106.
- **`subagent.spawned` gained optional `taskId`** (commits `be8e0175` /
  `3b69765c`): the background-task id the run registered under, and the event
  now fires **after** task registration (so cancel/status actions can bind
  immediately); the duplicate launch-time `subagent.spawned` emission was
  removed. Verified live on foreground and background spawns. Additive; the
  app binds background tasks via `task.*` frames.
- **Every event payload now emits a top-level epoch-ms `time`** (observed on
  `assistant.delta`/`thinking.delta`, `subagent.*`, `task.*`, `tool.call.*`,
  `compaction.*` — extending the 0.37.2 `turn.*`/`prompt.completed` fields).
  All additive; the app ignores them.
- **Tool catalog:** the new **`WaitFor`** tool (commits `8440801d`/`01eeacb5`,
  flag `wait_for: true`) brings the catalog back to 27 entries, and
  **`ReadMediaFile` is no longer advertised** to non-multimodal models
  (commit `f13f3790`) — it is absent from this server's catalog.
- **Invisible here:** cron tasks are now persisted as durable wire records
  (`eac9ea88` — cron is out of scope), the multi-action routes were
  re-dispatched table-driven (`c843d3a7` — no wire change), and the rest is
  web-bundle/TUI/vscode/oauth/datasource work.

Everything else re-verified unchanged live on 0.38.0 (see the verification
log): auth 401s, sessions list/create/get/status, v2 flat table + batch
archive/restore, messages history, prompts POST + steer + `:abort`, the
questions flow mechanics (surface/answer/dismiss; the id drift is called out
above), compact (both bodies, the WS sequence, both
`40910`s), files upload/download/delete + session media, WS
hello/heartbeat/subscribe/ack/cursor-resume, one full prompt round-trip with
image attachments, foreground + background sub-agents, REST `/tasks`, the
TodoList contract, and the full snapshot.

The drift from 0.36.1 to 0.37.2 is **minor for the core loop, with one real
break**: the image/video source projection changed. The upstream diff between
the two tags (43 commits) touched the client-facing wire in exactly these
places:

- **Image/video `source` gained a 4th kind `session_media`** (commit
  `d833a1a8`, "engine-native image references via kimi-file:// media
  resolver"): history (`GET .../messages`) and the prompt ACK echo now project
  uploaded images and videos as
  `{"type":"image","source":{"kind":"session_media","file_id":"f_…"}}` instead
  of the 0.36.1 shapes (ACK base64 / history `url:data:…`). The `file` kind
  stays as the transient upload form accepted on submission. A new endpoint
  `GET /api/v1/sessions/{id}/media/{file_id}` serves the canonical
  Session-owned copy. **The Android app's image mapper only knows
  `base64`/`url`/`file`, so history/splice image parts are dropped** — ticket
  104. Verified live: a 1×1 png uploaded then prompted produced
  `kind:"session_media"` in both the ACK and history, and both
  `/api/v1/files/{f_…}` and `/api/v1/sessions/{id}/media/{f_…}` returned the
  70 bytes (the upload id is reused as the session-media id for uploaded
  files).
- **`turn.ended` gained optional `time`** (commit `3ded0808`, "expose turn
  ended event time") — an epoch-ms number in the payload, declared in the
  protocol schema. Live, `turn.started` and `prompt.completed` also emit a
  top-level `time` (epoch ms) without a matching schema field. All additive;
  the app ignores them.
- **`turn.started` gained optional `promptId`** (commit `d833a1a8`): the prompt
  record id echoed when the submitter sent `prompt_id`.
- **Prompt POST gained `skills` and `prompt_id`** (commits `d6021fa0`/
  `61591bce` and `d833a1a8`): `skills` is `[{name, args?}]` (bundled skill
  activations), `prompt_id` a client-chosen record id echoed on the ACK
  `prompt_id` / `user_message_id`, the history message id, and
  `turn.started.promptId`. Both optional; the app sends neither.
- **`/meta` gained optional `web_title`** (commit `09976b09`): present only
  when the server was started with `--web-title`; absent here (verified live).
- **New error code `40927`** (`PROMPT_ID_CONFLICT`, reason
  `prompt.id_conflict`) when a client-chosen `prompt_id` is already used in the
  agent's history.
- **`/api/v2/sessions` grew** (commit `eaa3969d`): a stateless 1-based `page`
  param, a `fields=id,archived` item projection (`page_size` ceiling relaxed to
  10000), `meta.updated_before`, a `total` count on every page, and new
  `POST /api/v2/sessions:archive` / `:restore` batch endpoints. The Android app
  does not use v2 (doc-only).
- **Config drift (not shape):** `GET /api/v1/config` now reports
  `default_model: "deepseek/deepseek-v4-pro"` and `thinking.effort: "high"`;
  the models catalog gained four `deepseek/*` entries
  (`max_context_size: 1000000`); a fresh model-less session's `/status` now
  reports `max_context_tokens: 1000000` (the default model's context, was
  262144). All values, not protocol.

Everything else spot-verified unchanged live: v1 session object/list/create/
get/status, WS `server_hello`/heartbeat/`subscribe`/`ack`, and one full prompt
round-trip emitting the complete event stream for two turns
(`turn.started`/`context.spliced`/deltas/`turn.ended`/`prompt.completed`).

The drift from 0.36.0 to
0.36.1 is again **minor** for the core loop — additive fields only. The
upstream diff between the two tags (25 commits) shows four kap-server commits,
of which two touch the client-facing wire, both on the **REST `/tasks`
responses** (list, get, `with_output`):

- **Subagent-kind task objects gained three optional fields** (commits
  `325913a5` and `cb30a779`): `agent_id` (the sub-agent registry id,
  `"agent-0"`-style — the same id the WS `subagent.*`/snapshot roster uses),
  `subagent_type` (`"explore"`, …), and `parent_tool_call_id` (the main
  agent's `Agent` tool-call id). All three are emitted only for
  `kind:"subagent"` tasks; bash/tool tasks omit them. Verified live —
  see the Tasks section. The doc's earlier note that the REST shape has "no
  `subagent_type`, no `parent_tool_call_id`" no longer holds.
- **Invisible here:** the other two kap-server commits are additive route
  additions outside the core loop — the plugin marketplace / capability REST
  routes (`741708f9`) and the 64 MiB web session-export limit removal
  (`eb72aebe`). The remaining commits are web-bundle, TUI, vscode, oauth,
  minidb and test-only changes; `packages/protocol` is otherwise untouched.
- **Meta flag drift** (config, not protocol): `experimental_flags` gained
  `auto_session_title: false` (upstream `6be26978`, titles via a managed
  `chat_title` tool — off here).
- **Everything else byte-identical**, spot-verified live: meta, session
  create/get, `/status` (k3 session → `max_context_tokens:1048576`,
  `thinking_level:"low"`), WS `server_hello` (`protocol_version:2`,
  `heartbeat_ms:10000`), prompts POST, `:abort` ACK.

The drift from 0.35.0 to
0.36.0 is **minor** for the core loop — every shape the Android app parses
still decoded. The upstream diff of `packages/protocol` and
`packages/kap-server` between the two tags (19 commits) shows exactly five
kap-server commits, of which only two touch the client-facing wire:

- **Session object gained optional `archived_at`** (commit `43c68f58`, "keep
  session updatedAt stable across meta management writes"): an ISO timestamp
  set when the session is archived, cleared on restore; **absent for
  never-archived sessions** (verified live — the fresh throwaway session
  carries no `archived_at` key in create/list/get). The same commit makes
  rename/archive non-bumping for `updated_at` (behavioral, not shape).
  Source-derived; archiving is not exercised by the app.
- **`GET /api/v1/config` shape** (commit `c9bfe8b2`, "replace the
  secondary-model experiment with a declarative subagent model pool"): the
  `secondary_model` key is **gone** from this server's response (was `{}` —
  the experiment stays off, `experimental_flags["secondary-model"]: false`),
  and a new **`subagent`** object appears (`{"timeoutMs": 7200000}` here —
  the subagent idle-timeout config section, camelCase like the rest of the
  response). The app consumes neither.
- **Invisible here:** the other three kap-server commits are internal —
  the debug-RPC dispatcher restriction (`26a37f30`), the agent-RPC
  aggregation-layer removal (`23e68eee`; the `:abort` route now calls
  `IAgentLoopService.cancelFromUser` — the REST ACK and the WS abort
  sequence re-verified byte-identical), and the swarm scope reorganization
  (`314b3948`; `events-zod.ts`/`coreEventMap.ts` diffs are import moves
  only). The `c9bfe8b2` secondary-model work also touched
  `legacyStatus.ts`/`modelCatalog.ts`/`errors.ts`, but every change is
  gated on the experiment or the derived model entry: `/status` and
  `/models` re-verified byte-identical with the experiment off, and the
  only error-side change is `Error2(config.invalid)` now mapping to
  envelope code `40001` instead of `50001` (a broken user config on session
  resume — not triggered live, no config here produces it).
- **Config-derived values observed this run** (not shape drift): the
  session's thinking effort is `low` on this server now
  (`GET /api/v1/config` `thinking.effort: "low"`), so `thinking_level`,
  `thinkingEffort`, and the `thinking_effort` fields on
  `subagent.spawned`/`task.*` info/REST `/tasks`/the snapshot roster all
  read `"low"` where the 0.34.0 captures read `"high"` — the spawned
  sub-agent inherits the session's effort along with its model.
- **Everything else byte-identical**, re-verified live: meta
  (`experimental_flags` gained `search_worker: true` and
  `persistence_minidb_readmodel` flipped to `true` — flag values are
  config, not protocol), models catalog, sessions list/create/get/status
  (fresh `thinking_level: ""`, `max_context_tokens: 262144` present),
  snapshot (top-level keys, roster `model`/`thinking_effort`, all-zero
  `session.usage` placeholder), error envelopes (`40401` + `stack`, unknown
  list cursor → `{"items":[],"has_more":false}`, `40922` bad v2 page token,
  empty-session compact `40910`, terminal-task cancel `40904` with
  `details.current_status`), WS hello (`heartbeat_ms: 10000`) / ack /
  server pings, one full prompt round-trip with a foreground AND a
  background sub-agent spawn (`agent.created`, `subagent.spawned` with
  `model`/`thinkingEffort`, `task.started`/`task.terminated` + the
  `background.task.*` aliases, `task.notified`, the `task`-origin
  completion turn, REST `/tasks` list/get/cancel), a mid-turn `:abort`
  (`interruptReason: "user_cancelled"` + the reminder splice), and a
  compact with `instruction` (`compaction.started` echo +
  `compaction.completed` + the history `compaction_summary` message).

The drift from 0.34.0 to
0.35.0 is a **single wire change** for the core loop: the upstream diff of
`packages/protocol` and `packages/kap-server` between the two tags (24
commits) shows `packages/protocol` untouched and exactly three kap-server
commits, of which only one touches the client-facing wire:

- **WebSocket heartbeat is back** (commit `619564dc`, "survive proxy idle
  timeouts"): `server_hello` now always carries `heartbeat_ms: 10000`, the
  server sends app-level `ping` frames every 10 s, and closes the socket
  (code `1001`, reason `"heartbeat timeout"`) after ~2 cycles (~20 s) of
  total client silence. Clients should answer `ping` with
  `{"type":"pong","payload":{"nonce":<echo>}}` — any inbound frame resets
  the server's liveness timer, so ordinary control traffic also counts.
  Details in the WebSocket → Heartbeat section. The other two kap-server
  commits are internal: the debug-RPC dispatcher now also resolves services
  from the global decorator registry (`86035497`), and the full-text search
  index moved into a worker thread (`7cd64766`) — the search REST
  request/response shapes and error codes are unchanged.
- **`last_turn_reason` persisted fallback is now observable:** sessions that
  ran turns under 0.34.0 report their persisted outcome after the restart
  (verified on the pre-upgrade sessions — see the session-object section).

The drift from 0.33.0 to 0.34.0 was again **minor** for the core loop: every
shape the Android app parses still decoded. An upstream diff of
`packages/protocol` and `packages/kap-server` between the two tags (24
commits) showed the protocol-relevant work: sub-agent model/effort surfacing
(`events.ts`/`task.ts`), the `/status` `max_context_tokens` optionality, a
persisted `last_turn_reason` fallback for cold sessions, a new
`/api/v2/sessions` table endpoint, MCP-server tombstoning (one new enum
value), and skill activation attachments (out of scope). The real changes:

- **Sub-agent model/effort surfacing (the shaped drift):**
  `subagent.spawned` gained optional **`model`** and **`thinkingEffort`**
  (camelCase); agent-kind `task.*` `info` payloads gained the same pair;
  REST `/tasks` subagent objects **and** the snapshot `subagents` roster
  gained **`model`**/**`thinking_effort`** (snake_case). Observed
  `"kimi-code/k3"`/`"high"` throughout — the spawned child inherits the
  session's bound model. All additive; the app ignores them.
- **Foreground sub-agents register in the task store while running**
  (unannounced): a `running` foreground sub-agent is listed by REST
  `/tasks`, stays fetchable by id once terminal, and `:cancel` works on it
  while running — still with **no `task.*` WS frames**, and the list drops
  it again once terminal. Details in the Sub-agents section.
- **Session status:** `max_context_tokens` became **omittable** when the
  context limit is unknown (upstream schema change — never observed omitted:
  fresh sessions report the 262144 default, k3 sessions 1048576). Minor:
  fresh sessions now report `thinking_level: ""` (was `"off"`).
- **Session object:** `last_turn_reason` gained the **persisted** fallback
  for cold sessions (see the session-object section).
- **Questions:** `multi_select` is present on a question item **only when
  true** (single-select items omit it).
- **Tools catalog:** `ReadMediaFile` came **back** — 27 builtin tools on
  initialized agents (26 on fresh never-prompted sessions; the catalog is
  resolved from the live agent's state).
- **Sub-agent first message:** the `<git-context status="unavailable"
  reason="not-a-repo"/>` prefix (added in 0.31.0) is **gone** — the first
  spliced text is the raw prompt verbatim.
- **New endpoint (out of the app's use):** `GET /api/v2/sessions` — a
  v1-enveloped, keyset-paginated session table for the kimi-inspect tool,
  with the new error code `40922` for bad page tokens. New section under
  Sessions.
- **Additive/minor:** a new `agent.status.updated` phase kind
  **`interrupted`** fires during abort; a new user-message injection origin
  variant **`permission_mode`** rides auto-mode turns; the MCP
  `mcp.server.status` enum gained **`removed`** (source-derived; MCP events
  are out of the core loop); image url-kind sources may carry a
  provider-issued **`id`** (never observed in the upload→prompt flow); skill
  `:activate` now accepts `attachments` (skills stay out of scope).
- **Everything else byte-identical**, re-verified live: meta (incl.
  `experimental_flags`), models, sessions list/create/get/status/snapshot
  (multi-page pagination walks, unknown cursor), workspaces + trust,
  messages, transcript, prompts/steer/abort (full WS sequences), compact
  (both variants + both `40910`s), questions (surface/poll/answer/dismiss/
  `40909`/`40902`), approvals (full manual round-trip, v2 + legacy frames),
  TodoList write contract, files (upload/download/`Range` 206/delete + the
  attachment rewrite, em dash intact), sub-agent lifecycles + legacy
  `background.task.*` aliases + cancel/`40904`, WS hello/ack/cursor-resume/
  resync, and one full prompt round-trip — every event payload's field set
  matched.

The drift from 0.32.0 to 0.33.0 was again **minor** for the core loop: every
shape the Android app parses still decoded. An upstream tree-diff of
`packages/protocol` and `packages/kap-server` between the two tags showed only one protocol file
(`events.ts`, an optional field on an MCP tool update) and three kap-server
areas touched (search, sessions-list pagination internals, skills listing).
The real changes:

- **Search (the only shaped drift):** page tokens are now **v2 keyset
  cursors** pinned to an index generation (`{"v":2,"f":…,"g":1,"b":[score,
  time,key]}` — opaque to clients either way); `index_state` gained optional
  **`stale`** (observed live `true` during an index rebuild) and
  **`degraded`** (never observed; source-derived); the `incomplete` enum
  gained `postings_budget`/`deadline` (source-derived, never observed); the
  `40001` search-error envelopes (`pageToken …`) are Error2 domain errors and
  carry a `stack` string, unlike schema-validation `40001`s. Details in the
  Search section.
- **Sessions list pagination internals rewritten** on the same keyset-cursor
  machinery — **wire shape unchanged**: same params, same `{items, has_more}`
  envelope, unknown cursor still answers `{"items":[],"has_more":false}`.
  Re-verified live (multi-page `before_id`/`after_id` walks).
- **Tools catalog:** `GET /api/v1/tools` now lists **26** builtin tools —
  **`ReadMediaFile` is gone** (was 27 since 0.31.0). Content drift, not
  shape drift.
- **`lastPrompt` redaction (new):** session-dir absolute paths in the
  session object's `last_prompt` (REST) and `session.meta.updated`'s
  `patch.lastPrompt` (WS) are scrubbed by the server to
  `/path/to/.[redacted].txt`. `turn.started.prompt`, `context.spliced`
  and `GET .../messages` history still carry full paths — display-only.
- **Everything else byte-identical**, re-verified live: auth, meta (incl.
  `experimental_flags`), models, sessions create/get/status/snapshot,
  workspaces + trust, messages, transcript, prompts/steer/abort, compact
  (both variants + all `40910`s), questions, approvals (full manual
  round-trip), TodoList write contract, files (incl. the attachment rewrite),
  sub-agents foreground + background, WS hello/ack/cursor-resume/resync.
- **Upstream, out of the core loop's sight:** the CLI surfaces now default
  to the agent-core-v2 engine (the kap-server API already ran on it), and
  `apps/kimi-web` was **deleted** — the web client ships as a prebuilt
  bundle (`apps/kimi-code/dist-web/`), so the web-client source is no longer
  a protocol reference from 0.33.0 onward.

The drift from 0.31.1 to 0.32.0 was likewise **minor** for the core loop.
Its changes:

- **Meta:** `GET /api/v1/meta` gained an **`experimental_flags`** object (the
  effective server-side experiment switches; `{"secondary-model":false,
  "tool-select":false,"persistence_minidb_readmodel":false}` here) — additive.
- **WebSocket (new event):** `event.config.warning` — a **global** frame
  (`session_id: "__global__"`, its own global epoch) pushed to every
  connection whenever the set of config warnings (deprecated keys/env vars in
  use) changes; `warnings: []` means the last warning cleared. Verbatim
  captures in the WebSocket section. The app's "ignore unknown frame types"
  rule already covers it.
- **Error envelopes:** the server-side **`stack`** string now rides on every
  Error2 domain-error envelope (observed on `40401`, `40402`, `40910`,
  `50001`; the workspace-trust route was the only one seen leaking it before).
  Validation (`40001`) and `40406` envelopes still have no `stack`. Additive —
  ignore it.
- **Error-code vocabulary:** the upstream enum gained
  `agent.already_exists`/`already_running`/`not_a_subagent`/`not_owned`/
  `type_not_allowed`/`max_tokens_exceeded`, `skill.parse_failed`/
  `nested_too_deep`, `task.limit_exceeded`, `mcp.oauth_failed`,
  `storage.permission_denied`/`disk_full`, `wire.migration_missing`,
  `cron.expression_invalid`, `web.invalid_url`/`private_address`/`fetch_failed`
  (plus `os.*`/`storage.*`/`wire.*` codes the v1 edge already knew). Clients
  must keep treating unknown codes generically.
- **Status/token counting:** context-size reporting moved to a new upstream
  `tokenCounting` service. Observable deltas: a draft session (no model bound)
  now reports the **default model's** `max_context_tokens` instead of a
  placeholder, and upstream types make `maxContextTokens` omittable when the
  limit is unknown (`0` is never pushed) — never observed omitted live; every
  `/status` and `agent.status.updated` capture below still carries it.
- **Questions:** `POST .../questions/{qid}` now accepts question ids
  containing **colons** (some OpenAI-compatible providers emit tool-call ids
  like `AskUserQuestion:0`; the `:dismiss`-suffix parse used to eat them) —
  invisible with this provider's ULID ids.
- **Invisible refactors:** v1 message-history and snapshot assembly moved from
  the engine into kap-server (upstream #2562) — every affected shape
  (`/messages`, `/snapshot`, transcript) re-verified byte-for-byte; an
  agent-core-v2 lifecycle ledger/hook-events wave and a new ACP server
  (`kimi acp-v2`) landed out of the core loop's sight.

The drift from 0.31.0 to 0.31.1 was likewise **minor** for the core loop:
every shape the Android app parses still decoded. Its changes:

- **WebSocket:** `turn.ended` gained an optional `interruptReason`
  (`"user_cancelled"` / `"aborted"` / `"max_steps"` / `"error"` / `"filtered"`
  / `"blocked"`); a REST `:abort` reports `interruptReason:"user_cancelled"`.
- **Interruption reminder (new):** after a user-cancelled turn the server
  appends a user-role `<system-reminder>` injection to the context
  (`metadata.origin: {"kind":"injection","variant":"interruption"}`) — it shows
  up in `GET .../messages` and as a live `context.spliced` echo (see Messages
  and Abort). Clients that already hide/strip injection envelopes (the app
  does) see no change.
- **Transcript:** new `interruption` markers between turns, and turn items now
  carry their real terminal `state` (`"cancelled"` / `"failed"`) plus
  `endedAt` / `durationMs` / `error` even on the cold rebuild — the engine
  persists `turn.ended` records now; journals written before 0.31.1 keep the
  old `completed` default.
- **Tools catalog:** `GET /api/v1/tools` answers `{"tools":[]}` when NO
  session is live (e.g. right after a server restart) — the route resolves the
  catalog from a live session's agent.
- **New endpoints (out of the app's scope):** `GET /api/v1/oauth/userinfo`
  (managed-account profile), `POST /api/v1/workspace/fs:search` (session-less
  file search — the web client switched its draft @-mention to it), and the
  workspace-trust routes under `/workspaces/{id}` (see Workspaces).
- **Invisible here:** the Agent/AgentSwarm tool schemas dropped their `model`
  parameter while the secondary-model experiment is off — not observable
  through `/api/v1/tools` (`input_schema: null`).

The drift from 0.29.2 to 0.31.0 was likewise **minor**; its changes:

- **Files:** the 50 MiB upload cap was **removed** (upstream commit "remove the
  50 MiB upload size cap and stream uploads to disk"). `POST /api/v1/files` no
  longer emits 413/41301 — uploads stream to disk; a 55 MiB upload returns
  HTTP 200 with the exact `size` (verified live). `41301` remains in the
  error-code table for session export only.
- **Config:** `GET`/`POST /api/v1/config` gained a `secondary_model` field
  (additive; `{}` on this server).
- **New endpoints:** `POST /api/v1/search` (global message search — new
  section) and an undocumented-till-now `GET /api/v1/tools` (tool catalog,
  `input_schema: null`).
- **WebSocket:** `agent.created` now fires for the **main** agent at the head
  of the first prompt; new event type `turn.step.retrying` (LLM retry, e.g.
  provider 429); `agent.status.updated` gained a nested-usage variant and
  `stream:"assistant"`; right after `subagent.spawned` the server republishes
  the sub-agent's `agent.status.updated`; background-task completion is now
  delivered as a **new main turn** whose `turn.started` origin is
  `{"kind":"task",...}`, and the notification splice message has **no `id`**
  and origin kind `task`; the background Agent tool result text gained
  `next_step:`/`resume_hint:` blocks (the Agent tool gained a `resume`
  parameter); and the compaction summary message in `context.spliced` no
  longer carries `id: null` — the `id` key is **absent** (backward compatible
  for clients that treat spliced-message ids as optional, as advised since
  0.29.0).

## Base URL & auth

| Path | Base URL | Auth |
|---|---|---|
| Local (`kimi web` default) | `http://127.0.0.1:58627` | Bearer token (server-native) |
| Remote (e.g. Tailscale) | `http://100.64.0.1` | Bearer token, through any reverse proxy |
| Remote (public HTTPS) | `https://agent.example.com` | Bearer token, through a TLS reverse proxy |

- REST API root is `<base>/api/v1`.
- Auth is the server's native bearer-token auth (`--dangerous-bypass-auth` is NOT
  used): `Authorization: Bearer <token>` on every request, i.e.
  `curl -H "Authorization: Bearer <token>" http://100.64.0.1/api/v1/...`.
  The token lives in `/path/to/server.token` (mode 600); rotate
  with `kimi web rotate-token`. A reverse proxy must pass the header through
  untouched. The same header must be present on the WebSocket handshake.
- **`GET /api/v1/healthz` is public** — it answers `200` with no token at all,
  so it cannot validate credentials. Use **`GET /api/v1/meta`** as the
  credential check endpoint: `200` ⇒ token valid, `401` ⇒ missing or invalid.

Verified (server 0.31.0, 2026-07-30):

```bash
# No token -> rejected on authenticated routes
curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:58627/api/v1/meta
# 401

# Wrong token -> rejected
curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer wrong" http://127.0.0.1:58627/api/v1/meta
# 401

# Valid token -> allowed
curl -s -H "Authorization: Bearer <token>" http://127.0.0.1:58627/api/v1/healthz
# {"code":0,"msg":"success","data":{"ok":true},"request_id":"01KY6G4GA..."}
```

### Response envelope

Every REST response is JSON wrapped in an envelope:

```json
{"code": 0, "msg": "success", "data": { ... }, "request_id": "01KY6G4GABMJ083QVRBW0TQNH9"}
```

- `code: 0` = success; the payload is in `data`.
- **Errors come back as HTTP 200 with a non-zero `code`** — check `code`, not
  the HTTP status. Example: a non-existent `cwd` on session create returns
  `{"code":40409,"msg":"workspace root /path/to/definitely-not-here does not exist","data":null,...}`
  over HTTP 200. Error envelopes may also carry `details` (validation errors:
  `[{path, message}]`, with the first entry flattened into `msg` as
  `"<path>: <message>"`) and a server-side `stack` string. **2.7.0 (verified
  live):** the envelopes probed in this run — `40401`, `40001` (including
  the `{tail}` "unsupported action"), `40910`, `40902` and the file `40407` —
  carried no `stack`. Do not rely on it either way.
- **2.9.0 codes** (only `40943` reaches the app, shown with its `msg`): `40422` directory not found,
  `40423` worktree not found, `40937` worktree remove failed (`POST
  /api/v1/worktrees:remove`; details `{reason:"in_use"|"session_busy"|
  "unknown", output}`), `40938` worktrees
  unsupported, `40941` primary directory of an implicit workspace, `40942`
  UI-preferences type mismatch, `40943` worktree state invalid (`:fork`
  while a worktree setup runs, a second held prompt, a worktree action that
  does not fit the setup's state), `41306` UI preferences too large.

## Meta

`GET /api/v1/meta` — server identity and capabilities. Requires the token.

```bash
curl -s -H "Authorization: Bearer <token>" http://127.0.0.1:58627/api/v1/meta
```

Verified live on 2.8.1 (2026-11-26; `features` trimmed to 5 of 18, `home_dir`
shown as a placeholder):

```json
{
  "code": 0, "msg": "success",
  "data": {
    "kimi_agent_protocol_version": "1.0.0",
    "server_version": "2.8.1",
    "product": "kimi-code-cli",
    "capabilities": {"websocket": true, "file_upload": true, "feedback": true,
                     "fs_query": true, "mcp": true, "tasks": true,
                     "interactions_list": true, "session_wait": true,
                     "agent_close": true, "session_continue": true},
    "server_id": "01M8CN00PNZ2S7QSDFG4MBF31J",
    "started_at": "2026-11-26T19:23:24.034Z",
    "home_dir": "/home/user/.kimi-code",
    "open_in_apps": [],
    "dangerous_bypass_auth": false,
    "experimental_flags": {"notify_user": false, "wait_for": true,
                           "prompt_prediction": false, "tower": false},
    "features": [
      {"name": "skill", "state": "Active", "meta": {}},
      {"name": "btw", "state": "Active", "meta": {}},
      {"name": "promptPrediction", "state": "Active", "meta": {}},
      {"name": "dateChange", "state": "Active", "meta": {}},
      {"name": "plan", "state": "Active", "meta": {}}
    ]
  },
  "request_id": "01M8CN0K…"
}
```

- **2.7.0:** `kimi_agent_protocol_version` (the KAP protocol the binary
  speaks) and `product` (`"kimi-code-cli"` here; a hosted or desktop build
  names itself) are new; **`backend` is gone**. `capabilities` reads
  `{websocket, file_upload, fs_query, mcp, tasks, interactions_list,
  session_wait}` on 2.7.0–2.7.2 and adds **`feedback`** (commit `fce3af9e`)
  on 2.7.3. `terminal` is gone (`GET .../environments` still exists),
  `interactions_list` and `session_wait` document the 2.7.0 routes of the
  same names, and `feedback` documents the 2.7.3 feedback routes.
- **2.8.0:** `capabilities` gained **`agent_close`** (the side-channel agent
  `:close` route) and **`session_continue`** (the `:continue` route), and the
  payload gained **`home_dir`** — the server process's home directory as an
  absolute path. The two removed experimental flags are `subagent_fork`
  (commit `314a6bd9` removed experimental subagent context forking) and
  `tool-select` (commit `253212d2` legalized deferred tools); all four
  remaining flags read as above. `home_dir` is instance metadata, not a
  capability: clients must not assume it exists on older builds.
- **2.8.1:** `/meta` is byte-identical apart from `server_version`,
  `server_id` and `started_at` (re-verified live 2026-11-26).
- **2.9.0** (commit `a731006e`; verified on the bench, 2026-12-07): gained
  `experimental_beta {profile, enabled, source, env, config_value?}`
  (`{"profile":"cli","enabled":false,"source":"default","env":"KIMI_CODE_EXPERIMENTAL_FLAG"}`)
  and `experimental_features[] {id, title, description,
  stage:"experimental"|"beta"|"ga", effect_timing, env, enabled, active,
  source, config_value?}` (7 entries, one per experimental flag).
  `experimental_flags` reads seven flags, all `false`: `notify_user`,
  `session_mentions`, `sidebar_multi_tab`, `wait_for` (no longer on by
  default), `prompt_prediction`, `tower`, `context_inspector`. The
  capabilities and the 18 features are unchanged.
- `experimental_flags` gained `prompt_prediction` on 2.7.3 (`false`
  here — the experimental next-prompt suggestion unit). Treat every flag and
  feature as optional; the app only checks the envelope.
- `features` has **18 entries** on 2.8.0 — the same list as 2.7.2/2.7.3:
  `skill`, `btw`, `promptPrediction`, `dateChange`,
  `plan`, `fileHistory`, `externalHooks`, `debugEvents`, `swarm`, `goal`,
  `tower`, `usage`, `cron`, `reminder`, `tokenCounting`, `sessionInit`,
  `todo`, `notify`. All `"Active"` with empty `meta`. The `usage` entry is
  the engine's context accounting, not the removed `usage` WS frame.
- `web_title` is an optional instance label present only when the server was
  started with `--web-title`; omitted here.

## Models

### List — `GET /api/v1/models`

The models the server can run, for model pickers. Requires the token.

```bash
curl -s -H "Authorization: Bearer <token>" http://127.0.0.1:58627/api/v1/models
```

Verified live on 0.31.0 (2026-07-30, `capabilities` arrays trimmed; catalog
unchanged from 0.29.2):

```json
{
  "code": 0, "msg": "success",
  "data": {
    "items": [
      {"provider": "managed:kimi-code", "model": "kimi-code/kimi-for-coding",
       "display_name": "K2.7 Coding", "max_context_size": 262144,
       "capabilities": ["thinking", "always_thinking", "image_in", "video_in", "tool_use"]},
      {"provider": "managed:kimi-code", "model": "kimi-code/kimi-for-coding-highspeed",
       "display_name": "K2.7 Coding Highspeed", "max_context_size": 262144,
       "capabilities": ["thinking", "always_thinking", "image_in", "video_in", "tool_use"]},
      {"provider": "managed:kimi-code", "model": "kimi-code/k3",
       "display_name": "K3", "max_context_size": 1048576,
       "capabilities": ["thinking", "always_thinking", "image_in", "video_in", "tool_use"],
       "support_efforts": ["low", "high", "max"], "default_effort": "high"},
      {"provider": "managed:kimi-code", "model": "kimi-code/k3-256k",
       "display_name": "K3-256k", "max_context_size": 262144,
       "capabilities": ["thinking", "always_thinking", "image_in", "tool_use"],
       "support_efforts": ["low", "high", "max"], "default_effort": "high"}
    ]
  },
  "request_id": "01KYBNP3X8A93HA8HT9CG27H3E"
}
```

- `model` is the id to write as `agent_config.model` (`POST
  /api/v1/sessions/{id}/profile`; the deprecated per-prompt `"model"` field
  takes it too).
- `support_efforts` / `default_effort` are present only on models with
  thinking-effort levels (K3 on 0.29.0); absent elsewhere. The values are the
  accepted per-prompt `"thinking"` strings (plus `"off"` — see
  `POST .../prompts`); a model *without* `support_efforts` still accepts an
  effort string but degrades it to plain thinking-on (`thinking_level: "on"`).
- The server-wide default model is *not* in this response — it comes from
  `GET /api/v1/config` (`data.default_model`). This is a config value, not
  protocol: it read `kimi-code/kimi-for-coding` on 0.29.1 (2026-07-25),
  `kimi-code/k3` on 0.29.2 (2026-07-27), `kimi-code/k3-256k` on 0.31.0
  (2026-07-30), and **`deepseek/deepseek-v4-pro` on 0.37.2** (2026-08-18) —
  the server may change it independently of protocol drift. **0.42.0
  (verified live 2026-09-09): it reads `kimi-code/kimi-for-coding` again**
  (was `kimi-code/k3-256k` on 0.40.1), so a fresh model-less session's
  `/status` `max_context_tokens` is back to 262144. The catalog above
  is the 0.31.0 capture; **0.37.2 adds four `deepseek/*` entries**
  (`deepseek/deepseek-v4-flash`, `-pro`, `-chat`, `-reasoner`; all
  `max_context_size: 1000000`, no `support_efforts`) — additive.
  **0.41.0 (verified live 2026-09-04):** the catalog reads **10 entries** —
  two new `Kimi Platform/*` ones (`Kimi Platform/k3-256k`,
  `Kimi Platform/kimi-k3`) ride alongside the 4 `kimi-code/*` and 4
  `deepseek/*`. Provider-side content drift, not protocol.
  **0.43.0 (verified live 2026-09-14):** still 10 entries, but
  `kimi-code/kimi-for-coding` now displays **"K2.8 Preview"** with
  `max_context_size: 1048576` (was 262144) and gained
  `support_efforts: ["low","high","max"]` + `default_effort: "max"`; the
  highspeed entry renamed to "K2.7 Code Highspeed"; `kimi-for-coding`,
  `k3` and `k3-256k` gained a **`dynamically_loaded_tools`** capability
  string (commit `9296e687`); and the deepseek v4-flash/v4-pro and
  `Kimi Platform/kimi-k3` entries gained `support_efforts` arrays. The
  server-wide default model reads **`kimi-code/k3-256k` again** (was
  `kimi-code/kimi-for-coding` on 0.42.0). All content drift, not
  protocol — the item shape is unchanged.
  **2.3.1 (verified live 2026-10-23):** the catalog reads **12 entries** —
  two new `managed:kimi-code` models ride alongside: **`kimi-code/k3.1-pro`**
  ("K3.1 Pro", `max_context_size: 1048576`) and
  **`kimi-code/k3.1-pro-highspeed`**. None of the 12 publishes `upgrade`.
  Content drift, not protocol.
  **2.3.3 (verified live 2026-10-28):** still 12 entries. Both K3.1 entries
  now report `default_effort: "high"`, and the highspeed display name reads
  **"K3.1 Pro Highspeed 2x Usage Cost"**. The server-wide default model moved
  to **`deepseek/deepseek-v4-flash`** (`max_context_size: 1000000`), so a
  fresh model-less session reports `max_context_tokens: 1000000`. The pair is
  what the live `model_switch_confirm` rules gate (see Client configs).
- **2.3.3 default-model drift (verified live 2026-10-28):**
  `GET /api/v1/config` reports `default_model:"deepseek/deepseek-v4-flash"`
  (was `kimi-code/k3-256k` on 2.3.1). `thinking.effort` stays `"max"` and
  `default_permission_mode` stays `"auto"`. The app reads this default on the
  send path, so it follows the server without a code change.
- `GET`/`POST /api/v1/config` also carries a **`secondary_model`** field (new
  in 0.31.0, additive): `{}` on this server (2026-07-30). It is writable via
  `POST /api/v1/config`; per upstream, the POST body is snake_case while the
  GET echoes camelCase for some fields. The Android app consumes neither.
  **0.36.0:** the key is **absent** from this server's GET response (the
  experiment is off and nothing is configured), and the response gained a
  **`subagent`** object (`{"timeoutMs": 7200000}` here — the subagent
  idle-timeout section, camelCase; upstream commit `c9bfe8b2`).
- **Config fields the app consumes (ticket 109, verified live 2026-09-01 on
  0.39.1):** `data.default_model` and `data.thinking.effort` — both writable
  via `POST /api/v1/config` with a snake_case body (`{"default_model": "<id>"}`,
  `{"thinking": {"effort": "<e>"}}`; the thinking write was already verified
  2026-08-28, the model write on 2026-09-01). The POST response echoes the full
  config projection (same consumed fields snake_case). `data.providers` is a
  map of provider name to `{"type", "base_url", "has_api_key"}` with
  credentials redacted — surfaced read-only in Settings. **2.0.1, additive:**
  the values may also carry an optional **`api_key_env`** (the name of an env
  var holding the credential; commit `c5ad17f0` — parsed with
  `ignoreUnknownKeys`, no ticket). Every config write
  pushes a global `config` frame (see WebSocket, Global events); the app drops
  its models/config caches on it and on `invalidated` kind `models`.
- **`default_permission_mode`** (verified live 2026-09-15 on 0.43.0): the
  server-wide default permission mode, `"yolo"` here. Writable via
  `POST /api/v1/config` — a current-value write
  (`{"default_permission_mode":"yolo"}`) answered `code:0` and the GET
  read-back was unchanged, so the server default was never moved. A fresh
  session's `/status` `permission` starts from it (`"yolo"` observed on a
  never-touched throwaway session); the per-session override is
  `POST .../sessions/{id}/profile` (see Sessions). The Settings default
  picker will consume it. **2.2.0 (verified live
  2026-10-14): it now reads `"auto"`** — config drift, not protocol;
  fresh sessions start in auto mode, which suppresses the model's
  `AskUserQuestion` calls (see Questions). **2.3.0 (verified live
  2026-10-22): still `"auto"`.**
- **Model-migration metadata (new in 2.3.0, commit `0327e8e9`):** catalog
  items may carry an optional **`upgrade`** object —
  `{model, migration_markdown, retirement_at?}` naming the replacement
  alias with user-facing migration Markdown — and the global
  `event.model_catalog.changed` frame may carry optional
  **`retired_default: {from, to, from_display_name}`** when the server's
  default model was retired and auto-migrated. Schema-derived: **none of
  the 10 live catalog items publishes `upgrade`** and no `retired_default`
  frame fired (verified live 2026-10-22). The same release re-parses the
  managed provider's upstream `/models` payload from a unified schema
  (commit `9f0693be`) — catalog *contents* (capabilities/efforts) may shift
  with it; the item shape above is unchanged. Ticket 166 consumes
  `upgrade`; the app already drops its models cache on
  `event.model_catalog.changed`.
- **`disable_feedback_survey`** (new in 2.3.0, commit `ce0834a8`): a
  boolean gating the feedback surveys (see Session rating), accepted by the
  GET/PATCH config schemas. **Absent from this server's GET projection when
  unset** (verified live 2026-10-22 — no key in `data`). The app reads no
  such field.
- **`auto_session_title`** (new in 2.1.1, commit `6a52dd78`; verified live
  2026-09-24): a boolean gating automatic AI session-title generation ("Whether
  clients may automatically generate session titles" per the upstream doc).
  **Absent from this server's GET projection when unset** — no key in `data`,
  and titles generate by default (a `session`/`updated` frame carries the
  title on the first prompt). The REST schema accepts it on both GET and POST.
  The app reads no such field — no ticket.

## Client configs

### Fetch — `GET /api/v1/client-configs/{name}`

**New in 2.3.0** (commit `3f80896a`), as `POST /api/v1/client_configs` with a
`{"name": …}` body. **2.7.0 (commit `b9574579`) moved it to a GET with the name
in the path** — the old POST, and the old snake_case path, are plain HTTP 404s
(verified live on 2.7.2). The payloads stayed the same. Server-proxied,
cloud-controlled client configs. These are named JSON blobs the managed
service distributes (from the region or `KIMI_CODE_BASE_URL`), so Kimi can
change client behavior without a release. The answer is
`{"name":<echo>, "config": <object>|null}`. An unregistered name returns
`config:null` without a network call, and a registered name returns `null`
when the cloud value is absent or malformed. Every request fetches the cloud
value again; there is no server-side cache.

```bash
curl -s -H "Authorization: Bearer <token>" \
  http://127.0.0.1:58627/api/v1/client-configs/model_switch_confirm
```

Two names are registered (2.7.2 through 2.8.1): **`model_switch_confirm`**
and **`effort_switch_confirm`**. The app reads both with this GET
(`ModelsRepository.fetchClientConfig`) each time the chat loads its model data;
a failure or `config:null` means no policy and shows no error.

Upstream, the server asks the managed service with
`POST <KIMI_CODE_BASE_URL>/client_configs`, body `{"name": <name>}`, without
credentials, and passes on the `config` of a `{"name", "config"}` answer
(verified on 2.8.1). The end-to-end bench's managed-services stub answers it
with one rule per config, gating sessions that have a message.

### `model_switch_confirm`

Rules asking clients to confirm a model switch. The shape changed in 2.3.3
(commit `f895f305`): every rule now requires `session_type`, wildcards are
supported, and `warning` is optional.

```json
{"enable": true, "rules": [
  {"from": "*", "to": ["k3.1-pro-highspeed"], "session_type": "new",
   "hint": {"en": "Note: K3.1 Pro Highspeed consumption is approximately 2x that of K3.1 Pro", "zh": "…"}},
  {"from": "*", "to": ["k3.1-pro-highspeed"], "session_type": "old",
   "hint": {"en": "Switching to K3.1 Pro Highspeed in this session may affect output quality. Choose how to continue", "zh": "…"},
   "warning": {"en": "Note: K3.1 Pro Highspeed consumption is approximately 2x that of K3.1 Pro", "zh": "…"}},
  {"from": ["k3", "k3-256k", "kimi-for-coding", "kimi-for-coding-highspeed"],
   "to": ["k3.1-pro", "k3.1-pro-highspeed"], "session_type": "old",
   "hint": {"en": "Switching to a K3.1 series model in this session may affect output quality. Choose how to continue", "zh": "…"}}
]}
```

The live envelope, captured 2026-10-28 with Chinese strings trimmed to `…`
here (`request_id` `01M60TRX5D93V10HE1ANXF08W8`):

```json
{"code":0,"msg":"success","data":{"name":"model_switch_confirm","config":{"enable":true,"rules":[{"from":"*","to":["k3.1-pro-highspeed"],"session_type":"new","hint":{"en":"Note: K3.1 Pro Highspeed consumption is approximately 2x that of K3.1 Pro","zh":"…"}},{"from":"*","to":["k3.1-pro-highspeed"],"session_type":"old","hint":{"en":"Switching to K3.1 Pro Highspeed in this session may affect output quality. Choose how to continue","zh":"…"},"warning":{"en":"Note: K3.1 Pro Highspeed consumption is approximately 2x that of K3.1 Pro","zh":"…"}},{"from":["k3","k3-256k","kimi-for-coding","kimi-for-coding-highspeed"],"to":["k3.1-pro","k3.1-pro-highspeed"],"session_type":"old","hint":{"en":"Switching to a K3.1 series model in this session may affect output quality. Choose how to continue","zh":"…"}}]}},"request_id":"01M60TRX5D93V10HE1ANXF08W8"}
```

- `from` and `to` are a string or a non-empty string array. A string `*`
  matches any upstream model id on that side.
- `session_type` is `old`, `new`, or `all`. Upstream treats a session as
  `old` once its conversation has at least one real user message, and `new`
  otherwise. It matches the first enabled rule whose session type is `all`
  or equal to the current type. This matching behavior is source-derived; the
  config shape and values are live.
- Ids are **upstream model ids** such as `k3` and `kimi-for-coding`, not the
  picker aliases. `GET /api/v1/config`'s `models` map resolves an alias to
  its upstream `model` value.
- `hint` and `warning` are optional localized strings. The TUI displays
  `en`, and `warning` is highlighted separately.

The 2.3.0 and 2.3.1 history: both probes answered `config:null` on 2.3.0
(2026-10-22), then 2.3.1 (2026-10-23) served the old rules without
`session_type`. The current shape above is the 2.3.3 one. Ticket 167 consumes
it.

### `effort_switch_confirm`

**New in 2.3.3** (commit `0051ef10`, verified live 2026-10-28). It supplies
effort descriptions and optional confirmation rules for changing the
thinking effort on a managed Kimi model:

```json
{"descriptions": {"enable": true,
  "items": {
    "low": {"en": "Light reasoning for simple tasks and quick iterations", "zh": "…"},
    "high": {"en": "Deeper reasoning for complex tasks, with higher token usage", "zh": "…"},
    "max": {"en": "Maximum reasoning for the hardest tasks, with longer response times and higher token usage", "zh": "…"}}},
 "confirm": {"enable": true, "rules": [
   {"from": "*", "to": "*", "session_type": "old",
    "hint": {"en": "Switching thinking effort may affect output quality. It may also invalidate the current prompt cache and increase token usage", "zh": "…"}}]}}
```

Verbatim live envelope, Chinese strings trimmed to `…` (`request_id`
`01M60TRXWWX8PV21YJP6FY1215`):

```json
{"code":0,"msg":"success","data":{"name":"effort_switch_confirm","config":{"descriptions":{"enable":true,"items":{"low":{"en":"Light reasoning for simple tasks and quick iterations","zh":"…"},"max":{"en":"Maximum reasoning for the hardest tasks, with longer response times and higher token usage","zh":"…"},"high":{"en":"Deeper reasoning for complex tasks, with higher token usage","zh":"…"}}},"confirm":{"enable":true,"rules":[{"from":"*","to":"*","session_type":"old","hint":{"en":"Switching thinking effort may affect output quality. It may also invalidate the current prompt cache and increase token usage","zh":"…"}}]}}},"request_id":"01M60TRXWWX8PV21YJP6FY1215"}
```

Descriptions are keyed by the effort wire value and are independent of the
model. Upstream shows `descriptions.items[effort].en` only for models whose
provider is `managed:kimi-code`. The `confirm.rules` use the same rule shape
as `model_switch_confirm`, with effort values in `from`/`to` instead of model
ids. Both behaviors are source-derived; only the config payload was captured
live. Ticket 170 consumes this config.

An unregistered name still answers `config:null` (verified 2026-10-28:
`{"name":"definitely_not_registered","config":null}`).

## Sessions

### List — `GET /api/v1/sessions`

One route for the flat and the grouped session list (2.7.0 converged the v2
table into it; `GET /api/v2/sessions` is a plain 404 now). All query params
are optional:

| Param | Values |
| --- | --- |
| `page_size` | 1–100 (default 50); up to 10000 with `fields=id,archived` |
| `page_token`, `page`, `before_id`, `after_id` | Mutually exclusive cursors. `page_token` is the opaque `next_page_token` of the previous page; `before_id`/`after_id` are id keysets (not with `view=by_workspace`) |
| `sort` | `updated_at_desc` (default) / `updated_at_asc` / `created_at_desc` |
| `archived` | `false` (default) / `true` / `all` |
| `archived_only`, `include_archive` | Legacy booleans for the archived screen; mutually exclusive |
| `exclude_empty`, `has_prompt` | Hide / keep only sessions with a prompt |
| `workspace_id` | Repeated; one or more workspaces |
| `activity` | Repeated; `idle` / `turn` / `background` |
| `busy` | Boolean; live runtime state |
| `updated_after`, `updated_before` | ISO-8601 bounds on `updated_at` |
| `view` | `flat` (default) / `by_workspace` |
| `group_page_size` | Sessions per workspace under the grouped view (1–100, default 5; requires `view=by_workspace`) |
| `include` | `git` — adds each session's `git` object |
| `fields` | Only `id,archived` — trims items to `{id, archived}` |
| `hosts` | `include` — look sessions up on SSH hosts too (out of scope here) |

```bash
curl -s -H "Authorization: Bearer <token>" 'http://127.0.0.1:58627/api/v1/sessions?page_size=2'
```

Session object, verified live on 2.8.1 (create/list/get share it):

```json
{"id":"session_b6b059c2-0ddc-4b11-9ca9-4a38967095de",
 "workspace_id":"wd_spike_6baf4c130e63","workspace_root":"/path/to/project",
 "cwd":"/path/to/project","environment_id":"local",
 "title":"drift 2.8.1 probe","created_at":"2026-11-26T19:24:14.346Z",
 "updated_at":"2026-11-26T19:24:14.346Z","activity":"idle",
 "pending_interaction":"none","archived":false}
```

- **2.8.0:** `workspace_root` (the project root the workspace was created
  for) and `environment_id` (`"local"` on this server; remote environments
  use their own id) are new. `cwd` is still present but deprecated in the wire
  schema — prefer `workspace_root`.
- **2.9.0:** a session created in a git worktree (Create below) carries
  **`worktree`** `{path?, branch?, base?:{ref, remote, commit?},
  included_local_changes?, missing?, branch_missing?, setup:{status:
  "running"|"ready"|"failed"|"stopped"|"local", purpose, request, steps[],
  commands_ran, started_at, ended_at?, stopped_step?, failure?:{kind:
  "fetch_failed"|"fetch_timeout"|"conflict"|"disk_full"|"create_failed",
  remote_ref?, conflict_files?, timeout_seconds?}}, held_prompt?}`; other
  sessions omit it. Once the setup is `ready`, `cwd` and `environment_cwd`
  name the worktree while `workspace_root` stays the project root. `branch`
  and `path` are set as soon as the create step ran, while the setup still
  reads `running`. Each of `setup.steps[]` is `{kind:
  "prune"|"fetch"|"create"|"changes"|"include", state:
  "pending"|"running"|"done"|"failed"|"stopped"|"skipped", ref?, command?,
  output?}`; `output` is the command's (git's) output, kept on a failed or
  stopped step. A setup that ended `local` keeps its `failure`. The chat reads
  `branch`, `setup.status`, the step in state `running`, `failed` or
  `stopped` (else the first `pending` one) with its `kind`, `ref` and
  `output`, `setup.failure`, and `held_prompt`; the session list reads `path`
  (the delete confirmation's worktree options). List and grouped-list items
  carry the whole object (verified on the bench).
- `cwd` is top-level since 2.7.0; `metadata` carries only custom keys (the
  reserved `goal` key is dropped). `activity` is `idle` / `turn` (a
  main-agent turn runs) / `background` (no main turn, but detached tasks or
  sub-agents are still working). `pending_interaction` is
  `none`/`approval`/`question` and is omitted on some cold snapshots — treat
  an absent key as `none`.
- `last_turn_outcome` is `completed` / `interrupted` / `failed` and absent
  until the session's first ended turn (a cold session's persisted fallback
  fills it). `archived_at` appears only while archived; `archived` is
  `false`/`true`. `last_prompt` appears once a prompt was sent. `git`
  (`{branch?, pull_request?:{number,state,url}}`) is present only with
  `include=git`.
- Gone in 2.7.0: `busy`, `main_turn_active`, `last_turn_reason`,
  `agent_config`, `usage` (the counters), `permission_rules` and
  `message_count`. Runtime busy state is `activity`; a session's model now
  rides the `agent` frame, and real token counts ride turn/step `usage`.
- Flat answer: `{items[], total, has_more, next_page_token?}` (plus
  `unavailable_hosts?` when `hosts=include`). `total` counts the full
  filtered set. `page_size=2&page_token=<next>` walks pages without overlap;
  a corrupted/foreign token answers **`40922`** (`page_token is corrupted;
  discard it and restart from the first page`; verified live on 2.7.2 — the
  previous text said `40001`).
- **Grouped answer** (`view=by_workspace`), verified live:

  ```json
  {"groups":[
    {"workspace_id":"wd_…",
     "sessions":[{"id":"session_…","workspace_id":"wd_…","cwd":"…",
                  "title":"","created_at":"…","updated_at":"…",
                  "activity":"idle","pending_interaction":"none",
                  "archived":false}],
     "total":220}],
   "total":16,"has_more":false,
   "next_page_token":"eyJ2IjoxLCJmIjoi…"}
  ```

  The group key is `workspace_id`; there is no nested `workspace` object and
  no epoch-ms timestamp — items are the same session object as the flat
  list. Groups order by their first session's sort key; `group_page_size`
  limits each group's `sessions`, its `total` is the workspace's full
  matching count, while the envelope `total` is the number of groups.
  `page`/`page_token` paginate groups; the token is bound to the query
  (including `view`) and a mismatch answers `40001`.
- Sessions of deleted workspaces stay hidden from every view (2.5.1 rule).
  `last_prompt` still redacts session-dir attachment paths.
- **Index lag (verified on the 2.9.0 bench).** With the default
  `[database] base = true`, the list reads a session index whose generation
  is re-projected from a scan of the session files whenever a workspace
  appears in the catalog (`FileSessionIndex.refreshPrimaries` →
  `ensureProjection`). That scan starts before the new workspace's session is
  written, so the new generation lacks it. Meanwhile each write of the
  session's metadata goes through a write-behind queue
  (`SessionIndexMirror`, flushed on a 100 ms tick) into the generation
  current at flush time, and the list merges what is still queued. The
  session therefore answers in the list at once, and drops out only when the
  queue flushed it into the old generation before the new one is published:
  on the bench, 0.05–2.2 s after the create, about one attempt in two (from 1
  in 8 to every time depending on how many workspaces the scan walks). The
  index reconciles every 60 s from the server's start
  (`RECONCILE_INTERVAL_MS`), which lists it again. `GET
  /api/v1/sessions/{id}` still answers, and puts the session back in the
  list at once (a read that misses the index re-records the session); a
  change to the workspace's catalog entry does too while the session is
  loaded. The grouped view leaves out the new workspace's whole group
  meanwhile. With `base = false` the list reads the session files and never
  lags (the bench runs that way; a scenario can restart it with the index).
- **What the app does about the lag.** A first page (flat or grouped) that
  lacks a session the list inserted in the last 90 s (from its own create or
  fork, or from a `session` `created`/`restored` frame), and that nothing
  archived or deleted since, keeps its row; the app then reads the session
  with `GET /api/v1/sessions/{id}`, which also puts it back in the server's
  list: `40401` or `archived:true` removes the row, otherwise it is replaced.
  In the grouped view a kept row whose workspace the page holds no group for
  gets a group of its own (`total` 1), as an inserted session does.
- The app reads `id`, `workspace_id`, `title`, `workspace_root` (else `cwd`), `updated_at`,
  `activity` (running unless `idle`), `pending_interaction`,
  `last_turn_outcome` (`interrupted` lights the row's badge), `archived` and
  `archived_at`. The grouped screen calls
  `?view=by_workspace&group_page_size=5` once (first page of groups only),
  reads each group's `workspace_id`, `sessions` and `total`, and takes the
  group's root from its sessions (an empty group shows its `workspace_id`); a
  session it inserts (its own create or fork, a `created`/`restored` frame)
  joins the group of its `workspace_id`, or a new group placed by its
  `updated_at` among the groups' newest sessions;
  "Show more" pages the rest of a group through the flat list with
  `workspace_id`.


### Create — `POST /api/v1/sessions`

Body: `{"workspace_root": "<project root>"}`, optional top-level `"title"`
and, for a session in its own worktree, `"worktree":{"source_branch"}` (what
the app sends).
The 2.8.0 field is `workspace_root`; the legacy `{"metadata":{"cwd":…}}` and
top-level `cwd` spellings are still accepted and derive the same workspace
(when several are sent they must agree — a mismatch answers `40001`). A
project root is expected; the server auto-creates a workspace for new roots. A
non-existent root is refused with envelope code `40409` over HTTP 200.
The examples in this document use `/path/to/project` as the project root.

```bash
curl -s -X POST http://127.0.0.1:58627/api/v1/sessions \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -d '{"workspace_root":"/path/to/project"}'
```

Returns the session object above — verbatim from 2.8.1 (a `title` was passed):

```json
{"code":0,"msg":"success",
 "data":{"id":"session_b6b059c2-0ddc-4b11-9ca9-4a38967095de",
  "workspace_id":"wd_spike_6baf4c130e63","workspace_root":"/path/to/project",
  "cwd":"/path/to/project","environment_id":"local",
  "title":"drift 2.8.1 probe","created_at":"2026-11-26T19:24:14.346Z",
  "updated_at":"2026-11-26T19:24:14.346Z","activity":"idle",
  "pending_interaction":"none","archived":false},
 "request_id":"01M8CN1HTHVGZM6YERMQG3Z6XV"}
```

Fresh sessions created without a `title` come back with `"title": ""` —
clients should fall back to their own placeholder. **2.8.0:** the body is
`{title?, workspace_root?, cwd?, metadata?, agent_config?, workspace_id?,
environment_id?, environment_cwd?}`; `workspace_root` is the canonical
spelling, `cwd`/`metadata.cwd` are deprecated but still accepted, and a
mismatch between any two answers `40001` (verified live:
`"cwd: cwd (/x) must equal workspace_root (/y)"`). `environment_cwd` still
requires `environment_id`. `agent_config` still binds the model/profile at create, but
**the response no longer echoes it** — read the bound model off the `agent`
frame (or the profile route). `agent_config.tower_mode:true` is refused with
`40001`; reserved metadata keys are dropped. A non-existent `cwd` answers
`40409`; a missing `workspace_id` and `cwd` answers `40001`. The bare
`DELETE /api/v1/sessions/{id}` HTTP method still answers plain HTTP 404 —
deletion is the `:delete` action.

**2.9.0:** `workspace_root` may be any directory inside the workspace, or its
counterpart in another checkout (a worktree) of the same git repository: the
directories of one repository belong to one project. A directory that does
not exist answers a validation error.

**Worktree sessions (2.9.0;** commits `48de2e11`, `a9787719`, `9304e3b2`,
`afd95a25`; verified live on the 2.9.0 bench, 2026-12-04**).** The body may
carry **`worktree:{source_branch, include_local_changes?, use_remote?}`** (not
combined with `environment_id`). The server answers at once with
`worktree.setup.status:"running"` and `cwd` still the project root; each
setup step then arrives as a session `updated` frame, and once `ready` the
session's `cwd` (and `environment_cwd`) is the worktree, on a new branch
`kimi/<MMDD>-<hex>` under `~/.kimi-code/worktrees/<workspace_id>/` (150 ms on
the bench). An unknown branch answers `40001`
`"worktree.source_branch: branch nope does not exist"` (verified again on the
2.9.0 bench, 2026-12-08). The setup runs `git worktree add`, so a repository's
`post-checkout` hook runs inside it and the setup waits for the hook (the
bench holds a setup that way). Verbatim:

```json
{"code":0,"msg":"success","data":{"id":"session_4263…","workspace_id":"wd_repo1796359191527_13723c322334","workspace_root":"/path/to/repo","cwd":"/path/to/repo","environment_id":"local","title":"worktree probe","activity":"idle","pending_interaction":"none","archived":false,"worktree":{"setup":{"status":"running","purpose":"create","request":{"source_branch":"main"},"steps":[{"kind":"create","state":"pending","ref":"main","command":"git worktree add --no-track -b kimi/1204-138c ~/.kimi-code/worktrees/wd_repo1796359191527_13723c322334/1204-138c refs/heads/main"}],"commands_ran":0,"started_at":"2026-12-04T04:39:52.236Z"}}}}
```

A prompt sent while the setup runs is **held**: `POST …/prompts` answers
`status:"queued"`, the session's `worktree.held_prompt` shows `{prompt_id,
kind:"prompt", created_at, content, failure?}`, and the prompt starts its turn
once the setup is `ready` (verified: the model received it once). Verified on
the 2.9.0 bench, 2026-12-08:

- **`GET …/prompts` never lists the held prompt** (`{"active":null,"queued":[]}`
  right after the `queued` answer), and the `session` frame naming it can
  arrive just before or just after that answer.
- At release, `held_prompt` stays on the session (the `ready` frames still
  carry it) until the prompt's turn has started; by then `GET …/prompts`
  lists it as `active`. The next `session` frame drops `held_prompt`.
- A **second `POST …/prompts`** while one is held answers **`40943`**
  `"another prompt is already waiting for this session's worktree setup"`.
- **`POST …/steer` skips the hold**: with no turn running it answers
  `status:"running"` and starts a turn at once, in the project root, before
  the held prompt.
- `prompts/{id}:abort` on the held prompt answers `{"aborted":true}`; the next
  `session` frame has no `held_prompt` while the setup goes on.
- A server restart during the setup leaves it `stopped`
  (`stopped_step:"create"`) with the prompt still held and no `failure`: a
  `stopped` setup holds prompts.

- **`failed` and `stopped` setups hold prompts** like a running one (a prompt
  sent after the failure answered `queued` and ran after `:retry`); only
  `ready` and `local` release them.

Source-derived (`services/worktrees/`):

- `held_prompt.failure` (`{code, msg}`) is set when the released prompt could
  not be sent (its dispatch failed, or the server stopped before sending it:
  "the server stopped before this prompt could be sent; send it again"); the
  prompt will not run, and `held_prompt` stays until the next prompt.
- `:fork` of a session whose setup runs answers `40943`.

Frames a connection subscribed to the session receives (verified on the 2.9.0
bench, 2026-12-08): one `session`/`updated` per setup step change (the step
`running`, then `done`, then the object with `path` and `branch`), then, at
`ready`, the server **sends the whole subscription bootstrap again** without a
new `subscribe` (`task.list`, `agent`, `context`, `goal`, `todo`, an empty
`turns` page), then the `session`/`updated` frame with `setup.status:"ready"`,
then the held prompt's turn.

**What the app does.** The new-session dialog reads the branches of the
workspace whose root the directory field names (Workspaces → Git branches)
and, for a repository, offers Local or Worktree with the source branch
(default `head_branch`); it then sends `worktree:{source_branch}` alone; for a
directory that is not a repository it says so. The chat opened from that
create knows the setup runs before any read. It takes the session's
`worktree` from `GET /api/v1/sessions/{id}` at start and after a reconnect
(one read at a time, a newer one cancelling the older), and from the `session`
frames about its own session; a frame that arrives while the read is out wins
over its answer. It reads `branch`, `setup.status`, and `held_prompt`'s
`prompt_id`, text parts and `failure`.

- While the setup runs, the top bar says "Preparing the worktree…"; a failed
  or stopped setup says so there instead. Once `ready`, the top bar shows the
  branch. Recovering a failed or stopped setup: Worktree actions below.
- The held prompt shows as a bubble from `held_prompt` (a chat opened after
  the send shows it too), keyed by its prompt id; the queue read keeps it
  while the setup holds prompts or while `held_prompt` names it, and is read
  again when `held_prompt` changes away from it or the setup stops running.
- While the worktree holds prompts, a send goes to `…/prompts`, never to
  `…/steer`: the server refuses it with `40943`, shown with the draft kept.
- A `held_prompt` with a `failure` is reported once ("Your message did not
  run: …"), its bubble goes and its text returns to an empty composer.

### Worktree actions — `POST /api/v1/sessions/{id}/worktree:<action>`

**2.9.0** (verified on the 2.9.0 bench, 2026-12-08, for `retry`,
`use_local` and `cancel`). Each answers the session object as the action left
it, and the `session`/`updated` frames follow as for a create. The body is
`{}` (`retry` also takes `{use_remote?, include_local_changes?}` to change
the request); a request with a JSON content type and **no body** answers
`50001` `"Body cannot be empty when content-type is set to
'application/json'"`. A request that does not fit the setup's state answers
**`40943`** with a readable `msg`.

- **`:retry`** — a failed or stopped setup starts again (new branch name, new
  `started_at`): the answer has `setup.status:"running"` with its steps
  `pending`, and the held prompt runs once the setup is `ready`. While the
  setup runs: `40943` `"worktree setup is running; only a failed or stopped
  setup can be retried"`.
- **`:use_local`** — a failed or stopped setup gives up its worktree: the
  answer has `setup.status:"local"` (the `failure` and steps stay) and
  `held_prompt`; the held prompt's turn then starts in the project root, and
  the session frame after it drops `held_prompt`. Again: `40943` `"worktree
  setup is local; it cannot switch to local mode"`.
- **`:cancel`** — stops a running setup (it kills the running git command) and
  removes what it made: the answer has `setup.status:"stopped"`,
  `stopped_step`, the step `state:"stopped"` with its output so far, and no
  `failure`. Again: `40943` `"worktree setup is stopped, not running"`.
- **`:recreate`** — rebuilds a worktree whose directory went missing, from
  its recorded branch (source-derived; not used by the app).

A failing `git worktree add` (the bench's `post-checkout` hook exiting 1) ends
the setup `failed` with `failure.kind:"create_failed"`,
`stopped_step:"create"` and the create step `failed`, its `output` git's
(`"Preparing worktree (new branch 'kimi/…')\nHEAD is now at …\nbench:
checkout refused\n"`); the server removes the directory and the branch, so
`:retry` is allowed.

**What the app does.** While the setup runs, the chat shows the step it is at
(from the step's `kind` and `ref`) with Stop setup (`:cancel`). Once it failed
or stopped, a card says why: a title from `failure.kind` (or "stopped"), the
failure's details (`remote_ref`, `timeout_seconds`, `conflict_files`), the
step it ended on, the last lines of that step's `output`, and, while a
prompt is held, that the message waits. It offers Retry (`:retry` with `{}`)
and Continue in the project folder (`:use_local`). One action at a time; its
answer shows unless a session frame arrived while it was out, and a refusal
shows the server's `msg`.

### Get one — `GET /api/v1/sessions/{id}`

Returns the same session object as the list. Query `hosts=include` also
searches SSH hosts (out of scope). There is still no cursor field: the
conversation is read page by page with `before_ordinal`. Unknown id →
`40401` with the standard envelope (no `stack`; verified live on 2.7.2). An
archived session still answers, with `archived:true`.

### Wait — `POST /api/v1/sessions/{id}:wait`

**New in 2.7.0** (commit `84439d5f`; the `session_wait` capability; verified
live on 2.7.0 and 2.7.2). Long-polls until the session is "settled": no main
turn running, or a pending interaction exists. Body `{timeout_ms?}` — default
15000, max 60000, `0` returns a snapshot without blocking. **2.7.2 (commit
`07e61204`):** a `timed_out:false` answer is durable — the server flushes the
agents' wire records and the session metadata to disk first, so a restart
right after the reply shows the same turns. Success:

```json
{"code":0,"msg":"success",
 "data":{"session":{…},"pending_interactions":[…],"timed_out":false},
 "request_id":"…"}
```

`pending_interactions` uses the same item shape as
`GET .../interactions`. `timed_out:true` means the wait hit the timeout (or
`timeout_ms:0` was called on a busy live session) — the session snapshot is
still the current one. An idle session answers immediately with
`timed_out:false`; an unknown session answers `40401`. A client that already
holds a session subscription does not need this route; it is meant for
agent-to-agent HTTP clients without a socket.

### Continue — `POST /api/v1/sessions/{id}:continue`

**New in 2.8.0** (commit `b695ed92`; the `session_continue` capability;
verified live). Resumes the latest main-agent turn when it ended
`interrupted`, or `failed` with an `end_reason` other than `blocked` — the
one-tap retry after a Stop, a dropped connection or a provider error. Body:
none (send `{}` or no body). Answers:

```json
{"code":0,"msg":"success","data":{"continued":true},"request_id":"01M8A2V26NZ73T0YY2XQPYGBAW"}
```

- The continuation opens a **new `agent` turn** (verified live: the
  interrupted turn was `turn_number:4`, the continuation `turn_number:5`) with
  a hidden system-reminder user message; no visible `user_message` item is
  appended. The prior turn's items stay untouched.
- No continuable turn → **`40940`**
  (`"session session_… has no interrupted or failed turn to continue"`); a
  running turn or compaction → **`40901`** (`"session … is currently busy"`).
  An unknown session → `40401`.
- `:continue` after a session whose last turn was itself a cancelled
  continuation is accepted again (the cancelled continuation is also an
  interrupted turn).
- There is no body field for a new instruction: to say something new, send a
  prompt; `:continue` only re-opens the model loop.
- The server checks the latest turn of kind `agent` (a `system` turn after it
  is skipped) and also answers `40940` when a prompt it rejected follows that
  turn. The continuation's model request carries the
  `<system-reminder>`-wrapped text "No new user message was sent. Continue the
  interrupted work from where it stopped; do not repeat steps that already
  completed." (2.8.1 bundle).

The app offers "Continue" in the footer of the chat's last turn when that turn
ended `interrupted`, or `failed` with an `end_reason` other than `blocked`,
from the live `turn.ended` or the `turns` page alike; sub-agent pages never
offer it. It posts `{}`, adds no prompt echo, and keeps the action disabled
(and the composer working) from the tap until a newer turn replaces the
stopped one. A failing envelope (`40940`, `40901`) shows its `msg` in the
snackbar and leaves the action in place.

### Delete — `POST /api/v1/sessions/{id}:delete`

**New in 0.42.0** (commit `fa87d040`, "expose session deletion with
serialized cleanup"; every behavior below verified live 2026-09-09). Body
`{}` (or empty). Answers
`{"code":0,"msg":"success","data":{"deleted":true},"request_id":"…"}`.
After the delete: `GET /api/v1/sessions/{id}` answers
`{"code":40401,"msg":"session … does not exist",…}` (**0.43.0:** without
`stack` — see Response envelope), the
session drops off the list, and — like archiving — a **global
`{"type":"session","change":"deleted"}` frame** fires on every live
connection (see WebSocket → Global events). Unknown id → `40401` "session … does not exist". The
cleanup is serialized server-side (the session's background work is
drained first). The app's session list removes the row on that frame.

**2.9.0:** the body may carry `{remove_worktree?, delete_branch?}` for a
worktree session (verified live on the bench, 2026-12-08, each case):

- `{remove_worktree:true, delete_branch:true}` →
  `{"deleted":true,"worktree":{"outcome":"removed","branch_deleted":true}}`;
  the directory and the branch are gone. A worktree with uncommitted files is
  removed all the same (the server forces it).
- `{remove_worktree:true, delete_branch:false}` →
  `{"outcome":"removed","branch_deleted":false}`; the branch stays.
- `{remove_worktree:false, delete_branch:true}` and `{}` → the plain
  `{"deleted":true}`; directory and branch stay. The server reads
  `delete_branch` only along with `remove_worktree`.
- Another session working in the worktree directory (a session created with
  that directory as its `workspace_root`) →
  `{"outcome":"kept_in_use","other_sessions":1}`; both stay. A setup still
  running for that directory counts as one.
- A session with no worktree directory the server knows (no worktree, or one
  gone `local`) → the plain `{"deleted":true}`, whatever the body.
- Source-derived: `missing` (the directory was already gone; the worktree
  record is pruned, `branch_deleted` as asked) and `failed` with `reason`
  (`in_use`, `session_busy`, `unknown`) and `output` (git's output or the
  error message) in the `worktree` object. The session is deleted in every
  case: a failed removal still answers code 0, not `40937` (that code is
  `POST /api/v1/worktrees:remove`'s).

The web client offers the branch option only (it always removes the
worktree). The app posts `{}` for a session without a worktree directory
(`worktree.path` absent, or setup `local`); for one with it, its delete
confirmation offers "Also remove its worktree" (on by default) and "Also
delete branch <name>" (off by default, disabled while the worktree stays) and
posts both flags. A `kept_in_use` or `failed` answer, or a branch kept though
asked to go, shows in a snackbar after the row went.

### Fork — `POST /api/v1/sessions/{id}:fork`

Forking copies a session — workspace, cwd and full message history — into a
new session (upstream `9c37feb4`, added in 0.40.1; the web client exposes it
in the sidebar row menu, the chat header overflow and the `/fork` slash
command, all posting `{}`; every behavior below verified live 2026-09-14 on
0.42.0, ticket 127). Body `{"title"?, "metadata"?}` — both optional; `{}`
works.

```bash
curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/session_d6c12410-...:fork' \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' -d '{}'
```

Answers the standard session envelope (same shape as create/get) — verbatim
capture, trimmed:

```json
{"code":0,"msg":"success","data":{"id":"session_50d8f221-be98-44f0-adfd-1338536feef4","workspace_id":"wd_spike_…","cwd":"/path/to/project","title":"Fork: drift lifecycle","created_at":"2026-11-19T19:33:12.081Z","updated_at":"2026-11-19T19:33:10.835Z","activity":"idle","pending_interaction":"none","archived":false},"request_id":"01M7TMRYBS…"}
```

- Default title when none is passed: `Fork: <source title>`.
- The fork inherits the source's `workspace_id` and `cwd` and carries a full
  copy of the conversation — `GET .../agents/main/turns` on the fork returns
  the source's turns (same items and order; user-message ids are kept).
- Quirk: the fork's `updated_at` is inherited from the source, so it can
  predate its own `created_at` (as in the capture) — in a recency-sorted
  list the fork lands next to its origin, not at the top.
- A plain `POST /api/v1/sessions` (any client) broadcasts a
  `{"type":"session","change":"created"}` global frame carrying the full
  session object. A live 2.7.0 fork produced its own `session`/`created`
  frame, so a fork made from another client reaches the wire. The Android app
  handles the create frame since ticket 129; its own forks insert the row
  locally.
- Errors: unknown id → `40401` "session … does not exist" (**0.43.0:**
  without `stack` — see Response envelope);
  a turn running on the source → `40901`, verbatim
  `{"code":40901,"msg":"Session \"session_…\" cannot be forked while a turn is running","data":null,…}`
  (with `stack`).

### Archive / Restore — `POST /api/v1/sessions/{id}:archive` / `:restore`

Single-session archive and restore (the v2 batch variants are under Session
table (v2) below; the 0.42.0 web bundle's row "Archive" action and its toast's
Undo call these). Body `{}`. Every behavior below verified live 2026-09-14 on
0.42.0.

```bash
curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/session_bfc5feb1-...:archive' \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' -d '{}'
```

Archive answers a bare flag — verbatim capture:

```json
{"code":0,"msg":"success","data":{"archived":true},"request_id":"01M2FSTW4QJCB0KY2JQ5ZNTH7Z"}
```

Restore answers the standard v1 session envelope (same shape as create/get)
with `archived:false` — verbatim capture, trimmed:

```json
{"code":0,"msg":"success","data":{"id":"session_fb4effbf-f85f-48cd-be59-f74a895da801","workspace_id":"wd_spike_…","cwd":"/path/to/project","title":"drift lifecycle","created_at":"2026-11-19T19:33:10.835Z","updated_at":"2026-11-19T19:33:10.835Z","activity":"idle","pending_interaction":"none","archived":false},"request_id":"01M7TMRYDP…"}
```

- Archive pushes a `{"type":"session","change":"archived"}` global frame;
  restore pushes `change:"restored"` (both verified live on 2.7.2). The frame
  carries the full session object, so other clients patch the row without a
  refetch.
- Archiving never bumps `updated_at` (upstream commit `43c68f58`): the capture
  above keeps the pre-archive stamp after archive+restore, so a client-side
  undo can reinsert the row at its old recency position.
- While archived the session object carries `archived:true` plus the 0.36.0
  `archived_at` timestamp; restore clears it back to `archived:false` with the
  `archived_at` key absent again — a restored session is indistinguishable
  from a never-archived one (both in the capture).
- No busy guard: archive is accepted in every probed state (idle,
  just-prompted) — unlike fork's `40901`, a running session archives fine.
- Errors: unknown id → `40401` "session … does not exist" (**0.43.0:**
  without `stack` — see Response envelope), on
  both actions.

### Reload — `POST /api/v1/sessions/{id}:reload`

**New in 2.3.0** (commit `18c6d642`; verified live 2026-10-22). Closes and
resumes the session server-side — config, plugins and workspace catalogs are
re-read, and engine change notifications (AGENTS.md/skills/sub-agent changes)
are injected into the agent context afterwards, surfacing as ordinary session
messages on the stream. Body `{}`. Answers the **standard session envelope**
(same shape as create/get) on success:

```json
{"code":0,"msg":"success","data":{"id":"session_074efb5c-…","workspace_id":"wd_…","cwd":"/path/to/project","title":"…","created_at":"…","updated_at":"…","activity":"idle","pending_interaction":"none","archived":false},"request_id":"01M5JJ2APWHHDGYTYWZWZHCFNQ"}
```

- Busy guard: a turn or compaction in flight anywhere in the session →
  **40901**, verbatim
  `{"code":40901,"msg":"Session \"session_…\" cannot be reloaded while a turn is running","data":null,…}`
  (with `stack`).
- Unknown id → `40401`.
- The reload clears the broadcaster's in-flight-turn tracker and sub-agent
  roster (the lock commit's `reattachSession`), so post-reload snapshots and
  resyncs no longer report stale running turns/sub-agents.
- The Android app uses it for stale-session send recovery: a 40932 send
  failure posts `:reload` and asks the user to send again; the reopened
  session sends its `turns` page to every subscriber again.

### Takeover — `POST /api/v1/sessions/{id}:takeover`

**New in 2.3.1** (commit `c569bab5`; verified live 2026-10-23). Evicts the
cross-process occupancy lock another Kimi Code process holds on the session,
so a write that failed with **40931** can be retried — the escape hatch for
locks left behind by a crashed or exited process. Body `{}`. Success answers
`{"taken_over": true}`:

```json
{"code":0,"msg":"success","data":{"taken_over":true},"request_id":"01M5N3S6YYRS51A8W7HVHJ6H50"}
```

- Verified live 2026-10-23 end-to-end: a `kimi -S <id> -m kimi-code/k3 -p`
  CLI turn held the lock (`clientDisplayName:"Kimi Code CLI"`); a server
  prompt POST answered 40931; `:takeover` answered the envelope above and
  **deleted the lock file**; the same prompt POST then ran (`status:
  "running"`). If the other process is still alive, both write to the
  session until it goes idle — the upstream doc warns the history can
  interleave, so take over only when the holder is known gone.
- Idle session (no lock anywhere) → the same `{taken_over:true}` — a no-op
  success, not an error.
- Unknown id → `40401` `session <id> does not exist`. Note this route's
  `40401` **carries `stack`** (a fresh Error2 from the action handler),
  unlike the get-session path's stack-less `40401`.
- Takeover by the process that itself holds the lock is a silent no-op
  (`heldSessions` short-circuit — verified live: the server's own hold was
  left in place).
- The TUI flow this route serves (same commit): first 40931 → Retry/Cancel;
  a retried 40931 → Cancel/Take over ("danger" tone). Ticket 169 ports it.
- The lock can be turned off server-wide with `KIMI_CODE_SESSION_LOCK=0`
  (same commit; env switch, wire-invisible).

### Side-channel agents — `POST ...:btw` / `POST .../agents/{id}:close`

A `btw` side chat is an extra agent beside `main` (the web/desktop "ask in a
side chat"). **2.8.0 adds the close action** (commit `f9ee8bbf`; the
`agent_close` capability; verified live):

```bash
curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/<session>:btw' -H "Authorization: Bearer <token>"
# {"code":0,"msg":"success","data":{"agent_id":"agent-2"},"request_id":"…"}

curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/<session>/agents/agent-2:close' \
  -H "Authorization: Bearer <token>"
# {"code":0,"msg":"success","data":{"closed":true},"request_id":"…"}
```

- Closing `main` answers **`40939`** (`"Agent \"main\" is not a side-channel
  agent and cannot be closed"`); closing it twice or naming an unknown agent
  answers `40401` (`"Agent \"agent-2\" was not found"`); an unknown action
  answers `40001` (`"unsupported action: agent-2:nope"`).
- The side agent's turns are readable while it lives
  (`GET .../agents/agent-2/turns`); after close that route answers `40401`.
- The app has no side-chat surface; this route is documented for
  completeness.

### Occupancy lock — 40931 / 40932

**New in 2.3.0** (commit `df0ff3c5`; verified live 2026-10-22). Sessions are
now guarded by a cross-process lock: while a process works a session turn, a
lock file lives at `~/.kimi-code/locks/sessions/<session-id>.lock` —
verbatim content (the holder block the 40931 envelope echoes):

```json
{"version":1,"token":"368178:b549243e-a8b0-4c6e-8504-4d279dc1e4db","pid":368178,"hostname":"host.example","startedAt":1792699474275,"clientIdentity":"kimi_code_cli"}
```

**2.3.1 (commit `0e3980e7`; verified live 2026-10-23):** the holder block —
in the lock file AND echoed in the 40931 `details.holder` — gained an
optional **`clientDisplayName`**, and the 40931 `msg` names it when known
(was a fixed "another Kimi Code process" sentence). The mapping:
`kimi_code_cli` → "Kimi Code CLI", `kimi_code_desktop` → "Kimi Code
Desktop", `kimi_code_vscode` → "Kimi Code for VS Code", and the embedded
server (`kimi_code_cli` + user-agent suffix `web`) → **"Kimi Code Web"**.
Verbatim 2.3.1 capture, the holder a live `kimi -S <id> -p` CLI turn:

```json
{"code":40931,"msg":"This session is in use by another Kimi Code CLI instance. Stop the session in that instance or exit it, then try again.","data":null,"request_id":"01M5N459GDSZ6VXF4G6S099YQ6","stack":"Error2: …","details":{"sessionId":"session_1c9f1b2b-…","holder":{"version":1,"token":"396620:1162edc7-…","pid":396620,"hostname":"host.example","startedAt":1792784114990,"clientIdentity":"kimi_code_cli","clientDisplayName":"Kimi Code CLI"}}}
```

The envelope's `code`/`details.sessionId`/`details.holder` positions are
unchanged — additive field plus a message-text change. Also verified live on
2.3.1: a lock whose holder pid is **dead** no longer blocks — the server
reclaimed one mid-probe and ran the prompt (the release's zombie-occupancy
fix, commit `c569bab5` — `pidAlive` now also rejects zombie-state processes
via `ps`; the create route itself briefly holds a server-side lock,
`clientDisplayName:"Kimi Code Web"`, released as soon as the session goes
idle).

- **40931 `SESSION_OCCUPIED`** — a write (prompt POST, profile write, …)
  against a session another process currently holds fails with a fixed
  English message and a top-level **`details` envelope field** (new on
  Error2 envelopes in 2.3.0, exposed for 40931/40932 only — Zod `40001`s
  already carried `details`) naming the holder — verbatim capture in the
  drift section above. The lock is held only while the other process's turn runs:
  an idle session's lock file is gone, and once the holder exits the same
  write succeeds (both verified live with a `kimi -p` CLI turn as the
  holder).
- **40932 `SESSION_STALE`** — the session's on-disk state moved under the
  holder (another process wrote to it). kap-server wraps prompt submit,
  skill activation and `:compact` in `reloadOnStale`: the server
  closes+resumes the session and **retries internally — those routes never
  return 40932** (verified live: after a CLI turn appended to the session,
  a server prompt POST answered `code:0` and ran normally). Only `:undo`
  still returns 40932 after reloading (not probed; the app has no undo).
- The WS error-code enum gained `session.occupied` (registered retryable)
  and `session.stale`; both can therefore also appear in WS error payloads.
- The same commit widened the error mapping: `session.fork_active_turn` →
  40901, `compaction.unable` → the 40910 family, `file.not_found` → 40407,
  skill not-found/name-empty → their skill codes, `validation.failed` →
  40001 — these paths previously surfaced `50001`.

### Session profile — `POST /api/v1/sessions/{id}/profile`

Writes session-level agent config: `title`, `metadata`, and `agent_config`
with any of `model`, `thinking`, `permission_mode`, `plan_mode`,
`swarm_mode`, `tower_mode` (+ `tower_base`), `goal_objective`,
`goal_control`. The settings apply to the main agent at once and persist.
Verified live on 2.7.2 (2026-11-20) and on 2.9.0 (2026-12-08).

- **Who uses it.** The web client's composer writes each pick here when it is
  made (`{model, thinking?}`, `{permission_mode}`, `{swarm_mode, tower_mode?}`,
  `{plan_mode}`), one write at a time per session, and waits for them before a
  send. On a model change the web client always writes the new model's
  default effort with it. The app does the same for the model, the effort, the
  permission mode and swarm mode, one field per write, except that a model
  switch carries `thinking` (the new model's `default_effort`) when the new
  model lists efforts and not the session's current one; `title` writes are the
  bench's.
- **2.9.0 bench (2026-12-08):** each write answered `code:0` with `agent`
  carrying the new value and a higher `profile_revision`, and the `agent`
  frame with the same values reached a subscriber before the HTTP answer. A
  model with no efforts reset `thinking` to `"off"`; picking the thinking
  model kept `"off"`. An unknown model answers `40001` `Model "nope" is not
  configured in config.toml.`; an unsupported effort `40001` `Thinking effort
  "bogus" is not supported by model "testkit-think". Supported efforts: off,
  low, high.` (no frame for either). A model write while a turn runs answers
  at once (`status:"running"`) and leaves that turn on its model: its next
  model request still used the old one. `{}` changes nothing and answers the
  current `{session, agent}`. `{"model":"testkit-think","thinking":"low"}`
  in one write sets both: the next turn's model request ran with the low
  effort.

```bash
curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/session_ff2d15fc-.../profile' \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -d '{"agent_config":{"permission_mode":"manual"}}'
```

**2.7.x answers `{session, agent}`** — the session object plus the main
agent's state, verbatim (trimmed):

```json
{"code":0,"msg":"success",
 "data":{"session":{"id":"session_3303d5c5-…","workspace_id":"wd_spike_…",
                   "cwd":"/path/to/project","title":"drift q",
                   "created_at":"…","updated_at":"…","activity":"idle",
                   "pending_interaction":"none","archived":false},
         "agent":{"status":"idle","compacting":false,
                  "model":"deepseek/deepseek-v4-flash","thinking":"max",
                  "permission_mode":"manual","plan_mode":false,
                  "swarm_mode":false,"tower_mode":false}},
 "request_id":"01M7TMDV6ST84EDN0K59CB0RF7"}
```

- The write goes through live: **2.5.0** pushes an `agent` frame carrying
  the new `permission_mode` (the `/status` read-back no longer exists;
  `GET /api/v1/config`'s `default_permission_mode` is the fresh-session
  default). Historical: **2.2.0** pushed an `agent.status.updated` frame
  with `"permission":"manual"` (commit `a940f2ff`) — that frame is gone.
- The written `permission_mode` is read back on the response's `agent`
  object (there is no `/status` route); the session object carries no
  agent config at all on 2.7.0.
- The accepted enum is the wire enum `manual`/`yolo`/`auto` (label mapping
  recorded once at the 0.40.1 drift notes, commit `08a2fb00`; the per-prompt
  `permission_mode` override in Prompts takes the same values).

### Removed: session goal routes (2.7.0)

`GET|PATCH /api/v1/sessions/{id}/goal` were removed in 2.7.0 (commit
`b9574579`; verified live on 2.7.2 — both are plain HTTP 404s, and
`POST .../goal` answers `40001 "unsupported action: goal"` through the action
catch-all). The goal itself is still live on the wire: the `goal` WS frame
carries `{objective, status:"active"|"paused"|"blocked"|"complete",
completion_criterion?, turns_used, tokens_used, wall_clock_ms}`, and the
`CreateGoal`/`GetGoal`/`UpdateGoal`/`SetGoalBudget` tools remain. The app
never called the routes.

### Session warnings — `GET /api/v1/sessions/{id}/warnings`

**New in 2.5.0**; returns `{"warnings":[]}` on a healthy session. Entries
are session-level config/plugin warnings (shape not exercised live beyond
the empty list). Diagnostic; unused by the app.

### Title generation — `POST /api/v1/sessions/{id}/title/generate`

**New in 2.5.0** (unavailable path verified live; success source-derived);
asks the managed provider's `chat_title` tool to (re)title the session. Body
`{force?: boolean, source?: "user_prompts"|"first_turn"|"digest"}`; success
`{"title": "…"}` and a `{"type":"session","change":"updated"}` broadcast.
Unavailable without a managed OAuth login, prompt content, or with an
existing title and no `force` → **`40923`** (verified live:
`"session title generation is unavailable (no managed OAuth login, no prompt
yet, or the backend request failed)"`). Unused by the app (titles are
generated automatically).

### Removed: `/status` and `/snapshot` (2.5.0)

Both routes are plain Fastify HTTP 404s (re-verified live on 2.6.0). The state
they served is pushed on the session subscription: `agent` (status, compacting,
model, thinking, `permission_mode`, plan/swarm/tower mode), `context` (context
fill; named `usage` before 2.7.0), `goal`, `todo`, and the conversation
(`turns` plus `turn.*`/`item.*` frames). A cold client seeds all of it by subscribing; the frames arrive after
the subscribe `response`.

The old `/snapshot` bundle has no single replacement. Read `GET
.../agents/{agent_id}/turns` for the conversation, `GET
.../interactions` for pending approvals and questions,
`task.list`/`task` for running tasks, and `GET .../prompts` for the queue. The historical snapshot shape (`as_of_seq`, `epoch`, `in_flight_turn`,
`pending_approvals`, `pending_questions`, `subagents`, oldest-first `messages`)
is kept in git history only; nothing on 2.6.0 emits it.

### Removed: the v2 session table (2.7.0)

`GET /api/v2/sessions` and `POST /api/v2/sessions:archive`/`:restore` are
plain HTTP 404s (verified live). Everything they served is on the v1 list:
`view=by_workspace` gives the grouped projection (group key `workspace_id`,
ISO timestamps, the same session object — see List above), the filters moved
to v1 spellings (`archived`, `has_prompt`, `activity`, `workspace_id`,
`fields=id,archived`), and batch archive/restore live at the v1 paths.

### Batch archive/restore — `POST /api/v1/sessions:archive` / `:restore`

Unchanged behaviour, v1 paths since 2.7.0. Body `{"ids":["session_…"]}` —
non-empty, ≤5000 unique ids. Only a body-validation failure fails the whole
request (`40001`); otherwise the response is per-item:

```json
{"code":0,"msg":"success",
 "data":{"results":[{"id":"session_…","ok":true}],"succeeded":1,"failed":0},
 "request_id":"…"}
```

An unknown id reports `40401` in its own item. The app archives one row at a
time and does not use these routes.


## Workspaces

### List — `GET /api/v1/workspaces`

Returns every workspace the server knows about (verified live 2026-07-30,
server `0.31.0`; re-verified unchanged on `0.31.1`, 2026-07-31). Requires the token.

```bash
curl -s -H "Authorization: Bearer <token>" http://127.0.0.1:58627/api/v1/workspaces
```

```json
{
  "code": 0, "msg": "success",
  "data": {
    "items": [
      {
        "id": "wd_ubuntu_ce4fda485303",
        "root": "/path/to",
        "name": "ubuntu",
        "created_at": "2026-07-08T05:03:06.127Z",
        "last_opened_at": "2026-07-23T03:24:59.583Z",
        "session_count": 83
      }
    ]
  },
  "request_id": "01KY6G58BMA06WSJC5C8YKTPA6"
}
```

- Items come back roughly recency-ordered but **clients must not rely on the
  server order** — sort by `last_opened_at` descending client-side.
- `name` may be empty (observed: a workspace with root `/`); clients should
  fall back to `root` for display.
- **2.7.0 (additive; verified live):** each item also carries `kind`
  (`"implicit"` here — a workspace derived from a cwd), `additional_dirs[]`
  and `created_at`; `session_count` is unchanged. `POST /api/v1/workspaces`
  and `PATCH .../{id}` exist in the same release (out of scope here).

### Git branches — `GET /api/v1/workspaces/{id}/git/branches`

**2.9.0** (verified on the bench, 2026-12-08). Says whether the workspace's
root is a git repository and lists its local branches. A repository:

```json
{"code":0,"msg":"success","data":{"is_repo":true,"head_branch":"main","dirty":false,"remotes":[],"branches":[{"name":"kimi/1208-c556","committed_at":"2026-12-08T00:42:47.000Z"},{"name":"main","committed_at":"2026-12-08T00:42:47.000Z"}]}}
```

A plain directory:

```json
{"code":0,"msg":"success","data":{"is_repo":false,"dirty":false,"remotes":[],"branches":[]}}
```

- A worktree session's branch (`kimi/<MMDD>-<hex>`) is listed like any other.
- Branches with a remote carry `remote_ref`, `remote` and `remote_source`
  (source-derived; the bench repository has no remote).
- The route takes a workspace id: a directory the server has no workspace
  for (no session was ever made there) cannot be asked. `GET
  /api/v1/workspaces` gives the ids.
- The app reads `is_repo`, `head_branch` and each branch's `name`.

### Trust — `GET|POST /api/v1/workspaces/{id}/trust`, `POST .../untrust`

**New in 0.31.1** (upstream "Workspace domain" work). `GET` reads the trust
state, `POST .../trust` marks trusted, `POST .../untrust` revokes; all answer
`{"trusted": true|false}` (verified live 2026-07-31 — a healthy workspace
reads `{"code":0,"data":{"trusted":false}}`; sessions run fine either way,
trust only gates project-level MCP config files). Error paths: unknown
workspace → `40410`; a workspace whose root no longer exists → `50001` whose
envelope **leaks a `stack` field** (the first route observed doing so; since
0.32.0 every Error2 domain-error envelope carries one — see Response
envelope).

### Removed: add a directory (before 2.6.3)

`POST /api/v1/workspaces/{id}/add-dir` was the 0.40.1 way to add an extra
root directory (`{"path", "persist"}` → `{project_root, config_path,
additional_dirs, persisted}`). It is a plain HTTP 404 on 2.7.2 and is absent
from the 2.6.3 source too — the route had already gone before the 2.6 line.
Extra roots now come from the workspace object's `additional_dirs[]` and the
`workspaces` config projection. The Android app never called the route.

## Messages (removed in 2.7.0)

`GET /api/v1/sessions/{id}/messages` and `GET .../messages/{message_id}` are
plain HTTP 404s (verified live on 2.7.0; commit `b9574579`). The flattened
main-agent history they served — newest-first, `role` filter, the
`session_media` rewrite and the message-id formats — has no replacement on
the wire: **the agent turns route is the only conversation read model**.
Read `GET /api/v1/sessions/{id}/agents/{agent_id}/turns` (Conversation →
Read turns) for history and the `turns`/`turn.*`/`item.*` frames for the live
stream. The historical message shapes are in this document's git history.

The user-facing text is projected into the turn's `user_message` item: the
server strips the bundled-skill instructions, hook output, file notices and
image-compression notes, and `attachments[]` / `skills[]` carry the
structured replacements. The old `metadata.origin.kind:"injection"` reminder
messages (interruption, permission mode, date change) are not projected as
their own items; client code that used to strip `<system-reminder>`
envelopes from message text has nothing left to strip on this route.


## Conversation

An agent's conversation is a list of **turns**; each turn holds an ordered list
of **items**. Everything the agent does to handle one input forms one turn: the
user input, replies, reasoning and tool calls are its items. Turns and items
are generated from the agent's persisted session records, so REST pages, the
`turns` frame and a reload after a server restart show the same turns with the
same ids. Only the running step and output a tool is still producing exist
solely in memory. All times are ISO 8601 strings.

This replaced the transcript protocol in 2.6.0. There is no op stream, no
`seq`, no `transcript_since` and no `transcript.reset`; a subscription sends a
`turns` page and then incremental `turn.*`/`item.*` frames (see WebSocket).

### Turns

| Field | Description |
| --- | --- |
| `turn_id` | Unique within the session and never reused (`t_…`). A turn opened after an undo gets a new id even when it reuses the `ordinal` |
| `ordinal` | Position in the agent's current history; determines order. Pass it as `before_ordinal` to read older turns |
| `kind` | `agent`: an ordinary turn. `system`: a turn between turns holding one `system` item (a compaction, completed or failed, or a fork boundary) |
| `status` | `running` / `ended` |
| `outcome` | Ended turns only: `completed` / `interrupted` / `failed` |
| `end_reason` | For `interrupted`: `user_cancelled` / `aborted`. For `failed`: `error` / `max_steps` / `filtered` / `blocked` |
| `error` | Failed turns only: `{code, message, name?, status_code?, request_id?, retryable?, provider_error_code?}`; `provider_error_code` (2.9.0) is the provider's own code |
| `retry` | Verified live on 2.8.1 through the e2e bench (2026-12-01, see the verification log). Running turns only, while a failed model request waits to retry: `{attempt, next_attempt, max_attempts, delay_ms, error:{name,message,status_code?}}`. Cleared when the next step starts, a step ends, or the turn ends |
| `continuation` | 2.8.0: `turn` (the loop opens another turn immediately, e.g. a steered prompt), `background` (a detached task/sub-agent still runs after this turn), `none` (the session goes idle). Optional on `turn.started`; set by `turn.ended` and stored on the ended turn. See the 2.8.0 drift block |
| `turn_number` | The engine's turn number; the file-history routes key on it. The first turn is `0` (verified live: 0, 1, 2…). Absent on `system` turns since 2.7.2 (it was `null` on 2.6.3) |
| `started_at`, `ended_at?`, `duration_ms?` | Timing |
| `usage` | Sum of the steps' usage: `{input_other, output, input_cache_read, input_cache_creation}` |
| `steps` | Ended steps, ordered by `index`: `{index, outcome, started_at, ended_at?, finish_reason?, usage?}`. `outcome` is `completed`/`interrupted`/`failed` |
| `items` | The turn's items (omitted from `turn.started`/`turn.ended`, which replace the header and keep items) |

### Items

Every item has `item_id`, `type`, `step_index`, `status` (`running`/`ended`),
`outcome` (`completed` unless noted), `created_at`, and optionally `debug`
(only with `KIMI_CODE_DEBUG=1`: the last item of an ended step carries
`{finish_reason?, usage?, timing?}`). For a tool call, `item_id` is the tool
call id.

| Type | Fields |
| --- | --- |
| `user_message` | `prompt_ids[]`, `placement` (`opener` / `steer`), `origin`, `text`, `attachments[]` (`{kind:"file"|"image", file_id, name, media_type?, size?, ordinal}`), `skills[]`, `metadata?`. `text` excludes bundled-skill instructions, hook output, file notices and image-compression notes |
| `assistant_message` | `text` |
| `reasoning` | `text`, `started_at`, `duration_ms?` (only after it ends). Hidden reasoning is never sent |
| `tool_call` | `name`, `stage` (`input` / `awaiting_approval` / `executing`), `input`, `input_text` (while `stage:"input"`), `output` (live while running; the result text after), `fields` (handler field snapshot), `media[]` (`{kind, file_id?, url?, media_type?}`), `error` (failed/interrupted result text; no `output` then), `note` (model-facing extra text), `task_id?`, `interaction_id?`, `agent_refs[]` (`{agent_id, role:"child"|"member", swarm_index?, task_id?}`), `display?` (`ExitPlanMode` plan review), `started_at`, `ended_at?` |
| `notification` | `notification_id`, `title`, `body`, `severity`, `notification_type`, `source`, `task_id`, `agent_id`, `output`, `answer?` |
| `system` | `kind:"compaction"` with `trigger` (`manual`/`auto`), `instruction?`, `tokens_before?`, `tokens_after?`, `compacted_count?`, `summary?`, and `error?` on a failed one; or `kind:"fork_boundary"` with `source` and `forked_from` |

A **failed compaction** (2.9.0, commit `e74f1428`; verified live) is a
`compaction` item with `outcome:"failed"` and an `error` object of the
turn-error shape (`code:"compaction.failed"`, `message`, `name?`,
`status_code?`, `request_id?`, `retryable?`, `provider_error_code?`); it
carries no counters and no `summary`, and its turn still reads
`outcome:"completed"`. A tool call's `error` is a string, a compaction's an
object. Frames in Compact → WebSocket sequence. The app shows it as a
"Context compaction failed" row ("Auto-compaction failed" when `trigger` is
not `manual`) with the error's `message`, and raises no "Context compacted"
snackbar for it.

`user_message.origin` is `{kind:"user"}`, `{kind:"skill",…}`,
`{kind:"plugin_command",…}`, `{kind:"cron",…}`, `{kind:"hook",…}`,
`{kind:"goal"}`, `{kind:"retry"}` or `{kind:"system"}`.

Verbatim `item.ended` for a user input (2.6.0):

```json
{"type":"item.ended","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"user_message","item_id":"msg_01M78KHX9K7JP8QRCESWT12R0S",
  "status":"ended","outcome":"completed","created_at":"2026-11-12T19:25:33.380Z",
  "prompt_ids":["msg_01M78KHX9K7JP8QRCESWT12R0S"],"placement":"opener",
  "origin":{"kind":"user"},"text":"Use the TodoList tool…","attachments":[],"skills":[]},
 "session_id":"session_…","agent_id":"main","event_created_at":"2026-11-12T19:25:33.38xZ"}
```

Verbatim finished tool call (TodoList; `display` and `input` trimmed):

```json
{"type":"item.ended","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"tool_call","item_id":"call_00_ET_JYvO9HUSkxqi7GtZCk3r0686",
  "step_index":2,"status":"ended","created_at":"2026-11-12T19:25:36.826Z",
  "name":"TodoList","input":{"todos":[{"status":"done","title":"Set up probe todos"}]},
  "display":{"kind":"todo_list","items":[{"title":"Set up probe todos","status":"done"}]},
  "started_at":"2026-11-12T19:25:36.826Z","outcome":"completed",
  "output":"Todo list updated.\nCurrent todo list:\n  [done] Set up probe todos",
  "ended_at":"2026-11-12T19:25:36.831Z"},
 "session_id":"session_…","agent_id":"main","event_created_at":"2026-11-12T19:25:36.833Z"}
```

While a tool call runs, the item changes in three shapes:

- `item.started` with `stage:"input"`, `input_text:""`, then `item.delta`
  chunks appending to `input_text` (`field:"input_text"`);
- `item.updated` with `set:{stage:"executing", input:{…}, display:{…},
  started_at:"…"}` once the arguments parse;
- `item.updated` with `set:{fields:{…}}` / `set:{task_id:…}` /
  `set:{agent_refs:[…]}` / `set:{interaction_id:…}` as those become known;
- `item.ended` with the final `input`, `output`/`error`, `display` and
  `outcome`.

A streaming reply starts with `item.started` (already carrying the first
text), continues with `item.delta` (`field:"text"`, or `field:"output"` for a
tool's live output), and ends with one `item.ended` carrying the persisted
text. Only the last block of a step is still streaming; earlier items do not
end early. Non-streamed items (`user_message`) only get `item.ended`. When a
steer or abort interrupts a stream, the partial item is withdrawn with
`item.removed` before the step's `turn.updated` (verified live on 2.6.3), so a
client that applied the deltas must drop that row. On the 2.8.1 bench
(2026-12-01) a steer instead ended the partial reply with `item.ended`
(`outcome:"completed"`, the text so far): handle both.

A tool's live output arrives as the process prints it: on the 2.8.1 bench
(2026-12-01) a Bash call that printed a line, then waited for a directory,
sent that line as an `item.delta` (`field:"output"`) while still
`stage:"executing"`, and the next one only once the directory appeared. The
chunks carry no offset and are appended in arrival order; `item.ended`
carries the whole result. The Android app keeps the last 8 KiB of the live
output per call and shows its last four lines in the running call's row.

### Read turns — `GET /api/v1/sessions/{id}/agents/{agent_id}/turns`

Returns one page of an agent's turns, oldest first, at most 1 MiB. Query
params: `before_ordinal` (only turns with a lower ordinal; the value need not
exist, e.g. after an undo) and `page_size` (1–200, default 50). The latest page
holds the running turn, if any, with its content so far.

```bash
curl -s -H "Authorization: Bearer <token>" \
  'http://127.0.0.1:58627/api/v1/sessions/<session>/agents/main/turns?page_size=2'
```

```json
{"code":0,"msg":"success",
 "data":{"turns":[
   {"turn_id":"t_13a3e579e524","ordinal":0,"kind":"agent","status":"ended",
    "turn_number":0,"started_at":"2026-11-12T19:25:20.887Z",
    "steps":[{"index":1,"outcome":"failed","started_at":"…","ended_at":"…","finish_reason":"error"}],
    "items":[{"type":"user_message","item_id":"msg_…","status":"ended",
              "outcome":"completed","created_at":"…","prompt_ids":["msg_…"],
              "placement":"opener","origin":{"kind":"user"},"text":"…",
              "attachments":[],"skills":[]}],
    "outcome":"failed","end_reason":"error",
    "error":{"code":"provider.auth_error","message":"…","name":"APIStatusError",
             "status_code":403,"retryable":false},
    "ended_at":"…","duration_ms":1076,"continuation":"none"}],
  "has_more":false},
 "request_id":"…"}
```

Reading a finished sub-agent's turns loads it; an unknown agent answers
`40401` (session or agent not found) in an HTTP 200 envelope, e.g.
`{"code":40401,"msg":"agent not found: agent-nope","data":null}`. There is no
flattened history route on 2.7.0 (`/messages` is gone — see Messages above):
the turns route is the only conversation read, per agent and per turn.

The `turns` frame sent after a `subscribe` is this route's latest page with a
fixed page size of 10 turns (`CONVERSATION_PAGE_TURNS`; verified live, see the
verification log). The server's web client never reads the latest page over
REST: it calls this route only to load the page before the first turn it holds
(`before_ordinal` = that turn's `ordinal`, `page_size` 20), prepends it and
takes its `has_more`, and drops the page when a `turns` frame arrived while it
was in flight. The Android app does the same (`ChatRepository.loadOlderTurns`).

### Live conversation frames

| Frame | Content | Client rule |
| --- | --- | --- |
| `turns` | `turns[]`, `has_more` | Replace the local conversation for that agent. Sent on every (re)subscribe and whenever the session is closed and reopened |
| `turn.started`, `turn.ended` | `turn` without `items` | Replace the local turn header, keep its items. `turn.ended` repeats when an ended turn is corrected |
| `turn.updated` | `turn_id`, `step` (once per ended step) or `retry` | Write `step` into `steps` by `index`; replace/clear `retry` |
| `item.started`, `item.ended` | `turn_id`, full `item` | Replace the item by `item_id`, or append it to the turn |
| `item.updated` | `turn_id`, `item_id`, `set` | Merge `set` shallowly into the item |
| `item.delta` | `turn_id`, `item_id`, `field`, `delta` | Append `delta` to `text`, `input_text` or `output` |
| `item.removed` | `turn_id`, `item_id` | Remove the item (verified live 2.6.3: a steer removed the interrupted step's partial streamed reply before `turn.updated`) |
| `turns.removed` | `turn_ids[]` | Remove the turns (undo, context clear); ascending ordinal order |
| `turns.failed` | `code`, `msg` | The conversation could not be loaded; the agent stays subscribed (2.8.1 bench: a `subscribe` naming an agent the session does not have answered `code:0`, then `task.list` and `turns.failed` with `code:40401`, `msg:"agent not found: <id>"`) |
| `notice` | `level`, `title`, `detail?`, `code?` | A live warning/error, not part of a turn (e.g. `compaction.cancelled`; a model error that is not retried, after its `turn.ended`) |

The frames may repeat content the `turns` page already holds; applying them as
replacements keeps the result correct.

**2.8.0:** `turn.ended` may carry `continuation` (`turn`/`background`/`none`).
It is the server's own answer to "is the agent really done?": `turn` means a
queued/steered turn starts next, `background` means detached work is still
running, and only `none` means the session is going idle. Live captures: a
`sleep` turn that a steered prompt followed ended `continuation:"turn"` (and
the next `turn.started` followed immediately); a turn that launched a
background sub-agent ended `continuation:"background"` with the session frame
at `activity:"background"`, `last_turn_outcome:"completed"`; the background
completion then arrived as a new turn ending `continuation:"none"`. The Android
chat stays working (Stop, the activity line) while its last turn runs or ended
`continuation:"turn"`; after `background` the composer goes idle and the jobs
pill shows the detached work.

## Context inspection

**New in 2.8.0** (commits `638fd94b` and `ca71dc29`; verified live). Three
read-only routes describe what fills an agent's context window — the data
behind the web/desktop context-usage view. They take `agent_id` as an optional
query param (default `main`), never a body, and are served from the agent's
current projected request: system prompt, tool definitions and the message
list, not persisted history.

### Summary — `GET /api/v1/sessions/{id}/context/summary`

```bash
curl -s -H "Authorization: Bearer <token>" \
  'http://127.0.0.1:58627/api/v1/sessions/<session>/context/summary'
```

```json
{"code":0,"msg":"success","data":{
  "session_id":"session_d112f970-…","agent_id":"main",
  "captured_at":1795634844383,"model":"deepseek/deepseek-v4-flash",
  "tokens":{"used":23053,"max":1000000},
  "groups":[{"role":"system","count":1,"tokens":7451},
            {"role":"definition","count":32,"tokens":14419},
            {"role":"user","count":4,"tokens":120},
            {"role":"reminder","count":3,"tokens":221},
            {"role":"assistant","count":8,"tokens":514},
            {"role":"tool","count":8,"tokens":326}]},
 "request_id":"…"}
```

`tokens.used` is the measured context count when the engine has one,
otherwise a scaled estimate; `max` is the model's window and may be absent.
`groups` are the non-empty roles: `system`, `definition` (one per tool),
`user`, `reminder` (a system-injected reminder such as `date_change` or
`permission_mode`), `assistant`, `tool`, and `compaction` for a summary
message. `captured_at` is epoch milliseconds. The groups come in that
fixed role order, not by size.

The Android app reads the summary (main agent, no `agent_id`) each time the
composer's context ring opens its dialog, and lists the groups with
`tokens > 0`, largest first, with their share of `tokens.used`. It uses neither
`items` route.

### Items — `GET /api/v1/sessions/{id}/context/items`

Query: optional `agent_id`, repeated `role=…`, `offset` (≥ 0), `limit` (1–500,
default 100). `role` filters the non-tool items; adding `role=definition`
also puts the tool definitions into `items`. Answer:

```json
{"code":0,"msg":"success","data":{
  "summary":{…as above…},
  "tools":[{"id":"tool-0","role":"definition","name":"Agent",
            "preview":"Launch a subagent to handle a task…",
            "tokens":1180,"has_media":false}],
  "items":[{"id":"system","role":"system",
            "preview":"You are Kimi Code CLI, an interactive general AI agent…",
            "tokens":7451,"has_media":false},
           {"id":"message-0","role":"user","sequence":1,
            "preview":"Use the TodoList tool to plan exactly two steps…",
            "tokens":30,"has_media":false}],
  "total":34,"has_more":true},
 "request_id":"…"}
```

An item is `{id, role, segment?, name?, sequence?, preview, tokens,
has_media}`; `segment` is `thinking`/`reply`/`tool_call` for a split
assistant message, `name` is the tool name for `definition`/`tool_call` rows
and the reminder variant for `reminder`, `sequence` is the 1-based message
index (absent for the system/tool rows), and `preview` is capped at 240
characters.

### Item detail — `GET /api/v1/sessions/{id}/context/items/{item_id}`

Ids are `system`, `tool-<n>` and
`message-<index>[-part-<n>|-call-<n>]`. Answers the same item without
`preview`, plus `parts[]` and `raw`:

```json
{"code":0,"msg":"success","data":{
  "id":"message-0","role":"user","sequence":1,"tokens":30,"has_media":false,
  "parts":[{"kind":"text","text":"Use the TodoList tool to plan exactly two steps…"}],
  "raw":{"role":"user","content":[{"type":"text","text":"…"}],
         "attributes":{"promptId":"msg_…","origin":{"kind":"user"},
                       "createdAt":"…","userMessageId":"msg_…"}}},
 "request_id":"…"}
```

`parts[].kind` is `text`, `think`, `definition`, `function` or `media`;
encoded media payloads are redacted to `[encoded media · N chars]` and the
`media` part carries the redacted object. `raw` is the engine message/tool
object (media redacted); for `system` it is the system-prompt string. An
unknown item answers **`40403`**
(`"Context item not found: bogus"`, verified live); an unknown session answers
`40401` (source-derived — the route resolves the session first). `tool-0`'s
detail carries the tool's `{name, description, parameters}` object as
`parts[0].data` and `raw`.

## Search

### Global message search — `POST /api/v1/search`

New in 0.31.0 (verified live 2026-07-30; re-verified 2026-08-05 on 0.33.0 —
two-page token walk, same-generation replay, tampered/foreign-fingerprint
token rejections). Global full-text search over user
messages, assistant replies and session titles, across all sessions.

**2.5.0: the global search index is off by default** (commit `be89803b`;
verified live 2026-11-04). Every call now answers
`{"code":50001,"msg":"global search is disabled; set [database] global_search = true or KIMI_CODE_GLOBAL_SEARCH=1 to enable it","data":null,…}`
with a `stack`, before any query validation. The request/response shapes below
apply only when the operator enables the index.

Request body (all fields optional except `query`):

- `query` (required) — the search text.
- `mode` — `terms` (default) | `literal`.
- `op` — `AND` | `OR` (how multiple terms combine).
- `container` — `{session_id, agent_id?}`: scope the search to one session
  (and optionally one agent). **Only `container.session_id` filters** —
  unknown top-level fields are silently ignored.
- `role` — `user` | `assistant` | `title`.
- `start_time` / `end_time` — epoch-ms bounds on the hit time.
- `sort` — `score` (default) | `time_desc` | `time_asc`.
- `page_size` — 1–50.
- `page_token` — continue from a previous response.

Response `data`:

- `items[]` — `{session_id, workspace_id, session_title, agent_id, role,
  snippet, time, turn?, step_id?, score}`. `agent_id` is `"main"`, a sub-agent
  id, or `""` for title hits; `role` is `user` | `assistant` | `title`;
  `time` is epoch ms; `turn` is 0-based and absent on title hits; `step_id`
  appears on assistant hits; `score` is a float (0 in `literal` mode).
- `has_more`, `page_token?` — the token is opaque base64 and present only
  when `has_more` is true. Since 0.33.0 it is a **v2 keyset cursor** pinned
  to an index generation (decodes to `{"v":2,"f":"<query fingerprint>",
  "g":<generation>,"b":[<score>,<time>,<key>]}`); legacy v1 offset tokens
  (`{"f":…,"s":…}`) are still accepted for a transition window, and responses
  always issue v2 tokens back. Treat it as opaque either way. Replaying a
  token within the same generation works (verified live); a token from an
  older generation is rejected (source-derived — the documented signal to
  restart the search); a tampered token answers HTTP 200 with
  `{"code":40001,"msg":"pageToken is malformed"}` (an Error2
  `GlobalSearchError` — it carries a `stack` string, unlike Zod-validation
  `40001`s; verified live), and a token whose query fingerprint doesn't
  match the request answers `40001 "pageToken does not match the query
  conditions; query conditions must not change mid-pagination"`.
- `incomplete?` — present when the result set was truncated; one of
  `"candidate_cap"` | `"postings_budget"` | `"deadline"` (the last two are
  new in 0.33.0, source-derived — no truncated search occurred live).
- `index_state` — `{state ("building"|"ready"|"readonly"), indexed_sessions,
  total_sessions, documents}`; since 0.33.0 it can also carry **`stale:
  true`** (the served page comes from an index generation known to be
  behind — observed live during a rebuild, absent otherwise) and
  **`degraded: "<error>"`** (the last background refresh failed; never
  observed, source-derived).
- `source` — `"index"` for global searches, `"live"` for container-scoped
  single-session scans.
- **0.43.1 (behavioral, commit `1336be38`; verified live 2026-09-15):**
  indexed hits are verified against their session sources at query time —
  results whose source session no longer exists are filtered out. Verified
  with a unique token planted in two sessions: after one was `:delete`d,
  the global search returned only the live session's user/assistant hits
  across two index refresh cycles, and a container-scoped search on the
  deleted session answered `code:0` with zero items. Before the fix,
  indexed hits from deleted sessions could linger until the index rebuilt.
  Shapes unchanged.

Verbatim `data` meta (items elided, verified 2026-08-05 on 0.33.0 — the
index was mid-rebuild, hence `stale:true`):

```json
{"has_more": true, "page_token": "eyJ2IjoyLCJmIjoiU0R1ZlRzcHVzNzJxX056dSIsImciOjEsImIiOlsxLjQz…",
 "index_state": {"state": "ready", "indexed_sessions": 291, "total_sessions": 291,
                 "documents": 6313, "stale": true},
 "source": "index"}
```

Validation: an empty query answers HTTP 200 with
`{"code":40001,"msg":"query: Too small: expected string to have >=1 characters","data":null,...,"details":[{"path":"query","message":"..."}]}`
(the usual envelope-plus-`details` validation shape).

## Files (attachments)

File upload backs message attachments: upload the bytes first, then reference
the returned `file_id` in a prompt's `content` items (see Prompts below).
**0.39.1:** prompts may alternatively attach **server-local absolute paths**
directly (no upload) — see Prompts; the upload flow below is unchanged. The
endpoints and the prompt-side rewriting were verified live on 0.29.0
(2026-07-24, session `attach-spike`) and re-verified on 0.31.0 (2026-07-30:
upload/download/`Range` 206/delete of a text file, plus a `file` attachment
prompt — the ACK echo and history carried the `Attached file "…"` notice
byte-for-byte, em dash included, and the bytes materialized under
`<sessionDir>/attachments/`); only the video rewrite and the
unsupported-image-format fallback remain source-derived (see caveats below).

### Upload — `POST /api/v1/files`

`multipart/form-data`, one file per request. Fields: `file` (binary, required),
`name` (optional display-name override), `expires_in_sec` (optional TTL).

```bash
curl -s -X POST http://127.0.0.1:58627/api/v1/files \
  -H "Authorization: Bearer <token>" \
  -F "file=@attach-check.txt" -F "name=attach-check.txt"
```

```json
{"code": 0, "msg": "success",
 "data": {"id": "f_e49777a6-…", "name": "attach-check.txt",
          "media_type": "text/plain", "size": 27,
          "created_at": "2026-07-24T11:56:55.720Z"},
 "request_id": "01KY9ZRNGF3Y5EA7V12YY8D7GX"}
```

- File ids are `f_` + ULID/UUID. Any MIME type is accepted. **There is no
  upload size cap anymore** — the 50 MiB limit was removed upstream ("remove
  the 50 MiB upload size cap and stream uploads to disk") and uploads stream
  to disk; the 413 / envelope-`41301` "upload too large" error no longer
  occurs on this route (the code survives for session export only). Verified
  live on 0.31.0 (2026-07-30) with a 55 MiB binary — HTTP 200 with the exact
  `size`:

```json
{"code":0,"msg":"success","data":{"id":"f_d3528325-75f6-482e-aaac-14c127488913","name":"big-55m.bin","media_type":"application/octet-stream","size":57671680,"created_at":"2026-07-30T19:28:29.936Z"},"request_id":"01KYT7ZTETCPH10NV0NHB0068N"}
```

- When `expires_in_sec` is sent, the FileMeta response adds an **`expires_at`**
  ISO timestamp; the field is absent otherwise.
- The returned `media_type` is **sniffed from the bytes**; the `name` field and
  file extension are ignored. On 0.29.0 the sniffer recognizes images and text
  but not video: even a valid ffmpeg-generated mp4 and a WebM upload come back
  as `application/octet-stream` (verified 2026-07-24), which makes the video
  prompt path unreachable via upload in this version (see Prompts).
  **0.42.0 (verified live 2026-09-09): BMP is likewise unrecognized** — a
  1×1 BMP upload comes back `application/octet-stream`, so the HEIC/HEIF/BMP
  acceptance the engine gained for Kimi models (upstream `80480c01`) is
  **not reachable through the upload flow** (an `image` part referencing such
  an upload is rejected `40001` "not an image", exactly like the video case).
- The server advertises this as `capabilities.file_upload: true` in
  `GET /api/v1/meta`.

### Download — `GET /api/v1/files/{file_id}`

Binary stream; supports `Range` (`accept-ranges: bytes` verified).
`content-disposition: inline` for image/video/audio, `attachment` otherwise.

### Delete — `DELETE /api/v1/files/{file_id}`

Response: `{"code":0,"msg":"success","data":{"deleted":true},…}` (verified).

### Session media — `GET /api/v1/sessions/{id}/media/{file_id}`

**New in 0.37.2** (commit `d833a1a8`; verified live 2026-08-18). Serves the
Session-owned canonical copy of prompt media (images/videos) referenced by a
`session_media` content source. Same binary semantics as the file download:
`Range` supported (`206`, `accept-ranges: bytes`), `content-disposition` inline
for image/video/audio. Errors return **HTTP 404** (not the usual HTTP-200
envelope): unknown session → `40401` "session not found", unknown file →
**`40407`** "file not found" (**0.40.1 drift** — `40406` up to 0.39.1;
verified live 2026-09-02. The legacy `GET /api/v1/files/{id}` route moved
the same way — **correction, verified live 2026-09-17 on 2.0.0:** a deleted
file answers **HTTP 404** with body `{"code":40407,"msg":"file not found"}`
on BOTH routes (the legacy files route and the media route alike); the route
source is identical at tags 0.43.1 and 2.0.0, so this was already true on
0.43.1 — this doc's earlier "HTTP-200 envelope" claim for the legacy route
was wrong. `40406` survives for unknown **tasks** only). For media uploaded through `POST /api/v1/files` the
`file_id` is the same `f_…` id, so the legacy `GET /api/v1/files/{id}` still
serves it (verified live: both returned the same 70 bytes for a 1×1 png); the
session-media route is the canonical path and the only one that works for media
that never passed through the daemon upload store.

### Turn file history

Two routes serve per-turn file snapshots (0.41.0; live). Both now take
**`turn_number`**, the conversation turn's engine number (see Conversation →
Turns), not the old `turn_id`: on 2.6.0 `?turn_id=20` answers `40001`
`"turn_number: Invalid input"` while `?turn_number=20` answers `code:0`
(verified live; commit `961b90f9` added `turn_number`, `13590cde` dropped the
alias).

- `GET /api/v1/sessions/{id}/file-history/changes?turn_number=N` →
  `{"changes":[{"path","status":"added"|"modified"|"deleted","additions",
  "deletions","binary"?,"oversize"?}],"recorded":<bool>}`. A turn with nothing
  recorded (or not retained) answers `{"changes":[],"recorded":false}`; a
  `recorded:false` page may be partial.
- `GET /api/v1/sessions/{id}/file-history/content?turn_number=N&path=<p>
  [&phase="start"|"end"]` → `{"content":{"version":<n>,"content"?,"binary"?}
  | null}`. `phase` defaults to `start`; a file the turn did not change returns
  its start content for `phase=end`. A null `content` means the file did not
  exist at that phase (or was too large / its stored copy was cleaned up).

Errors: `40001` missing/invalid `turn_number` (or a missing `path`), `40401`
unknown session. The app sends the `turn_number` of the newest main turn that
has one ("Files changed" skips a trailing system turn).

Verified on 2.8.1 through the end-to-end bench (2026-12-02): a turn, a manual
compaction, then a turn that wrote a file gave the turns ordinal 0 /
`turn_number` 0, ordinal 1 / system (no `turn_number`), ordinal 2 /
`turn_number` 1; `changes?turn_number=1` listed the file (`recorded:true`) and
`changes?turn_number=2` answered `{"changes":[],"recorded":false}`. A system
turn does not advance the engine's turn number.

Re-verified live on 2.6.3 with a turn that wrote a new file
(`fs-probe-263.txt`): `changes?turn_number=18` answered
`{"changes":[{"path":"fs-probe-263.txt","status":"added","additions":1,
"deletions":0}],"recorded":true}`, the preceding turn answered
`{"changes":[],"recorded":false}`, and `content` read
`{"version":1}` for `phase=start` (the file did not exist) and
`{"version":2,"content":"hello 263"}` for `phase=end`; a missing `phase`
behaved like `start`. `?turn_id=18` answered `40001`
`"turn_number: Invalid input"` with a `details` array and no `stack`.

## Prompts

### Queue snapshot — `GET /api/v1/sessions/{id}/prompts`

Returns the main agent's prompt queue:
`{"active": <prompt>|null, "queued": [<prompt>…]}`. A prompt object is
`{prompt_id, user_message_id, status, content, created_at, metadata?}` with
`status` `running`/`queued`/`blocked`/`failed`. `active` is the running
prompt, `queued` the waiting ones in order. A prompt that has ended
(completed/aborted) is no longer in this view. Verbatim mid-turn:

```json
{"code":0,"msg":"success","data":{
  "active":{"prompt_id":"msg_…","user_message_id":"msg_…","status":"running",
            "content":[{"type":"text","text":"Run this bash command: sleep 25."}],
            "created_at":"…"},
  "queued":[{"prompt_id":"msg_…","user_message_id":"msg_…","status":"queued",
             "content":[{"type":"text","text":"Reply with exactly: steered-ok"}],
             "created_at":"…"}]},"request_id":"…"}
```

Queue changes are not pushed over the WebSocket; read again when a client
needs the current queue.

### Send — `POST /api/v1/sessions/{id}/prompts`

```bash
curl -s -X POST http://127.0.0.1:58627/api/v1/sessions/<session>/prompts \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -d '{"content":[{"type":"text","text":"Run exactly this one command, then reply done: echo doc-verify-0290"}],
       "model":"kimi-code/k3","permission_mode":"manual"}'
```

```json
{"code":0,"msg":"success","data":{
  "prompt_id":"msg_01KY6G6B4A1EM8X8XRA02KJ3ZR",
  "user_message_id":"msg_01KY6G6B4A1EM8X8XRA02KJ3ZR",
  "status":"running",
  "content":[{"type":"text","text":"Run exactly this one command, then reply done: echo doc-verify-0290"}],
  "created_at":"2026-07-23T03:27:03.306Z"},
 "request_id":"01KY6G6B2FE6494T12W5FR7Q2E"}
```

- The server handles a submission in this order: validate media references,
  apply the overrides to the target agent (`model`, `thinking`,
  `permission_mode`, `swarm_mode`, `disabled_tools`), then open a turn or
  queue the prompt. Overrides persist after the prompt. `permission_mode`
  changes only the target agent; `plan_mode`, `goal_objective` and
  `goal_control` are accepted but not applied on this route (use the profile
  route).
- The verdict is `status:"running"` when the turn starts immediately, and
  `status:"queued"` when the agent is busy, the queue is non-empty, or an
  undo/compaction/fork is in progress. A prompt that fails before starting a
  turn answers `blocked` (a hook rejected it) or `failed`.
- `prompt_id` equals `user_message_id` — the ULID `msg_...` id of the user
  message when the client did not choose one.
- **`prompt_id` makes the submission idempotent (2.6.0).** Resend the same
  request with the same id after a timeout: the server returns the first
  result without submitting again, waits for an in-flight first request, and
  answers `40927` ("prompt_id '…' is already used by a different request") if
  the same id arrives with a different body. The fingerprint covers the
  endpoint plus the full body (field order does not matter). `/prompts`,
  `/steer` and skill activation share one table per session, kept in memory
  (256 records, oldest ended evicted; cleared on restart or session delete).
  Verified live on 2.6.0 and again on 2.6.3: an identical resend returned the
  same `prompt_id` and `created_at`; a changed body answered `40927`. Requests
  without `prompt_id` have no idempotency protection. The fingerprint is
  `{route, body}` (`route` `prompts` or `steer`), so a resend must take the same
  route. A submission that fails before its prompt is enqueued (a validation
  error, an unknown session) forgets its record: resending the id submits again.
  An empty `prompt_id` answers `40001`. (2.8.1 source, `beginPromptAttempt`.)
- **The app sends a `prompt_id` with every prompt** (`msg_` + 32 hex digits, the
  shape the web client generates) and builds each send once
  (`PromptRequest`: text, attachments, route): the composer's Retry posts it unchanged, so a send whose answer
  was lost is not run twice. OkHttp itself re-sends a POST whose connection
  was cut after the request went out (seen on the bench: four re-sends for one
  tap); the id makes those safe too. `40927` is shown without a Retry and the
  next send gets a new id.
- `content` is a typed union. For user prompts the client may send:
  - `{"type":"text","text":"…"}`
  - `{"type":"image","source":{"kind":"file","file_id":"f_…"}}` (also `video`)
  - `{"type":"file","file_id":"f_…","name":"…","media_type":"…","size":123}`
  - `source` kinds: `url` (`{url,id?}`), `base64` (`{media_type,data}`),
    `file` (`{file_id}`), `session_media` (`{file_id}`).
  The server validates that the upload's sniffed media type matches the part
  kind and rejects a mismatch with `40001` before the prompt runs.
- The server rewrites attachment parts before enqueueing. A `file` part becomes
  a text notice:
  `Attached file "<name>" (<mime>, <size> bytes): <abs path> — open it with
  the Read tool`. An uploaded image projects to
  `{"type":"image","source":{"kind":"session_media","file_id":"f_…"},"name":"one.png"}`
  on both the ACK echo and the turn's `user_message.attachments[]` (0.37.2/
  0.42.0; `/messages` is gone in 2.7.0). Fetch the bytes
  with `GET /api/v1/sessions/{id}/media/{file_id}`. Large images are
  compressed and gain a `<system>Image compressed…</system>` text part.
- Optional body fields: `agent_id`, `prompt_id`, `model`, `thinking`,
  `permission_mode`, `swarm_mode`, `metadata`, `disabled_tools`, `skills`
  (bundled skill activations; out of scope here). **2.9.0's schema marks
  `model`, `thinking`, `permission_mode`, `swarm_mode` (and `plan_mode`, goal
  fields) deprecated**: they still apply, but the settings belong to `POST
  …/profile`. The web client's composer and the app send only `prompt_id` and
  `content` (the web client adds `metadata`, `skills`).
  `thinking` is a plain effort string (`"low"`/`"high"`/`"max"`, plus `off`).
  An unknown effort answers `50001` with the supported list; an object shape
  answers `40001`; a model without `support_efforts` accepts an effort and
  degrades it to thinking-on. A `model` alias the config does not have answers
  `40001`, `msg:"Model \"<alias>\" is not configured in config.toml."`
  (verified live on 2.8.1).
- `metadata` is an arbitrary client JSON object, echoed on the ACK and
  attached to the user message.
- The server is asynchronous: the HTTP response only acknowledges the prompt;
  results arrive over the WebSocket.
- **Per-prompt actions.** `POST .../prompts/{prompt_id}:abort` aborts that
  running prompt (equivalent to `:cancel`, the 2.7.0 name) or withdraws a
  queued one (no turn, no frame); a missing/ended prompt answers `40402`. `POST
  .../prompts/{prompt_id}:steer` steers one queued prompt. Both use the
  `{prompt_id}:{action}` tail route; an unknown action answers `40001`.
  Verified live: aborting the running prompt returned `{aborted:true}` and the
  turn ended `interrupted`/`user_cancelled`. On 2.6.3 a prompt queued behind a
  running `sleep` was withdrawn the same way: `{aborted:true}`, the queue
  snapshot dropped it, and a second call answered `40402` (`prompt … not
  found`). A queued withdrawal sends no WebSocket frame. Re-verified on 2.8.1
  (bench, 2026-12-02): `{}` and an empty body both work, every answer is HTTP
  200 with the code in the envelope, the prompt behind the withdrawn one moves
  up in the snapshot, and the model never receives the withdrawn prompt.
- **The app** withdraws a queued prompt from its bubble's menu (Cancel) with
  `{}`, drops the bubble on `{aborted:true}`, and reads `40402` as "no longer
  queued" (it started or was withdrawn elsewhere): the bubble goes without an
  error. It offers no Cancel on a running prompt: Stop (`:cancel`) ends a turn.
  The web client calls this route only for its current prompt.
- **Prompt entities are gone.** The transcript's `prompt.upsert` and
  `prompts[]` arrays do not exist on 2.6.0. A prompt's fate is visible from
  the conversation: its `user_message` item carries the `prompt_id` in
  `prompt_ids`, and the turn's `outcome` says how it ended. The queue snapshot
  above is the only REST prompt list.

## Steer

Steering injects a message into the running turn. Two shapes are live on
2.6.0:

- **Direct — `POST /api/v1/sessions/{id}/steer`**: one request carries the
  same body as a prompt submission. On a busy session it queues and steers the
  message; on an idle one it behaves exactly like the prompt POST.
- **Queue-then-steer — `POST .../prompts` + `POST .../prompts:steer`**: post
  the prompt as usual (`"status":"queued"` while busy), then steer the
  returned `prompt_id` into the active turn.

**2.6.0 execution model (verified live, three probes):** a steer applied while
a step is active interrupts that step — its `turn.updated` carries
`outcome:"interrupted"`, `finish_reason:"interrupted"` — ends the turn
`completed`, and the steered text opens the **next turn** as a
`user_message` with `placement:"opener"`. This holds for a steer during
streaming text, during a running tool call (the steer waits for the tool), and
for a queued prompt steered by id. The wire schema still allows an in-turn
merge (`placement:"steer"`, several steering inputs merged into one
`user_message` with all their `prompt_ids`); no such item was observed on
2.6.0, so clients must handle both placements.

The turn does not restart. There is no `prompt.steered`/`turn.steer`/
`context.spliced`: the steered input is the next turn's opener item, and the
previous turn's `turn.ended` is the boundary.

### Steer message content — `POST /api/v1/sessions/{id}/steer`

Body: the prompt-submission schema — `content` (the same typed part union,
attachments included), `agent_id`, `prompt_id`, `skills`, `model`, `thinking`,
`permission_mode`, `swarm_mode`, `metadata`, `disabled_tools`. Success data is
the prompt ACK shape.

```bash
curl -s -X POST http://127.0.0.1:58627/api/v1/sessions/<session>/steer \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -d '{"content":[{"type":"text","text":"Stop and reply with exactly: direct-steer"}],
       "model":"deepseek/deepseek-v4-flash"}'
```

```json
{"code":0,"msg":"success",
 "data":{"prompt_id":"msg_01M78KVEJGKHCWPE8SMFS7W93X",
         "user_message_id":"msg_01M78KVEJGKHCWPE8SMFS7W93X","status":"running",
         "content":[{"type":"text","text":"Stop and reply with exactly: direct-steer"}],
         "created_at":"2026-11-12T19:30:45.979Z"},
 "request_id":"01M78KVEJFZ3SZ9SNYKY7NXRK5"}
```

- The setting fields are deprecated as on `POST …/prompts`; the app sends
  only `prompt_id` and `content`.
- On an **idle** session the call starts a normal turn, exactly like
  `POST .../prompts`.
- On a **busy** session the server answers only once the steer lands
  (`await handle.launched`, 2.8.1 source): at once during streamed text, whose
  step it interrupts, but only when the tool ends during a running tool call
  (verified on the 2.8.1 bench, 2026-12-02: the request stayed open for the
  whole gated command). The ACK then says `status:"running"`.
- Errors: empty or missing `content` → `40001`; unknown session → `40401`;
  the rest match the prompt POST (`40927`, `40407`, `40931`/`40932`).
- Live mid-stream capture (prompt A streaming its essay, direct steer B
  posted): A's step ends `interrupted` (`finish_reason:"interrupted"`), A's
  turn ends `completed`, B's `item.ended` opens the next turn with
  `placement:"opener"`. A queued steer while a `sleep` tool ran waited for the
  tool and opened the next turn the same way.
- **The app** steers through this route only (the composer's Steer, while the
  main agent works), with the `PromptRequest` a Send would post, so a Retry
  reposts the same body to `/steer` and the server answers it as a repeat
  (verified on the bench: four dropped answers, one steer for the model). The
  call reads with a 10-minute timeout instead of the client's 30 s, as a steer
  behind a long tool is answered only when the tool ends. The steer shows at
  once as an echo marked waiting and leaves the composer (Steer stays disabled
  until it settles); the conversation carrying its `prompt_id` settles it as
  sent, even before the answer, whose failure is then ignored. A failure before
  that removes the echo and puts the text back. The app does not use
  `prompts:steer`.

### Steer queued prompts — `POST /api/v1/sessions/{id}/prompts:steer`

Body: `{"prompt_ids": ["<prompt id>", ...]}` — at least one id.

```bash
curl -s -X POST http://127.0.0.1:58627/api/v1/sessions/<session>/prompts:steer \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -d '{"prompt_ids":["msg_01KY6GCAQF1655KB27NSFBGWZ2"]}'
```

```json
{"code":0,"msg":"success",
 "data":{"steered":true,"prompt_ids":["msg_01KY6GCAQF1655KB27NSFBGWZ2"]},
 "request_id":"01KY6GCAT25KYEJKXA3XMM50H6"}
```

- Available only while the main agent has a running turn; without one it
  answers `40402` (`"no active prompt to steer into"`).
- Several ids are validated as a whole: any id not in the queue, or repeated,
  fails the request with `40402` and nothing is steered.
- Empty `prompt_ids` → `40001`
  (`"prompt_ids: Too small: expected array to have >=1 items"`).
- The single form is `POST .../prompts/{prompt_id}:steer`, with the same
  result (`prompt_ids:[prompt_id]`).

## Cancel

### Cancel the running turn — `POST /api/v1/sessions/{id}:cancel`

**2.7.0 replaced `:abort` with `:cancel`** (commit `b9574579`; both paths
verified live). `POST .../:abort` now answers `40001 "unsupported action:
<session>:abort"` through the `{tail}` catch-all. Body
`{agent_id?, include_background?}` — both optional; `{}` targets the main
agent. It answers `{"cancelled":true|false}`: `false` when there was nothing
to stop (an idle or cold session), so the call is safe to retry. Only the
turn's `turn.ended` proves it stopped.

```bash
curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/<session>:cancel' \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' -d '{}'
# {"code":0,"msg":"success","data":{"cancelled":true},"request_id":"01M7TMM41WF18QBTPRCD36N0Z1"}
```

**Sequence (verified live on 2.7.2):** the active step's `turn.updated`
carries `outcome:"interrupted"`, `finish_reason:"interrupted"`; `turn.ended`
reports `outcome:"interrupted"`, `end_reason:"user_cancelled"`; the session's
`{"type":"session","change":"updated"}` global frame goes to
`activity:"idle"` with `last_turn_outcome:"interrupted"`; the `agent` frame
goes idle. A pending approval is resolved `cancelled`; a tool call cut short
ends `outcome:"interrupted"` with an `error` such as
`"Aborted before command started"`; a killed shell task sends a `task` frame
`status:"ended"`, `outcome:"killed"`. The interruption reminder is injected
into the agent's context (no dedicated frame).

`include_background:true` also stops every **detached** task of the targeted
agents (main's or the named `agent_id`'s), so one call stops the turn and the
background sub-agents it left running. On a session with no running turn it
answers `{"cancelled":true}` and ends the detached tasks `killed` (2.8.1
bench, 2026-12-01). The app's Stop button posts `{}` and treats
`cancelled:false` as success; it does no local teardown and waits for the
turn's end. It does not send `include_background`: the server's web client
never does, and the app stops background jobs from its jobs sheet with
`task.stop`.

The app stops one swarm member with `{"agent_id":"<member agent id>"}` (the
member's `agent_refs[].agent_id`, its task's `child_agent_id`): its task ends
`killed`, its model request is aborted and the swarm carries on with the
other members. It keeps the member's Stop disabled until that ended `task`
frame arrives; `cancelled:false` (the member had already ended) re-enables it.

Stop while an approval is pending (2.8.1 bench, 2026-12-02): the interaction
ends (the app's card closes) and the command never runs — the next model
request carries the call's result as
`"…ERROR: Tool execution failed.…Aborted before command started"`.

Stopping a turn does not clear the queue: queued user prompts and uninserted
steering stay and start after the stopped turn; queued skill activations are
cancelled. `POST .../prompts/{prompt_id}:abort` withdraws one queued prompt
(no turn, no frame) or stops the running one; that route is unchanged.


## Compact

Compacting summarizes a session's history to free context window (the wire
equivalent of the TUI's `/compact`). Verified live on 2.6.0 (2026-11-12),
including both bodies and both `40910`s.

### Compact a session — `POST /api/v1/sessions/{id}:compact`

Body: `{}` or `{"instruction": "..."}` (sending a truly empty body with
`Content-Type: application/json` still fails with the Fastify parser error
`50001`). The endpoint is fire-and-forget: it ACKs in milliseconds with an
empty data object and the compaction runs in the background.

```bash
curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/<session>:compact' \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' -d '{}'
# {"code":0,"msg":"success","data":{},"request_id":"01KYRRVG0A03KKCRD4K27R2E73"}

curl -s -X POST 'http://127.0.0.1:58627/api/v1/sessions/<session>:compact' \
  -H "Authorization: Bearer <token>" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -d '{"instruction":"Keep the echoed marker string verbatim in the summary."}'
# {"code":0,"msg":"success","data":{},"request_id":"01KYRS33HGG01FKRGKM3GXNXG8"}
```

`instruction` is a free-text hint for the summarizer; it is echoed on the
resulting `system` item (not on a separate start frame). A manual compaction
while another compaction is running answers `40910` (commit `881e61b4`; also
when a turn is running, prompts are queued, or another history operation holds
the session).

### WebSocket sequence (2.6.0)

Compaction is a **`system` turn** with one `system` item. Captured live on
2.6.0 with `{"instruction":"Keep only the drift probe facts."}` (payloads
trimmed):

```json
{"type":"agent","session_id":"session_…","agent_id":"main","event_created_at":"…",
 "status":"idle","compacting":true,"model":"deepseek/deepseek-v4-flash",
 "thinking":"max","permission_mode":"auto","plan_mode":false,"swarm_mode":false,
 "tower_mode":false}
{"type":"turn.started","turn":{"turn_id":"t_e9fd8aee32b9","ordinal":17,
 "kind":"system","status":"ended","started_at":"…","steps":[],
 "outcome":"completed","ended_at":"…","duration_ms":0}, …}
{"type":"item.ended","turn_id":"t_e9fd8aee32b9",
 "item":{"type":"system","kind":"compaction","item_id":"t_e9fd8aee32b9#0",
  "status":"ended","outcome":"completed","created_at":"…",
  "trigger":"manual","instruction":"Keep only the drift probe facts.",
  "summary":"This session has been a series of drift/steering probes…",
  "tokens_before":25744,"tokens_after":24922,"compacted_count":54}, …}
{"type":"turn.ended","turn":{"turn_id":"t_e9fd8aee32b9", …}, …}
{"type":"agent","…","status":"idle","compacting":false, …}
```

- During the run `compacting:true` rides the main agent's `agent` frame; it
  returns to `false` at the end. The session's `activity` stays `idle` for
  the whole compaction (no turn is active), so `compacting` on the `agent`
  frame is the only live "compaction in progress" signal.
- The result item has no `result` object: its fields sit directly on the item
  (`summary`, `tokens_before`, `tokens_after`, `compacted_count`,
  `instruction?`, `trigger`). There is no `kept_user_message_count` and no
  `context.spliced` frame on 2.6.x. **2.7.2:** the system turn omits
  `turn_number` entirely (2.6.3 sent `null`) — treat an absent key as null.
- **Counters are optional in practice (2.6.3).** The first `{}` compaction of
  this run returned a `system` item with `trigger` and `summary` only: no
  `tokens_before`, no `tokens_after`, no `compacted_count`. The next
  `{"instruction":…}` compaction on the same session carried all three
  (`24419`, `23825`, `23`). The system turn's header carries
  `turn_number:null` and arrives with `status:"ended"` and
  `outcome:"completed"` already set. **2.7.2:** both compactions of the run
  carried all three counters (`22395`/`23134`/`10` and `23282`/`23293`/`4`),
  and the header omitted `turn_number`.
- A cancelled compaction leaves nothing in the conversation and pushes a
  `notice` frame with `code:"compaction.cancelled"`. **A failed one (2.9.0,
  commit `e74f1428`) is kept as a system turn** whose `compaction` item reads
  `outcome:"failed"` with an `error` object; the server ends that turn, then
  sends the same `compaction.cancelled` warning and an error notice with
  `code:"compaction.failed"` (notice examples in WebSocket → Session frames).
  The item is in the turns page afterwards too. Verbatim from the 2.9.0 bench
  (2026-12-04), after `:compact {}` whose summary request answered HTTP 400
  (not retried):

  ```json
  {"type":"turn.started","turn":{"turn_id":"t_8f3002365b3c","ordinal":1,"kind":"system","status":"ended","started_at":"2026-12-04T04:38:14.336Z","steps":[],"outcome":"completed","ended_at":"2026-12-04T04:38:14.336Z","duration_ms":0},"session_id":"session_57ec…","agent_id":"main"}
  {"type":"item.ended","turn_id":"t_8f3002365b3c","item":{"type":"system","kind":"compaction","item_id":"t_8f3002365b3c#0","status":"ended","outcome":"failed","created_at":"2026-12-04T04:38:14.336Z","trigger":"manual","error":{"code":"compaction.failed","message":"APIStatusError: testkit error 400","name":"Error2","status_code":400,"retryable":false}},"session_id":"session_57ec…","agent_id":"main"}
  {"type":"turn.ended","turn":{"turn_id":"t_8f3002365b3c","ordinal":1,"kind":"system","status":"ended","outcome":"completed",…}}
  {"type":"notice","level":"warning","title":"Context compaction did not finish","code":"compaction.cancelled",…}
  {"type":"notice","level":"error","title":"APIStatusError: testkit error 400","code":"compaction.failed","detail":"{…}",…}
  ```

  No `compaction.started`/`.completed`/`.failed` events exist.
- **No HTTP route cancels a compaction.** `POST :cancel` during a compaction
  (its model request held, 2.8.1 bench, 2026-12-02) answered
  `{"cancelled":false}` and the compaction completed once the request was let
  go. The server cancels a compaction only from its own TUI or when the agent
  is removed. The app does not offer to stop one.
- **The counters persist (2.8.1 bench, 2026-12-02).** The system item read back
  from a later `turns` frame and from `GET .../agents/main/turns` carried the
  same `summary`, `tokens_before`, `tokens_after` and `compacted_count` as the
  live `item.ended`.
- A compaction that completes in the middle of a running turn is placed inside
  that turn as a system turn; an idle-session compaction is a turn of its own.

### Effect on history

The compaction **replaces the conversation context** but does not delete
persisted history: the earlier turns remain readable from
`GET .../agents/{agent_id}/turns` and the summary rides the `system` turn's
compaction item (and the agent's next context window). The model context is
reduced to the kept user messages plus the summary; the conversation read
model keeps every turn and appends the system turn. There is no `role`
filter any more — pages are per-agent turns.

### Errors

- Empty/fresh session:
  `{"code":40910,"msg":"No messages to compact in current history.","data":null,...}`
  (verified live).
- Turn running:
  `{"code":40910,"msg":"Cannot compact while a turn is active. Wait for it to finish, then retry.","data":null,...}`
  (verified live).
- Another compaction running, prompts queued, or a history operation in
  progress: the same `40910` family.
- Unknown session: `40401`.
- Wrong `instruction` type (`{"instruction":123}`): `40001` with a `details`
  array.

## Session rating

### Rate a session — `POST /api/v1/sessions/{id}/rating`

**New in 2.3.0** (commit `ce0834a8` — the CLI/web feedback-survey rules
shared with the server; verified live 2026-10-22). Pure REST, no WS events.
The body is a discriminated union on `op`:

- `{"op":"evaluate","turn_id":"<turn>"}` — asks whether a survey should
  appear; answers `{"appearance":{"id","survey":"session"|"long_context"}|null}`.
  Only the latest completed (non-running) main-agent turn can be rated.
- `{"op":"shown","appearance_id":"…"}` — mark the survey shown.
- `{"op":"respond","appearance_id":"…","response":"bad"|"fine"|"good"|"dismissed"}`
- `{"op":"abandon","appearance_id":"…"}`

The three non-evaluate ops answer `data: null` on success; a malformed body
fails `40001`-family (`validation.failed`). Verified live: four `evaluate`
probes on one session (turn ids `t4`, `t5`, `4`, `5`) all answered
`{"code":0,"msg":"success","data":{"appearance":null}}` — no survey was
due, and an unknown or non-latest turn id is **not** an error. The related
config key `disable_feedback_survey` is accepted by the config GET/PATCH
schemas and absent from the GET projection when unset (see Models). The
Android app has no rating surface and no ticket — the surveys are Kimi's
product feedback channel, surfaced by the TUI/web only.

## Interactions

Approvals and questions are the session's two pending-interaction kinds. They
share one live WebSocket frame and one REST response route; the
`event.approval.*` / `event.question.*` families and the `/approvals` +
`/questions` routes are gone (2.4.0). **2.6.0 delivers the frame on a
`subscribe` subscription and re-sends every pending interaction right after
the subscribe `response`** (verified live). **2.7.0 adds a read of the pending
set — `GET /api/v1/sessions/{id}/interactions`** (commit `84439d5f`), the
`interactions_list` capability — and folds global pushes into the flat
`session` events. Frame, response route and outcomes are unchanged.

### Pending list — `GET /api/v1/sessions/{id}/interactions`

Returns the still-pending interactions of every agent of the session:

```json
{"code":0,"msg":"success","data":{"items":[
  {"interaction_id":"question_2767104b-8d81-4cb9-8e62-acb68dcaca3f",
   "session_id":"session_3303d5c5-…","agent_id":"main",
   "created_at":"2026-11-19T19:27:12.181Z",
   "tool_call_id":"call_00_ET_rrUEiZfoSWjEmM2byUfE6884",
   "kind":"question",
   "request":{"questions":[{"id":"q_0","question":"Coffee or tea?",
     "options":[{"id":"opt_0_0","label":"Coffee","description":"Opt for coffee."},
                {"id":"opt_0_1","label":"Tea","description":"Opt for tea."}],
     "header":"Drink","allow_other":true}]}}]},
 "request_id":"01M7TMFH…"}
```

Each item is the `pending` interaction's request plus ids — no `status`,
`outcome` or `response`. Ended interactions are not listed. The list is a
snapshot; the frames remain the live truth. This is the natural cold seed for
a client's approval/question queues, but the server's web client (2.8.1) does
not call it: it seeds from the frames that follow the subscribe `response`,
and so does the app.

### The `interaction` frame

Approvals and questions from every agent in the session, sub-agents included,
arrive as the flat `interaction` frame. It has no `payload` wrapper and is
never journaled or replayed. Fields:

| Field | Type | Description |
| --- | --- | --- |
| `type` | string | `"interaction"` |
| `session_id` | string | Session id |
| `agent_id` | string | The asking agent: `"main"` or a sub-agent id |
| `event_created_at` | string | When this frame was produced, ISO 8601 |
| `interaction_id` | string | `approval_<uuid>` or `question_<uuid>`; the id the response route takes |
| `status` | string | `pending` / `ended` |
| `outcome` | string | Only on `ended`: `approved`/`rejected`/`cancelled` (approval) or `answered`/`dismissed`/`cancelled` (question) |
| `ended_at` | string | Only on `ended` |
| `tool_call_id` | string | The waiting tool call's id; its `tool_call` item carries the same `interaction_id` |
| `kind` | string | `approval` / `question` |
| `request` | object | Approval: `{tool_name, action, tool_input_display?, expires_at}`. Question: `{questions[]}` |
| `response` | object | On `ended`: approval `{decision, scope?, feedback?, selected_label?}` (always); question `{answers, method?}` only when `answered` |

Verbatim pending approval (manual Bash, 2026-11-12):

```json
{"type":"interaction","session_id":"session_05fbe3cc-3299-4b6b-a68a-3027e987dda7",
 "agent_id":"main","event_created_at":"2026-11-12T19:27:31.118Z",
 "interaction_id":"approval_77ebb2f6-e4b4-4d86-9ecf-7b97e73ea96b","status":"pending",
 "tool_call_id":"call_00_BlBndJikxLcwoR6orTBQ4720","kind":"approval",
 "request":{"tool_name":"Bash","action":"Running: rm -rf /path/to/project/approval-probe-2",
            "tool_input_display":{"kind":"command","command":"rm -rf /path/to/project/approval-probe-2",
                                  "cwd":"/path/to/project","language":"bash"},
            "expires_at":"2026-11-13T19:27:31.116Z"}}
```

The same interaction after `{"kind":"approval","decision":"approved"}`:

```json
{"type":"interaction","session_id":"session_…","agent_id":"main",
 "event_created_at":"2026-11-12T19:27:58.993Z",
 "interaction_id":"approval_77ebb2f6-e4b4-4d86-9ecf-7b97e73ea96b","status":"ended",
 "outcome":"approved","ended_at":"2026-11-12T19:27:58.993Z",
 "tool_call_id":"call_00_BlBndJikxLcwoR6orTBQ4720","kind":"approval",
 "request":{…},"response":{"decision":"approved"}}
```

Verbatim pending question (manual `AskUserQuestion`, 2026-11-12):

```json
{"type":"interaction","session_id":"session_…","agent_id":"main",
 "event_created_at":"2026-11-12T19:26:47.855Z",
 "interaction_id":"question_0fd0bd1a-ba69-41d8-b4e5-63152a4644c3","status":"pending",
 "tool_call_id":"call_00_nU5PVmlYEBBSS5j7UxFS1406","kind":"question",
 "request":{"questions":[{"id":"q_0","question":"Do you prefer cake or pie?",
                          "options":[{"id":"opt_0_0","label":"Cake","description":"Cake over pie."},
                                     {"id":"opt_0_1","label":"Pie","description":"Pie over cake."}],
                          "header":"Dessert","allow_other":true}]}}
```

After `{"kind":"question","answers":{"q_0":{"kind":"single","option_id":"opt_0_0"}}}`:

```json
{"type":"interaction","session_id":"session_…","agent_id":"main",
 "event_created_at":"2026-11-12T19:27:08.823Z",
 "interaction_id":"question_0fd0bd1a-ba69-41d8-b4e5-63152a4644c3","status":"ended",
 "outcome":"answered","ended_at":"2026-11-12T19:27:08.823Z",
 "tool_call_id":"call_00_nU5PVmlYEBBSS5j7UxFS1406","kind":"question",
 "request":{…},"response":{"answers":{"Do you prefer cake or pie?":"Cake"}}}
```

The live 2.7.2 capture of an option pick flattened to the option label
(`{"Coffee or tea?":"Coffee"}`); a 2.7.0 capture read `opt_0_0` instead. The
value is informational — the client knows what it picked.

Notes:

- **Pending re-send after subscribe.** After an accepted `subscribe`, every
  still-pending interaction of the session (every agent's, whatever
  `agent_ids` names) is sent to that connection as an `interaction` frame,
  right after the `response` and before any other frame. There is no reset
  snapshot and no end-of-batch marker: the frames are the only seed, and a
  second `subscribe` for the same session re-sends them all. Dedupe by
  `interaction_id`; a resolved interaction is never re-sent. An interaction
  answered while the client had no connection gets no `ended` frame on the
  next one: it is simply not re-sent. The app (`SessionSocket`) therefore
  ends the batch at the first frame after the `response` that is not an
  `interaction` and then closes every card the batch did not name; it never
  empties its queues in between, so a card that stays pending does not
  flicker and a question keeps its drafts. A first subscribe is followed by
  `task.list` at once; a `subscribe` that adds no agent is followed by
  nothing (bench, 2026-12-02), so its batch ends with the next frame of any
  kind, at the latest the 10 s `ping`. The app remembers the last 256 ended
  ids so that a late `pending` frame cannot bring a closed card back.
- **Ended frames reach every subscriber.** Close the card on the `ended`
  frame, not on the REST response.
- **Retention.** The server remembers ended interactions for 60 s, at most 256
  of them; answering one after that answers `40404`. Clients treat `40404` and
  `40902` as "the interaction has ended".
- **Abort semantics.** Aborting a turn with a pending approval ends it with
  `outcome:"cancelled"` and `response:{"decision":"cancelled"}`; a question
  cut short by a stop ends `cancelled` (the live frame's question path was
  observed as `dismissed` on older versions; both are terminal).
- An approval's `expires_at` is `event_created_at` + 24 h;
  `tool_input_display` is the same discriminated object tool calls carry —
  `kind:"command"`, or `kind:"plan_review"` with `{plan, path, options?, review?}`
  for `ExitPlanMode`.
- The old `permission.approval.requested` / `.resolved` duplicates are gone on
  2.6.0.

### Respond — `POST /api/v1/sessions/{id}/interactions/{interaction_id}`

One route for both kinds; the body's `kind` must match the interaction's kind.

With `kind:"approval"`:

| Parameter | Type | Description |
| --- | --- | --- |
| `decision` | string | **Required.** `approved` / `rejected` / `cancelled` |
| `scope` | string | With `approved`, `session` remembers the rule for the session |
| `feedback` | string | Free-form feedback handed to the agent |
| `selected_label` | string | The chosen label when the request offered labeled choices (plan review) |

With `kind:"question"`, send exactly one of `answers` and `dismissed`:

| Parameter | Type | Description |
| --- | --- | --- |
| `answers` | object | Map of question item id (`q_0`, …) to an answer object |
| `dismissed` | `true` | Dismiss without answering |
| `method` | string | `enter` / `space` / `number_key` / `click` |

Each answer is discriminated by `kind`: `single` (`option_id`), `multi`
(`option_ids`, at least 1), `other` (`text`), `multi_with_other`
(`option_ids`, `other_text`), `skipped`.

Success is the standard envelope with `data:{outcome, ended_at}`:

```json
{"code":0,"msg":"success","data":{"outcome":"answered","ended_at":"2026-11-12T19:27:08.824Z"},"request_id":"01M78KMTG85S1H9KKEHED3YHMP"}
```

Errors (standard envelope):

```json
{"code":40902,"msg":"interaction question_… has ended","data":null,"request_id":"…"}
{"code":40404,"msg":"interaction question_… not found","data":null,"request_id":"…"}
{"code":40001,"msg":"kind: Invalid input","data":null,"request_id":"…","details":[{"path":"kind","message":"Invalid input"}]}
```

- `40401`: unknown session; `40404`: no interaction with that id in the
  session; `40902`: the interaction already ended; `40001`: validation failure
  or a `kind` mismatch.

**Session scope and feedback** (2.8.1, bench). `scope:"session"` with
`approved` stores the call's own approval rule for the rest of the session;
later calls matching it run with no `interaction` at all. The rule is the
tool's: `Bash` stores the literal command (`Bash(<command>)`), so only the
identical command passes — `echo ran-$((40 + 2))` allowed for the session let
the same command through in the same turn and in a later one, while
`echo ran-$((40 +2))`, `echo ran-$((1 + 2))`, `touch`, `mkdir` and `rm` each
asked again. In the server's source, file tools store the literal path and
most other tools the tool name (not probed). The web client's "Approve for
session" sends exactly `{decision:"approved", scope:"session"}`.

`feedback` on a rejection reaches the model in the call's result:

```text
<system>ERROR: Tool execution failed.</system>
Tool "Bash" was not run because the user rejected the approval request. Reason: Use printf instead
```

Without `feedback` the result ends at `…the approval request.`. The web
client sends a trimmed message and omits the field when it is empty. The app
offers "Allow for this session" and "Deny with message…" on every approval
card except a plan review's.

### Approval flow, end to end

A prompt submitted with `permission_mode:"manual"` that needs a tool (2.6.0):

```
item.started        tool_call "Bash", stage "input"
item.updated        set {stage:"executing", display:{…}}
item.updated        set {interaction_id:"approval_…"}   (pending)
interaction         status "pending", kind "approval"
task                kind "other"? (no shell task yet)
session/updated     activity "turn", pending_interaction "approval"
-- POST interactions/{id} {"kind":"approval","decision":"approved"} --
interaction         status "ended", outcome "approved", response {decision:"approved"}
item.updated        set {stage:"executing"} / the call resumes
item.ended          tool_call outcome "completed", output, interaction_id
session/updated     pending_interaction "none"
```

`tool_call_id` is the provider's tool-call id and is only the conversation
row's id; every REST action keys on `interaction_id`. Posting a previously
used `approval_<uuid>` answers `40902`; posting an unknown id `40404`. A
rejected decision ends the same way with `outcome:"rejected"`; the tool does
not run.

**2.8.0: statically read-only Bash commands skip the interaction** (commit
`c0e9faf0`; observed live). With `permission_mode:"manual"`, a Bash call the
server classifies as read-only (`echo drift-280` was probed) executed
immediately — no `interaction` frame, no `interaction_id` on the tool item.
A mutating command (`rm -rf …`) still produced the usual pending approval.
Clients must treat "manual mode" as "approvals are required for the calls the
server decides are risky", not "every tool call waits".

### Question flow, end to end

```
item.started        tool_call "AskUserQuestion", stage "input"
item.updated        set {input:{questions:[…]}, display/task fields}
item.updated        set {interaction_id:"question_…"}
interaction         status "pending", kind "question", request.questions[]
task                kind "other", description = question text (background questions only)
-- POST interactions/{id} {"kind":"question","answers":{…}} --
interaction         status "ended", outcome "answered", response {answers:{"<question text>":"<flattened>"}}
item.ended          tool_call outcome "completed", output {"answers":{…}}
turn continues
```

Flattening: `single` → option label; `other` → raw text; `multi` → selected
labels joined with `", "`; `multi_with_other` → labels then free text, same
join; `skipped` → item omitted. The `ended` frame's `response.answers` uses
the **question text** as the key. Option ids are not validated against the
item's options (a bogus id flattens verbatim), so clients must validate their
own selections. **2.8.1 re-observed:** the lookup is keyed by the answer map's
key matching the question item's `id` (`q_0`). An answers map keyed by the
question text still answers `outcome:"answered"` but its value flattens to the
raw `option_id` (`{"Coffee or tea?":"opt_0_0"}`) — this is the 2.7.0 capture
the 2.7.2 revision called an anomaly. Send item ids. A `multi` answer with an empty `option_ids` array fails
`40001` and leaves the interaction pending. A dismissal posts
`{"kind":"question","dismissed":true}` and produces `outcome:"dismissed"`;
the `response` is omitted.

**Multi-select rule:** each question item carries an optional
`multi_select` boolean; absence means `false`. The server echoes the model's
input verbatim when it passes the field explicitly, so both `true` and `false`
forms occur; decoders must accept both.

**Auto-mode caveat:** a session running `auto` permission mode gets a
model-facing reminder not to call `AskUserQuestion` at all. Switch the session
to `manual` to exercise the flow (verified live on 2.6.0).

### Pending state on REST

There is no per-session pending list route: `GET .../approvals` and
`GET .../questions` are plain HTTP 404s (a POST to those words hits the
session `:{action}` catch-all and answers `40001 "unsupported action: …"`).
Pending interactions are read from:

- the `interaction` frames sent after a subscribe;
- the conversation: a waiting tool call's `tool_call` item carries
  `interaction_id` and `stage:"awaiting_approval"`; `GET
  .../agents/{agent_id}/turns` returns it with the running turn;
- the REST snapshot `GET .../interactions` (2.7.0);
- the session object: `pending_interaction:"approval"|"question"` and
  `activity:"turn"` while it waits (a background question shows
  `activity:"background"`).

### Plan review approvals

`ExitPlanMode` asks for approval with a plan body. Verbatim
`tool_input_display` (live 2026-10-28, still the shape on 2.6.0):

```json
{"kind":"plan_review",
 "plan":"# Add README.md with \"hello\"\n\n## Context\n\n…",
 "path":"/path/to/session/agents/main/plans/plan.md"}
```

The tool-call item's `display` carries `{kind:"plan_review", plan, path?,
options:[{label, description}], review:{state, selected_option?, feedback?}}`
(2.6.0). `action` reads "Presenting plan and exiting plan mode". Answer
`approved` (with optional `selected_label`) or `rejected`. Every plan waits for
this review: the agent cannot enter plan mode itself and `auto` does not
approve plans silently. `tool_input_display` can be absent; fall back to
`action`.

### Background questions (`background: true`)

A background `AskUserQuestion` call does not die with its turn:

- The question surfaces as an `interaction` frame with
  `pending_interaction:"question"`, then the turn can end **without**
  resolving it. The session reads `activity:"background"` with
  `pending_interaction:"question"`.
- The question is a task of the main agent: a `task` frame with
  `kind:"other"`, `detached:true`, and `description` = the question text
  (verified live: `task_id:"askuserquestion-…"`). Answering ends it with the
  ordinary `task` ended frame; a later turn carries the answer (a
  `notification` item).

## Todos

**2.5.0: the todo list is a first-class WS frame** (commit `011b1d41`;
verified live 2026-11-04). Every connection subscribed to an agent receives
`{"type":"todo","session_id":"…","agent_id":"main","event_created_at":"…",
"items":[{"title":"…","status":"in_progress"}]}` when it starts receiving
that agent and on every change, **including undo and cold restore**; the
frame replaces the client's list wholesale. Captured live (a three-step
prompt drove the list):

```json
{"type":"todo","session_id":"session_…","agent_id":"main","event_created_at":"2026-11-04T19:34:17.194Z","items":[{"title":"List files","status":"in_progress"},{"title":"Read a file","status":"pending"},{"title":"Reply done","status":"pending"}]}
```

`items` is always the full list; `[]` clears the widget. The `todo` frame is
the authoritative read — deriving from `TodoList` tool calls is the old
2.4.x rule and misses undo/restore. The `TodoList` tool contract itself is
unchanged and still visible as a `tool_call` item in the conversation (the
tool-call history is authoritative for what the model asked at a point in
time).

### The `TodoList` tool (unchanged)

The derivation-era text below is kept as history, and the tool contract is
still what the conversation renders:

- **Tool name:** `TodoList` (upstream `TODO_LIST_TOOL_NAME`). It appears as a
  `tool_call` item (`"name":"TodoList"`, `input.todos`, and a
  `display:{"kind":"todo_list","items":[…]}` object).
- **Input schema:** `{"todos": [{"title": string, "status": "pending" |
  "in_progress" | "done"}]}`. Every *write* carries the **full** list.
- **Write vs read:** a call *without* the `todos` key is a read-only query.
  The list is unchanged; skip it and keep looking back. An empty `todos`
  array clears the list.
- **Result prose:** a write result starts `Todo list updated.` followed by
  `Current todo list:` and may end with the next-step nudge. A read-only query
  carries `input:{}` and its result starts `Current todo list:` (re-verified
  live on 2.6.0: `input:{}` → `"Current todo list:\n  [done] …"`, with the
  same `display:{"kind":"todo_list","items":[…]}`). The app ignores this prose;
  the `todo` frame is authoritative.
- **Derivation rule:** scan the messages backwards for the newest `TodoList`
  call whose input carries a `todos` array — that is the current state.
- **Not on this wire:** upstream also persists the list as
  `tools.update_store` records (key `todo`) and a transcript-level
  `TranscriptTodo` entity (`todo.upsert`); the `todo` frame above is the only
  observable read model.
- **Web-client tolerance (FYI):** `latestTodos.ts` also maps `completed` →
  `done` and falls back to a `content` field for the title, for Claude-style
  `TodoWrite` compatibility. This server's `TodoList` tool emits only the
  schema above; the Android app does not replicate those fallbacks.

The Android app does not derive the list: the widget is the
`todo` frame's, and the row function (`ConversationRows`) hides `TodoList`
tool calls in favour of that summary widget.

## Tools

### Tool catalog — `GET /api/v1/tools`

Lists the agent's tools. Undocumented upstream until now; verified
live on 0.31.0 (2026-07-30) and again on 0.31.1 (2026-07-31), 0.33.0
(2026-08-05), 0.34.0 (2026-08-06), 0.38.0 (2026-08-20) and 0.39.0
(2026-08-27). Response
`data.tools[]` builtin entries carry only
`{name, description, source: "builtin", active: <bool>, input_schema: null}` —
**input schemas are not exposed** (so tool-parameter drift, e.g. the
`TaskOutput` `block`/`timeout` removal, is not observable here). `active`
reflects the resolving session's live tool state (both values observed on
0.38.0). 27 builtin
tools observed on 0.38.0 and again on 0.39.0: Agent, AgentSwarm,
AskUserQuestion, Bash, CreateGoal,
CronCreate/Delete/List, Edit, EnterPlanMode, ExitPlanMode, FetchURL, GetGoal,
Glob, Grep, Read, select_tools, SetGoalBudget, Skill, TaskList,
TaskOutput, TaskStop, TodoList, UpdateGoal, WaitFor, WebSearch, Write.
**The count is
session-state-dependent:** on 0.34.0 fresh never-prompted sessions reported 26
(no `ReadMediaFile`) — the catalog is resolved from the live agent's state.
**2.5.0 (verified live 2026-11-04): 36 entries — 27 builtins plus the same 9
MCP tools** (`ReadMediaFile` is back, `select_tools` present, `NotifyUser`
still gated off).

**0.39.0: the catalog also lists MCP tools** (the unified MCP management
plane, commit `d723cc47`; verified live 2026-08-27): this server reports 36
entries — the 27 builtins plus 9 MCP tools from its two configured servers.
MCP entries carry `source: "mcp"` and an extra **`mcp_server_id`** field
(`{"name":"mcp__kiln__get_batch_status","description":"…","input_schema":null,"source":"mcp","active":true,"mcp_server_id":"kiln"}`).
The total count is now server-config-dependent on top of
session-state-dependent. **0.42.0 (verified live 2026-09-09): 37 entries —
28 builtins plus the same 9 MCP tools.** The 28th builtin is
**`ReadMediaFile`, back in the catalog** on this server (it was withheld
from non-multimodal models on 0.38.0); the new **`NotifyUser` tool is NOT
advertised** — it is gated behind the `notify_user` experimental flag
(`false` here, commit `f6a9c39e`). **2.0.0 (verified live 2026-09-17): 38
entries on an initialized agent — the same 28 builtins plus 10 MCP tools
(tavily gained `tavily_feedback`, now 6; kiln has 4) — and 37 on a fresh
never-prompted session (27 builtins + the same 10 MCP).** **2.1.1 (verified
live 2026-09-24): back to 37 entries on an initialized agent and 36 on a
fresh one — the same 28/27 builtins, 9 MCP tools (tavily lost
`tavily_feedback`, back to 5; kiln 4).** **2.2.0 (verified live
2026-10-14): 36 entries on an initialized agent — 27 builtins + the same 9
MCP tools — `ReadMediaFile` is out of the catalog again** (the catalog is
resolved from the live agent's model/state; treat the builtin count as
server/model-state-dependent, exactly like the 0.38.0 episode). `NotifyUser`
still gated off (`notify_user: false`). Content drift from
this server's MCP config, not wire-shape drift; the builtin set is
unchanged. **2.3.0 (verified live 2026-10-22): 37 entries on an
initialized agent — 28 builtins + the same 9 MCP tools (tavily 5, kiln
4)** — `ReadMediaFile` is back in the catalog again (same
model/state-dependent swing as the 0.38.0/2.0.0 episodes); `NotifyUser`
still gated off. Also re-observed this run: the 0.31.1
liveness caveat below still holds verbatim — right after session create,
before any prompt ran, the catalog answered `{"tools":[]}`; it resolved to
the 37 entries only once a session had run a turn. **2.3.3 (verified live
2026-10-28): back to 36 entries on an initialized agent: 27 builtins plus
the same 9 MCP tools, `ReadMediaFile` absent again.** `NotifyUser` is still
gated off. **2.4.0 (verified live 2026-10-28) and 2.4.1 (verified live
2026-10-30): 35 entries — 26 builtins + the same 9 MCP tools; the builtin
list no longer contains `EnterPlanMode` (plan mode became user-only), and
`ReadMediaFile` stays absent.** **2.5.0 (verified live 2026-11-04) and 2.5.1
(verified live 2026-11-05): 36 entries — 27 builtins + 9 MCP; the builtin
set includes `ReadMediaFile`** (the count stays model/session-state
dependent — keep treating it as live state). The app reads tool names and
`source`, so the swing is invisible to it. The MCP management plane is out of
this document's scope, but its list route's shape changed in 2.7.0: **verified
live on 2.7.2** `GET /api/v1/mcp/servers` returns `data` as a **bare array** of
`{name, config:{transport, url, headers?}, source:"global"|…, origin,
mutable}` — no `{servers:[…]}`, and no `id`/`status`/`tool_count` fields. The
0.39.0 `POST /api/v1/mcp/servers/{id}:restart` route is gone; 2.7.2 registers
`GET /mcp/servers/{name}`, `POST /mcp/servers`, `PATCH|DELETE
/mcp/servers/{name}` and the `mcp/servers::test`/`::inspect` actions. The app
reads no MCP route.

**2.8.1 (verified live 2026-11-26): with `?session_id=<id>` the catalog
resolved 32 entries — 27 builtins + 5 MCP tools (tavily; the kiln MCP server
published no tools in this run).** The bare route answered
`{"tools":[]}` because the most recent session was cold — the caveat below
still holds.

**Liveness caveat (verified 2026-07-31, again 2026-08-27 on 0.39.0):** the
route resolves the catalog from
a live session's agent (the `session_id` query param, else the most recent
session). When NO session is live — e.g. right after a server restart, before
any session is opened — it answers `{"code":0,"data":{"tools":[]}}`, not an
error. The 0.31.1 Agent/AgentSwarm schema change (the `model` parameter is
stripped while the secondary-model experiment is off) is therefore both
invisible here and irrelevant to clients of this endpoint.

```bash
curl -s -H "Authorization: Bearer <token>" http://127.0.0.1:58627/api/v1/tools
```

### Lookup tool output text (Glob / Grep / WebSearch / FetchURL)

The `tool.result` `output` text shapes the app's rich rows parse (tickets
122/123). Not wire protocol — tool-generated prose from agent-core, like the
Bash `Command failed with exit code: N` trailer; verified 2026-09-01 against
the bundled tool source of the running 0.39.1 server binary
(`packages/agent-core/src/tools/builtin/fs/glob.ts`, `…/web/fetch-url.ts`,
`…/web/web-search.ts`; Grep: `packages/agent-core-v2/src/agent/tools/os/grep/grepTool.ts`
— the live backend is v2 per `/api/v1/meta`; the bundle's v1
`agent-core/src/tools/builtin/file/grep.ts` twin differs only in shorter
notice wordings, called out below), not a live capture.

**Glob** — one path per line (relative to the search root when under the
workspace, absolute otherwise). Optional head notices precede the paths, in
order: `Glob timed out after {N}s; partial results returned.`,
`[stdout truncated at {N} bytes; results may be incomplete \n use a more
specific pattern]` (two lines), a traversal warning (`Glob completed with
warnings; some directories could not be read[: {stderr}]`), and — when matches
exceed the 100 cap — the truncation marker, verbatim:

```
[Truncated at 100 matches 
 use a more specific pattern]
Only the first 100 matches are returned.
```

(the marker's own line break: trailing space after `matches`, leading space
before `use`). Optional foot lines follow the paths: `Filtered {N} sensitive
file(s).` and — only when exactly 100 matches WITHOUT truncation — `Found 100
matches`. No-match outputs: `No matches found`, `No non-sensitive matches found
({N} sensitive file(s) filtered).`. Errors (`is_error`): `{root} is not a
directory`, `{root} does not exist`, `Glob failed[: {stderr}]`, `Glob aborted`.

**Grep** — the tool runs `rg` with `--null` and reformats the NUL-separated
records into plain text lines (`[...headerLines, body, ...messages]`, empty
parts dropped, joined by `\n`). Per `output_mode` (default
`files_with_matches`):

- `content` (with `-n`, the default): match lines `path:NN:text`, context
  lines (`-A`/`-B`/`-C`) `path-NN-text`, `--` separator lines between
  non-contiguous ranges (leading/trailing/doubled separators normalized
  away). With `-n: false` both kinds render `path:text` (no numbers). Paths
  are relativized under the workspace.
- `files_with_matches`: one bare path per line, most-recently-modified first.
- `count_matches`: a head summary line `Found {N} total occurrences across
  {M} files.` (singular forms; `total non-sensitive` when the sensitive
  filter redacted a file), then the body as `path:{count}` lines. In this
  mode the pagination notice sits in the head, right after the summary.

Tail notices (any subset, in this order — except the pagination notice, which
moves to the head in `count_matches`): `Filtered {N} sensitive file(s): {p1,
p2}`, `Results truncated to {N} lines (total: {M}). Use offset={K} to see
more.` (or `…(total: {M} of a partial result set). Use …` after a
truncated/timed-out run — v1 has only the first form), then the two-line
buffer marker (its own line break, like Glob's):

```
[Output truncated at {N} bytes of rg output 
 the result set is incomplete. Narrow the pattern, path, or glob filters and re-run to recover complete results.]
```

then `Grep timed out after {N}s; partial results returned. Narrow the path,
glob, or pattern and retry for complete results.` (v1: just `Grep timed out
after {N}s; partial results returned`). Empty result, any mode: `No
non-sensitive matches found`. Errors (`is_error`): `Failed to grep:
{stderr-summary}` (+ a `ripgrep stderr:` section), `Grep aborted`, `Grep
timed out after {N}s. Try a more specific path or pattern.`, the
ripgrep-unavailable message. Local `rg` cross-check of the raw record shapes
(2026-09-01, bundled rg): content records are `path\0NN:text` / `path\0NN-text`
with bare `--` separator lines; files mode is NUL-separated paths; count
records are `path\0{N}`.

**WebSearch** — per result: `Title: {t}\n`, optional `Site:`/`Date:` lines,
`URL: {u}\n`, `Snippet: {s}\n\n`, results separated by `---\n\n`, closed by the
model-directed line `When you rely on a result in your answer, cite it inline
as a markdown link, e.g. [title](url).`. Empty: `No search results found.`;
errors are classified prose (`Search failed (network): …` etc.).

**FetchURL** — a head preamble, then a blank line, then the content verbatim.
The preamble's first sentence reports the extraction kind —
`The returned content is the main text extracted from the page.` or
`The returned content is the full response body, returned verbatim.`
(passthrough) — followed by the model-directed ` If you use it in your answer,
cite this page as a markdown link, e.g. [title](url).`. Errors: `Failed to
fetch URL. Status: {N}. {msg}`, `Failed to fetch URL due to network error:
{url}. {msg}`, `The response body is empty.`.

### Cron tool output text (CronCreate / CronDelete / CronList)

The cron tools' `tool.result` `output` text. Live captures from a
real session's `wire.jsonl` on the running 0.39.1 server (v2 backend),
cross-checked against the bundled tool source
(`packages/agent-core-v2/src/features/cron/tools/`, extracted with `strings`
from `~/.kimi-code/bin/kimi` — the ticket-122 method).

**CronCreate** — NOT JSON: newline-joined `key: value` lines. Verbatim live
capture (2026-09-01, session `04a03224…`, one-shot create):

```
id: 01KYXPV7A4HPX4GNZAAGTSRSMH
cron: 15 7 1 8 *
humanSchedule: at 07:15 on day 1 of August
recurring: false
nextFireAt: 2026-08-01T07:15:00.000+00:00
```

(`formatOutput()` in `cronCreateTool.ts`; `nextFireAt` is the local ISO
timestamp with numeric offset, or the literal `null`.) This drove the ticket's
parse-or-verbatim decision to **verbatim**: the row shows the cron-expression
preview and renders the result untouched. Errors (`is_error`): `Invalid cron
expression: …`, `Cron expression "…" has no fire within 5 years; refusing to
schedule.`, `Cron job cap reached (max 50 per session).`, `Prompt exceeds 8192
bytes (got N).`, the one-shot-too-far-out message, `Cron scheduling is disabled
(KIMI_DISABLE_CRON=1).`.

**CronDelete** — one line: `Deleted cron job {id}.` (live capture, same
session). Errors: `No cron job with id {id}.`, `Invalid cron job id "…" — must
be a ULID.`.

**CronList** — `cron_jobs: {N}` header, then records joined by `\n---\n`, each
record the `key: value` lines `id`/`cron`/`humanSchedule`/`prompt`
(JSON-encoded, 200-byte preview cap)/`nextFireAt`/`recurring`/`ageDays`
(2-decimal)/`stale`; the empty case is `cron_jobs: 0\nNo cron jobs scheduled.`
(source-verified; no live capture — and deliberately unparsed by the app:
multi-record prose, drift-prone).

## Sub-agents

How the server exposes the sub-agents the main agent spawns with its `Agent`
(or `AgentSwarm`) tool. A sub-agent is (a) a `task` frame with
`kind:"subagent"` in the owning agent's task stream, (b) an agent the client
can receive by naming it in `subscribe`'s `agent_ids`, and (c) a set of
`agent_refs` links on the spawning tool call. Verified live on 2.6.0 (one
foreground and one `run_in_background:true` spawn), same task-frame shapes as
2.5.0.

- **Spawn** — the main agent gets a `task` frame (verbatim, trimmed):

  ```json
  {"type":"task","session_id":"session_…","agent_id":"main","event_created_at":"…",
   "task_id":"agent-3zsgazyz","kind":"subagent","status":"running","phase":"working",
   "detached":false,"description":"Foreground probe","child_agent_id":"agent-0",
   "parent_tool_call_id":"call_00_sI5ElDGx1UOpDg4DXmG10434",
   "started_at":"…","model":"deepseek/deepseek-v4-flash","thinking":"max"}
  ```

  `detached:false` is a foreground spawn (its tool call waits);
  `detached:true` is `run_in_background:true`. `description` is the spawn
  description, not the prompt. The spawning `tool_call` item gains
  `agent_refs:[{"agent_id":"agent-0","role":"child","task_id":"agent-3zsgazyz"}]`
  (and `task_id` once the call runs as a task; a foreground call has no
  `task_id`, look up the task by `parent_tool_call_id`). `role` is `"child"`
  for an `Agent` spawn and `"member"` for an `AgentSwarm` member (with
  `swarm_index`).
- **Child conversation** — the child's own conversation is read with
  `GET .../agents/{agent_id}/turns` and streamed by subscribing with
  `agent_ids:["main","agent-0"]` (a `subscribe` for a new agent sends its
  `task.list`, `agent`, `context` and `turns`; re-subscribing for an already
  received agent does not re-send `turns`). The child's `user_message` has
  `origin:{kind:"system"}` and its turns are ordinary `agent` turns. There is
  no `subagent.*` event and no roster array any more.
- **Completion** — the last `task` frame is `status:"ended"` with `outcome`
  (`completed`/`failed`/`timed_out`/`killed`/`lost`), `ended_at`, and optional
  `result_summary`/`error`/`state_reason`. A stopped foreground call's
  `tool_call` item ends `outcome:"interrupted"` with the output produced so
  far in `error` (commit `aa125382`); a call still without a result when its
  turn ends is `interrupted` with no `error`.
- **Cancel / detach** — `task.stop` replaces REST `:cancel`; the ended frame
  follows with `outcome:"killed"`. `task.background` replaces `:detach` and
  flips `detached:true` while `status` stays `running`; a task its caller
  cannot detach answers `40933`. Both are flat control frames; see WebSocket →
  Task commands. On 2.6.3 a pending `AskUserQuestion` task
  (`kind:"other"`) detached successfully, so `40933` is narrower than
  "any foreground task".
- **Swarm members** — each member is a foreground subagent task of the caller
  with `swarm_index` and `role:"member"` in `agent_refs`; the same task
  lifecycle applies. **2.6.3 forwards each member's task to the main session
  feed** (commit `a27bd82d`; verified live with a two-member `AgentSwarm`):
  the main subscription received four `task` frames, `running` and then
  `ended`/`completed` for `agent-2` and `agent-3`, each with
  `kind:"subagent"`, `child_agent_id`, `parent_tool_call_id` naming the
  `AgentSwarm` call, `swarm_index:1|2` and `phase:"working"`. The
  `AgentSwarm` item's `agent_refs` carry `role:"member"` and the same
  `swarm_index`. **Stopping one member (2.8.1 bench, 2026-12-01):**
  `task.stop` on a member's task answers `code:0` but the member keeps
  running; `POST …:cancel {"agent_id":"<member agent id>"}` ends its task
  `killed` and the swarm carries on with the others. The app stops a member
  that way (see Cancel). A member's reply reaches only a client that
  subscribes its agent id: the swarm page subscribes each running member for
  its activity line. Subscribed mid-reply, the member's `turns` page holds its
  running turn with the `assistant_message` streamed so far (2.8.1 bench,
  2026-12-02: a member held after its first chunk showed it).
- **Two id namespaces** — `task_id` is `agent-…`; `child_agent_id` is the
  child's agent id (`agent-0`, …). The child's own frames are stamped
  `agent_id:"agent-0"`, not `"main"`. A swarm member's task id is its agent id
  (`task_id:"agent-2"`, `child_agent_id:"agent-2"`), and its `agent_refs` entry
  has no `task_id`. Agent ids are counted per server process, not per
  session: the first child of a session need not be `agent-0`.
- **What a client reads where (2.8.1 bench, 2026-12-02)** — the spawning
  `Agent` item gains `agent_refs` in an `item.updated` before the child's first
  `task` frame; a foreground call's `task_id` stays absent, a background
  call's equals `agent_refs[0].task_id`. The `AgentSwarm` item's `task_id` is
  set to each member's task id in turn as members spawn: it names no task of
  the call as a whole. The child's `turns` page opens with its prompt as a
  `user_message` with `origin:{kind:"system"}` and `prompt_ids:[]`. A
  sub-agent's approval arrives as an `interaction` frame stamped with the
  child's `agent_id`, on the main subscription. A `task.list` lists running
  tasks only, so a client that subscribes after a child ended gets no `task`
  frame for it: its status is then its own last turn's. `unsubscribe` with the
  child's id answers `code:0`; a later `subscribe` for it sends its `turns`
  page again.
- **Background completion** — a killed/completed background task delivers its
  notification as a `notification` item in a new main-agent turn (verbatim
  from a `task.stop` on 2.6.0: `{"type":"notification",
  "notification_id":"task:agent-2aebrc0f:killed","title":"Background agent
  killed","body":"Wall time: 37.021 seconds\\nBackground probe was stopped by
  user.…","severity":"warning","notification_type":"task.killed",
  "source":{"kind":"background_task","id":"agent-2aebrc0f"},
  "task_id":"agent-2aebrc0f","agent_id":"agent-1"}`).

### The spawning tool call

The spawn is an ordinary tool call named `Agent`:

```json
{"type":"tool_use","tool_call_id":"tool_…","tool_name":"Agent",
 "input":{"subagent_type":"coder","description":"doc-verify-subagent",
          "prompt":"Reply with the single word: ok"}}
```

The live `tool_call` item's `display` is
`{"kind":"agent_call","agent_name":"coder","prompt":"…"}` (a background spawn
adds `"background":true`). The Agent tool also accepts `resume` (the
sub-agent's `agent_id`). `subagent_type` is restricted by the server's agent
catalog; on this deployment the allowed values are `coder`, `explore` and
`plan` (an unknown value fails the call and the model retries).

The tool result is plain text. Foreground:

```
agent_id: agent-0
actual_subagent_type: coder
status: completed
stop_reason: completed

[summary]
<the sub-agent's result summary>

resume_hint: Continue with Agent(resume="agent-0", prompt="..."). Use agent_id only; do not set subagent_type. …
```

Background (returns immediately):

```
task_id: agent-2aebrc0f
status: running
agent_id: agent-1
actual_subagent_type: coder
automatic_notification: true

description: Background probe

next_step: The completion arrives automatically in a later turn — do NOT wait, poll, or call TaskOutput on it; …
resume_hint: To continue or recover this same subagent later, call Agent(resume="agent-1", prompt="..."). …
```

The main agent's turns carry only the `Agent` `tool_call`/its result — the
child's own conversation lives under `GET .../agents/{agent_id}/turns`.

## WebSocket

### URL & connection

```
ws://127.0.0.1:58627/api/v1/ws?client_id=<unique client id>
```

(`wss://` when the base is https; through a reverse proxy the upgrade
needs the same Bearer token as REST, as a header or the subprotocol
`kimi-code.bearer.<token>`.)

**There is no handshake (2.6.0, commit `725194d7`).** The connection opens
straight into global events; a client can send commands immediately. There is
no `server_hello`, no `client_hello`, no `protocol_version`, no `heartbeat_ms`
and no `ack` frame. `subscribe_v2`, `unsubscribe_v2` and the old raw
`subscribe` are gone; a `subscribe_v2` frame is now an unknown type and is
ignored without a reply.

```bash
~/tools/websocat-bin/websocat -H="Authorization: Bearer <token>" \
  'ws://127.0.0.1:58627/api/v1/ws?client_id=doc_verify_260'
```

### Heartbeat

The server sends a **bare** `{"type":"ping"}` every 10 seconds and expects a
bare `{"type":"pong"}`. Any well-formed inbound frame resets the liveness
timer, including frame types the server does not know. Frames that are not
valid JSON or have no string `type` are dropped and do not count. A connection
that sends nothing for 20 seconds is closed with code `1001` (`heartbeat
timeout`), so a healthy client sees a ping every 10 s and never gets close to
the limit. The server times this on a monotonic clock, restarts the clock after
its own stall (sending a fresh ping and giving another 20 s) and drains
already-arrived frames before closing. A client that receives nothing for 25 s
should treat the connection as dead and reconnect. Unlike earlier versions,
there is no `nonce` to echo: answering `{"type":"pong","payload":{"nonce":…}}`
is accepted as activity but the server no longer sends a nonce.

### Commands and responses

Every client command is a flat JSON frame: its fields sit next to `type`, and
it carries a `request_id`. The server answers each command with exactly one
`response`:

```json
{"type":"response","request_id":"s1","code":0}
```

`code` `0` is success; `msg` and `task` appear when needed. A command without
a readable `request_id` closes the connection with code `1008` (`invalid
message`). Unknown frame types are ignored. `subscribe`/`unsubscribe` on the
same connection are processed one at a time in send order (including opening
the session), and their responses come back in send order. Task commands use a
separate queue and never wait for a subscription.

| Command | Fields | Purpose |
| --- | --- | --- |
| `subscribe` | `request_id`, `session_id`, `agent_ids?` | Receive one session; `agent_ids` defaults to `["main"]`. Sending it again for the same session adds agents; agents already received do not get `turns` again |
| `unsubscribe` | `request_id`, `session_id`, `agent_ids?` | Stop receiving the listed agents; omitting `agent_ids`, or removing the last agent, drops the whole session |
| `task.watch` | `request_id`, `session_id`, `agent_id`, `task_id`, `since_offset?`, `tail_bytes?` | Stream one task's output; no session subscription needed |
| `task.unwatch` | `request_id`, `session_id`, `agent_id`, `task_id` | Stop the output stream |
| `task.stop` | `request_id`, `session_id`, `agent_id`, `task_id` | Stop the task; an already-ended task just replies with its state. A swarm member's task replies `code:0` and keeps running (2.8.1): stop a member with `:cancel` and its `agent_id`. The jobs sheet's "Stop all" sends one per running job, all at once; the running turn is not touched |
| `task.background` | `request_id`, `session_id`, `agent_id`, `task_id` | Detach the waiting tool call; a task its caller cannot detach answers `40933` (a pending question's task did detach on 2.6.3) |

### Subscribing to a session

```json
{"type":"subscribe","request_id":"s1","session_id":"session_…","agent_ids":["main"]}
```

After a successful subscribe the client receives, in order:

1. the `response` (`code:0`);
2. every still-pending interaction of the session as an `interaction` frame;
3. for each agent it starts receiving: `task.list`, `agent`, `context`
   (always on 2.7.0; `usage` on 2.6.x), `goal` (main agent only) and `todo`;
4. one `turns` frame with the latest page of that agent's conversation.

A session that cannot be opened answers the response with `40401` (unknown
session) or another code (`40930` wire version too low, `40931` occupied) and
nothing is subscribed. A malformed `subscribe` answers `40001` (`"invalid
subscribe message"`). When the main agent does not exist yet at subscribe time,
the server creates it first, so the main agent's state frames always follow a
subscription.

`turns` loads asynchronously and may arrive after live `task`/`agent`/`context`
frames. Conversation frames produced while it loads are buffered and sent in
order after `turns`, so nothing is lost. An agent listed in `agent_ids` that
has not joined yet announces itself with `task` and state frames when it joins.
A `subscribe` for a session already subscribed only sends `task.list`, state
frames and `turns` for the newly added agents, but re-sends **all** pending
interactions every time; one that adds no agent sends the `response` and the
pending interactions and nothing else. See Interactions → Notes for how a
client rebuilds its pending queues from them.

### When the server closes and reopens a session

The server closes a session inactive for 30 minutes (configurable with
`KIMI_CODE_SESSION_IDLE_RECLAIM_MS`); busy sessions, pending interactions and
scheduled tasks keep it open. `:reload` also closes and reopens it.
Subscriptions stay valid; when the session reopens the server re-sends
`task.list`, `agent`, `context`, `goal`, `todo` and `turns` for every subscribed
agent. Later `turns` frames also replace an agent's latest page after a
reconnect. Archiving or deleting a session removes every subscription to it and
emits only the global event; after a restore, subscribe again.

### Frame ordering

All frames of one session share one send queue and are sent in production
order, in batches every 16 ms or 64 frames. `response` and `interaction` are
sent immediately but never overtake already-queued frames. Global events use a
separate queue. When a turn ends, `turn.ended` arrives before the idle `agent`
frame (except while `turns` is still loading). REST and WS travel on different
channels: after submitting a prompt, `turn.started` and the `user_message` item
may arrive before the HTTP response. Match them by `prompt_id`; never rely on
arrival order.

### Session frames

All session frames are flat and carry `{type, session_id, agent_id,
event_created_at, …}`. The frames delivered to a subscriber are:

| Frame | Sent to | Content |
| --- | --- | --- |
| `turns`, `turns.removed`, `turns.failed`, `turn.*`, `item.*`, `notice` | subscribers receiving that agent | the conversation (see Conversation) |
| `task.list`, `task` | subscribers receiving that agent | task state |
| `agent`, `context`, `goal`, `todo` | subscribers receiving that agent | agent state |
| `interaction` | every subscriber of the session | approvals/questions |
| `task.output` | connections watching the task | output chunks |

**`agent`** — `status` (`idle`/`running`/`ended`), `compacting` (bool), optional
`model`/`thinking`, `permission_mode` (`manual`/`yolo`/`auto`), the
booleans `plan_mode`/`swarm_mode`/`tower_mode`, and (2.9.0, commit
`f89a339b`) `profile_revision` and `missing_model?`. Verbatim (2.6.0, before
`profile_revision`):

```json
{"type":"agent","session_id":"session_…","agent_id":"main",
 "event_created_at":"2026-11-12T19:25:14.913Z","status":"idle","compacting":false,
 "model":"deepseek/deepseek-v4-flash","thinking":"max","permission_mode":"auto",
 "plan_mode":false,"swarm_mode":false,"tower_mode":false}
```

A model-less session omits `model`/`thinking`. A session that has not run a
prompt yet reports the server's default model and its thinking (on the bench:
`"model":"testkit","thinking":"off"`); a model or effort the client picked
shows here as soon as its profile write is applied. `compacting` is true for the
whole of a context compaction, inside or outside a turn. `status` follows the
agent's own turns, not the session's work: it reads `idle` between a turn that
ended `continuation:"turn"` and the next `turn.started`, and while only a
detached task or background sub-agent runs after a turn that ended
`continuation:"background"` (2.8.1 bench, see the verification log). **2.7.3:** a session
whose saved model alias is no longer configured in `config.toml` also omits
`model`/`thinking` (it used to fail to open), and the subscribe-time
`model.not_configured` warning notice below explains it. On 2.9.0 a prompt
that names no model then starts a turn that fails at once with `Model
"<alias>" is not configured in config.toml.` (bench, 2026-12-08): a model must
be written first. The running turn and
the retry state come with the conversation frames, not here. `agent` is sent
when a connection starts receiving an agent and on every change, and again
when the `models` or `providers` config sections change (2.9.0).
`profile_revision` is an integer that changes when the agent's model,
thinking or modes change; every frame carries it (verified on the 2.9.0
bench: `"profile_revision":1796683745221` on a fresh session's first frame). `missing_model` names the
configured alias the main agent's model points to when that alias no longer
exists, `model` then being omitted (verified through the bench's
`ModelTest#aSessionWhoseModelWasRemovedFallsBackToTheDefault` on 2.9.0). The
web client reads neither (it keys "model unavailable" on the notice and has
the user pick a model). The app reads `missing_model`: its chip shows the
server's default model, and the next send first writes that model through
`POST …/profile`. `profile_revision` orders the settings of the frames and of
the profile route's `agent` answer, which can arrive in either order; the app
does not use it.

**`context`** — the context fill (`context_tokens` required,
`max_context_tokens` optional), coalesced over 250 ms (only the latest value
is sent). **Renamed from `usage` in 2.7.0**; verbatim:

```json
{"type":"context","session_id":"session_…","agent_id":"main",
 "event_created_at":"2026-11-19T19:26:06.795Z","context_tokens":0,
 "max_context_tokens":1000000}
```

**`goal`** — the main agent's goal, or the key `goal` omitted when none:
`{objective, status:"active"|"paused"|"blocked"|"complete",
completion_criterion?, turns_used, tokens_used, wall_clock_ms}`.

```json
{"type":"goal","session_id":"session_…","agent_id":"main","event_created_at":"2026-11-12T19:25:14.913Z"}
```

**`todo`** — the full list, `items:[{title,status}]` with status
`pending`/`in_progress`/`done`; `[]` clears it. See Todos.

**`task.list` / `task`** — see Sub-agents. Verbatim:

```json
{"type":"task.list","session_id":"session_…","agent_id":"main","tasks":[]}
{"type":"task","session_id":"session_…","agent_id":"main","event_created_at":"…",
 "task_id":"agent-2aebrc0f","kind":"subagent","status":"ended","outcome":"killed",
 "detached":true,"description":"Background probe","child_agent_id":"agent-1",
 "parent_tool_call_id":"call_01_…","started_at":"…","ended_at":"…",
 "model":"deepseek/deepseek-v4-flash","thinking":"max"}
```

**`task.output`** — only to a `task.watch`ing connection:
`{type, session_id, agent_id, task_id, offset, text}`, `offset` a UTF-8 byte
offset. The first chunk is the tail (32 KiB default) after `since_offset`;
`task.watch`'s code-0 response carries the task's state.

**`notice`** — a live warning or error not tied to a turn:
`{level:"info"|"warning"|"error", title, detail?, code?}`. Verified live on
2.6.3 for a failed `kimi-code/k3` turn:

```json
{"type":"notice","level":"error",
 "title":"Your current subscription does not have access to Kimi Code right now. Upgrade your plan to keep coding with Kimi Code: https://www.kimi.com/code/#pricing",
 "code":"provider.auth_error",
 "detail":"{\n  \"name\": \"APIStatusError\",\n  \"retryable\": false,\n  \"details\": {\n    \"statusCode\": 403,\n    \"traceId\": \"…\"\n  }\n}",
 "session_id":"session_…","agent_id":"main","event_created_at":"…"}
```

A compaction that did not finish sends a warning (2.8.1 bench, 2026-12-02: a
compaction whose model request failed with HTTP 400):

```json
{"type":"notice","level":"warning","title":"Context compaction did not finish",
 "code":"compaction.cancelled","session_id":"session_…","agent_id":"main",
 "event_created_at":"…"}
```

A failed one then sends an error notice, `code:"compaction.failed"`, whose
`title` is the error (`"APIStatusError: testkit error 400"`) and `detail` a
JSON text.
Notices are not replayed on subscribe, with one exception: since 2.7.3 a
session whose saved model is no longer configured gets a **subscribe-time**
warning, sent once per `subscribe` right after its
`turns` page (verified live on the 2.8.1 bench, 2026-12-02, see the
verification log):

```json
{"type":"notice","level":"warning","title":"old","code":"model.not_configured",
 "session_id":"session_…","agent_id":"main","event_created_at":"…"}
```

`title` is the removed model alias. The frame carries no `detail`. The app
shows it as the notice banner; the `agent` frame's `missing_model` drives the
model it binds (see `agent` above).

**`turns` / `turns.removed` / `turns.failed`** — the conversation page and its
removals. Verbatim `turns.removed` after an undo:

```json
{"type":"turns.removed","turn_ids":["t_c099ceb941e0"],"session_id":"session_…",
 "agent_id":"main","event_created_at":"2026-11-12T19:37:48.143Z"}
```

**Conversation frames** (`turn.started`/`turn.ended`/`turn.updated`,
`item.started`/`item.ended`/`item.updated`/`item.delta`/`item.removed`) are
described in Conversation → Live conversation frames. Verbatim one-turn
skeleton from 2.6.0:

```json
{"type":"turn.started","turn":{"turn_id":"t_aa4ac2c61c19","ordinal":1,"kind":"agent",
  "status":"running","turn_number":1,"started_at":"…","steps":[]}, …}
{"type":"item.ended","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"user_message","item_id":"msg_…","status":"ended",
  "outcome":"completed","created_at":"…","prompt_ids":["msg_…"],
  "placement":"opener","origin":{"kind":"user"},"text":"…",
  "attachments":[],"skills":[]}, …}
{"type":"item.started","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"tool_call","item_id":"call_00_…","step_index":2,
  "status":"running","created_at":"…","name":"TodoList","stage":"input",
  "input_text":"","started_at":"…"}, …}
{"type":"item.delta","turn_id":"t_aa4ac2c61c19","item_id":"call_00_…",
 "field":"input_text","delta":"{\"","session_id":"…","agent_id":"main",
 "event_created_at":"…"}
{"type":"item.updated","turn_id":"t_aa4ac2c61c19","item_id":"call_00_…",
 "set":{"stage":"executing","input":{"todos":[…]},
        "display":{"kind":"todo_list","items":[…]}}, …}
{"type":"item.ended","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"tool_call","item_id":"call_00_…","step_index":2,"status":"ended",
  "name":"TodoList","input":{"todos":[…]},"display":{…},"started_at":"…",
  "outcome":"completed","output":"Todo list updated.…","ended_at":"…"}, …}
{"type":"turn.updated","turn_id":"t_aa4ac2c61c19",
 "step":{"index":2,"outcome":"completed","started_at":"…","ended_at":"…",
         "finish_reason":"tool_use",
         "usage":{"input_other":237,"output":71,"input_cache_read":19072,
                  "input_cache_creation":0}}, …}
{"type":"item.started","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"assistant_message","item_id":"190d…:1","step_index":3,
  "status":"running","created_at":"…","text":"D"}, …}
{"type":"item.delta","turn_id":"t_aa4ac2c61c19","item_id":"190d…:1",
 "field":"text","delta":"ONE", …}
{"type":"item.ended","turn_id":"t_aa4ac2c61c19",
 "item":{"type":"assistant_message","item_id":"190d…:1","step_index":3,
  "status":"ended","outcome":"completed","created_at":"…","text":"DONE"}, …}
{"type":"turn.ended","turn":{"turn_id":"t_aa4ac2c61c19","ordinal":1,"kind":"agent",
  "status":"ended","turn_number":1,"started_at":"…","steps":[…],
  "usage":{"input_other":16832,"output":346,"input_cache_read":40832,
           "input_cache_creation":0},"outcome":"completed","ended_at":"…",
  "duration_ms":4666}, …}
```

### Reconnecting

Subscriptions do not survive a disconnect. After reconnecting:

1. Send `subscribe` again for each session. On success, **discard all local
   turns** for that session (including REST pages loaded earlier) and any
   in-flight page requests. `turns.removed` frames from the disconnect are not
   resent, and ordinals may be reused after an undo, so old local turns cannot
   be kept.
2. After the response, the server re-sends pending interactions. Any local
   card not in this batch has ended; close it.
3. Re-receive each agent's `task.list`, `agent`, `context`, `goal`, `todo` and
   finally `turns` (the latest page). Read older turns with
   `GET .../agents/{agent_id}/turns?before_ordinal=…`.
4. Task output watches are lost too; send `task.watch` again with
   `since_offset` set to the end of the output already held.
5. Global events missed while disconnected are not replayed; refresh the lists
   kept locally over REST (e.g. `GET /api/v1/sessions`).

### Global events

Global events reach every established connection, with or without a
subscription. **2.7.0 flattened them** (commit `2f33641b`): each is a flat
frame with `event_created_at`; the old `{type, session_id:"__global__",
timestamp, payload}` envelope is gone, and so is the
`event.session.created|archived|restored|deleted` family — a session change is
one `session` frame with a `change` discriminator:

| Frame | Shape |
| --- | --- |
| `session` | `{type:"session", change:"created"|"updated"|"archived"|"restored"|"deleted", session:<session object>, event_created_at}` |
| `workspace` | `{type:"workspace", change:"created"|"updated"|"deleted", workspace:<workspace object>, event_created_at}` |
| `config` | `{type:"config", config:<config projection>, warnings?:[{domain?,message}], event_created_at}` |
| `ui_preferences` | `{type:"ui_preferences", revision, changed, client_id?, event_created_at}` (2.9.0; the web client's layout state) |
| `invalidated` | `{type:"invalidated", kind:"models"|"plugins", event_created_at}` |
| `event.capability.changed` | `{type, capability_id, install, event_created_at}` (unchanged) |
| `event.host.changed` | `{type, hosts:[…], event_created_at}` (SSH hosts, new in 2.7.0) |

Verbatim from the live 2.7.0 probe — a task's start and end, a delete and a
restore:

```json
{"type":"session","change":"updated","session":{"id":"session_cea6…",
 "workspace_id":"wd_spike_…","cwd":"/path/to/project",
 "title":"drift 2.7.0 probe","created_at":"2026-11-19T19:25:42.967Z",
 "updated_at":"2026-11-19T19:26:15.733Z","activity":"turn",
 "pending_interaction":"none","archived":false,
 "last_prompt":"Use the Bash tool to run: echo drift-42. …"},
 "event_created_at":"2026-11-19T19:26:15.788Z"}

{"type":"session","change":"updated","session":{"id":"session_cea6…",
 "activity":"idle","last_turn_outcome":"completed", …},
 "event_created_at":"2026-11-19T19:26:17.793Z"}

{"type":"session","change":"created","session":{"id":"session_50d8…",
 "title":"Fork: drift lifecycle", …},"event_created_at":"2026-11-19T19:33:12.090Z"}

{"type":"session","change":"archived","session":{"id":"session_fb4e…",
 "archived_at":"2026-11-19T19:33:12.130Z","archived":true, …},
 "event_created_at":"2026-11-19T19:33:12.152Z"}

{"type":"session","change":"restored","session":{"id":"session_fb4e…",
 "archived":false, …},"event_created_at":"2026-11-19T19:33:12.465Z"}
```

- **`session`/`updated` replaces `session.meta.updated` AND
  `event.session.work_changed`.** It fires on a title change, a prompt's
  `last_prompt` update, and every activity/pending-interaction transition:
  the live probe saw `activity:"turn"` at prompt acceptance,
  `activity:"turn"` + `pending_interaction:"approval"` when an approval
  appeared, `activity:"background"` while only a background sub-agent ran,
  and `activity:"idle"` + `last_turn_outcome` on the end edge. The frame
  carries the full session object, so clients upsert it instead of patching
  fields. **2.8.0** (commit `cafb392f`): the server recomputes and includes
  the current `pending_interaction` when it sends the frame, so a session
  frame that accompanies an approval/question reads `"approval"`/`"question"`
  rather than a stale `"none"` (verified live for both kinds).
- `session`/`created` fires for a plain create AND for a fork (verified
  live); the session's own id is not a separate envelope field any more.
- `session`/`deleted` replaces the old deletion event; the session object is
  the last snapshot.
- `config` replaces `event.config.changed` and `event.config.warning` (a
  warning-only push has `warnings` and the current config). **2.9.0**
  (commits `a731006e`, `262d0ce4`): the projection's `experimental` is
  `{cli?:{<flag>:bool}, desktop?:{<flag>:bool}}` instead of a flat map, as in
  `GET|POST /api/v1/config`; `warnings` names invalid `config.toml` sections,
  and a new connection receives one `config` frame with them when the config
  has any.
- `ui_preferences` (2.9.0, commits `5eb183d9`, `cdff1c8b`) follows `GET|PATCH
  /api/v1/ui-preferences` and `POST /api/v1/ui-preferences:import`, the web
  client's sidebar order, pins and onboarding state. `invalidated`
  replaces `event.model_catalog.changed` (the rich `changed`/`unchanged`/
  `failed` body is gone — just refetch) and `event.plugin.changed`.
- No global event carries `seq`, `epoch` or `volatile`; missed global events
  are never replayed. Refresh over REST after a gap.

**What the app reads.** The session list's socket subscribes to nothing; it
answers every `ping` with `{"type":"pong"}` and reads `session` (all five
changes), `config` (the frame alone: it drops the models/config caches, the
payload is not applied) and `invalidated` kind `models` (the same
invalidation; a server whose config has warnings sends one such frame on
each new connection, so the caches are dropped once per connection). An
`updated` frame replaces a loaded row whole; the unread dot
lights when a session the open socket (or a load while it was open) saw running
(`activity` `turn` or `background`) turns `idle` with
`last_turn_outcome:"completed"`. `last_turn_outcome` stays on the session
object, so every later `updated` frame (a rename, a `last_prompt` change)
repeats it: it does not mark the end of a turn by itself. A `created` or
`restored` session older than every loaded row is not appended while older
pages remain: `updated_at` survives archive and restore, and a fork inherits
its source's. `workspace`, `invalidated` kind `plugins`,
`ui_preferences`, `event.capability.changed` and `event.host.changed` are
ignored. The chat's socket reads the `worktree` of the `session` frames whose
`session.id` is its own session (Sessions → Create) and ignores the other
global events.


### Captured round-trips (2.7.2)

A plain prompt on a subscribed session (one Bash tool-calling turn) produced,
in order: `session`/`updated` (`last_prompt`, `activity:"idle"` at acceptance)
→ `turn.started` → `item.ended` (`user_message`) → `agent` (running) →
`session`/`updated` (`activity:"turn"`) → `context` → tool
`item.started`/`item.delta` (`input_text`) → `item.ended` (empty `reasoning`)
→ `item.updated` (`stage:"executing"`, `input`, `display`) → `task` (running)
→ `item.delta` (`output`) → `task` (ended) → tool `item.ended` →
`turn.updated` (step completed) → reply `item.started`/`item.delta`/`item.ended`
→ `turn.updated` (last step) → `turn.ended` → `agent` (idle) →
`session`/`updated` (`activity:"idle"`, `last_turn_outcome:"completed"`) →
`context`. The exact item captures are in Conversation. Also new on 2.7.2:
empty `reasoning` items (one per step here, `text:""`, `duration_ms:0`) end
between the tool call and the reply; clients that render `reasoning` should
skip empty text.

**Steer** (prompt A running, direct steer B): A's step ends `interrupted`
(`finish_reason:"interrupted"`), A's turn ends `completed`, B's `item.ended`
opens the next turn with `placement:"opener"`, then the normal reply items.
A queued `prompts:steer` produced the same shape. A steer that arrives while a
long tool call runs is held until that tool returns (verified live with a
`sleep` Bash call) and then opens the next turn.

**Cancel** (mid-turn `:cancel`): the active step's `turn.updated` is
`outcome:"interrupted"`, `finish_reason:"interrupted"`; the turn's
`turn.ended` is `outcome:"interrupted"`, `end_reason:"user_cancelled"`; a
pending approval ends `outcome:"cancelled"` with
`response:{"decision":"cancelled"}`; a killed shell task sends a `task` frame
`status:"ended"`/`outcome:"killed"`; the tool item ends
`outcome:"interrupted"` with an `error`; the `agent` frame goes idle and
`session`/`updated` reports `activity:"idle"`, `last_turn_outcome:"interrupted"`.
Idle `:cancel` answers `{"cancelled":false}`.

**Approval** (manual Bash): the tool item reaches `stage:"executing"` (or
`awaiting_approval`) and `interaction_id`; `interaction` pending; after the
POST, `interaction` ended (`outcome:"approved"`,
`response.decision:"approved"`); the tool item ends `outcome:"completed"` with
`output`. No `permission.approval.*` frames.

**Question** (manual `AskUserQuestion`): the tool item reaches
`interaction_id`; `interaction` pending; after the POST, `interaction` ended
(`outcome:"answered"`, `response.answers` flattened); the tool item ends with
`output`; the turn continues. `GET .../interactions` empties.

**Compaction**: see Compact → WebSocket sequence (2.6.0; unchanged shapes).

**Sub-agents**: a foreground and a `run_in_background:true` spawn produced
`task` frames (`kind:"subagent"`, `detached:false`/`true`,
`child_agent_id:"agent-0"`/`"agent-1"`, `parent_tool_call_id`); the spawning
tool item gained `agent_refs` (and `task_id` when it runs as a task); the
background completion arrived later as a `notification` item in its own turn
(`notification_type:"task.completed"`, `source:{kind:"background_task",
id:<task>}`, `output.file`), and `session`/`updated` reported
`activity:"background"` while only that sub-agent kept working. There are
still no `subagent.*` frames.

The whole list repeated unchanged on **2.7.3 (2026-11-23)**: the order and the
item/frame payloads above were re-captured from a fresh session, with the same
`provider.auth_error` turn and notice for `kimi-code/k3`.

### Removed or renamed in 2.7.0

`GET /api/v2/sessions*` (the whole v2 plane), `GET .../messages*`,
`GET|PATCH .../goal`, the `:abort` action, the `POST /api/v1/client_configs`
form (now `GET /api/v1/client-configs/{name}`), the `usage` session frame
(now `context`), the `session.meta.updated` and
`event.session.work_changed` events (now
`session`/`updated`), the `event.session.created|archived|restored|deleted`
family (now `session`/`created|archived|restored|deleted`),
`event.config.changed`/`event.config.warning` (now `config`),
`event.model_catalog.changed` (now `invalidated` kind `models`) and
`event.plugin.changed` (now `invalidated` kind `plugins`). The session
object's `busy`, `main_turn_active`, `last_turn_reason`, `agent_config`,
`usage`, `permission_rules`, `message_count` and `metadata.cwd` fields are
gone (see Sessions).

### Removed in 2.6.0

`server_hello`, `client_hello`, `ack`, `subscribe_v2`, `unsubscribe_v2`,
`transcript.reset`, `transcript.ops`, the op union (`prompt.upsert`,
`turn.upsert`, `step.upsert`, `frame.upsert`, `append`, `marker.upsert`,
`interaction.upsert`, `attachment.upsert`, `items.remove`, `reset`), the
per-agent transcript grade map and the `transcript_since` cursor are all gone.
There are no `seq`, `epoch` or `resync_required` fields on 2.6.0. The old v3
protocol (0.43.0, removed in 2.0.2) remains gone.

## Verification log

- 2026-12-11 on `2.10.0` (not yet the pinned version) through the end-to-end
  bench started by hand: `POST /api/v1/search`, with and without a
  `container`, answered a plain HTTP 404 `Route POST:/api/v1/search not
  found`; `/meta` carried the same capabilities and experimental flags as
  2.9.0; a session created through the bench read `client_kind:"cli/web"`,
  `visibility:["desktop","cli"]` (its workspace too) and was absent from a
  list asked with `x-kimi-caller-client-kind: vscode`; `GET
  /api/v1/sessions?query=` matched a session's title and last prompt, not
  its reply; `GET /api/v1/sessions:importable?target=desktop` answered an
  empty `{total:0, groups:[]}`. With the server restarted on its default
  session index, 10 sessions each created in a new folder stayed in the
  list over 20 s of polling every 0.5 s. The unchanged suite against
  2.10.0: 123 scenarios, 4 failures (`SearchTest` ×2 on the 404,
  `SessionListTest` ×2 waiting for an index drop that no longer happens),
  431 s, no "Dropping undecodable".

- 2026-12-09 on `2.9.1` and `2.9.0` (2.9.1 not yet the pinned version)
  through two end-to-end benches started by hand side by side, the bench's
  `call` step given the testkit's `rawArguments`: three Bash calls in one
  turn (truncated JSON, blank arguments, `{}`), then a reply. On 2.9.1 each
  call ended as a `tool_call` item with `outcome:"failed"`, `input:{}` and
  the `Invalid args for tool "Bash": …` error, every step ended `completed`,
  the model's next request carried the same text as the call's result, the
  turn ended `completed`, and `GET …/agents/main/turns` returned the three
  failed items. On 2.9.0 the same script gave `item.removed` for each call,
  a failed step and a `retry` with `error.name:"invalid_tool_arguments"`,
  and no item stayed. A throwaway app scenario on 2.9.1 (not committed)
  showed the failed row as "Bash ✗" in a "2 tool calls · error" group,
  `{}` and the error text once expanded, and the reply after it. The
  unchanged suite against 2.9.1: 123 scenarios, 0 failures, 288 s.

- 2026-12-08 on `2.9.0` through the end-to-end bench (`ModelTest`): a fresh
  session switched to the thinking model with `{"model":…}` alone kept
  `thinking:"off"` and its next model request carried
  `"thinking":{"type":"disabled"}`; with `{"model":…,"thinking":"low"}` in one
  write the request carried the low effort.

- 2026-12-08 on `2.9.0` through the end-to-end bench started by hand, then
  `SessionListTest`: `:delete` of worktree sessions in a bench repository.
  Both flags true removed the directory and the branch (also with an
  uncommitted file in it); `remove_worktree` alone kept the branch;
  `delete_branch` alone and `{}` answered the plain `{"deleted":true}` and
  kept both; with a second session created in the worktree directory the
  answer was `kept_in_use` with `other_sessions:1` and both stayed; a session
  without a worktree answered the plain `{"deleted":true}` whatever the body.
  List and grouped-list items carry `worktree.path`.

- 2026-12-08 on `2.9.0` through the end-to-end bench started by hand, then
  `SessionsTest`: worktree sessions on a bench repository whose
  `post-checkout` hook fails `git worktree add`. The setup ended `failed`
  (`create_failed`, the create step's `output` git's and the hook's), with a
  prompt sent during the setup still held. `:use_local` answered the session
  `local` with `held_prompt` and the prompt ran once; `:retry` after the hook
  was fixed answered `running`, reached `ready` and ran the held prompt once;
  `:cancel` on a setup held by the hook answered `stopped`. A second call of
  each answered `40943`; `:retry` with no body answered `50001`.

- 2026-12-08 on `2.9.0` through the end-to-end bench started by hand, then
  `SessionsTest`: a worktree session on a repository with one commit,
  subscribed at once, with a prompt sent at once. The prompt answered
  `status:"queued"`, `GET …/prompts` answered `{"active":null,"queued":[]}`,
  and the session's `held_prompt` named it; `session`/`updated` frames
  followed each setup step, the server re-sent the subscription bootstrap at
  `ready` (an empty `turns` page included), then ran the prompt, which the
  model received once. A `post-checkout` hook that waits held the setup at
  `running` until it returned. `GET …/git/branches` answered for a
  repository and a plain directory (Workspaces → Git branches); an unknown
  source branch answered `40001`. Later the same day: a second prompt during the hold
  answered `40943`, a steer during the hold ran at once in the project root,
  `held_prompt` stayed on the `ready` frames until the turn started, an
  abort cleared it, and a server restart left the setup `stopped` with the
  prompt still held.
- 2026-12-08 on `2.9.0` through the end-to-end bench started by hand, then
  `ModelTest`: `POST …/profile {"agent_config":{…}}` with `model`,
  `thinking`, `swarm_mode`, `permission_mode` one at a time (answers and
  pushed frames in Sessions → Session profile; the frame came before the
  answer each time); a model write 0.8 s into a running `sleep 2` tool call
  left the turn's second model request on `testkit-model`; a session whose
  model alias was removed from the config sent `agent` frames without `model`
  and with `missing_model`, and a prompt naming no model failed its turn with
  `Model "testkit-think" is not configured in config.toml.` until the app
  wrote the default model. A new connection's subscribe answers `response`,
  `task.list`, then the `agent` frame (Node's built-in `WebSocket` with an
  `authorization` header, used by the bench's `GET /session/<id>/agent`).

- 2026-12-08 on `2.9.0` through the end-to-end bench (`ModelTest`): the
  failed compaction item (`outcome:"failed"`, `error` object with `message`
  `"APIStatusError: testkit error 400"`, `trigger:"manual"`) reached the app
  live and again from the turns page when the session was opened anew, after
  the reply that preceded it; the `compaction.cancelled` notice still came
  ("Context compaction did not finish" showed once). The
  run's logcat has no "Dropping undecodable item".

- 2026-12-08 on `2.9.0` through the end-to-end bench (by hand and through
  `SessionListTest`, restarted with `[database] base = true`), the session
  list's index lag, timed against the server log's `session index generation
  published` lines and the index's dirty marks (one
  `sessions/.index-dirty/<id>.<ms>` file per record into the write-behind
  queue). Every generation a new workspace triggered lacked that workspace's
  session (its `sessions=` count). A session written at 23:55:48.879–.896 with
  the generation published at .933 stayed listed; one written at
  51.977–.996 with the generation published at 52.035 dropped out: the queue's
  100 ms tick decides. Per attempt right after a restart: 1 drop in 8 with a
  few workspaces, 7 in 8 with 100 more, 25 in 28 with 200, and about 1 in 2
  through the app's scenarios with 100 more. The drop came 0.05–0.45 s after
  the create on a fresh server and up to 2.2 s on one holding 120 workspaces
  and 90 generations. A new workspace created while another one's
  re-projection runs is re-projected after it, from a scan that holds its
  session: it never dropped out.

- 2026-12-07 on `2.9.0` through the end-to-end bench started by hand: `GET
  /api/v1/meta` (seven experimental flags, `experimental_beta`, seven
  `experimental_features`, same 10 capabilities and 18 features) and a
  fresh session's subscribe (`agent` frame with `profile_revision`, no
  `missing_model`, no `config` frame on connect with a warning-free config).

- 2026-12-04 on `2.9.0` (not yet the pinned version) through the end-to-end
  bench, drift probes: the unchanged suite passed (112 scenarios).
  `ModelTest#aCompactionThatFailsSaysSoAndAddsNoDivider` passed because the
  app dropped the new failed-compaction item it could not decode (logcat:
  `ConversationMapper: Dropping undecodable item … Expected JsonPrimitive, but
  had JsonObject as the serialized body of string at path: $.error`). A
  `:compact` whose summary request answered 400 produced a `system` turn with
  one `compaction` item, `outcome:"failed"`, `error.code:"compaction.failed"`,
  live and in the turns page. In a git repository created through the bench, a
  session created with `worktree:{source_branch:"main"}` answered at once with
  `setup.status:"running"`, reached `ready` 150 ms later with its `cwd` moved
  to the worktree, and ran a prompt sent before that (answered
  `status:"queued"`, shown as `worktree.held_prompt`) once ready. `:delete`
  with `{remove_worktree:true, delete_branch:true}` answered
  `worktree.outcome:"removed"`. Every `agent` frame carried
  `profile_revision`. With `[database] base = true`, a session created in a
  new folder dropped out of the list within 0.5 s in 2 runs of 3.

- 2026-12-02 on `2.8.1` through the end-to-end bench
  (`AgentWorkTest#aSwarmShowsItsMembersAndTheirProgress`), a swarm member
  subscribed mid-reply: the member was held after its first chunk ("Still "),
  and only then did the swarm page subscribe its agent id. Its row showed
  "Still", so the member's `turns` page carries the running
  `assistant_message` with the text streamed so far; no delta followed until
  the hold was released.

- 2026-12-02 probes on `2.8.1` through the end-to-end bench restarted with
  `[database] base = true`, the session list's index lag: a session created
  in a new folder and polled every 200 ms in the first page of `GET
  /api/v1/sessions` was listed, gone 0.15–0.3 s later (in 8 hand probes out
  of 8; through the app's suite, one bench-created session in four stayed
  listed), and listed again at the reconciliation (`RECONCILE_INTERVAL_MS =
  6e4` in the server's `FileSessionIndex`). A `GET /api/v1/sessions/{id}` of
  the dropped session put it back in the list at once (2 of 2); so did a
  `subscribe` 1.5 s after the create (1 of 2: the other stayed out for 2 s,
  until the next new workspace's rebuild listed it). A subscribe 50 ms after
  the create did not keep it in. A session created 0.6 s before the new
  workspace, in the bench workspace, dropped out with it; one created 3 s
  before did not. During the lag the grouped view (`view=by_workspace`)
  left out the new workspace's group entirely. An archived session's `GET`
  answered `code:0`, `archived:true`; a deleted one `40401`.

- 2026-12-02 on `2.8.1` through the end-to-end bench (`ChatTest`), direct
  steer: a `POST .../steer` sent while a Bash command waited for a directory
  got no answer until the command ended; the model's next request then held the
  command's full output as its last tool result and the steered text as the
  next turn's opener. Sent mid-reply, the steer was answered at once. Four
  answers to one `/steer` were dropped on the way back (OkHttp re-sent the
  request) and the same body was posted again: the model received the steer
  once. Source: the route awaits `handle.launched` after `sendNow` on a running
  session.

- 2026-12-02 probe on `2.8.1` through the end-to-end bench, approval scope and
  feedback (manual mode, Bash): after `{decision:"approved", scope:"session"}`
  on `echo ran-$((40 + 2))`, the same command later in the turn (and in the
  next turn, `ApprovalTest`) ran with no interaction; `echo ran-$((40 +2))`, `echo ran-$((1 + 2))`,
  `echo other > f.txt`, `touch`, `mkdir`, `rm -rf` each asked (the server's
  rule is `literalRulePattern(tool, command)`). `{decision:"rejected",
  feedback:"Use printf instead"}` answered `code:0` `outcome:"rejected"`, and
  the model's tool result ended `…rejected the approval request. Reason: Use
  printf instead`.

- 2026-12-02 probe on `2.8.1` through the end-to-end bench, context summary:
  after one turn with a Bash call, `GET .../context/summary` answered
  `"model":"testkit","tokens":{"used":14265,"max":262144}` and the groups
  `system` (1, 2495), `definition` (26, 11674), `user` (1, 6), `reminder`
  (1, 71), `assistant` (2, 16), `tool` (1, 3), in that order. A session
  without a prompt answered only `system` and `definition`; an unknown session
  `40401` `"Session not found: …"`.

- 2026-12-02 on `2.8.1` through the end-to-end bench (`TurnTest`), `:continue`:
  after a Stop (`:cancel`) mid-reply, and after a `:cancel` from another client
  before the app opened the session, `POST :continue {}` answered
  `{"continued":true}`; the model then received a second request on the same
  conversation whose user texts since the model's last reply held only the
  hidden reminder (the bench strips it, leaving none), and its reply streamed into a
  new turn with no `user_message`, so no user bubble was added. The
  continuation that completed left no footer. `40940` and `40901` were not
  re-probed.

- 2026-12-02 probe on `2.8.1` through the end-to-end bench, a removed model:
  a session whose prompt named `testkit-think` (its `agent` frame then read
  `"model":"testkit-think","thinking":"high"`); the bench restarted the server
  with that alias left out of `config.toml` (same data directory: the token
  and the session survive). A new `subscribe` gave `response` code 0,
  `task.list`, an `agent` frame without `model`/`thinking`, `context`, `goal`,
  `todo`, the `turns` page, then
  `{"type":"notice","level":"warning","title":"testkit-think",
  "code":"model.not_configured","session_id":…,"agent_id":"main",
  "event_created_at":…}`. `GET /api/v1/models` no longer listed the alias. A
  prompt with `"model":"testkit"` ran on `testkit-model` and the next `agent`
  frame read `"model":"testkit","thinking":"off"`; a prompt with
  `"model":"testkit-think"` answered `40001` `"Model \"testkit-think\" is not
  configured in config.toml."`. An open WebSocket keeps the server from
  exiting on SIGTERM (the bench kills it after 3 s).

- 2026-12-02 on `2.8.1` through the end-to-end bench, the session list's
  socket (the app's logcat and the `SessionListTest`/`SettingsTest`
  scenarios): a session created through REST gave `session` `created`, usually
  after a `workspace` `updated`; a `POST /api/v1/config {"default_model":…}`
  from another client gave one `config` frame; archive, restore and delete gave
  `session` `archived`, `restored` and `deleted`, each carrying the session the
  row is rebuilt from; a turn's `updated` frames drove the row's spinner, then
  its unread dot, and a pending approval its badge. Answering the bare `ping`
  with a bare `pong`, the socket was never dropped in a 28-scenario run.
  A hand probe of the same bench: `POST /api/v1/sessions/{id}/profile
  {"title":…}` renames a session and sends `updated` (`activity:"idle"`, the
  kept `last_turn_outcome:"completed"`), also after another connection
  subscribed to the session; `:reload` sends `updated` without
  `last_turn_outcome`; a `/profile` write without `title`, an idle `:cancel`,
  a `subscribe` and an `unsubscribe` send no `session` frame. `PATCH
  /api/v1/sessions/{id}` is a 404.

- 2026-12-02 probes on `2.8.1` through the end-to-end bench, compaction: a
  `{}` compaction gave `agent` (`compacting:true`), `turn.started` (kind
  `system`, `status:"ended"`, no `turn_number`), one `item.ended` (`type:
  "system"`, `kind:"compaction"`, `trigger:"manual"`, `summary`,
  `tokens_before`, `tokens_after`, `compacted_count`), `turn.ended`, `agent`
  (`compacting:false`); a later `turns` frame and the REST page held the same
  system turn and item. `:cancel` during a held compaction answered
  `cancelled:false` and stopped nothing. A compaction whose model request
  failed with HTTP 400 sent `notice` `compaction.cancelled` (warning, "Context
  compaction did not finish"), `notice` `compaction.failed` (error), then
  `compacting:false`. `:compact` on a session without a message answered
  `40910` "No messages to compact in current history."

- 2026-12-02 probes on `2.8.1` through the end-to-end bench, sub-agents: a
  foreground `Agent` call (`item.updated` `set:{agent_refs:[{agent_id,
  role:"child", task_id}]}`, then `set:{fields:{task:{…}}}`, then the main
  agent's `task` frame; the final `item.ended` keeps `agent_refs` and has no
  `task_id`); a second `subscribe` with `agent_ids:["agent-0"]` (`response`,
  `task.list`, `agent`, `todo`, `turns` with the running turn and its prompt as
  a `system`-origin `user_message`), the child's live frames stamped
  `agent_id:"agent-0"`, and `unsubscribe` answering `code:0`; a background
  spawn subscribed after it ended (`task.list` empty, the call's `task_id` and
  `agent_refs`, a `notification` item `task.completed`); a subscribe naming an
  agent the session lacks (`turns.failed` 40401); a two-member `AgentSwarm`
  (members' `agent_refs` without `task_id`, task ids equal to agent ids, the
  item's `task_id` following the last member to spawn, result text
  `<agent_swarm_result>` with one `<subagent agent_id item outcome>` per
  member); a sub-agent's approval (`interaction` frame with the child's
  `agent_id`).
- 2026-12-02 probes on `2.8.1` through the end-to-end bench, older pages: a
  session with 12 ended turns sent a `turns` frame holding ordinals 2–11 with
  `has_more:true`; `GET .../agents/main/turns?before_ordinal=2&page_size=20`
  returned ordinals 0 and 1 with `has_more:false`; `agents/agent-nope/turns`
  answered HTTP 200 with `code:40401`, `msg:"agent not found: agent-nope"`.
- 2026-12-02 probes on `2.8.1` through the end-to-end bench:
  - **Chained turns.** A prompt posted during a held turn (`status:"queued"`)
    and steered with `prompts:steer`: on release, `turn.ended`
    (`outcome:"completed"`, `continuation:"turn"`), an `agent` frame
    `status:"idle"`, the next `turn.started` and its `user_message` arrived
    within the same millisecond, then `agent` `status:"running"`.
  - **Background continuation.** A turn that started a background sub-agent
    ended `continuation:"background"`, followed by `agent` `status:"idle"` and
    `session` `activity:"background"`; the sub-agent's `task` stayed `running`.
    When it finished, its `task` ended and a new turn opened with a
    `notification` item (`agent` back to `running`), ending
    `continuation:"none"`.
  - **Subscribe.** A `subscribe` answered `{"type":"response","request_id":…,
    "code":0}` (no `session_id`), then `task.list`, `agent`, `goal`, `todo` and
    the `turns` page; a fresh session's page is `"turns":[]`. An unknown session
    answered `code:40401`, `msg:"session not found: <id>"`, and nothing else.
  - **A queued prompt has no item.** A prompt posted while a turn ran answered
    `status:"queued"` and showed only in `GET .../prompts` (`queued[]`); the
    `turns` page of a new subscriber held the running turn alone. When that turn
    ended (`continuation:"turn"`, then an idle `agent` frame), `turn.started`
    opened the next turn and its `user_message` carried the queued prompt's id in
    `prompt_ids`; the queue read empty after.
  - **A model error that is not retried.** An HTTP 400 from the model produced
    `turn.updated` (step `failed`), `turn.ended` with `outcome:"failed"`,
    `end_reason:"error"`, `error:{code:"provider.api_error", message,
    name:"APIStatusError", status_code:400, retryable:false}`, then a `notice`
    (`level:"error"`, `title` = the error message, `code:"provider.api_error"`,
    `detail` a JSON text), then the idle `agent` frame.
  - **`user_message.attachments`.** A prompt with a `file` part and an uploaded
    `image` part carried `attachments:[{kind:"file", file_id, name, media_type,
    size, ordinal}, {kind:"image", file_id, name, ordinal}]` and the typed text
    alone in `text`; the image `file_id` is the upload's id, served by the
    session media route. A finished Bash call's `output` was plain text.
  - **Reasoning.** A thinking reply produced a `reasoning` item and an
    `assistant_message` item in the same step, each started with its first text.
  - **Session list lag.** A session created in a new workspace listed at
    once, was missing from `GET /api/v1/sessions` from about 0.3 s after its
    creation, and listed again 20–58 s later (five trials), when the server
    logged `session index reconciliation repaired drift` or a new index
    generation. A second session in the same workspace did not lag. With
    `[database] base = false` none lagged. See Sessions → List.
  - **Create.** `{"workspace_root": …}` alone creates the session; without a
    `title` it answers `"title":""`, and the list shows it with no
    `last_turn_outcome` until a turn ends. A turn stopped with `:cancel`
    reads `activity:"idle"`, `last_turn_outcome:"interrupted"`.
- 2026-12-01 probes on `2.8.1` through the end-to-end bench (`e2e/bench.mts`:
  the real server with the scripted fake model; frames captured on a
  subscribed socket). No drift; seven facts this document lacked or had only
  from the source:
  - **`turn.updated` `retry`, live.** A model request failing with HTTP 503
    produced `turn.updated` with `step:{index:1, outcome:"failed",
    finish_reason:"error"}`, then `turn.updated` with
    `retry:{attempt:1, next_attempt:2, max_attempts:10, delay_ms:535,
    error:{name:"status", message:"…", status_code:503}}`, then a
    `turn.updated` with neither `step` nor `retry` (the retry is cleared),
    and the retried step's items.
  - **A steer can keep the partial reply.** A direct steer during a streaming
    reply ended the partial `assistant_message` with `item.ended`
    (`outcome:"completed"`, the text so far) instead of `item.removed`; the
    step ended `interrupted`, the turn `completed` with
    `continuation:"turn"`, and the steer opened the next turn
    (`placement:"opener"`). Clients handle both `item.removed` and a kept
    partial item.
  - **Parallel tool calls wait for approval together.** Two Bash calls in one
    model reply left two pending interactions at once; approving the first
    left the second pending.
  - **Read-only Bash, more cases.** In `manual` mode `echo plain`, `ls` and
    `cat <file>` ran without an interaction; `echo ran-$((40 + 2))`, `touch`,
    `mkdir` and `echo x > f` raised one.
  - **Stopping a swarm member.** `task.stop` on a member's task (the `task`
    frame the main feed carries: `agent_id:"main"`, here `task_id` equal to
    `child_agent_id`) answered `response` `code:0` with the task still
    `running` and stopped nothing: the member's model request was still open
    8 s later and completed normally. `POST …:cancel {"agent_id":"<member
    agent id>"}` answered `{"cancelled":true}`, the member's task ended
    `killed`, its model request was aborted and the swarm finished with the
    other member. `task.stop` on a single sub-agent's task, foreground or
    background, does kill it (`task` ended `killed`, the `response` carries
    the ended state).
  - **Stopping background jobs.** With two background `Bash` tasks running,
    `task.stop` on each (`agent_id:"main"`) answered `code:0` and ended it
    `killed`, on an idle session and during a main turn alike; the turn was
    not touched. `:cancel {"include_background":true}` on a session with no
    running turn answered `{"cancelled":true}` and ended both `killed`. Each
    stopped task then reached the agent as a `notification` item
    (`title:"Background process killed"`) opening a turn of its own
    (`continuation:"turn"` between them), after which the agent replied once.
  - **Client configs upstream.** For `GET /api/v1/client-configs/{name}` the
    server asks the managed service with `POST <KIMI_CODE_BASE_URL>/
    client_configs`, body `{"name": <name>}`, without credentials, and passes
    on the `config` of an answer shaped `{"name": <name>, "config": {…}}`; any
    other answer reads as `config:null` (or an empty disabled config).
- 2026-12-02 probe on `2.8.1` through the end-to-end bench: the pending
  re-send after `subscribe`. A session waiting on two approvals (two Bash
  calls in one reply), subscribed with `agent_ids:["main"]`, received
  `response` → both `interaction` `pending` frames → `task.list` → `agent` →
  `context` → `goal` → `todo` → `turns`. A second `subscribe` with the same
  `agent_ids` received `response` and the same two frames, then nothing. A
  `subscribe` naming another (unknown) agent received `response`, the two
  frames, then `task.list` and `turns.failed` `40401` for that agent: the
  re-send covers the whole session whatever `agent_ids` names. Answering one
  approval sent its `ended` frame to the subscribed socket; an approval
  answered while the app had no connection was absent from the next
  connection's batch, with no `ended` frame (scenario
  `ApprovalTest#anApprovalAnsweredElsewhereWhileTheAppIsAwayIsGoneOnReturn`).
  Also read in the 2.8.1 web bundle (`dist-web`): the web client takes the
  latest page of a conversation from the `turns` frame only and calls
  `GET .../agents/{agent_id}/turns` just for older pages (`before_ordinal`);
  it does not call `GET .../interactions`; it creates sessions with
  `metadata.cwd` and reads the session's `cwd`; it sends a `prompt_id` with
  every prompt; its Stop is `:cancel` without `include_background`.

- 2026-11-26 re-verification on `2.8.1` (server 2.8.0 → 2.8.1; the nightly
  job's `pending-changelog.md` covered the 4 commits, reviewed via the GitHub
  API: `4849d86d` fixes Google GenAI request aborts and forwards streamed
  usage, `0a9c794c` shapes dynamic-tool unload announcements to tools the
  session declared, `2ad500f9` is changeset notes and `62402f17` the release
  commit; throwaway sessions created with `workspace_root=/path/to/project`
  and deleted after probing; live probes over REST and websocat against
  `127.0.0.1:58627`, server started `2026-11-26T19:23:24.034Z`). Drift found:
  **no wire-shape change**. Verified live: `/meta` (10 capabilities, 4 flags,
  18 features, `home_dir`), config (`deepseek/deepseek-v4-flash`, `max`,
  `auto`, 3 providers), models (12), the tools catalog (32 entries with
  `?session_id=` — 27 builtins + 5 MCP; `[]` on the bare route), flat/grouped
  session lists, create/get/fork/archive/restore/delete/reload/takeover,
  `:wait` idle, `:continue` after a cancelled turn (a fresh agent turn; the
  `40940`/`40901` envelopes were not re-probed), a full prompt round-trip
  (`session`/`updated` →
  `turn.started` → user `item.ended` → `agent` → `context` → `TodoList`/
  `Bash` `item.*` + `task` + `todo` → reply → `turn.ended`
  `continuation:"none"` → idle), prompts queue + `prompts:steer` (next-turn
  opener), `:cancel` (`user_cancelled`), `:compact` `{}` and
  `{"instruction":…}` (system turn without `turn_number`, counters, no
  `compaction.*`), both `40910`s, questions (pending list, an answer keyed by
  the item id flattens to the option label, dismiss, re-answer `40902`),
  approvals (mutating Bash pending → `approved`), foreground/background
  sub-agents (`task` frames, `agent_refs`, the completion turn, child turns,
  `/tasks` 404), the `TodoList` write contract (`input.todos`,
  `display.todo_list`, `todo` frames), files (upload, download 200, `Range`
  206, delete → `40407`, image prompt → `session_media` + attachments), the
  context routes (summary/items/detail/`40403`), `:btw`/`:close` (`40939`
  main), the `kimi-code/k3` `provider.auth_error` turn, global `session`
  frames (created/updated/archived/restored/deleted), the bare
  `{"type":"ping"}`, subscribe order (response → pending interactions →
  `task.list`/`agent`/`context`/`goal`/`todo` → `turns`), malformed
  subscribe `40001`, unknown-session subscribe `40401`, `POST
  .../title/generate` `40923`, and `/status`, `/snapshot`, `/tasks`,
  `/messages`, `/questions`, `/approvals`, `/goal` and `/api/v2/sessions`
  all 404. Not probed: `task.watch`/`stop`, feedback routes, SSH hosts, MCP
  management, plugins. App impact: no new breakage — every shape the app
  parses matches 2.8.0, and 2.8.1 adds no client capability, so no ticket.
  Unit tests: `:app:testDebugUnitTest --rerun-tasks` — 1100 tests, 0
  failures, 1 skipped.

- 2026-11-25 re-verification on `2.8.0` (server 2.7.3 → 2.8.0; the nightly
  job's `pending-changelog.md` covered the 117 commits, reviewed via the
  GitHub API and the raw files at tag `@moonshot-ai/kimi-code@2.8.0`;
  throwaway sessions created with `workspace_root=/path/to/project` and
  deleted after probing; live probes over REST and websocat against
  `127.0.0.1:58627`, server started `2026-11-25T19:23:26.999Z`). Drift found:
  four additive surfaces and one turn field, no breaking core-loop change.
  Verified live: `/meta` (10 capabilities with `agent_close`/
  `session_continue`, `home_dir`, 4 experimental flags without
  `subagent_fork`/`tool-select`, the same 18 features), session create with
  `workspace_root` plus the `cwd`/`metadata.cwd` mismatch `40001`, the session
  object with `workspace_root`/`environment_id`, flat/grouped/`fields` lists,
  get/fork/undo/archive/restore/delete/reload/takeover, `:wait` idle,
  `:continue` success/`40940`/busy `40901` and its hidden-injection turn,
  turns REST with `continuation`, a full prompt round-trip (TodoList write,
  Bash task frames, `item.*`/`turn.*`, `turn.ended`
  `continuation:"none"`), prompts queue + `prompts:steer` (`continuation:
  "turn"` on the steered turn), queued-prompt `:abort`, `:cancel` busy/idle,
  `:abort` `40001`, `:compact` `{}` and `{"instruction":…}` (system turn,
  counters, no `compaction.started`/`context.spliced`), the empty and busy
  `40910`s, questions (pending list, answer flattening to the label, dismiss
  with its `ended` frame), approvals (read-only `echo` auto-approved, a
  mutating `rm -rf` pending → approved), foreground/background sub-agents
  (`continuation:"background"`, the completion turn, unchanged `task`
  frames), the `TodoList` write contract (32 tools, `input_schema` null),
  files (upload/download/delete, image prompt → `session_media`), the new
  context routes (summary, items with a role filter, item detail, `40403`),
  the btw `:btw`/agent `:close` round-trip (`40939` main, `40401` closed),
  `:fork` + `:undo` + `:delete`, workspaces, search disabled (`50001`), and
  `/status`, `/snapshot`, `/questions`, `/tasks` all 404. Not probed:
  task.watch/stop (unchanged since 2.6.3), feedback routes, SSH hosts, MCP
  management. App impact: no new breakage — the session object, conversation,
  prompts, steer, cancel, compact, interactions, todos, sub-agents and files
  match 2.7.3 apart from additive fields; improvement tickets 214–217.
  Unit tests: `:app:testDebugUnitTest --rerun-tasks` — 1100 tests, 0
  failures, 1 skipped.

- 2026-11-23 re-verification on `2.7.3` (server 2.7.2 → 2.7.3; the nightly
  job's `pending-changelog.md` covered the 6 commits, reviewed via the GitHub
  API: `2348f531` keeps a session with a removed model open, `fce3af9e` adds
  the feedback routes and reply attribution, `f81c924b` reports MCP OAuth tool
  state, the rest is desktop/web UI and CI; throwaway sessions created with
  `metadata.cwd=/path/to/project` and deleted after probing; live probes
  over REST and WebSocket against `127.0.0.1:58627`, server started
  `2026-11-23T19:23:56.698Z`). Drift found: no core-loop wire-shape change.
  Verified live: `/meta` (8 capabilities including `feedback`, 18 features,
  unchanged flags), config (`deepseek/deepseek-v4-flash`, `max`, `auto`, 3
  providers), models (12), the new `feedback_form` client config, flat/grouped
  and `fields` session lists, a corrupted `page_token` (`40922`),
  create/get/warnings/profile POST (`{session, agent}`), fork/archive/restore/
  delete, `:wait` idle `timeout_ms:0`, default and a 6 s busy wait, `/status`,
  `/snapshot`, `/tasks`, `/messages` and `/goal` all 404, turns REST, a full
  prompt round-trip (same frame set as 2.7.2), prompt idempotency (same id and
  body, `40927` on a changed body), the `kimi-code/k3` 403 turn + notice,
  queued steer, direct steer, `:cancel` busy/idle and `:abort` `40001`,
  compact `{}` and `{"instruction":…}` (system turn without `turn_number`,
  the agent `compacting` true/false frames) plus the empty and busy `40910`s,
  questions (pending list with and without `?status=pending`, an answer
  flattening to the option label, dismiss, re-answer `40902`, unknown
  `40404`), approvals (pending/ended frames, `approved`), the `TodoList` write
  and `{}` read (`todo` frames, `display.todo_list`), foreground/background
  sub-agents (`task` frames, `agent_refs`, the child's `turns`), files
  (upload, download 200, `Range` 206, delete → HTTP-404 `40407`, session
  media, an image prompt rewriting to `session_media`), subscribe order
  (response → pending interactions → `task.list`/`agent`/`context`/`goal`/
  `todo` → `turns`), pending interactions re-sent after a reconnect, `:reload`
  replaying the state frames and `turns`, the heartbeat `{"type":"ping"}`,
  unknown-session `40401`, malformed-subscribe `40001`, and the
  missing-`request_id` close (`invalid message`). Source-derived, not probed
  live: the 2.7.3
  `model.not_configured` subscribe notice and its model-less `agent` frame
  (needs a config edit and restart; shape from the upstream contract test),
  and the feedback routes beyond their `40001` validation envelope. App
  impact: no breakage; improvement ticket 213 (clear the dead per-session
  model when the notice arrives). Unit tests: ran
  `:app:testDebugUnitTest --rerun-tasks`, 1100 tests, 0 failures,
  1 skipped.

- 2026-11-20 re-verification on `2.7.2` (server 2.7.0 → 2.7.2; the nightly
  job's `pending-changelog.md` covered the 11 commits, reviewed via the
  GitHub API — `07e61204` flushes `:wait` state to disk, `170c729e`
  normalizes legacy turn-steer records before fork slicing, `f0ea8ac1` adds
  the internal `loop.drained`/`loop.idle` engine events (not forwarded by
  kap-server), the rest is desktop/TUI/web/CI; throwaway sessions created
  with `metadata.cwd=/path/to/project` and deleted after probing; live probes
  over REST and websocat against `127.0.0.1:58627`, server started
  `2026-11-20T19:23:54.093Z`). Drift found: no wire-shape change from 2.7.0;
  two 2.7.0 route changes missed by the previous report (client configs moved
  to `GET /api/v1/client-configs/{name}`; `GET|PATCH .../goal` removed), the
  compaction system turn omits `turn_number`, answered single questions
  flatten to the option label, a corrupted session-list `page_token` answers
  `40922`, and older stale text was corrected (`add-dir` and
  `mcp/servers/{id}:restart` 404, the MCP list is a bare array). Verified
  live: `/meta` (18 features, 7
  capabilities), config (`deepseek/deepseek-v4-flash`, `max`, `auto`, 3
  providers), models (12), tools (36 = 27 builtins + 9 MCP after a session
  ran), flat/grouped/`fields` session lists, create/get/profile/warnings,
  `:wait` idle + `timeout_ms:0` + a 15 s wait across a running turn (the
  ended turn readable afterwards), fork `{}` and `{"turn_index":0}` (same
  turn id and ordinal), archive/restore/delete global frames, turns REST, a
  full prompt round-trip (`session`/`updated` → `turn.started` → user
  `item.ended` → `agent` → `context` → tool `item.*`/`task` → empty
  `reasoning` → reply `item.*` → `turn.updated` → `turn.ended` → idle),
  queued steer (`prompts:steer` → next turn opener), direct `/steer`,
  `prompts:steer` idle `40402`, `:cancel` mid-turn (killed task, interrupted
  tool, `user_cancelled`) and idle `{"cancelled":false}`, `:abort` `40001`,
  compactions `{}` and `{"instruction":…}` (system turn, all counters, no
  `turn_number`), the empty-history `40910` and the busy-session `40910`,
  questions (pending REST list, `?status=pending` accepted, answer →
  `answered` with the option label, re-answer `40902`, unknown `40404`),
  approvals (pending/ended frames, `approved`, re-answer `40902`), the
  `TodoList` write and `{}` read (`todo` frames, `display.todo_list`),
  foreground/background sub-agents (`task` frames, `agent_refs`,
  `detached` true/false, REST `/tasks` 404), files (upload, download 200,
  `Range` 206, prompt image → `session_media` + `name`, delete → `40407`,
  session media 200), WS subscribe order (response → pending interactions →
  `task.list`/`agent`/`context`/`goal`/`todo` → `turns`), unknown-session
  `40401`, malformed subscribe `40001`, bare ping/pong, and the
  `kimi-code/k3` `provider.auth_error` turn + `notice`. Not probed: SSH
  hosts, MCP management, plugins, capabilities install, `task.watch`/`stop`
  (unchanged since 2.6.3), `:undo` beyond its `40911` boundary check.
  App impact: ticket 212 (client-configs route). Unit tests:
  `:app:testDebugUnitTest --rerun-tasks` — 1100 tests, 0 failures,
  1 skipped.

- 2026-11-19 re-verification on `2.7.0` (server 2.6.3 → 2.7.0; the nightly
  job's `pending-changelog.md` covered the 72 commits, reviewed through the
  public repo's raw files at tag `@moonshot-ai/kimi-code@2.7.0` and the API
  diffs of `f538d534`, `b9574579`, `2f33641b`, `84439d5f` and `baa7b4bc`;
  throwaway sessions created with `metadata.cwd=/path/to/project`; live
  probes over REST and websocat against `127.0.0.1:58627`, server started
  `2026-11-19T19:23:54.427Z`). Drift found: the 2.7 session/transport
  refactor. Verified live: `/meta` (18 features, 7 capabilities,
  `kimi_agent_protocol_version`, no `backend`), config, models (12),
  tools (36 = 27 builtins + 9 MCP), the flat and grouped session lists with
  `activity`/`sort`/`fields`/`archived_only`/`has_prompt`, create/get/fork/
  archive/restore/delete/profile, the compact session object, the removed
  `/status`, `/snapshot`, `/messages`, `/api/v2/sessions` (all 404), turns
  REST + live conversation frames (`turn.started` → tool `item.*` →
  `turn.ended`), `context` frames, the bare ping, `subscribe`/`response`,
  a full prompt round-trip, steer mid-tool-call, `:cancel` mid-turn
  (`cancelled:true`, interrupted step/turn, approval `cancelled`),
  `:cancel` idle (`cancelled:false`), `:abort` → `40001`, compact with `{}`
  and `{"instruction":…}` (system turn + counters when reported), both
  `40910`s (empty history, active turn), questions (pending frame + REST
  list, answered via the `option_id` union, `40902` on re-answer), approvals
  (approve, re-answer `40902`), todos (`{"todos":[…]}` write, `{}` read,
  `display.kind:"todo_list"`), foreground/background sub-agents (`task`
  frames, `agent_refs`, a background `notification` item), `task.watch`/
  `stop`/`unwatch`, files (upload, download 200, `Range` 206, prompt
  `session_media` rewrite, delete → `40407`), the unified global events
  (created/updated/archived/restored/deleted, `activity:"turn"`/`"idle"`/
  `"background"`, `pending_interaction`, `last_turn_outcome`), `:wait`
  (idle `timed_out:false`, busy `timeout_ms:0` → `timed_out:true`),
  workspaces (new `kind`/`additional_dirs`/`session_count`), title generate
  `40923` and search `50001`. Not probed: SSH hosts, MCP management,
  plugins, capabilities install, the `/kap.md` body.

- 2026-11-17 re-verification on `2.6.3` (server 2.5.3 → 2.6.3, the 2.6.x
  line reinstated after the 2026-11-13 withdrawal; throwaway sessions created
  with `metadata.cwd=/path/to/project` and deleted after probing; the nightly
  job's `pending-changelog.md` covered 2.5.3→2.6.3 (127 commits), reviewed via
  the GitHub API: the 2.6.0→2.6.3 slice is 28 commits and `a27bd82d` is the
  only one touching `packages/kap-server`'s wire code; live probes over REST
  and websocat against `127.0.0.1:58627`, server started
  `2026-11-17T19:23:56.275Z`). Drift found: **the 2.6.0 protocol is back**,
  plus the swarm task-forwarding fix. Verified live: no WS handshake or ack;
  `subscribe`/`unsubscribe` + `response`; unknown session 40401; malformed
  subscribe 40001; `subscribe_v2` ignored; bare ping/pong with a close after
  20 s of silence; the state-first subscribe order and duplicate-subscribe
  pending re-sends; the full prompt round-trip (`session.meta.updated` →
  `turn.started` → `item.ended` user_message → `agent` running →
  `work_changed` → `usage` → tool `item.started`/`delta`/`updated`/`ended` →
  `turn.updated` → reply `item.started`/`delta`/`ended` → `turn.ended` →
  `agent` idle → `work_changed` → `usage`); `item.delta field:"output"`;
  steer mid-text (step interrupted, `item.removed` for the partial reply,
  next turn opener), steer during a tool call, queued `prompts:steer`; abort
  (shell task killed, tool item interrupted, turn
  `outcome:"interrupted"`/`user_cancelled`, idle `{"aborted":true}`);
  `:compact` with `{}` (system turn, counters omitted) and
  `{"instruction":…}` (counters present, instruction echoed), both 40910s
  without `stack`; questions (pending/ended `interaction`, answer
  `{"q_0":{"kind":"single","option_id":…}}` → answered, dismiss →
  dismissed, re-answer 40902, unknown 40404, removed routes 404); approvals
  (manual Bash, approve, `40902`); `TodoList` full-list write and `{}` read
  (`Current todo list:`, `display.todo_list`); foreground and background
  `Agent` spawns (`task` frames, `agent_refs`, `task_id:null` on the
  foreground ended item and set on the background one, child
  `turns`/`task.list`/`agent`, unknown agent 40401); a two-member
  `AgentSwarm` (four `task` frames with `swarm_index`,
  `parent_tool_call_id`, `phase`, `agent_refs role:"member"`);
  `task.watch`/`task.output` byte offsets/`task.stop`/`task.unwatch`,
  `task.background` on a question task (`detached:true`); files (upload
  sniffed `text/plain`, download 200, `Range` 206, delete → 40407, session
  media 200, prompt image rewrite to `session_media` + `name`, file part →
  text notice, history `metadata.origin.attachments`); `turn_number` file
  history (`turn_id` → 40001, `phase=start|end`); messages (`page_size`,
  `before_id`, role filter after slicing, `messages/{id}` 40403); sessions
  (`page_size`/`before_id`, v2 flat + by_workspace, `usage`/`message_count`
  all zeros); `:fork` (`turn_index`) + `event.session.created`;
  archive/restore/delete with `event.session.restored`; `:undo` +
  `turns.removed`; `:btw`; `/children`; `title/generate` 40923; `/export`
  ZIP; search 50001; rating null; client_configs live; tools 36 = 27 + 9;
  models 12; config unchanged. `kimi-code/k3` still fails after the POST with
  `provider.auth_error` and now also sends a `notice` frame. **App impact:
  the chat is cut off again** (the app is still on the 2.5 transcript
  protocol); tickets 196–203 are the migration, 204–205 the improvements;
  194/195 re-scoped. Unit tests: `:app:testDebugUnitTest` passed, 1100 tests,
  0 failures, 1 skipped.
- 2026-11-12 re-verification on `2.6.0` (server 2.5.3 → 2.6.0; throwaway
  throwaway sessions created with `metadata.cwd=/path/to/project` and deleted
  after probing; the nightly job's `pending-changelog.md` covered 2.5.3→2.6.0
  (99 commits), reviewed via the GitHub API — `1dd55786` replaces the
  transcript service with conversation turns/items, `725194d7` drops the WS
  handshake and acks, `961b90f9`/`13590cde` rename the file-history turn
  parameter, `1424092e` adds `task_id`/`agent_refs` to tool calls, `aa125382`
  ends stopped tool calls `interrupted`, `881e61b4` adds the
  compaction-in-progress `40910`, `b9c18978` maps auth/Tower errors and drops
  stack traces, `795a214d` broadcasts `event.session.restored`,
  `c87878a7`/`afadca24` apply `agent_config` and bind the main agent at
  create, `f72dc7e1`/`8fc5e22f` add the `40930` reader-version guard, and
  `b263e80f` ports the agent-loop runtime; live probes over REST + a Node WS
  client against `127.0.0.1:58627`, server started
  `2026-11-12T19:23:35.935Z`). Drift found: the WS now has no handshake or
  ack (`subscribe`/`unsubscribe` with `request_id` → `response`; missing
  `request_id` closes 1008; malformed subscribe 40001); the transcript
  protocol is replaced by `turns`/`turn.*`/`item.*` (REST `/transcript`,
  `/transcript/ops`, `/transcript/user-messages` and `/transcript/plan` 404;
  `GET .../agents/{agent_id}/turns` is new); compaction is a `system` turn
  with `compacting` on the `agent` frame; a steer interrupts the active step,
  ends the turn and opens a new one with `placement:"opener"` (three probes);
  file-history requires `turn_number` and `turn_id` answers 40001; `prompt_id`
  submissions are idempotent; `event.session.restored` is broadcast; the
  session create binds `agent_config`; tool calls carry `task_id` and
  `agent_refs`; `notice` frames and `turns.removed`/`turns.failed` exist.
  Re-verified unchanged: auth 401s, `/meta` (5 flags, 17 features), config
  (`deepseek/deepseek-v4-flash`, `max`, `auto`), models (12), tools (36 =
  27 builtins + 9 MCP), sessions create/get/list/profile, v2 session table,
  archive/restore/delete, `:reload`, `:takeover`, messages (newest-first;
  `role` filter after paging; `messages/{id}` 40403; image `session_media` +
  `name` rewrite), prompt POST + queue snapshot + `prompts:steer` (40402 idle),
  abort (step interrupted, turn `outcome:"interrupted"`/`user_cancelled`),
  compact both bodies (`40910` empty, `40910` busy and another compaction,
  instruction echoed on the system item, `tokens_before`/`tokens_after`,
  `compacted_count`, history `compaction_summary`), questions (pending/ended
  interaction, answer → `answered`, re-answer `40902`, dismissal, removed
  `/questions` 404), approvals (manual Bash, pending/ended, `40902`), todo
  write and read (`input:{}` → `Current todo list:`, `display.todo_list`),
  foreground/background sub-agents (task frames, `agent_refs`,
  `detached` true/false, child `turns`, `task.watch` tail, `task.stop` →
  killed + notification turn), files (upload/download/delete → `40407`,
  prompt image rewrite, `Range`), interactions pending re-send after
  subscribe, WS heartbeat (bare ping/pong, close 1001 after 20 s silence),
  `unsubscribe`, global events (`session.meta.updated`, work_changed,
  created, archived, restored), `:undo` (`removed_turn_ids` +
  `turns.removed`), `:btw` (`{agent_id}`), `title/generate` (`40923`), and
  the managed `kimi-code/k3` alias failing with `provider.auth_error`
  (turn `failed`, `end_reason:"error"`; `deepseek/deepseek-v4-flash`
  completed). Search was not re-probed (out of scope; `50001` unchanged).
- 2026-11-10 re-verification on `2.5.3` (server 2.5.2 → 2.5.3; throwaway
  sessions created with `metadata.cwd=/path/to/project` and deleted after
  probing; the nightly job's `pending-changelog.md` covered 2.5.2→2.5.3
  (5 commits), reviewed via the GitHub API — `e1912c80` adds the direct
  steer route and the interrupt execution model, `1b5359d0` adds the
  transcript `reset` op, `c50a55bf` is Windows-only, `e3c3a120` the web-dist
  sync and `5af9942e` the release; live probes over REST + websocat against
  `127.0.0.1:58627`, server started `2026-11-10T19:23:55.224Z`). Drift
  found: the new `POST /api/v1/sessions/{id}/steer` route (idle = prompt
  POST, busy = queue+steer in one request, ACK `status:"running"` even when
  queued), steer now interrupting the active LLM step with
  `endReason:"steered"` and continuing in the same turn, append-only steer
  history in `GET .../messages`, the `reset` op in `transcript.ops` at turn
  ends with divergent live steps, and the `steerIfActive` relaxation to any
  active turn. Re-verified unchanged: auth 401s (missing + wrong token),
  `/meta` (5 flags, 17 features, same capabilities), config
  (`deepseek/deepseek-v4-flash`, effort `max`, permission `auto`, 3
  providers), models (12), tools (36 = 27 builtins + 9 MCP), session
  create/get/list (`page_size` + `has_more`), the v2 table (`view=
  by_workspace` groups + total), profile, fork with `turn_index`,
  reload/takeover/archive/restore, goal/warnings, messages (newest-first;
  the image prompt rewrite to `session_media` + `name` in the ACK and
  history), the full DeepSeek prompt round-trip (`prompt.upsert` →
  `turn.upsert` → undo markers → `step.upsert` → `frame.upsert`/`append` →
  completed step/turn/prompt; synchronous Bash `task` running/ended), the
  queued `prompts:steer` flow (steered while a Bash call ran: applied at the
  tool boundary, user frame in a new step of the same turn), direct
  `/steer` on an idle session, direct `/steer` mid-essay-stream (step
  `interrupted` `endReason:"steered"`, new step in the same turn), abort
  (interrupted step `endReason:"aborted"`, cancelled turn, `interruption`
  marker + undo reminder, aborted prompt, killed shell task; idle
  `{"aborted":true}`), both compaction bodies (`{}` and an instruction
  echoed in the `started` marker; `tokensAfter` matched the following
  `usage` frame — 24223 and 24308; both `40910`s with `stack`), questions
  (pending/ended `interaction` frames, `interaction.upsert`, answer via
  `answers.{"q_0":{"kind":"single","option_id":…}}` → `answered`, re-answer
  `40902`, dismiss → `dismissed`, unknown `40404`, `GET .../questions`
  404), approvals (manual `rm -rf`, pending/ended `interaction` frames,
  `approved`, re-answer `40902`), foreground and background sub-agents
  (`agent-0`/`agent-1` `transcript.reset` + `agent` frames, `task` frames
  with `kind:"subagent"`, `child_agent_id`, `detached` true/false; REST
  `/tasks` 404), the `TodoList` write contract and the read-only `input:{}`
  query (`display:{"kind":"todo_list"}`, `Current todo list:` output),
  files (upload with sniffed `media_type:"image/png"`, download 200, `Range`
  206, delete → `{"deleted":true}` then GET 404/`40407`, session media
  survives), WS hello (`client_hello` ack)/`subscribe_v2`/ack, unknown
  session `not_found`, malformed `code:1`, `transcript_since` resume (the
  reset op and heal ops replayed from seq 37), `unsubscribe_v2`,
  `task.watch`/`task.output`/`task.stop`/`task.unwatch`, `/status` and
  `/snapshot` and `/tasks` 404, `/transcript` (same key set),
  `/transcript/ops`, `/transcript/user-messages`, `/transcript/plan`, search
  (`50001`, disabled) and rating (`{"appearance":null}` on `turn_id:"t0"`).
  The managed `kimi-code/k3` alias still fails ~1.7 s after the POST with
  `provider.auth_error` (step `endReason:"error"` + `endMessage`, turn
  `failed` with the subscription message, a `marker:"notice"` error item);
  the checks otherwise used `deepseek/deepseek-v4-flash`. **App impact: none
  breaks; one improvement ticket (185 — direct steer route).** Unit tests:
  `:app:testDebugUnitTest` — 1083 tests, 0 failures, 1 skipped. The first
  full run flaked once on `SessionListViewModelTest.show more pages five
  sessions at a time` (`TimeoutCancellationException`, unrelated to the wire
  shapes); that class passed in isolation and the full suite passed on
  rerun.

- 2026-11-06 re-verification on `2.5.2` (server 2.5.1 → 2.5.2; throwaway
  sessions created with `metadata.cwd=/path/to/project` and deleted after
  probing; the nightly job's `pending-changelog.md` covered 2.5.1→2.5.2
  (3 commits), reviewed via the GitHub API — the only code commit `7b906ea3`
  touches `packages/agent-core-v2` (MCP service, tool registry, tool-select,
  tool contract), `ef10107d` is the web-dist sync and `1c142a00` the release
  commit; no `packages/kap-server` or protocol-definition change; live probes
  over REST + websocat against `127.0.0.1:58627`, server started
  `2026-11-06T19:23:39.783Z`). Drift found: **none on the wire** — every
  endpoint and frame shape below is byte-identical to 2.5.1. The release's
  one engine behavior change (same-name tool updates pinned for a running
  session) adds only the source-derived `tool_update_pending` injection
  variant, which was not triggered here. Re-verified unchanged: auth 401s
  (missing + wrong token), `/meta` (5 flags, 17 features, same capabilities),
  config (`deepseek/deepseek-v4-flash`, effort `max`, permission `auto`,
  3 providers), models (12), tools (36 = 27 builtins + 9 MCP), session
  create/get/list/profile, the v2 session table (flat, grouped,
  `fields=id,archived`), fork with `turn_index` (broadcasts
  `event.session.created`), archive/restore, goal/warnings, messages
  (newest-first; the image prompt rewrite to `session_media` + `name` in the
  ACK and history), a full DeepSeek prompt round-trip (prompt.upsert →
  turn.upsert → undo marker → step.upsert → frame.upsert/append → completed
  step/turn/prompt; the synchronous Bash call emitted `task` running/ended
  frames), steer (queued → completed with `steeredAt`, user text frame with
  `promptIds` in the same turn), abort (interrupted step with
  `endReason:"aborted"`, cancelled turn, interruption marker, aborted prompt;
  idle `:abort` → `{"aborted":true}`), both compaction bodies (`{}` and an
  instruction echo; both `40910`s with `stack`; `tokensAfter` matched the
  following `usage` frame and the compaction summary message), questions
  (pending/ended `interaction` frames, `interaction.upsert`, answer →
  `outcome:"answered"`, re-answer `40902`, dismiss → `outcome:"dismissed"`,
  unknown id `40404`), approvals (manual Bash, pending/ended `interaction`
  frames; `40902` on a re-answer), foreground and background sub-agents
  (`agent-0`/`agent-1` `transcript.reset` + `agent` frames, `task` frames
  with `kind:"subagent"`, `child_agent_id`, `detached` true/false; no
  `subagent.*` frames; REST `/tasks` 404), the `TodoList` write contract and
  a read-only `input:{}` query (both with `display:{"kind":"todo_list"}`),
  the `task.watch`/`task.stop` control frames (`task.output` byte offsets and
  a `response` carrying the task), files (upload with sniffed
  `media_type:"image/png"`, download 200, `Range` 206, delete → 
  `{"deleted":true}` then GET 404, session media 200 and surviving the
  upload's delete), WS hello/`subscribe_v2`/ack, unknown-session
  `not_found`, malformed `code:1`, `transcript_since` resume (from seq 197
  the server sent batches 198–200 then the ack, no `transcript.reset`; a
  future cursor fell back to `transcript.reset`), `unsubscribe_v2`,
  `/transcript` (same 2.5.0 key set), `/transcript/ops`,
  `/transcript/user-messages`, `/transcript/plan`, session rating
  (`{"appearance":null}`) and search (`50001`, still disabled). The managed
  `kimi-code/k3` alias still fails with `provider.auth_error` (turn
  `failed`, step `endReason:"error"`), while `Kimi Platform/kimi-k3`
  completed a turn. **App impact: none — no breakage ticket, no improvement
  ticket.** Unit tests: `:app:testDebugUnitTest --rerun-tasks` — 998 tests,
  0 failures, 4 skipped.

- 2026-11-05 re-verification on `2.5.1` (server 2.5.0 → 2.5.1; throwaway
  sessions created with `metadata.cwd=/path/to/project` and deleted after
  probing; the nightly job's `pending-changelog.md` covered
  2.5.0→2.5.1 (5 commits), reviewed via the GitHub API — the protocol-bearing
  commits are `6dad2c8d` (structured session media in tool results) and
  `b4e4a84f` (hide sessions of deleted workspaces); `2af56d29` is
  LLM-request serialization and the rest is the web bundle/release; live
  probes over REST + websocat against `127.0.0.1:58627`, server started
  `2026-11-05T19:23:54.678Z`). Drift found:
  (a) a `ReadMediaFile` tool result now carries
      `output:[{type:"text"}, {type:"image",source:{kind:"session_media",
      file_id}}, {type:"text"}]` in the live ops, the warm transcript and
      `/messages` `tool_result.output` (cold-fold parity is source-derived);
      session media download → 200; base64/https/audio stay text;
  (b) `GET /api/v1/sessions` and `GET /api/v2/sessions` (flat, grouped,
      `fields=id,archived`) hide sessions whose workspace was deleted;
      `GET .../{id}` still serves them with `metadata.cwd`;
  (c) two doc corrections from the same probes: the transcript interaction
      entity's approval `request` is camelCase
      (`id/sessionId/agentId/turnId/toolCallId/toolName/action/display`, no
      `expires_at`), and `transcript.reset.snapshot.interactions` is the full
      entity list (ended interactions included), with pending ones re-sent as
      standalone frames after the ack.
  Re-verified unchanged: auth, `/meta` (5 flags, 17 features), config
  (`deepseek/deepseek-v4-flash`, effort `max`, permission `auto`), models
  (12), tools (36 = 27 builtins + 9 MCP), session create/get/list/profile,
  the v2 session table, messages (newest-first; the prompt image rewrite to
  `session_media` + `name`), a full DeepSeek prompt round-trip
  (prompt.upsert → turn.upsert → undo marker → step.upsert →
  frame.upsert/append → completed step/turn/prompt; the synchronous Bash call
  emitted `task` running/ended frames), steer (queued → completed with
  `steeredAt`, user text frame with `promptIds` in the same turn), abort
  (interrupted step, cancelled turn, interruption marker, aborted prompt;
  idle `:abort` → `{"aborted":true}`), both compaction bodies (`{}` and an
  instruction echo; both `40910`s with `stack`; `tokensAfter` matched the
  following `usage` frame and the compaction_summary message), questions
  (pending/ended `interaction` frames, `interaction.upsert`, answer →
  `outcome:"answered"`, re-answer `40902`, dismiss → `outcome:"dismissed"`,
  subscribe-while-pending reset), approvals (manual Bash, pending/ended
  `interaction` frames; no `permission.approval.*` frames), foreground and
  background sub-agents (`agent-0`/`agent-1` `transcript.reset` + `agent`
  frames, `task` frames with `kind:"subagent"`, `child_agent_id`, `detached`
  true/false; no `subagent.*` frames), the `TodoList` write contract and a
  read-only `input:{}` query, files (upload/download/`Range` 206/delete →
  `40407`, session media 200), WS hello/`subscribe_v2`/ack, unknown-session
  `not_found`, malformed `code:1`, and `transcript_since` resume (from seq 55
  the server sent batches 56–60 then the ack, no `transcript.reset`). The
  managed `kimi-code/k3` alias still fails with `provider.auth_error` (turn
  `failed`, step `endReason:"error"`), while `Kimi Platform/kimi-k3` completes.
  **App impact: none — no breakage ticket. One improvement ticket: 184
  (render tool-result `session_media` images).**
  Unit tests: `:app:testDebugUnitTest --rerun-tasks` — 998 tests, 0 failures,
  4 skipped.

- 2026-11-04 re-verification on `2.5.0` (server 2.4.1 → 2.5.0; throwaway
  sessions created with `metadata.cwd=/path/to/project` and deleted after;
  the nightly job's `pending-changelog.md` covered 2.4.1→2.5.0 (69 commits),
  reviewed via the GitHub API with the protocol-bearing commits
  `8535bd79`, `ebc2a9f9`, `011b1d41`, `e24e1e19` and `be89803b`; live probes
  over REST + websocat against `127.0.0.1:58627`, server started
  `2026-11-04T19:23:46.695Z`). **Breaking drift:** the WebSocket layer was
  rewritten — the raw `subscribe`/`unsubscribe` path (silently ignored
  now), the seq/epoch journal, cursor replay, `resync_required`, agent
  filters and every legacy turn/tool/prompt/subagent/task/compaction event
  are gone; `subscribe_v2` is the only session subscription and carries
  `transcript.reset`/`transcript.ops` plus the new flat `task.list`, `task`,
  `agent`, `usage`, `goal`, `todo` and `interaction` frames. `GET /status`,
  `GET /snapshot` and the whole REST task API are plain 404s; their data
  moved to `GET .../transcript` (`seq`, `interactions`,
  `pending_interactions`, `prompts`, `agents`), the flat frames and the
  `task.*` control frames. Compaction is a `marker:"compaction"` pair.
  Global search is disabled by default (`50001`). `:fork` now broadcasts
  `event.session.created`; `session.meta.updated` and
  `event.session.work_changed` are global pushes without a subscription.
  Drift found:
  (a) `subscribe` → no ack, no events; `subscribe_v2` → per-agent state
      frames, `transcript.reset`, ack (ack last); one session per frame;
      unknown session → `code:0` + `not_found`, malformed → `code:1`;
  (b) no `seq`/`epoch` on any session or global frame; replay only via
      `transcript_since` (from seq 30 replayed 31–36 before the ack; a
      future 9999 produced no reset and only the ack);
  (c) `agent`/`usage`/`goal`/`todo` verbatim frames captured, including a
      child agent's `transcript.reset` (`seq:0`) as it announced itself;
  (d) `task.list`/`task` verbatim (shell and subagent, `detached`
      true/false, `child_agent_id`, `parent_tool_call_id`,
      `model`/`thinking`), `task.watch` → `response` + `task.output` (empty
      first chunk), `task.background` flips `detached`, `task.stop` →
      `outcome:"killed"`;
  (e) the full prompt round-trip (prompt.upsert → turn.upsert → undo marker
      → step.upsert → frame.upsert/append → completed step/turn/prompt),
      steer (queued→completed with `steeredAt`, user text frame with
      `promptIds`), abort (interrupted step, cancelled turn, aborted
      prompt, interruption marker, killed task), both compaction markers,
      approval and question interactions (pending/ended + `interaction.upsert`
      + task frames);
  (f) `GET .../transcript` on a running turn returns the live `running` turn
      and the `agents` roster (`main`, `agent-0`, `agent-1`);
      `GET .../transcript/ops` since 30 returns 31+; `/user-messages` and
      `/plan` answer their documented empty/normal shapes;
      `GET .../prompts` returns `{active, queued}`;
  (g) files upload/download/Range 206/delete → 40407/session media 200 and
      the `session_media` prompt rewrite are unchanged; the TodoList input
      and `todo_list` display are unchanged, and the `todo` frame fired
      three times for a three-step task;
  (h) global events (`event.session.created` on fork too,
      `event.session.archived`, `event.session.deleted`,
      `event.workspace.updated`, `session.meta.updated`,
      `event.session.work_changed`) arrive without a subscription and carry
      no `seq`/`epoch`;
  (i) search answers `50001` "global search is disabled …";
  (j) a `kimi-code/k3` prompt is accepted then fails with
      `provider.auth_error` in the transcript representation (step
      `interrupted` + `endReason:"error"`, turn `failed` + `error`, prompt
      `failed`), with no standalone `error` frame.
  Re-verified unchanged: auth, `/meta` (5 flags, 17 features), config,
  models (12), tools (36 = 27 builtins + 9 MCP), session
  create/get/list/archive/restore/delete/fork/profile, the v2 session
  table, workspaces, messages (newest-first), prompts POST/steer/abort,
  both `40910`s with `stack`, the interaction response route and its
  `40404`/`40902`/`40001` errors, files, and the v2 `prompt_id` ==
  `user_message_id` identity.
  **App impact: breaking — the chat has no live stream, no cold start
  (`/snapshot`, `/status` 404), the jobs screen has no `/tasks`, approvals
  and questions are still on the unreachable interaction surface, and
  search is disabled. Tickets 175–183 cover the migration; 171/172/173 are
  updated for the removed snapshot.**
  Unit tests: `:app:testDebugUnitTest --rerun-tasks` — 998 tests, 0 failures,
  4 skipped. The suite does not exercise the removed routes or the socket
  frame dispatch end to end, so it does not catch this drift; the tickets
  above carry the migration tests.

- 2026-10-30 re-verification on `2.4.1` (server 2.4.0 → 2.4.1; throwaway
  sessions `session_0d923d75-…`, `session_ae1dd2d4-…`,
  `session_c221914f-…`, `session_926d017c-…`, `session_0d4d620b-…`,
  `session_3282d15a-…`, `session_2a04406f-…`, `session_50a8c086-…`,
  `session_f47cf281-…`, `session_74a7d234-…`, `session_8dfe1187-…`,
  `session_3bc8967d-…`, `session_acf99dac-…`, `session_6896cadc-…`, all
  created with `metadata.cwd=/path/to/project`; the nightly job's
  `pending-changelog.md` covered 2.4.0→2.4.1 (4 commits), reviewed via the
  GitHub API — 140 changed files, none under `packages/kap-server/src` or the
  wire definitions; live probes over REST + Node's built-in WebSocket
  against `127.0.0.1:58627`). **No wire drift found**: no route, frame type,
  field or enum changed. Content-only changes: (a) a single Read now caps at
  ~25k tokens/100k chars (a 210,000-char file returned 99,613 chars); the
  notice is the model-facing `note`, absent from `tool.result`; (b)
  Edit/Write gained the same model-facing `note`, absent from the wire; (c)
  the compaction summary prefix reads "Do not redo work it reports as done
  or re-run checks it reports as passed; …" on both 2.4.0 and 2.4.1 (quote
  refreshed); (d) `turn.steer` was observed after the steered-message
  `context.spliced`, before the new `turn.step.started`; (e) a
  `kimi-code/k3` prompt is accepted and then fails ~4 s later with
  `turn.ended reason:"failed"` + `provider.auth_error` + a standalone `error`
  frame (the POST itself is `code:0`) — same as 2.4.0. Re-verified unchanged:
  meta, config, models (12), tools (35 = 26 builtins + 9 MCP), sessions
  create/get/list/status/snapshot/messages, the v2 session table (flat +
  `by_workspace`), workspaces, search, the prompt round-trip
  (TodoList/Write/Edit/Read: 6 tool calls, 294 frames; `agent.created` on the
  cold sub-agent session, no `streaming` phase), steer (`prompt.queued`
  `queueLength:1`, `prompt.steered`, `turn.steer`, `prompt.completed` with the
  original id), abort (mid-approval → `outcome:"cancelled"`, idle
  `{"aborted":true}`), compaction `{}` and instruction (splice keys,
  `result` fields, empty/busy `40910` with `stack`), approvals (pending →
  POST → ended, legacy `permission.approval.*` alongside), questions
  (pending → answer → `response.answers` keyed by question text; options may
  carry an optional `description`), foreground + background sub-agents
  (`subagent.*`/`task.*`, REST `/tasks` list/get/`:cancel` →
  `status:"killed"`/`"cancelled"`, the snapshot roster), files (upload
  sniffed `text/plain`/`image/png`, download 200, `Range` 206, session media
  200, delete → `40407`, prompt notice + `session_media` rewrite,
  `origin.attachments`), WS hello/subscribe/ack, cursor replay (from seq 40
  re-delivered 43–44), future-cursor `resync_required`, and the
  `client_hello` ack (`{accepted_subscriptions:[], resync_required:[],
  cursors:{}}`).
- 2026-10-28 re-verification on `2.4.0` (server 2.3.3 → 2.4.0; throwaway
  sessions `session_0b0a0493-…`, `session_e27cced3-…`, `session_9415ea78-…`,
  `session_b3b293e0-…`, `session_ddb95bd4-…`, `session_088406ec-…`, and a
  deleted lifecycle session, all created with
  `metadata.cwd=/path/to/project`; the nightly job's
  `pending-changelog.md` covered 2.3.1→2.4.0 (49 commits), reviewed via the
  GitHub API; the post-2.3.3 slice is 10 commits with two protocol files
  touched — `461c6e92` (`packages/kap-server`: interaction frame/route) and
  `78b72fe4` (`routes/prompts.ts`: `swarm_mode`); live probes over REST +
  Node's built-in WebSocket against `127.0.0.1:58627`).
  Drift found (one breaking interaction change, one additive prompt field):
  (a) **breaking** — `event.approval.*` / `event.question.*` removed and
      replaced by the flat `interaction` frame; `POST .../approvals/{id}`,
      `POST .../questions/{id}`, `POST .../questions/{id}:dismiss`,
      `GET .../approvals`, `GET .../questions` removed; one
      `POST .../interactions/{id}` remains (`{kind:"approval",decision,…}` /
      `{kind:"question",answers|dismissed}` → `{outcome, ended_at}`).
      Verbatim pending/ended captures for both kinds in Interactions; the
      error paths `40404` unknown id, `40902` ended, `40001` kind mismatch,
      and the old routes' plain HTTP 404s were exercised live. Pending
      interactions are re-sent after every accepted subscribe ack.
      `permission.approval.requested`/`.resolved` still ride the durable
      stream unchanged; the v2 frames were observed next to the new ones.
      Abort with a pending approval → `outcome:"cancelled"` /
      `response:{decision:"cancelled"}`; abort with a pending question →
      `outcome:"dismissed"`, no `response`;
  (b) `swarm_mode` on the prompt POST is applied now (true→`/status`
      `swarm_mode:true`, false→false); up to 2.3.3 it was ignored;
  (c) engine behavior: plan mode is user-only and every plan waits for
      review — an `ExitPlanMode` approval carries
      `tool_input_display:{kind:"plan_review",plan,path}` (verbatim in
      Interactions), and `POST .../profile {"agent_config":{"plan_mode":true}}`
      still enters plan mode;
  (d) idle sessions unload after 30 min
      (`KIMI_CODE_SESSION_IDLE_RECLAIM_MS`) and resume transparently;
  (e) content drift: 35 tools on an initialized agent (26 builtins + 9 MCP;
      `ReadMediaFile` absent), 12 models, `default_model`
      `deepseek/deepseek-v4-flash`, `/meta` 5 flags and 17 features; a
      `kimi-code/k3` prompt still failed with `provider.auth_error` / HTTP
      403 subscription text, so the turn probes ran on DeepSeek.
  Re-verified unchanged: meta, config, sessions
  create/get/list/status/snapshot, `40401`, `:reload` (idle, session DTO),
  `:takeover` (idle `{taken_over:true}`), `:archive`/`:restore`, `:delete`
  plus the `__global__` `event.session.deleted`, a full prompt round-trip
  (`agent.created` → `agent.status.updated` → `prompt.submitted` →
  `session.meta.updated` → `turn.started` → `context.spliced` →
  `prompt.started` → steps/deltas → `turn.ended` → `work_changed` →
  `prompt.completed`; no `streaming` phase), queueing + steer
  (`prompt.queued` `queueLength:1`, `prompt.steered` reusing the queued id,
  `turn.steer` with `inTurn:true` and the same `messageId`), running and idle
  `:abort`, both compaction bodies (`tokensAfter` 29740 == post-compact
  `context_tokens`, instruction echo, wholesale splice) and both `40910`s
  with `stack`, questions (answer → `answered` + `response.answers` keyed by
  question text, dismiss → `dismissed`, re-dismiss `40902`, unknown id
  `40404`), approvals (approve and reject, both `interaction` pairs, the
  snapshot `pending_approvals` item and `pending_interaction:"approval"`),
  files (upload sniffed `media_type`, download 200, `Range` 206, prompt
  `session_media` rewrite with `name`, delete → legacy route 404 while the
  session media route still serves), the TodoList write
  (`{"todos":[{"title","status"}]}` with `done`), foreground + background
  sub-agents (`subagent.spawned` with `taskId`/`model`/`thinkingEffort`,
  `subagent.completed` with `resultSummary`/`usage`/`contextTokens`,
  `task.started` → `background.task.started` → `task.terminated` →
  `background.task.terminated` → `task.notified`), REST `/tasks`, the v2
  session table (`{items, has_more, next_page_token, total}`), workspaces,
  global search (`index_state` ready, `stale:true`), and WS
  hello/subscribe/ack/cursor-resume (replay from seq 65 re-delivered 66–68
  before the ack; future seq → standalone `resync_required`
  `epoch_changed` then the ack listing it).
- 2026-10-28 re-verification on `2.3.3` (server 2.3.1 → 2.3.3; throwaway
  sessions `session_dac7161d-…`, `session_805f6cb8-…`, and
  `session_1e35eb75-…` created with `metadata.cwd=/path/to/project`, all
  `:delete`d after; the nightly job's
  `pending-changelog.md` fetch WORKED, 13 commits between
  `@moonshot-ai/kimi-code@2.3.1` and `…@2.3.3`, reviewed via the GitHub API;
  only `packages/kap-server/src/services/clientConfigs.ts` changed among the
  client-facing protocol files: `f895f305` and `0051ef10`; live probes over
  REST + websocat against `127.0.0.1:58627`).
  Drift found (all additive; nothing breaks the Android app):
  (a) `model_switch_confirm` rules now require `session_type`
      (`old`/`new`/`all`), accept `*` wildcards in `from`/`to`, and may carry
      `warning`; the live config is populated and includes `new`-session and
      `old`-session rules for `k3.1-pro-highspeed`, plus an `old`-session rule
      for the K3.1 series (verbatim capture in Client configs);
  (b) new registered client config `effort_switch_confirm` returns enabled
      descriptions for `low`/`high`/`max` and one wildcard `old`-session
      confirmation rule (verbatim capture in Client configs);
  (c) engine behavior: AgentSwarm requires user-enabled swarm mode, rejected
      swarm calls with no spawned members are hidden, and the model is told
      to launch `Agent` only on explicit request. No wire type or field
      changed;
  (d) content drift: 12 models (K3.1 highspeed display now includes
      "2x Usage Cost", both K3.1 defaults `high`), `default_model`
      `deepseek/deepseek-v4-flash`, and 36 tools on an initialized agent
      (27 builtins + 9 MCP, `ReadMediaFile` absent);
  (e) provider state: a `kimi-code/k3` prompt failed instantly with
      `provider.auth_error` / HTTP 403 subscription text; the round-trip then
      ran on the configured `deepseek/deepseek-v4-flash`. Envelope and turn
      failure shapes were unchanged.
  Re-verified unchanged: meta (5 flags, 17 features), config
  (`thinking.effort:"max"`, `default_permission_mode:"auto"`, no feedback
  survey or title keys), sessions create/get/list/status/snapshot
  (`last_seq:1`, `as_of_seq:2`), `40401` without `stack`, `:reload` on an
  idle session (session DTO, `last_seq:0`) and on an unknown session
  (`40401` with `stack`), a full prompt
  round-trip (`prompt.submitted` → `session.meta.updated` → `turn.started` →
  `context.spliced` → `prompt.started` → steps → `turn.ended` with `traceId`
  → `work_changed` → `prompt.completed`), the TodoList write with
  `{"todos":[{status,title}]}` and its `Todo list updated.` result prose,
  queueing plus `prompt.steered` (the queued prompt seeded the next turn
  after abort, so no `turn.steer` fired), running and idle `:abort`, compact
  with `{}` (`tokensAfter` 30413) and `{"instruction":…}` (`tokensAfter`
  30298), both `40910`s with `stack`, questions (answer, re-answer `40902`,
  dismiss `40909`, re-dismiss `40902`, snapshot items), the manual approval
  round-trip (`tool_call_id` → `40404`, approval → both resolved frames),
  files (upload, download byte match, `Range` 206, delete → `40407`, session
  media survives upload deletion), foreground and background sub-agents
  (`subagent.*`, `turn.started` on the agent id, task cancel and terminal
  `40904`), `/tasks`, session rating `evaluate` (all `{"appearance":null}`),
  idle `:takeover` `{"taken_over":true}`, the lifecycle events
  (`event.session.created`, global `event.session.deleted` with camelCase
  `sessionId`), and WS hello/subscribe/ack (`protocol_version:2`,
  `heartbeat_ms:10000`; cursor 100 replayed 101–217 before the ack; a future
  cursor produced standalone `resync_required` `epoch_changed` then the ack).
  Unit tests: `:app:testDebugUnitTest --rerun-tasks` ran 959 tests, 2 failed,
  4 skipped. The failures are `ChatViewModelTest.a swarm's members all link
  to the one call from the cold-start roster` (deterministic, no element in
  the expected UI list) and `SubagentViewModelTest.the store entry flows into
  the ui state` (passed when rerun alone). Neither test touches a DTO or
  parser changed by this protocol audit, and no app source was changed in
  this run.
- 2026-10-23 re-verification on `2.3.1` (server 2.3.0 → 2.3.1; throwaway
  sessions created with `metadata.cwd=/path/to/project`, all eleven
  `:delete`d after; the nightly job's `pending-changelog.md` fetch WORKED —
  4 commits between the annotated tags `@moonshot-ai/kimi-code@2.3.0` →
  `…@2.3.1`, diffs reviewed in full via the GitHub API: `c569bab5`
  (`:takeover` route, zombie-occupancy fix, trust decoupling,
  `KIMI_CODE_SESSION_LOCK`), `0e3980e7` (`clientDisplayName` on the 40931
  holder + message text), `c445cae0` web-dist sync, `684bae9e` release CI;
  live probes over REST + websocat against `127.0.0.1:58627`, plus
  `kimi -S <id> -m kimi-code/k3 -p` CLI turns to exercise the occupancy
  lock).
  Drift found (all additive or behavioral; nothing breaks the Android app):
  (a) new route `POST :takeover` — idle `{taken_over:true}`, unknown `40401`
      with `stack`, live-CLI-held → lock file evicted and the retried prompt
      ran; takeover by the holding process itself is a no-op (all verified
      live);
  (b) 40931 `details.holder` gained optional `clientDisplayName` and the
      `msg` names it — verbatim envelope in the drift section; the embedded
      server's own holds read "Kimi Code Web"; a dead-pid lock was reclaimed
      live mid-probe;
  (c) workspaces trust round-trip re-verified (the resolver no longer
      materializes the runtime — behavioral, same wire);
  (d) content drift: models catalog 12 entries (`kimi-code/k3.1-pro` +
      `k3.1-pro-highspeed` new, no `upgrade` on any); `model_switch_confirm`
      client config now POPULATED (`enable:true`, k3*/kimi-for-coding* →
      k3.1-pro* rules with en/zh hints — was `config:null` on 2.3.0); tools
      catalog 36 on a fresh session (27 builtins + 9 MCP);
  (e) first-time itemization: the create route briefly holds a server-side
      lock (`clientDisplayName:"Kimi Code Web"`), released when the session
      goes idle.
  Re-verified unchanged, most byte-for-byte: meta (5 flags, 17 features —
  only `server_version` differs), the config projection, sessions
  create/get/list (`last_seq` `1` fresh detail / `0` list), `40401` without
  `stack` on the get path, `/status`, the snapshot (top-level keys, real
  `session.usage`, busy `in_flight_turn` capture), messages history
  (newest-first), prompts POST + ACK, one full prompt round-trip (the
  documented skeleton verbatim — `prompt.submitted` → `session.meta.updated`
  → `turn.started` with `promptId` → `context.spliced` → `prompt.started` →
  steps/deltas → `turn.step.completed` → `turn.ended` with `traceId` →
  idle `work_changed` → `prompt.completed`), prompt queueing + steer
  (`queueLength`, `{"steered":true}` ACK, single-steer id reuse,
  `prompt.steered` seq 15 before `turn.steer` seq 20 with the `inTurn:true`
  origin), mid-run `:abort` (interrupted sequence verbatim) plus idle
  `{"aborted":true}`, compact `{"instruction":…}` (instant ACK, instruction
  echo, splice, `compaction.completed` `result` with `tokensAfter` 30415)
  plus both `40910`s with `stack`, the questions flow (pending poll with
  `agent_id`, answer → `resolved:true`, dismiss → `40909` +
  `dismissed:true`, re-dismiss AND answer-after-dismiss → `40902`,
  `event.question.requested`/`answered` frames), the manual-approval
  round-trip (`approval_<uuid>` split intact, `tool_call_id` POST → `40404`,
  `approved` → both resolved frames), files (upload sniffed `image/png`,
  `session_media` projection with `name` in the ACK AND history, download
  200, `Range` 206, delete → `{"deleted":true}`, `40407` at HTTP 404), the
  TodoList contract (verbatim `{"todos":[{status,title}]}` in history
  `tool_use` parts), foreground + background sub-agent lifecycles
  (`subagent.spawned` with `taskId`/`model`/`thinkingEffort:"max"`,
  `task.started` → `background.task.started`), REST `/tasks` list, the
  workspaces list, global search (`index_state`), the v2 grouped session
  table, the lifecycle events (`event.session.created`,
  `event.session.deleted` on `__global__` with camelCase `sessionId`), and
  WS hello/subscribe/ack/cursor-resume (`protocol_version: 2`,
  `heartbeat_ms` 10000; replay from seq 2 re-delivered 3–15 in order before
  the ack; future-seq cursor → standalone `resync_required` `epoch_changed`
  then the ack listing it; heartbeat-timeout silence re-observed — frames
  stop ~30 s in without pongs; a 5 s pong feeder keeps the socket alive).
  Tooling notes: websocat 1.14 needs `-H="Authorization: …"` (equals form —
  the space-separated form eats the header as the URL and fails with "No URL
  specified"); a CLI resumed against a session created for a different cwd
  refuses with "created under a different directory" — `cd` into the
  session's cwd first; a CLI `-p` turn without `-m` may die with
  `model.not_configured` after taking the lock (the dead-pid reclaim then
  makes the probe silently pass — check the holder pid against the CLI pid).
- 2026-10-22 re-verification on `2.3.0` (server 2.2.0 → 2.3.0; throwaway
  sessions `session_074efb5c-…` / `session_76b4f3bc-…` created with
  `metadata.cwd=/path/to/project`, both `:delete`d after; the
  nightly job's `pending-changelog.md` fetch FAILED again (missing tag or
  network), so the 33 upstream commits between the tags were enumerated
  from a `--filter=blob:none` clone of the public repo (annotated tags
  `@moonshot-ai/kimi-code@2.2.0` → `472192c3…`, `…@2.3.0` → `b5e28fd6…`)
  and the 20 touching `packages/kap-server`/`packages/agent-core-v2`
  reviewed in full; live probes over REST + websocat against
  `127.0.0.1:58627`, plus a second `kimi -p` CLI process to exercise the
  occupancy lock; the wire-relevant commits are `df0ff3c5` (occupancy lock,
  40931/40932, envelope `details`), `18c6d642` (`:reload`), `ce0834a8`
  (`/rating` + `disable_feedback_survey`), `3f80896a` (`/client_configs`),
  `0327e8e9` (model `upgrade` / `retired_default`), `5710c549` (WS
  event-state eviction) — see the drift section above).
  Drift found (all additive or behavioral; nothing breaks the Android app):
  (a) new route `POST :reload` — idle answers the session DTO, busy answers
      40901 with `stack` (both verified live);
  (b) new route `POST /api/v1/sessions/{id}/rating` — `evaluate` with four
      turn-id spellings all answered `{"appearance":null}`, unknown turn ids
      are not errors;
  (c) new route `POST /api/v1/client_configs` — `model_switch_confirm` AND
      an unregistered name both answer `config:null` on this server;
  (d) 40931 verified live end-to-end: a `kimi -p` CLI turn held the session
      lock (`~/.kimi-code/locks/sessions/<id>.lock`, holder JSON verbatim in
      the drift section), the server prompt POST answered 40931 with
      `details.holder.clientIdentity:"kimi_code_cli"`; after the CLI exited
      the same POST succeeded. 40932 NOT returned by prompts — a prompt
      after the CLI appended a turn self-healed (`code:0`), confirming the
      `reloadOnStale` wrap; only `:undo` surfaces it (not probed);
  (e) schema-derived, absent live: model-item `upgrade`,
      `event.model_catalog.changed` `retired_default`, config
      `disable_feedback_survey` (no key when unset — verified live);
  (f) behavioral: archived session subscribe → `not_found`; cursor-resume
      replay still works across archive/restore AND across the stale-reload
      (the replay included the reload's `agent.disposed` frame);
  (g) content drift: tools catalog 37 entries on an initialized agent (28
      builtins — `ReadMediaFile` back — + 9 MCP: tavily 5, kiln 4); v2
      table `activity.model` read `null` (not `""`) on one never-opened
      session.
  Re-verified unchanged, most byte-for-byte: `/api/v1/meta` (5 flags —
  `notify_user`/`wait_for`/`subagent_fork`/`tower`/`tool-select`; 17
  features — only `server_version` differs), the config projection
  (`default_model` `kimi-code/k3-256k`, `thinking.effort` `"max"`,
  `default_permission_mode` `"auto"`, providers redacted, the `models` map),
  the models catalog (10 entries, same item shape, no `upgrade`), sessions
  create/get/list (`last_seq` `1` on a fresh detail, `0` on the list),
  `40401` without `stack`, `/status` (`permission` flips `auto`→`manual`
  via profile, pushing the 2.2.0 `agent.status.updated` `permission`
  variant), the snapshot (top-level keys, real `session.usage`
  `context_tokens` 28950/`context_limit` 1048576, busy `in_flight_turn`
  with `current_prompt_id`/`running_tools`, the completed roster entry with
  `output_preview`), messages history (newest-first; the steered message
  persisted with the queued prompt's own id; `date_change` +
  `permission_mode` injections; no text-part `meta` — hook-less server),
  prompts POST + ACK (`prompt_id` == `user_message_id`, `status`
  `running`/`queued`, `content` echo), one full prompt round-trip (the
  documented skeleton — `prompt.submitted` → `session.meta.updated` →
  `turn.started` with `promptId` → `context.spliced` → `prompt.started` →
  steps/deltas → `turn.step.completed` with the full `llm*` timing block +
  `usage` → `turn.ended` with `traceId` → idle `work_changed` →
  `prompt.completed`; no `streaming` phase), prompt queueing + steer
  (`prompt.queued` `queueLength`, `{"steered":true}` ACK, single-steer id
  reuse, `prompt.steered` before `turn.steer` with the `inTurn:true`
  origin), mid-run `:abort` (`turn.step.interrupted` `aborted` →
  `turn.ended` `cancelled`/`user_cancelled` → interruption-reminder splice
  with `ownerPromptId` → `prompt.aborted`) plus idle `:abort`
  `{"aborted":true}`, compact with `{}` AND `{"instruction":"Keep the probe
  findings."}` (instant empty ACK, instruction echo, wholesale
  `context.spliced` — id-less `compaction_summary` +
  `compaction_continuation` —, `compaction.completed` `result`,
  `tokensAfter` 30205 == post-compact `context_tokens`, the busy AND empty
  `40910`s with `stack`), the questions flow end-to-end (pending poll with
  `agent_id`, `question_<uuid>` ≠ `tool_call_id`, answer →
  `{"resolved":true}`, re-answer `40902`, dismiss `40909` +
  `dismissed:true`, re-dismiss `40902`, all three `event.question.*`
  frames), the manual-approval round-trip (`approval_<uuid>` split intact,
  `tool_call_id` POST → `40404`, `approved` → both resolved frames), files
  (upload with sniffed `media_type`, the `session_media` projection with
  `name` in the ACK echo AND history, download 200, `Range` 206, delete →
  `40407` at HTTP 404, the media copy surviving the upload's delete), the
  TodoList contract (verbatim `{"todos":[{status,title}]}`), foreground +
  background sub-agent lifecycles (`subagent.spawned` with
  `taskId`/`model`/`thinkingEffort:"max"`, `subagent.started`,
  `subagent.completed` with `resultSummary`/`usage`/`contextTokens`,
  `task.started` → `background.task.started` → `task.terminated` →
  `background.task.terminated`), REST `/tasks` list (all the
  0.39.0/0.36.1 fields incl. `run_in_background`/`agent_id`/
  `subagent_type`/`parent_tool_call_id`), the per-agent transcript (steps
  carry `usage` + `llmTiming`; top-level `agents`/`attachments`/
  `interactions`/`prompts`/`tasks`/`todos` intact), the turn file-history
  routes (`{changes[], recorded}`, no `enabled`), the workspaces list,
  global search (`index_state` intact), the v2 grouped session table
  (`groups[]`, `activity.model`), the lifecycle events
  (`event.session.created`, `:delete` → `{"deleted":true}` +
  `event.session.deleted` with camelCase `sessionId` on the `__global__`
  envelope), and WS hello/subscribe/ack/cursor-resume
  (`protocol_version: 2`, `heartbeat_ms` 10000; replay before the ack;
  future-seq cursor → standalone `resync_required` `epoch_changed` then the
  ack listing it; the heartbeat-timeout silence re-observed — frames stop
  ~30 s in when pongs go unanswered). **App impact: none — three
  improvement tickets (166/167/168, filed by this drift run's earlier
  session); no breakage tickets.**
- 2026-10-14 re-verification on `2.2.0` (server 2.1.1 → 2.2.0; throwaway
  sessions `session_ec4c69c0-…` / `session_2796ca8f-…` created with
  `metadata.cwd=/path/to/project`, both `:delete`d after; the nightly
  job's `pending-changelog.md` fetch FAILED (missing tag or network), so
  the 36 upstream commits between the tags were enumerated and reviewed
  directly via the GitHub compare/commits API; live probes over REST +
  websocat against `127.0.0.1:58627`; the wire-relevant commits are
  `a940f2ff` (`agent.status.updated` `permission`), `06ebfc82` (text-part
  `meta` + hook folding), `e3bf50c0` (interruption-reminder
  `ownerPromptId`), `20a2cea7` (WaitFor 90 s cap) — the rest is
  wire-invisible here (NotifyUser/tower flags off, remote-control and
  fs-list routes out of scope, TUI/CLI churn) — see the drift section
  above).
  Drift found (all additive or behavioral; nothing breaks the Android
  app):
  (a) `agent.status.updated` fires on permission-mode changes carrying
      `"permission":"<mode>"` — verified live twice: `POST .../profile`
      `{"agent_config":{"permission_mode":"manual"}}` pushed the frame at
      seq 90 (verbatim in the drift section), the `"auto"` write pushed
      its twin; the app never modeled the field (ignoreUnknownKeys) —
      ticket 165 consumes it;
  (b) the interruption `<system-reminder>` history entry's
      `metadata.origin` carries `ownerPromptId` — verified live in
      `GET .../messages` after an `:abort`
      (`{"kind":"injection","variant":"interruption","ownerPromptId":"msg_01M4XYSMNQ3MCK6DFGQ2776DPG"}`);
  (c) history text parts may carry `meta` (skill-activation /
      UserPromptSubmit-hook markers) — source-derived only: this server
      runs no such hooks and no skill prompts were sent, so nothing new
      appeared on the wire;
  (d) WaitFor capped at 90 s and ended early by new input — engine
      behavior (wire shape unchanged; not probed live — the app never
      parses WaitFor results);
  (e) behavioral: `default_permission_mode` now reads `"auto"` (was
      `"yolo"`), and under auto mode the model is reminded not to call
      `AskUserQuestion` — verified live: a cake-or-pie prompt on an
      `auto` session completed with zero question events; the same prompt
      after `POST .../profile {"agent_config":{"permission_mode":"manual"}}`
      surfaced the full questions flow (pending poll with `agent_id`,
      answer → `{"resolved":true}`, re-answer `40902`, dismiss `40909` +
      `dismissed:true`, re-dismiss `40902`, all three `event.question.*`
      frames);
  (f) tools-catalog content drift: 36 entries on an initialized agent —
      27 builtins + 9 MCP tools (tavily 5, kiln 4); `ReadMediaFile` out of
      the catalog again (2.1.1 had it, 28 builtins); `NotifyUser` still
      gated off.
  Re-verified unchanged, most byte-for-byte: `/api/v1/meta` (5 flags —
  `notify_user`/`wait_for`/`subagent_fork`/`tower`/`tool-select`; 17
  features — only `server_version` differs), the config projection
  (`default_model` `kimi-code/k3-256k`, `thinking.effort` `"max"`,
  providers redacted), the models catalog (10 entries), sessions
  create/get/list (`last_seq` `1` on a fresh detail, `0` on the list),
  `40401` without `stack`, `/status` (`thinking_level` `""` fresh,
  `max_context_tokens` 262144, `permission` `"auto"`), the snapshot
  (top-level keys `as_of_seq`/`epoch`/`in_flight_turn`/`messages`/
  `pending_approvals`/`pending_questions`/`session`/`subagents`, real
  `session.usage`, busy `in_flight_turn` with `running_tools`,
  `messages:{items, has_more}`, empty roster once terminal), messages
  history (newest-first, `has_more`), prompts POST + ACK (`prompt_id` ==
  `user_message_id`, `content` echo, `created_at`), one full prompt
  round-trip (the documented skeleton — `session.meta.updated` →
  `prompt.submitted` → `turn.started` with `promptId` → `context.spliced`
  (user message + `date_change` + `permission_mode` injections) →
  `prompt.started` → steps → `tool.call.started`/`tool.result` →
  `turn.step.completed` → `turn.ended` with `traceId` → idle
  `work_changed` → `prompt.completed`; no `streaming` phase), prompt
  queueing + steer (`prompt.queued` `queueLength`, `prompt.steered` with
  the 2.0.1 `messageId` id-reuse, `context.spliced` then `turn.steer`
  with `inTurn:true`/`promptIds`/`turnId`, same-turn continuation, one
  `prompt.completed` with the original id), mid-run `:abort`
  (`turn.step.interrupted` → `turn.ended` `cancelled`/`user_cancelled` →
  interruption-reminder splice → `prompt.aborted`) plus idle `:abort`
  `{"aborted":true}`, compact with `{}` AND `{"instruction":"keep the
  todo plan"}` (instant empty ACK, `compaction.started` with the
  instruction echo, wholesale `context.spliced` — id-less
  `compaction_summary` + `compaction_continuation` injection —,
  `compaction.completed` with the full `result` block, `tokensAfter`
  29708 == post-compact `context_tokens`, both `40910`s with `stack`),
  the manual-approval round-trip (pending poll item with `agent_id`,
  `approval_<uuid>` ≠ `tool_call_id`, `tool_call_id` POST → `40404`,
  `approved` → `event.approval.resolved` +
  `permission.approval.resolved`), files (upload sniffed `media_type`,
  download 200, `Range` 206, delete `{"deleted":true}`, `40407` at HTTP
  404 after delete, the image `session_media` projection with `name` in
  the ACK AND history, the media copy surviving the upload's delete —
  session-media route 200 with the same 69 bytes), the TodoList contract
  (verbatim `{"todos":[{status,title}]}` with the `todo_list` display),
  foreground + background sub-agents (full lifecycles:
  `subagent.spawned` with `taskId`/`model`/`thinkingEffort:"max"`,
  `subagent.completed` with `resultSummary`/`usage`/`contextTokens`,
  `task.started` → `background.task.started` → `task.terminated` →
  `background.task.terminated` → `task.notified` with the "Wall time:"
  prefix; the cancel sequence verbatim — `subagent.cancelled` →
  `task.terminated` `"killed"` → `background.task.terminated` →
  `task.notified` `"task.killed"`), REST `/tasks` list/get
  `with_output`/`:cancel` (`{"cancelled":true}`; `40904` on an
  already-finished task; REST `status:"cancelled"` after), the v2
  grouped session table (`groups[]` + `total`, `activity.model`), the
  workspaces list, the per-agent transcript (completed steps carry
  `usage` + `llmTiming`), the tools catalog (36 entries), the session
  lifecycle events (`event.session.created` at seq 1 on the new
  session's own stream, `:delete` → `{"deleted":true}` + global
  `event.session.deleted` with camelCase `sessionId`), and WS
  hello/heartbeat/subscribe/ack/cursor-resume (`protocol_version: 2`,
  `heartbeat_ms` 10000; replay from seq 290 re-delivered 291+ in order
  before the ack; future-seq cursor → standalone `resync_required`
  `epoch_changed` then the ack listing it; the heartbeat-timeout close
  re-observed — pings at +10 s/+20 s after the last inbound frame, close
  before +30 s; verification nit: websocat keeps its process alive on a
  held-open stdin FIFO after the server closes, so liveness must be
  judged by the close message / missing acks, not the process).
- 2026-09-24 re-verification on `2.1.1` (server 2.0.2 → 2.1.1; throwaway
  sessions `session_97ade091-…` / `session_36a02184-…` /
  `session_e8f1813c-…` / `session_18e4c056-…` / `session_d80d9dd8-…` /
  `session_a292eb77-…` created with `metadata.cwd=/path/to/project`, all
  `:delete`d after; guided by the nightly job's `pending-changelog.md` — 28
  upstream commits between the tags, reviewed via the GitHub API; live
  probes over REST + websocat against `127.0.0.1:58627`; the wire-relevant
  commits are `b428bfd0` (transcript step `timing`→`llmTiming` + cold-fold
  usage/timing), `895e9d9b` (durable `subagent.*` events + swarm restore +
  transcript `lost` marking), `0dc4d4fb` ("Wall time:" headers),
  `6a52dd78` (`auto_session_title` config), `994287ac` (fork `titleKind`)
  and `6a214b85` (wireCache stack overflow); the rest is wire-invisible —
  see the drift section above).
  Drift found (all additive or prose; nothing breaks the Android app):
  (a) transcript steps carry `usage` + renamed `llmTiming` — verified live
      on the warm path (verbatim step in the drift section); the cold-fold
      inclusion is source-derived (`foldFacts.ts`/`groupTurns.ts`); the
      app parses neither field;
  (b) `subagent.spawned`/`started`/`cancelled` are durable and now ride the
      cursor-resume replay — verified live: a resume from seq 50 replayed
      them at seqs 68/69/84; shapes unchanged;
  (c) `task.notified` `body` and the `<notification>` history XML open with
      `Wall time: N.NNN seconds` (verbatim `"Wall time: 14.559 seconds\n…"`
      on a killed-agent notification; also on completed bash/agent); the
      task tools' output text prepends the same header; the model-facing
      tool-result header stays engine→LLM-only — WS `tool.result.output`
      and history `tool_result.output` verified byte-clean of it, and the
      background stubs still head with `task_id:` (live AND history);
  (d) `auto_session_title` accepted by the config REST schema but absent
      from this server's GET projection (titles on by default);
  (e) tools-catalog content drift: 37 entries initialized / 36 fresh (was
      38/37 on 2.0.2) — same 28/27 builtins, 9 MCP tools (tavily back to 5,
      `tavily_feedback` gone; kiln 4) — host MCP config, not the release.
  Re-verified unchanged, most byte-for-byte: `/api/v1/meta` (5 flags, 17
  features — only `server_version` differs), config projection, sessions
  create/get/list (`last_seq` `1` on a fresh detail, `0` on the list),
  `40401` without `stack`, `/status`, the snapshot (top-level keys, real
  `session.usage`, busy `in_flight_turn` with thinking text,
  `pending_approvals` item with `agent_id`, empty roster once terminal),
  messages history (newest-first; media parts with `name`), prompts POST +
  ACK, one full prompt round-trip (the documented skeleton —
  `session.meta.updated` → `prompt.submitted` → `turn.started` →
  `context.spliced` → `prompt.started` → steps/deltas → `tool.*` →
  `turn.ended` → `prompt.completed`), prompt queueing + steer
  (`prompt.queued` `queueLength`, `prompt.steered` with `messageId` == the
  queued id, `turn.steer` with the 2.0.1 identity set, `prompt.completed`
  with the original id), mid-run `:abort` (`turn.step.interrupted` →
  `turn.ended` `cancelled`/`user_cancelled` → interruption-reminder splice
  → `prompt.aborted`) plus idle `:abort` `{"aborted":true}`, compact with
  `{}` and with `{"instruction":…}` (instant empty ACK, instruction echo in
  `compaction.started`, wholesale splice with the id-less
  `compaction_summary` + `compaction_continuation`, `tokensAfter` 29431 ==
  post-compaction `context_tokens`, both `40910`s with `stack`), the
  questions flow end-to-end (pending poll with `agent_id`, `single` answer
  → `{"resolved":true}`, dismiss `40909`, re-answer/re-dismiss `40902`,
  all three `event.question.*` frames), the manual-approval round-trip
  (`approval_<uuid>` ≠ `tool_call_id`, `tool_call_id` POST → `40404`,
  `approved` → both resolved frames, the snapshot item), files (upload with
  sniffed `media_type`, download 200, `Range` 206, delete, `40407` at HTTP
  404 after delete, the image `session_media` projection with `name` in the
  ACK echo AND history, the media copy surviving the upload's delete), the
  TodoList contract (verbatim `{"todos":[{status,title}]}` + the
  `todo_list` display), foreground + background sub-agent lifecycles
  (`subagent.spawned` with `taskId`/`model`/`thinkingEffort:"max"`,
  `subagent.completed` with `resultSummary`/`usage`/`contextTokens`, the
  cancel sequence `prompt.aborted` → `subagent.cancelled` →
  `task.terminated` `killed` → task-origin notification turn verbatim),
  REST `/tasks` list, the v2 grouped session table, the models catalog (10
  entries), the lifecycle events (`event.session.created` at seq 1,
  `:delete` → `{"deleted":true}` + global `event.session.deleted` with
  camelCase `sessionId`), and WS hello/subscribe/ack/cursor-resume
  (`protocol_version: 2`, `heartbeat_ms` 10000; replay from seq 50
  re-delivered 51+ in order before the ack; future-seq cursor → standalone
  `resync_required` `epoch_changed` then the ack listing it; the
  heartbeat-timeout close re-observed on a silent subscriber).
  **App impact: none — every 2.1.1 change is additive on payloads the app
  either ignores wholesale or parses defensively (`ignoreUnknownKeys`).
  No tickets filed.**
  Unit tests: `:app:testDebugUnitTest` green — 957 tests, 0 failures
  (forced full re-run, `--rerun-tasks`; counts from the JUnit XML of that
  execution).

- 2026-09-19 re-verification on `2.0.2` (server 2.0.1 → 2.0.2; throwaway
  session `session_29a30643-…` created with `metadata.cwd=/path/to/project`,
  `:delete`d after; guided by the nightly job's `pending-changelog.md` — 12
  upstream commits between the tags, reviewed via the GitHub API; live probes
  over REST + websocat against `127.0.0.1:58627`; the wire-relevant commits
  are `2cedfaf1` (`agent_id` on approval/question wire items + interaction
  events bypassing agent filters), `2502d215` (v3 WS + `/history` revert),
  `97212596` (no `turn.steer` for an unconsumed steer), `9df7a9cc` (turn-id
  floor + cold-transcript fold) and `88a7d932` (compaction pre-shrink).
  Verified live: the v3 handshake refused and `/history` 404; the v2
  hello/subscribe/ack unchanged (`protocol_version: 2`, `heartbeat_ms`
  10000); session create/get/list/`/status`/messages unchanged; the full
  questions flow (pending poll, answer → `resolved:true`,
  `event.question.answered` keyed by question text, dismiss → `40909`,
  `event.question.requested` verbatim with the new `agent_id`); the approval
  round-trip (`/approvals?status=pending` item with `agent_id`, decision
  `approved` → `resolved:true`, `event.approval.requested` verbatim with
  `agent_id`, `event.approval.resolved` + the v2 duplicate; a bogus decision
  `40001`s listing `"approved"|"rejected"|"cancelled"`); the snapshot
  (top-level keys unchanged; `pending_questions`/`pending_approvals` items
  carry `agent_id`); a single-prompt steer (`prompt.steered` with
  `messageId` == the queued id → `turn.steer` with the 2.0.1 identity set,
  unchanged); compact with `{}` and with an instruction
  (`compaction.started` `"trigger":"manual"` → `context.spliced` →
  `compaction.completed` with the summary, unchanged); `:abort`; and the
  heartbeat-timeout close (a subscriber that never answers pings is dropped
  after ~20 s, as documented since 0.35.0).

- 2026-09-18 re-verification on `2.0.1` (server 2.0.0 → 2.0.1; throwaway
  sessions `session_81a2130c-…` / `session_516ea33e-…` /
  `session_cd550cb1-…` created with `metadata.cwd=/path/to/project`, all
  `:delete`d after; guided by the nightly job's `pending-changelog.md` — 21
  upstream commits between the tags, reviewed via the GitHub API; live probes
  over REST + websocat against `127.0.0.1:58627`; the wire-relevant commits
  are `3cc6b2a3` (turn `traceId`), `53e5e3fc`/`60f2a632`/`73ebe9ab` (steer
  message-identity pairing), `c5ad17f0` (provider `api_key_env`), `92c3c59b`
  (catalog provider `base_url`), `86e08208` (yolo approves unanalyzable
  bash), `e3f48a22` (session-delete hang fix) and `5108cad9` (search sync
  cap); the rest are wire-invisible — see the drift section above).
  Drift found (all additive; nothing breaks the Android app):
  (a) `turn.ended` gained optional `traceId` — present on every
      `turn.ended` of this run, main and sub-agent turns alike;
      `turn.started` does not carry one;
  (b) steer message-identity pairing — `prompt.steered` gained `messageId`;
      `turn.steer` gained `messageId`/`promptIds`/`turnId` and an
      `{"kind":"user","inTurn":true}` origin; the `context.spliced` steered
      message and history carry that same id and origin. A **single** steer
      reuses the queued prompt's own id (verbatim seq 15/18/19 on
      `session_516ea33e-…`, id `msg_01M2V0F8B40WBPS5J5QC2RPZJ9`); a
      **multi-prompt** steer mints a fresh ULID for the merged message
      (verbatim seq 106/116/117 on `session_cd550cb1-…`,
      `msg_01M2V1PDZGA1RG0KQKQ6659RSF` merging
      `msg_01M2V1PDS79PZE7QERNKYNY208` + `msg_01M2V1PDV6A77QW94DX088AMW9`).
      Sequence unchanged since 2.0.0: `prompt.steered` → step completes →
      `context.spliced` → `turn.steer` → new step in the same turn →
      `turn.ended` → `prompt.completed` with the original prompt id;
  (c) provider config/catalog fields (source-reviewed, routes out of scope):
      optional `api_key_env` on provider config values; required-nullable
      `base_url` on models.dev catalog provider items;
  (d) behavioral, wire shape unchanged — yolo auto-approves unanalyzable bash
      (`86e08208`; dangerous verdicts still ask), `:delete` no longer hangs
      (`e3f48a22`), search sync caps at 500 sessions/cycle (`5108cad9`);
  (e) undo behavior (TUI-only, source-derived from `sessions.test.ts`, not
      probed live): an `:undo` count of 2/3 reaching into a steered turn now
      answers `40911` instead of partially undoing.
  Re-verified unchanged, most byte-for-byte: auth 401s (missing + wrong
  token), `/api/v1/meta` (5 flags, 17 features — only `server_version`
  differs), the models catalog (10 entries), config (`default_model`
  `kimi-code/k3-256k`, `thinking.effort` `"max"`, `default_permission_mode`
  `"yolo"`), sessions create/get/list (`last_seq` `1` on a fresh detail, `0`
  on the list), `40401` without `stack`, `/status`, the snapshot (top-level
  keys, real `session.usage`, the sub-agent roster), the full prompt
  round-trip skeleton (no `streaming` phase), the questions flow end-to-end
  (pending poll, answer → `resolved:true`, re-answer/re-dismiss `40902`,
  dismiss `40909` + `dismissed:true`, all three `event.question.*` frames),
  the manual-approval round-trip (`approval_<uuid>` split, `tool_call_id`
  POST → `40404`, both resolved frames, the snapshot item), files (upload,
  download 200, `Range` 206, delete, `40407` at HTTP 404 after delete, the
  `session_media` projection with `name` in the ACK and history, the media
  copy surviving the upload's delete), the TodoList contract (verbatim
  `{"todos":[{status,title}]}`), foreground + background sub-agent lifecycles
  (verbatim `subagent.cancelled`, unchanged shape), REST `/tasks` list/get
  `with_output`, the v2 grouped session table, the v3 spot-check (WS hello
  `protocol_version:"3"` + `/history` `{messages, has_more}`), the lifecycle
  events (`event.session.created` at seq 1, `event.session.deleted` with
  camelCase `sessionId`), WS hello/subscribe/ack/cursor-resume
  (`protocol_version: 2`, `heartbeat_ms` 10000; replay of seqs 131–136 before
  the ack; future-seq cursor → standalone `resync_required` `epoch_changed`
  then the ack listing it), compact (instruction echo, wholesale splice with
  the id-less `compaction_summary` + `compaction_continuation`,
  `tokensAfter` 31496 == post-compact `context_tokens`, both `40910`s with
  `stack`), and the transcript's steered frames keeping `promptIds`. **App
  impact: none — every 2.0.1 change is additive on payloads the app either
  ignores wholesale (it never reads `prompt.steered`/`turn.steer`, and
  `TurnEndedPayload` reads only `reason`) or parses with
  `ignoreUnknownKeys`. No tickets filed.**
  Unit tests: `:app:testDebugUnitTest` green — 886 tests, 0 failures
  (task UP-TO-DATE against the current tree; counts from the JUnit XML of
  that execution).

- 2026-09-17 re-verification on `2.0.0` (server 0.43.1 → 2.0.0; throwaway
  sessions `session_2c247ce5-…` / `session_894f3d11-…` /
  `session_bfd7170d-…` created with `metadata.cwd=/path/to/project`, all
  `:delete`d after; guided by the nightly job's `pending-changelog.md` — 29
  upstream commits between the tags, reviewed via the GitHub API; live probes
  over REST + websocat against `127.0.0.1:58627`; the wire-relevant commits
  are `7d174ac9` (subagent scope LRU + `subagent.cancelled`), `41eac5d2`
  (prompt `metadata` / clientMetadata), `2bb6e12c` (steer event order swap),
  `5653c739` (image upload as file refs — engine↔LLM internal,
  wire-invisible), `540133f0` (kosong optional media names — wire-invisible),
  and `1c7e996a`/`cafd9b5a`/`0cf413f7`/`bd061789` (transcript-projection
  fixes — history rendering internals); the rest are wire-invisible
  refactors).
  Drift found (all additive; nothing breaks the Android app — it ignores
  unknown event types/fields):
  (a) new WS event `subagent.cancelled` `{type, time, subagentId,
      agentId:"main", sessionId}` — fires on REST `:cancel` of a running
      foreground AND background sub-agent; previously cancels produced no
      terminal `subagent.*` event at all. Foreground sequence:
      `prompt.aborted` → `subagent.cancelled` → Agent `tool.result`
      (`status: failed`, `stop_reason: cancelled`, `isError:true`);
      background sequence: `subagent.cancelled` → `task.terminated`
      (`status:"killed"`) → `background.task.terminated` → task-origin
      notification turn + `task.notified` (`task.killed`). Post-cancel the
      snapshot roster entry reads `"status":"cancelled","subagent_phase":"cancelled"`
      (new live-observed phase) and REST `/tasks/{id}` shows
      `status:"cancelled"` (verbatim captures in Sub-agents);
  (b) prompt POST `metadata` field — arbitrary client JSON object echoed on
      the ACK as `data.metadata` and riding `prompt.submitted`/
      `prompt.queued` as `clientMetadata:[<metadata>]`, the
      `context.spliced` origin, history `metadata.origin.clientMetadata` and
      the transcript origin payloads; absent everywhere when not sent
      (verbatim frame in Prompts);
  (c) steer event order swap — `prompt.steered` now precedes `turn.steer`
      (observed seq 42 then 43; was the reverse since 0.43.0); everything
      else about steer unchanged;
  (d) `turn.step.completed` now routinely carries `llmClientBlockedMs`
      (schema-optional since 0.43.1; first live observation this run);
  (e) doc correction, not 2.0.0 drift — the legacy `GET /api/v1/files/{id}`
      answers HTTP 404 + `{"code":40407,"msg":"file not found"}` after
      delete (the media route the same); the route source is identical at
      both tags, the doc's old HTTP-200-envelope claim was wrong;
  (f) tools catalog content drift (server-config only, not wire shape) — 38
      tools on an initialized agent (28 builtins incl. `ReadMediaFile` + 10
      MCP: tavily gained `tavily_feedback`, kiln has 4), 37 on a fresh
      never-prompted session (27 builtins + 10 MCP).
  Re-verified unchanged, most byte-for-byte: auth 401s (missing + wrong
  token), `/api/v1/meta` (5 flags, 17 features — only `server_version`
  differs), the models catalog (10 entries), config (`default_model`
  `kimi-code/k3-256k`, `thinking.effort` `"max"`, `default_permission_mode`
  `"yolo"`), sessions create/get/list (`last_seq` `1` on a fresh detail, `0`
  on the list), `40401` without `stack`, `/status` (fresh session
  `thinking_level` `""`, `max_context_tokens` 262144), the snapshot
  (top-level keys, real `session.usage`), the full prompt round-trip
  skeleton (`session.meta.updated` → `prompt.submitted` → `turn.started`
  with `promptId` → `context.spliced` → `prompt.started` → steps → `tool.*`
  → `turn.ended` → `prompt.completed`; no `streaming` phase; `date_change`
  injection), mid-run and idle `:abort`, compact (instant ACK, instruction
  echo, wholesale splice with `compaction_summary` +
  `compaction_continuation`, `tokensAfter` == `context_tokens`, both
  `40910`s), questions end-to-end (pending poll, answer, dismiss `40909`,
  re-answer/re-dismiss `40902`, the `multi_select` omission rule), approvals
  (`approval_<uuid>` split, `tool_call_id` POST → `40404`, both resolved
  frames), files (sniffed `media_type` upload, download 200, `Range` 206,
  delete, `session_media` with `name`, the media copy surviving the upload's
  delete), the TodoList contract, foreground + background sub-agent
  lifecycles (`subagent.spawned` with `taskId`/`model`/
  `thinkingEffort:"max"`, `subagent.completed` with `resultSummary`/`usage`/
  `contextTokens`), REST `/tasks` list/get `with_output`, the v2 grouped
  session table, the v3 spot-check (WS hello `protocol_version:"3"` +
  `/history` `{messages, has_more}`), the lifecycle events
  (`event.session.created` at seq 1, `:delete` → `event.session.deleted`
  with camelCase `sessionId`), and WS hello/subscribe/ack/cursor-resume
  (`protocol_version: 2`, `heartbeat_ms` 10000; replay before the ack;
  future-seq cursor → standalone `resync_required` `epoch_changed` then the
  ack). **App impact: none — the data layer already parses
  `subagent.cancelled` defensively and maps roster phase `"cancelled"`;
  prompt `metadata`, the steer order swap and `llmClientBlockedMs` are all
  ignored safely (`ignoreUnknownKeys`). No tickets filed.**
  Unit tests: `:app:testDebugUnitTest` green — 886 tests, 0 failures,
  4 skipped (task UP-TO-DATE against the current tree; counts from the
  JUnit XML of that execution).

- 2026-09-15 re-verification on `0.43.1` (server 0.43.0 → 0.43.1; throwaway
  sessions `session_f067fe3d-…` and `session_dc97867b-…` in
  `/path/to/project`, both `:delete`d after; guided by the upstream
  0.43.0→0.43.1 diff — 14 commits; the only core-loop-wire one is `1336be38`
  (indexed search results verified against session sources), the rest is
  wire-invisible here: `f2486241` (session event bus sharding — the v1
  broadcaster file and the bus publish path are byte-identical between the
  tags), `82ec469e` (swarm-cancel CLI crash), `0725ef1c` (tower roster
  identity, flag off here), `513e71ed` (`secondary_model` effort
  validation), `bb0c66a1` (managed-usage quota payload — touches the
  `/oauth` route, out of scope), `486dcd26` (pi-tui re-baseline),
  `26a28419` (web-dist sync)).
  Drift found: **none in shape**. The search fix verified live: a unique
  token planted in two sessions — after one was `:delete`d, the global
  index returned only the live session's hits (user + assistant) across two
  refresh cycles, and container search on the deleted session answered
  `code:0` with zero items. First-time itemizations (additive, predate
  0.43.1 in the engine source): the compact splice's trailing
  `compaction_continuation` `<system-reminder>` injection (no `id`, not
  persisted in history); sub-agent `prompt.completed` frames with internal
  prompt ids and `agentId:"agent-89"/"agent-90"` on the session channel
  (the behavior documented in Sub-agents — re-observed verbatim, no
  matching `prompt.submitted`); a single-select question item echoing the
  model's explicit `"multi_select":false`; and a cross-turn re-resolve of a
  resolved question answering `40405` where a same-turn re-resolve answers
  `40902` (the resolved-interaction registry evicts older entries — both
  codes are long documented, the app maps both generically). Re-verified
  unchanged, most byte-for-byte: auth 401s (missing + wrong token), meta (5
  flags, 17 features — byte-similar apart from `server_version`), models
  catalog (10 entries), config (`default_model` `kimi-code/k3-256k`,
  `thinking.effort` `"max"`, `default_permission_mode` `"yolo"`), sessions
  create/get/list (`last_seq` real on the detail path — `1` fresh; list
  still `0`), `40401` without `stack`, both compact `40910`s with `stack`
  (empty + busy), `/status`, the full snapshot (top-level keys, real
  `session.usage` omitting `total_cost_usd`/`turn_count`, busy
  `in_flight_turn` with `running_tools`, empty pending/roster lists),
  messages history (newest-first; `origin.attachments` on the attachment
  message; the `date_change` injection with today's `localDate` re-spliced
  on the session's first turn), prompts POST + ACK (`prompt_id` == `user_message_id`), one full
  prompt round-trip (the documented skeleton — `session.meta.updated` →
  `prompt.submitted` → `turn.started` with always-on `promptId` →
  `context.spliced` → `prompt.started` → steps/deltas →
  `tool.call.started`/`tool.progress`/`tool.result` → `turn.ended` →
  `prompt.completed`; no `streaming` phase), prompt queueing + steer
  (`prompt.queued` `queueLength:1`, `turn.steer` `{input, origin}`,
  `prompt.steered` with `activePromptId`/`promptIds`/`steeredAt`,
  `prompt.completed` with the original id), mid-run `:abort`
  (`turn.step.interrupted` → `turn.ended` `cancelled`/`user_cancelled` →
  interruption-reminder splice → `prompt.aborted`) plus idle `:abort`
  `{"aborted":true}`, compact with `{"instruction":…}` (instant empty ACK,
  instruction echo in `compaction.started`, wholesale `context.spliced` —
  summary without `id`, the prefix sentence intact — `compaction.completed`
  with the full `result` block, `tokensAfter` 30144 == post-compaction
  `context_tokens`, the persisted `compaction_summary` history message),
  the questions flow end-to-end (`question_<uuid>` ≠ `tool_call_id`,
  pending poll, `single` answer → `{"resolved":true}` with the label
  flattened, dismiss `40909`, re-dismiss/re-answer `40902`, all three
  `event.question.*`), the manual-approval round-trip (`approval_<uuid>` ≠
  `tool_call_id` on both frames and the snapshot `pending_approvals` item,
  `tool_call_id` POST → `40404`, `approved` → both resolved frames), files
  upload (sniffed `media_type`)/download/`Range` 206/delete/`40407` after
  delete + the image `session_media` projection with `name` in the ACK echo
  AND history + the upload-id reuse + the media copy surviving the upload's
  delete, foreground + background sub-agents (full lifecycles:
  `subagent.spawned` with `taskId`/`model`/`thinkingEffort:"max"`/
  `runInBackground`, `subagent.started`/`completed`, `task.started` →
  `background.task.started` → `task.terminated` →
  `background.task.terminated`, mid-turn notification splice +
  `task.notified`, REST `/tasks` list with `run_in_background`/`agent_id`/
  `subagent_type`/`parent_tool_call_id`), the TodoList contract
  (`{"todos":[{status,title}…]}` verbatim), the tools catalog (37 on the
  initialized agent — 28 builtins incl. `ReadMediaFile` + 9 MCP; 36 on a
  fresh never-prompted session, the documented liveness caveat), the v2
  grouped session table, the v3 spot-check (`/api/v3/ws` hello
  `protocol_version:"3"` + `GET .../history` `{messages, has_more}`), the
  session lifecycle events (`event.session.created` on the new session's
  own stream at `seq:1`, `:delete` → `{"deleted":true}` + global
  `event.session.deleted` with camelCase `sessionId`), and WS
  hello/heartbeat/subscribe/ack/cursor-resume (10 s `ping`s; replay from
  seq 236 re-delivered 237+ in order before the ack; future-seq cursor →
  standalone `resync_required` `epoch_changed` then the ack listing it).
  **App impact: no breakage, no new tickets** — the only wire change is on
  a route the app never calls, and every first-time itemization lands in
  territory the app already tolerates (unknown `prompt.*` frames ignored,
  reminder envelopes stripped, `multi_select` decoded optional).
  `:app:testDebugUnitTest` — 805 tests, 0 failures (4 skipped). Tooling:
  websocat with a fifo pong feeder whose writer fd stays open for the
  feeder's lifetime — the open-per-write variant races websocat into an
  stdin-EOF disconnect mid-capture. Watch item re-confirmed: a prompt-level
  `permission_mode:"manual"` stays sticky for the session's later turns
  (reset via `POST .../profile`).

- 2026-09-14 re-verification on `0.43.0` (server 0.42.0 → 0.43.0;
  throwaway sessions `session_c0ea7090-…` and `session_85f66878-…` in
  `/path/to/project`, both `:delete`d after; guided by the upstream
  0.42.0→0.43.0 diff — 38 commits; the wire-relevant ones are `64505e36`
  (v3 WS + history API), `56ed9549` (`streaming` phase kind removed),
  `46233953` (prompt-queue fold: `40903` + prompt-POST auth prechecks
  removed, `turn.steer` emitted), `2d4d799a`/`cd0d4a1d` (hidden `think`
  summary parts omitted from v1 history), `6126472c` (`auto_session_title`
  graduated) and `9296e687` (`dynamically_loaded_tools` capability).
  Drift found and documented inline in the 0.42.0→0.43.0 section above:
  (a) additive opt-in v3 protocol (`WS /api/v3/ws` hello +
      `GET .../history`; v2 byte-untouched);
  (b) `agent.status.updated` `streaming` phase kind gone — zero observed
      across this run's round-trips;
  (c) `40903` gone — idle `:abort` answers `{"aborted":true}`;
  (d) new `turn.steer` frame before `prompt.steered` (`{input, origin}`);
  (e) `40401` envelopes without `stack` (`40910` still has it);
  (f) new `date_change` injection origin variant with `disclosure`;
  (g) foreground Agent tool-result prose gained `stop_reason:` +
      `resume_hint:` lines.
  Re-verified unchanged, most byte-for-byte: meta (5 flags now), models
  catalog shape (10 entries, content churn only), config
  (`default_model` `kimi-code/k3-256k`), sessions create/get/list/
  `:delete`/`event.session.deleted`, `/status`, the full snapshot
  (top-level keys, `session.usage`, busy `in_flight_turn`, empty
  pending/roster lists), messages history (newest-first, media `name`,
  hidden-`think` omission not observable with kimi-code/k3), one full
  prompt round-trip (verbatim WS capture — no `streaming` phase), prompt
  queueing + steer end-to-end, mid-run `:abort` (full interrupted
  sequence), compact with `{"instruction":…}` (instant ACK, instruction
  echo, wholesale splice with the 0.42.0 prefix sentence, summary message
  without `id`, `tokensAfter` == `context_tokens`, both `40910`s with
  `stack`), the questions flow end-to-end (`question_<uuid>` ≠
  `tool_call_id`, pending poll, answer/dismiss, `40909`/`40902`, all
  three WS events), manual approvals (`approval_<uuid>` ≠ `tool_call_id`,
  tool_call_id POST → `40404`, both resolved frames, snapshot
  `pending_approvals`), files upload/download(`Range` 206)/delete
  (`40407`) plus the image-attachment `session_media` route (ACK and
  history `name` fields intact), sub-agents foreground + background
  (full lifecycles, REST `/tasks` all fields, running foreground listed,
  background notification both mid-turn splice and idle-path task-origin
  turn), the TodoList write contract verbatim, the tools catalog (37:
  28 builtin + 9 MCP; `NotifyUser` still gated off), the v2 grouped
  session table, workspaces + trust, WS hello/heartbeat/subscribe/ack/
  cursor-resume (replayed 213–217 in order before the ack; refused cursor
  → standalone `resync_required` then ack). **App impact: no breakage, no
  new tickets** — the app never decoded `streaming` phases, never
  referenced `40903`, ignores unknown frames (`turn.steer`), strips
  `<system-reminder>` envelopes by tag (`date_change`), treats thinking
  parts as optional, and maps error codes without reading `stack`.
  `:app:testDebugUnitTest` — 789 tests, 0 failures (4 skipped). Tooling:
  `websocat` with a fifo pong feeder (`-H` headers after the URL).
- 2026-09-14 spot verification on `0.42.0` (ticket 127; throwaway sessions
  `session_d6c12410-…` + its forks in `/path/to/project`, all deleted
  after): `POST /api/v1/sessions/{id}:fork` verified end-to-end — `{}` body,
  the standard session envelope, the `Fork: ` default title, workspace/cwd
  inheritance, the full history copy (7/7 messages on the fork), the
  inherited-`updated_at` quirk (predating `created_at`), `40401` on an
  unknown id and the `40901` busy error (verbatim captures in Sessions →
  Fork).

- 2026-09-09 re-verification on `0.42.0` (server 0.41.0 → 0.42.0; throwaway
  sessions `session_1082c900-…` / `session_0e2d9419-…` /
  `session_fee8aac1-…` in `/path/to/project`, guided by the upstream
  0.41.0→0.42.0 diff — 55 commits; the wire-relevant ones are `fa87d040`
  (session deletion + `event.session.deleted`), `baf17a8f` (media
  attachment names), `80480c01` (HEIC/HEIF/BMP engine acceptance),
  `f0434f2d`/`e831fd1e` (experimental-flag graduation), `55685c58`
  (context-budget removal), `f12d59e0` (compaction resumption anchor +
  prefix sentence), `f6a9c39e` (`NotifyUser` tool behind the `notify_user`
  flag) and `9188d03c` (`packages/protocol` deleted, types moved into
  `agent-core-v2`; the huge `485594f6` human-layer/loop-facade refactor is
  wire-invisible). Drift found and documented inline:
  (a) **`POST /api/v1/sessions/{id}:delete` is live** —
      `{"deleted":true}`, unknown id `40401` (with `stack`), bare `DELETE`
      method still plain 404, deleted session drops off the list and get →
      `40401`;
  (b) **new global `event.session.deleted`** — verbatim capture (payload
      `workspace_id` + camelCase `sessionId` on the `__global__`
      envelope); **the app's session-list socket ignores it — ticket
      126**;
  (c) **image/video content parts carry optional `name`** in the prompt ACK
      echo AND history (`"name":"one.png"` verbatim, both surfaces);
  (d) **`/meta`:** `experimental_flags` down to 6 keys
      (`remote-control`/`persistence_minidb_readmodel`/`search_worker`/
      `secondary-model` gone, `notify_user` new), `features` down to 17
      (`contextBudget` and `interaction` gone, `notify` new);
  (e) **compaction splice prefix gained** "The summary records which
      earlier requests were already addressed." (verbatim capture);
      summarizer instruction reworded — shapes/sequence unchanged;
  (f) **tools catalog: 37 entries** (28 builtins — `ReadMediaFile` back —
      plus 9 MCP); `NotifyUser` NOT advertised (flag off); the 0.31.1
      empty-catalog liveness caveat re-observed right after session
      create;
  (g) BMP uploads still sniff as `application/octet-stream`, so the new
      BMP/HEIC acceptance is unreachable via the upload flow (image part →
      `40001` "not an image", same as video).
  Config drift (not shape): `default_model` is `kimi-code/kimi-for-coding`
  again (fresh-session `max_context_tokens` 262144), `thinking.effort`
  still `"max"`, models catalog still 10 entries, new `database` config
  section.
  Re-verified unchanged, most byte-for-byte: auth 401s and `40401`+
  `stack` envelopes, v1 sessions create/get/list (`last_seq` real on the
  detail path — `147` after this run's turns; list still `0`),
  `message_count` still stuck at 0, the full snapshot (top-level keys,
  real `session.usage` omitting `total_cost_usd`/`turn_count`, busy
  `in_flight_turn` with `running_tools`, empty pending/roster lists at the
  watermark), messages history (newest-first; media parts with `name`),
  prompts POST + ACK (`prompt_id` == `user_message_id`), prompt queueing +
  steer (`"status":"queued"` ACK, `{"steered":true}`, one `prompt.steered`
  frame), `:abort` (`{"aborted":true}`, `prompt.aborted`, the
  interruption-reminder path visible in the replay), compact `{}` and
  `{"instruction":…}` (instant empty ACKs, instruction echo in
  `compaction.started`, `compaction.completed` `result` block, the
  empty-session `40910` with `stack`), the questions flow end-to-end
  (`question_<uuid>` + distinct `tool_call_id`, `q_0`/`opt_0_N` ids,
  pending poll, `single` answer → `{"resolved":true}`), the
  manual-approval round-trip (`approval_<uuid>` ≠ `tool_call_id` on the
  legacy frame, `tool_call_id` POST → `40404`, `approved` → both resolved
  frames), files upload (sniffed `media_type`)/download/`Range` 206/
  delete/`40407` after delete, foreground + background sub-agents (full
  lifecycles: `subagent.spawned`/`started`/`completed`, `task.started` →
  `background.task.started` → `task.terminated` → `background.task.terminated`,
  `task.notified`, the task-origin notification turn; `model`/
  `thinking_effort` `"max"` throughout), REST `/tasks` list (terminal
  background sub-agent with all 0.39.0/0.36.1 fields; the completed
  foreground one dropped), the TodoList contract (verbatim
  `{"todos":[{status,title}…]}`, 14 frames), the v2 grouped session table,
  and WS hello/heartbeat/subscribe/ack/cursor-resume (replay from seq 57
  re-delivered 58–132 in order before the ack; future-seq cursor →
  standalone `resync_required` then the ack listing it).
  **App impact: one gap — ticket 126** (`event.session.deleted` handling);
  everything else is additive into `ignoreUnknownKeys` territory
  (`name`, flags/features) or uncalled routes (`:delete`). Unit tests
  (`:app:testDebugUnitTest --rerun`): **753 tests, 0 failures**.
  Tooling note: websocat kept alive by a 6 s `pong` feeder, as since the
  0.40.1 run.

- 2026-09-04 re-verification on `0.41.0` (server 0.40.1 → 0.41.0; throwaway
  sessions `session_40856c6d-…` / `session_00747c46-…` in
  `/path/to/project`, guided by the upstream 0.40.1→0.41.0 diff — 30
  commits; the wire-relevant ones are `eba23edb` (file-history experimental
  gate dropped), `523d35b5` (background questions survive turn end + inline
  answers), `b6b9b374` (handoff step after forced stops + sub-agent stop
  reasons), `b184b314` (dangerous-command guard dropped in auto mode),
  `a0209469` (staleGuard feature removed) and `b199e332` (contextBudget
  feature + new compaction instruction). `packages/protocol` untouched; the
  rest is telemetry/CLI/TUI/web-bundle churn).
  Drift found and documented inline:
  (a) **`/meta`:** `experimental_flags` dropped `file_history`; `features`
      reads 19 entries — `staleGuard` gone, `contextBudget` new — verified
      live;
  (b) **file-history routes live now** — `GET …/file-history/changes`
      answers `{"changes":[],"recorded":false}` on an unrecorded turn; the
      shipped schema has no `enabled` field — verified live;
  (c) **background questions survive turn end** — pending question outlived
      `main_turn_active:false` (session `busy:true` +
      `pending_interaction:"question"`), the answer came back as a
      task-origin notification turn (`task.terminated` core kind `question`,
      `task.notified` "Background question answered", `turn.started` origin
      `{"kind":"task","taskId":"question-…"}`), REST `/tasks` lists it as
      kind `tool` — all verified live end-to-end;
  (d) **transcript `triggerPromptId` gone from sub-agent internal turns**
      (main user turns keep it) — verified live on three sub-agent
      transcripts;
  (e) `turn.ended` omits the new optional `stopReason` on completed AND
      cancelled turns (forced-stop-only field); repeat-breaker
      `stopReason` on completed sub-agent tasks and the engine `stopCode`
      are source-derived only — verified live that neither appears on
      normal completions;
  (f) behavioral: dangerous-command guard skipped in auto mode
      (source-verified); compaction summaries now open with "Handoff note
      to myself:" (new instruction file — content drift; the splice prefix
      is byte-identical).
  Config drift (not shape): the models catalog reads 10 entries (two new
  `Kimi Platform/*` providers).
  Re-verified unchanged, most byte-for-byte: auth 401s (missing + wrong
  token), public healthz, config shape (`default_model` `kimi-code/k3-256k`,
  `thinking.effort` `"max"`), workspaces list, v1 sessions create/get/list
  (`last_seq` real on the detail path — fresh reads `1`, after turns `20`;
  list still `0`), `/status` (fresh `thinking_level:""`, all mode flags),
  the full snapshot (top-level keys, real `session.usage` omitting
  `total_cost_usd`/`turn_count`, oldest-first message page,
  `in_flight_turn` busy capture with `running_tools`, running foreground
  roster entry with `model`/`thinking_effort`), messages history, prompts
  POST ACK, one full prompt round-trip (`prompt.submitted` → `turn.started`
  with always-on `promptId` → `context.spliced` → `prompt.started` →
  steps/deltas → `tool.call.started`/`tool.progress`/`tool.result` →
  `turn.ended` → `prompt.completed`), prompt queueing + steer
  (`prompt.queued` `queueLength`, `prompt.steered` provenance, transcript
  `prompts[]` `steeredAt` + steered-content rewrite + `promptIds` text
  frame), `:abort` (`turn.step.interrupted` → `turn.ended`
  `cancelled`/`user_cancelled` → interruption-reminder splice →
  `prompt.aborted`), compact `{}` and `{"instruction":…}` (instant empty
  ACK, instruction echo in `compaction.started`, wholesale
  `context.spliced` — summary message still without an `id` key —,
  `compaction.completed` with the full `result` block,
  `tokensAfter`==post-compaction `context_tokens`; both `40910`s with
  `stack`), the foreground questions flow end-to-end (pending poll with
  `question_<uuid>` + distinct `tool_call_id`, `single` answer, dismiss
  `40909`, re-answer/re-dismiss `40902`), the manual-approval round-trip
  (`approval_<uuid>` ≠ `tool_call_id` on all three surfaces, `tool_call_id`
  POST → `40404`, `approved` → both resolved frames), files
  upload/download/`Range` 206/delete + `40407` on both not-found routes + a
  `path` file attachment (notice wording and `origin.attachments`
  byte-identical), foreground + background sub-agents (full lifecycles,
  spawn order `task.started` → `background.task.started` →
  `subagent.spawned` → `subagent.started`, `model`/`thinkingEffort`
  everywhere), REST `/tasks` list/get + `40406`, the TodoList
  `tool.call.started` contract, the v2 grouped session table, the tools
  catalog (27 builtins + 9 MCP), and WS hello/heartbeat/subscribe/ack/
  cursor-resume (replay from seq 150 re-delivered 151+ in order before the
  ack; future-seq cursor → standalone `resync_required` then the ack
  listing it).
  **App impact: no breakage, no new tickets** — every drifted shape is
  either additive into payloads the app never decodes (file-history routes,
  `/meta` flags/features, `turn.ended.stopReason`) or ignored by the app's
  `ignoreUnknownKeys` parsing; the app already decodes the optional task
  `stopReason`; the background-question states and events reuse flows the
  app already handles (pending-question surfacing, task-origin notification
  turns). Tooling note: websocat kept alive by a 6 s `pong` feeder, as
  introduced in the 0.40.1 run. Watch item: a prompt-level
  `permission_mode:"manual"` bound the throwaway session to manual for its
  remaining turns (later plain `echo` calls awaited approval) — the
  per-prompt override is sticky, as documented in Prompts.

- 2026-09-02 re-verification on `0.40.1` (server 0.39.1 → 0.40.1; throwaway
  sessions `session_068cac46-…` / `session_95b95798-…` in
  `/path/to/project`, guided by the upstream 0.39.1→0.40.1 diff — 56
  commits; the wire-relevant ones are `0f39b2cf` (getSession `last_seq`),
  `a23ff563` (`/workspaces/{id}/add-dir`), `cbe0a77f`/`58b74cfe`
  (transcript prompt identity + steer provenance), `742e1197`/`9e881528`
  (durable step-interrupt / prompt-resolution records), `971a8b24`
  (`secondary-model` graduated to default-on), `650d12f6` (experimental
  file-history routes + flag), `c3bf6f9d` (`tower_base` schema line), and
  `4b9888b7` (dangerous-bash approval in all modes, behavioral).
  `packages/protocol` otherwise untouched; the CLI permission-mode rename
  (`08a2fb00`) is labels-only — the wire enum stays `manual`/`yolo`/`auto`).
  Drift found and documented inline:
  (a) **get-one `last_seq` is the real watermark now** (fresh session `4`,
      after two turns `20`; list/create still `0`) — verified live;
  (b) new route `POST /api/v1/workspaces/{id}/add-dir` — success
      (`project_root`/`config_path`/`additional_dirs`/`persisted`),
      relative-path and `~` resolution, `persist:false`, `40001` empty
      path, `40409` missing path, `40410` unknown workspace — all verified
      live;
  (c) transcript: `triggerPromptId` on every turn (main AND sub-agent),
      `origin` on user text frames (seen on the steered frame), `steeredAt`
      on `prompts[]` entries, the steered-into prompt's `content` showing
      the steered text — all verified live;
  (d) WS `turn.started` carries `promptId` even without a client-sent
      `prompt_id` — verified live on the round-trip;
  (e) file-not-found moved `40406` → `40407` on BOTH the legacy files route
      (after-delete download) and the session-media route (unknown id) —
      verified live; `40406` still serves unknown tasks;
  (f) `/meta`: `experimental_flags` +`file_history:false`,
      `secondary-model` now `true`; `features` +`fileHistory` (18).
  Config drift (not shape): `default_model` is `kimi-code/k3-256k`
  (fresh-session `/status` `max_context_tokens` back to 262144),
  `thinking.effort` is `"max"` (so `thinking_level`/`thinkingEffort`/
  sub-agent `thinking_effort` all read `"max"` this run).
  Re-verified unchanged, most byte-for-byte: auth 401s (missing + wrong
  token), meta otherwise, models catalog (27 builtins incl. `select_tools`
  + 4 MCP entries), workspaces list, v1 sessions create/get (object shape,
  `agent_config.model` real after a prompt), `/status` (fresh
  `thinking_level:""`, all mode flags present), the full snapshot
  (top-level keys, real `session.usage` omitting `total_cost_usd`/
  `turn_count`, oldest-first message page, `in_flight_turn` busy capture,
  `pending_approvals` legacy-shape item, `pending_questions` wire-question
  item, running foreground roster entry with `model`/`thinking_effort`),
  messages history (envelope, `metadata.origin`, newest-first, sequential
  ids), prompts POST ACK (`prompt_id` == `user_message_id`), one full
  prompt round-trip (`session.meta.updated` → `prompt.submitted` →
  `turn.started` → `context.spliced` → `prompt.started` →
  `turn.step.started` → deltas → `tool.call.started`/`tool.progress`/
  `tool.result` → `turn.step.completed` → `turn.ended` →
  `prompt.completed`), prompt queueing + steer (`"status":"queued"` ACK,
  `prompt.queued` with `queueLength`, `prompt.steered` with
  `activePromptId`/`promptIds`/`content`/`steeredAt`, `{"steered":true}`
  steer ACK), `:abort` (`{"aborted":true}` ACK, `interrupted` phase,
  `turn.ended` `reason:"cancelled"` + `interruptReason:"user_cancelled"`,
  `prompt.aborted`), compact `{}` and `{"instruction":…}` (instant empty
  ACK, `compaction.started` `trigger:"manual"` + instruction echo →
  `context.spliced` wholesale rewrite → `compaction.completed` with
  `result.summary`/`compactedCount`/`tokensBefore`/`tokensAfter`/
  `keptUserMessageCount`; both `40910`s with `stack` — empty session "No
  messages to compact…", busy/approval-pending session "Cannot compact
  while a turn is active…"), the questions flow end-to-end (pending poll
  with `question_<uuid>` + distinct `tool_call_id` + stable `q_0`/`opt_0_N`
  ids and `multi_select` omitted when false, `single` answer →
  `event.question.answered` with the label flattened, dismiss `40909`,
  re-dismiss `40902`, all three `event.question.*`), the manual-approval
  round-trip (`permission.approval.requested` + `event.approval.requested`
  with the dedicated `approval_<uuid>` ≠ `tool_call_id`, the
  `awaiting_approval` phase carrying both ids, `tool_call_id` decision POST
  → `40404`, `approved` decision → both resolved frames), files
  upload/download/`Range` 206/delete, a `path` file attachment (rewrites to
  the `Attached file "…"` notice naming the original path), foreground +
  background sub-agents (`agent.created`, `subagent.spawned` with
  `taskId`/`runInBackground`/`model`/`thinkingEffort`, `subagent.started`,
  `task.started`/`background.task.started`, `subagent.completed`,
  `task.terminated`/`background.task.terminated`, `task.notified`), REST
  `/tasks` list/get (running foreground + terminal background, all the
  0.39.0 fields) + `:cancel` (`{"cancelled":true}` → status `cancelled`;
  terminal repeat → `40904` with `details.current_status`), the TodoList
  `tool.call.started` contract (`{"todos":[{status,title}…]}`), the v2
  grouped session table (`groups[]` + `activity.model`), WS
  hello/heartbeat/subscribe/ack/cursor-resume (replay from seq 165
  re-delivered 166–170 in order before the ack; future-seq cursor →
  standalone `resync_required` then the ack listing it), and
  `event.config.changed` on a real config write (a no-op write emits no
  frame; config restored byte-identical).
  **App impact: no breakage, no new tickets** — every drifted shape is
  either additive into payloads the app never decodes (`last_seq`,
  transcript additions, `turn.started.promptId`, `tower_base`, `/meta`
  flags/features; the data layer runs `ignoreUnknownKeys` everywhere) or a
  code path the app never inspects (the file-not-found envelope code — the
  app maps the binary 404 without reading it; `add-dir` is uncalled). The
  permission-mode rename never reached the wire. The dangerous-bash guard
  only means *more* approval requests in yolo/auto — a flow the app already
  handles. Unit tests (`:app:testDebugUnitTest`) pass unmodified.
  Tooling note: websocat kept alive by a 6 s `pong` feeder (the 0.35.0
  heartbeat kills silent listeners after ~20 s — a subscribe-only pipe
  truncated one capture mid-turn this run before the feeder was added).

- 2026-08-28 re-verification on `0.39.1` (server 0.39.0 → 0.39.1; throwaway
  sessions `session_62714470-…` / `session_9565d62c-…` in
  `/path/to/project`, guided by the upstream 0.39.0→0.39.1 diff — 11
  commits; the wire-relevant ones are `4e7738b7` (server-local path
  attachments + prompt-origin attachment records) and `2bf7ed22` (`/auth`
  `models_ready`, session-list `model`, config-event delivery);
  `dc6028dc` (cold-transcript steer folding) and `23921e9f` (resumed-task
  reminder) are behavioral/engine-internal). Drift found and documented
  inline:
  (a) **`GET /api/v1/auth` dropped `ready`/`default_model` for
      `models_ready`** (verified live) — breaking upstream, but the app
      never calls `/auth`;
  (b) server-local path attachments: `path` source kind for image/video,
      `file` part `path` variant (metadata optional), absolute-path `40001`
      (Error2, with `stack`), missing-path `40407`, both-keys `40001`;
      path files rewrite to the usual `Attached file "…"` notice naming the
      original path; path images project as `session_media`; the sensitive-
      file filter did NOT reject `server.token`;
  (c) prompt attachments recorded on the origin — `metadata.origin
      .attachments` (history), `origin.attachments` (splice echo and
      `turn.started`), typed file entries (no `source`) in transcript
      `attachments[]`; `turn.started.promptAttachments` still never emitted;
  (d) v1 session list/get `agent_config.model` serves the live bound model
      (was hardcoded `""`); v2 `activity.model` added (`""` when unset);
  (e) `event.config.changed` now delivered on config writes (global frame,
      camelCase `changedFields`, full redacted config projection — verified
      live, config restored byte-identical); `event.model_catalog.changed`
      forwarded too (not triggered); `event.config.warning` schema-
      registered (delivered since 0.32.0).
  Config drift (not shape): `default_model` is `kimi-code/k3` again (was
  `deepseek/deepseek-v4-pro` since 0.37.2) — fresh-session `/status`
  `max_context_tokens` reads 1048576.
  Re-verified unchanged, most byte-for-byte: meta (flags + 17 features
  unchanged), auth 401s, v1 sessions list/create/get, `/status` (fresh
  `thinking_level:""`, `max_context_tokens` present, `tower_mode:false`),
  the full snapshot (top-level keys, real `session.usage` omitting
  `total_cost_usd`/`turn_count`, oldest-first message page), messages
  history, one full prompt round-trip with a manual-permission tool call
  (`prompt.submitted` → `turn.started` → `context.spliced` →
  `permission.approval.requested`/`event.approval.requested` — the 0.39.0
  `approval_<uuid>` split intact, REST `approved` decision, posting the
  `tool_call_id` still `40404` — → `tool.result` → `turn.ended` →
  `prompt.completed`), prompt queueing + steer (`prompt.queued`
  `queueLength`, `{"steered":true}` ACK), `:abort` (`turn.ended`
  `reason:"cancelled"` + `interruptReason:"user_cancelled"` → interruption-
  reminder splice → `prompt.aborted`), compact `{}` and
  `{"instruction":…}` (`compaction.started` instruction echo →
  `context.spliced` → `compaction.completed` with `result.summary`; both
  `40910`s with `stack`), the questions flow end-to-end (pending poll with
  `question_<uuid>` + distinct `tool_call_id` + stable `q_0`/`opt_0_N` ids,
  `{"answers":{"q_0":{"kind":"single","option_id":…}}}` answer, dismiss
  `40909`, re-dismiss `40902`, all three `event.question.*`), files
  upload/download/`Range` 206/delete, foreground + background sub-agents
  (`subagent.spawned` with `taskId`/`model`/`thinkingEffort`,
  `task.started`/`background.task.started`/`…terminated`, `task.notified`,
  REST `/tasks` list/get with `run_in_background`/`agent_id`/
  `subagent_type`/`parent_tool_call_id`), the TodoList `tool.call.started`
  contract, and WS hello/heartbeat/subscribe/ack/cursor-resume (replay from
  seq 190 re-delivered 191+ in order). The 0.39.0 background-subagent WS
  stall did NOT recur (frames kept flowing through the background
  lifecycle). **App impact: no breakage, no new tickets** — `/auth` is
  unused, `origin.attachments`/transcript attachments/config events are
  additive and ignored (`ignoreUnknownKeys` + unknown-frame ignore), and
  real `agent_config.model` values only improve the app's model fallback.
  Tooling note: websocat kept alive by a 5 s `pong` feeder (any inbound
  frame resets the heartbeat timer).

- 2026-08-27 re-verification on `0.39.0` (server 0.38.0 → 0.39.0; throwaway
  session `session_36cdf3cf-…` in `/path/to/project`, guided by the upstream
  0.38.0→0.39.0 diff — 66 commits; the wire-relevant ones are `6595955b`
  (`run_in_background` on the task wire), `692bb0a4` (task `:detach` +
  `parent_tool_call_id` on process tasks), `b3f08b68` (wire question shape in
  transcript interaction entities), `5634cb55` (steered messages as live user
  frames + `promptIds`), `2f124693` (transcript `prompts` entities + task
  `model`/`thinkingEffort`), `f143130c` (orchestrator `prompt` on sub-agent
  turns), `c4885860` (undone turns dropped from the live projection),
  `d723cc47` (MCP tools in the catalog + `/mcp/servers` routes),
  `0f44537c`/`d3b27cc7` (`tower_mode` + flag), `f6736d7c` (`Agent` `fork`,
  schema-only here) and `f0a60948` (`remote-control` flag)). Drift found and
  documented inline — all additive:
  (a) **approval-id split** — `approval_<uuid>` everywhere (v2 `id`, legacy
      `approval_id`, `awaiting_approval` phase), distinct from
      `tool_call_id`; the decision POST accepts only the `approval_<uuid>`
      form (`tool_call_id` → `40404`, verified live). The app keys off
      `approval_id` throughout — transparent, no ticket;
  (b) `/status` gained `tower_mode: false`;
  (c) REST `/tasks` gained `run_in_background` on every object (verified on a
      running foreground and a completed background sub-agent) and the
      `:detach` action (verified: `{"detached":true,"status":"running"}` on a
      running foreground task, `{"detached":false,…}` on the repeat; detach
      resolves the Agent tool call with a stub, emits
      `task.started`/`background.task.started`, then the full background
      lifecycle including the notification turn);
  (d) transcript: top-level `prompts` entities, steered mid-turn user frames
      with `promptIds`, wire-shaped pending-question `interactions[].request`
      (verified while pending), task `model`/`thinkingEffort`, sub-agent
      turns carrying the orchestrator prompt;
  (e) new WS `prompt.started`; `prompt.submitted`/`prompt.queued` confirmed
      live (they exist since at least 0.38.0 — this document's "does not
      exist" claim was stale);
  (f) tools catalog lists 9 MCP tools (`source:"mcp"`, `mcp_server_id`) next
      to the 27 builtins; `GET /api/v1/mcp/servers` verified
      (`tavily`+`kiln`, both `connected`);
  (g) `/meta` flags +`subagent_fork`/`remote-control`/`tower`, features
      +`skill`/`cron`/`interaction`/`reminder` (17).
  Re-verified unchanged, most byte-for-byte: v1 sessions list/create/get
  (list/get `usage` still the all-zero placeholder even after turns), the
  session object, `/status` otherwise, the full snapshot (top-level keys,
  `session.usage` real fill omitting `total_cost_usd`/`turn_count`,
  `agent_config`, `in_flight_turn`, roster), messages history (envelope,
  `metadata.origin`, newest-first), prompts POST ACK (`prompt_id` ==
  `user_message_id`), one full prompt round-trip (`agent.status.updated` →
  `session.meta.updated` → `prompt.submitted` → `turn.started` →
  `context.spliced` → deltas → `turn.step.*` → `turn.ended` →
  `prompt.completed`; `turn.started` still emits NO `promptAttachments`
  live), prompt queueing + steer (`prompt.queued` with `queueLength`,
  `prompt.steered`, same-turn continuation, `prompt.completed` with the
  original id), `:abort` (`turn.step.interrupted` → `turn.ended`
  `interruptReason:"user_cancelled"` → interruption-reminder splice → idle
  `work_changed` → `prompt.aborted`), compact `{}` and
  `{"instruction":…}` (ACK, `compaction.started` `trigger:"manual"` →
  `context.spliced` → `compaction.completed` with `result.summary`; both
  `40910`s — empty session "No messages to compact…", busy session "Cannot
  compact while a turn is active…"), the questions flow end-to-end
  (surface + `pending_interaction:"question"` + pending poll + `single`
  answer + dismiss `40909` + all three `event.question.*` — the answer
  `kind`-union predates 0.39.0; the legacy `{"selected":[…]}` body is
  rejected `40001`), the manual-approval round-trip (id split above),
  files upload/download/session-media/delete (69-byte png byte-identical on
  all routes; ACK + history project `session_media`), foreground +
  background sub-agents (`subagent.spawned` with `taskId`,
  `runInBackground`, `model`/`thinkingEffort`), REST `/tasks`
  list/get/`:cancel` shapes, the TodoList `tool.call.started` contract,
  WS hello/heartbeat/subscribe/ack/cursor-resume (replay from seq 14
  re-delivered `event.question.requested`), and `event.session.archived`
  (`__global__` envelope, camelCase `sessionId`).
  **App impact: no breakage, no new tickets** — every change is additive and
  the app decodes leniently (`ignoreUnknownKeys`); the approval split is
  transparent (the app keys off `approval_id`), the transcript additions land
  in payloads the app does not decode, and the steered-user frames only
  appear in the main agent's transcript, which no app screen renders.
  Tooling note: verification used a stdlib-python WS client answering the
  app-level heartbeat pings — websocat's static stdin gets the connection
  killed after ~2 ping cycles, which silently truncated earlier captures.
- 2026-08-20 re-verification on `0.38.0` (server 0.37.2 → 0.38.0; throwaway
  sessions in `/path/to/project`, guided by the upstream 0.37.2→0.38.0 diff
  — 38 commits; the wire-relevant ones are `cb8a7e5f` (/meta `features`),
  `15da8460` (v2 grouped view + lifecycle events), `4ff06f17` (real snapshot
  usage + optional usage fields + `/status` `context_usage` optional),
  `38a5a934` (`turn.started.promptAttachments`, schema-only live), and
  `be8e0175`/`3b69765c` (`subagent.spawned` `taskId` + ordering)). Drift found
  and documented inline:
  (a) `/meta` gained `features` and the `wait_for` flag;
  (b) `/api/v2/sessions` gained `meta.has_prompt` / `view=by_workspace` /
      `group.page_size` (grouped page verified live; the v2 item `meta` now
      carries `archived_at:null` when never archived);
  (c) new global `event.session.archived` (verified live — envelope
      `session_id:"__global__"`, payload `workspace_id` + camelCase
      `sessionId`; observed only on connections that had sent at least one
      inbound frame);
  (d) snapshot `session.usage` is REAL now and omits `total_cost_usd` /
      `turn_count`; `session.agent_config` added (verified live);
  (e) **`question_id` split from `tool_call_id`** — pending poll and
      `event.question.requested` now carry a dedicated `question_<uuid>` id
      plus a distinct `tool_call_id` (verified live end-to-end: surface,
      record-body answer, dismiss `40909`, both events); answer/dismiss routes
      keyed on `question_id` work unchanged — ticket 106 covers the app's
      row-correlation reliance on the old equality, ticket 105 covers the
      unhandled `event.session.archived`;
  (f) `subagent.spawned` carries `taskId` on foreground AND background spawns
      and fires after task registration (verified live); every event payload
      family now emits a top-level epoch-ms `time`.
  Re-verified unchanged, most byte-for-byte: auth 401s, v1 sessions
  list/create/get (`usage` still the all-zero eight-field placeholder on the
  list path), `/status` (k3 session: `context_usage` present,
  `max_context_tokens:1048576`), snapshot top-level keys + roster shape,
  messages history (envelope, newest-first, `session_media` image projection),
  prompts POST ACK, prompt round-trip event order, image upload → ACK/history
  `session_media` projection → both byte routes → DELETE (and the
  session-media copy surviving the upload's delete), steer (`prompt_ids`
  array body, fresh-ULID splice), `:abort` (`interruptReason:"user_cancelled"`),
  compact `{}` / `{"instruction":…}` / both `40910`s (empty + busy) /
  post-compaction history + status, questions flow (above), TodoList
  `tool.call.started` contract, REST `/tasks` list/get + terminal `:cancel`
  `40904` with `details.current_status`, tools catalog (27 entries — `WaitFor`
  in, `ReadMediaFile` out), WS hello/heartbeat/subscribe/ack/cursor-resume,
  and the `40401` error envelope with `stack`.
  **Anomaly (unresolved, likely server-side):** in 3/3 background-subagent
  runs the subscribed WS connection silently stalled right after the Agent
  call's `tool.result` — no close frame, no further events (not even pings),
  while foreground runs and plain turns streamed fully; `task.terminated` /
  `task.notified` could not be captured this run. REST `/tasks` showed the
  runs completing normally. The Android app should treat a stalled socket as
  a drop and resync via REST; no app ticket filed (no client-side fix).
- 2026-08-18 re-verification on `0.37.2` (server 0.36.1 → 0.37.2; throwaway
  sessions `session_956685b4-...` / `session_378ba373-...` in
  `/path/to/project`, guided by the upstream 0.36.1→0.37.2 diff — 43
  commits; the wire-relevant ones are the media resolver (`d833a1a8`),
  `turn.ended` time (`3ded0808`), `/meta` `web_title` (`09976b09`), the prompt
  `skills`/`prompt_id` fields (`d6021fa0`/`d833a1a8`), and the v2-sessions
  page/projection/batch-archive work (`eaa3969d`)). Re-verified unchanged, most
  byte-for-byte: meta (capabilities + `experimental_flags` + `backend:"v2"`;
  `web_title` absent), v1 session object/list/create/get/status (fresh
  `thinking_level:""`, `pending_interaction:"none"`, no `archived_at`/no
  `last_turn_reason` on fresh never-archived sessions), WS
  `server_hello`/`ack`/`ping` (heartbeat 10 s), and one full prompt round-trip
  on a fresh session emitting the complete event stream for two turns
  (`agent.created`, `turn.started`, `context.spliced`, deltas,
  `turn.step.*`, `turn.ended`, `prompt.completed`). Drift found (all detailed
  inline): (a) image/video `source` gained `session_media` — history AND the
  prompt ACK now project uploaded images as
  `{kind:"session_media",file_id}` instead of base64/`url:data:…` (live-
  verified with a 1×1 png; new `GET /api/v1/sessions/{id}/media/{file_id}`
  endpoint serves the copy) — **this breaks the app's image rendering**, ticket
  104; (b) `turn.ended` gained `time` (epoch ms; `turn.started`/
  `prompt.completed` emit it live too, schema-undocumented); (c) `turn.started`
  gained `promptId`; (d) prompt POST gained `skills`/`prompt_id` (the latter
  echoed on ACK/history/`turn.started.promptId`); (e) `/meta` gained
  `web_title` (absent here); (f) error code `40927` `prompt.id_conflict`;
  (g) `/api/v2/sessions` gained `page`, `fields=id,archived`,
  `meta.updated_before`, `total`, and `POST :archive`/`:restore` batch
  endpoints (app doesn't use v2). Config drift this run: default model is now
  `deepseek/deepseek-v4-pro`, `thinking.effort` `"high"`, four `deepseek/*`
  models added, and a fresh session's `/status` `max_context_tokens` reads
  1000000. Not re-triggered this run: questions, approvals, steer, compact,
  files upload/delete, sub-agents, TodoList, search, workspaces — no upstream
  commit touched their shapes. App impact: one breakage (image
  `session_media`); ticket 104 filed.

- 2026-08-14 re-verification on `0.36.1` (server 0.36.0 → 0.36.1; throwaway
  session `session_e03e5ddc-...` in `/path/to/project`, guided by the
  upstream 0.36.0→0.36.1 diff — 25 commits; four kap-server commits, two
  wire-relevant and both on REST `/tasks`: `325913a5` (`agent_id`) and
  `cb30a779` (`subagent_type`/`parent_tool_call_id`); the plugin-marketplace
  routes (`741708f9`) and the session-export limit removal (`eb72aebe`) are
  additive routes outside the core loop). Spot-verified unchanged, most
  byte-for-byte: meta (`backend:"v2"`; `experimental_flags` gained
  `auto_session_title:false`), session create/get (no `archived_at` on a
  never-archived session), `/status` on a k3 session
  (`max_context_tokens:1048576`, `thinking_level:"low"`), prompts POST,
  `:abort` ACK, WS `server_hello` (`protocol_version:2`,
  `heartbeat_ms:10000`). Drift found (detailed inline): subagent-kind
  `/tasks` objects (list, get, `with_output`) gained optional `agent_id`,
  `subagent_type` and `parent_tool_call_id` — verified live on a background
  `explore` sub-agent (`agent_id:"agent-0"` joins to the WS/snapshot roster
  id). Not re-triggered this run: questions, approvals, steer, compact,
  files, snapshot, foreground sub-agents — no upstream commit touched their
  shapes. App impact: no breakage — all three fields are additive optional
  and every app parser runs `ignoreUnknownKeys = true`; the app simply does
  not consume them yet. No `todo/` tickets filed.

- 2026-08-13 re-verification on `0.36.0` (server 0.35.0 → 0.36.0; throwaway
  session `session_3d09cba8-...` in `/path/to/project`, guided by the
  upstream 0.35.0→0.36.0 diff — 19 commits; five kap-server commits, two
  wire-relevant: `43c68f58` (session `archived_at`) and `c9bfe8b2` (config
  shape / error mapping); the debug-RPC restriction, the agent-RPC
  aggregation removal and the swarm scope reorganization are import-move or
  internal diffs). Re-verified unchanged, most byte-for-byte: meta
  (`backend:"v2"`; `experimental_flags` values drifted —
  `persistence_minidb_readmodel:true`, new `search_worker:true` flag),
  models catalog, sessions create/get/list/status (fresh
  `thinking_level:""`, `max_context_tokens:262144` present, no
  `archived_at` key on a never-archived session), snapshot (top-level keys,
  roster `model`/`thinking_effort`, all-zero `session.usage` placeholder),
  error envelopes (`40401` + `stack`, unknown list cursor →
  `{"items":[],"has_more":false}`, `40922` bad v2 page token, empty-session
  compact `40910` + `stack`, terminal-task `:cancel` `40904` with
  `details.current_status`), WS hello (`heartbeat_ms:10000`) / ack /
  server `ping` frames, one full prompt round-trip with a foreground AND a
  background sub-agent spawn (`agent.created` ×2, `subagent.spawned` with
  `model`/`thinkingEffort`, `subagent.started`/`completed`, sub-agent-tagged
  turn frames, `task.started`/`task.terminated` + the `background.task.*`
  legacy aliases, `task.notified`, the `{"kind":"task"}` completion-turn
  origin, REST `/tasks` list/get `with_output`), a mid-turn `:abort`
  (`turn.step.interrupted` → `turn.ended` `interruptReason:"user_cancelled"`
  → reminder splice → idle `work_changed` → `prompt.aborted`), and a
  compact with `instruction` (`compaction.started` echo,
  `compaction.completed` result keys, the `compaction_summary` history
  message, `tokensAfter` semantics). Drift found (all detailed inline):
  (a) session object gained optional `archived_at` (source-derived; absent
  on never-archived sessions — verified live); (b) `GET /api/v1/config`
  dropped the `secondary_model` key and gained `subagent`
  (`{"timeoutMs":7200000}` here); (c) `Error2(config.invalid)` now maps to
  envelope `40001` instead of `50001` (not triggered live). Config-derived
  values this run: session thinking effort is `low`, so every
  `thinkingEffort`/`thinking_effort` capture reads `"low"` (was `"high"` on
  0.34.0). Not re-triggered this run: questions, approvals, steer, files,
  search, workspaces/trust, transcript paging — no upstream commit touched
  their shapes. App impact: no breakage — `archived_at` is additive,
  `subagent` is additive, and the app consumes neither `secondary_model`
  nor the config route's new field. No `todo/` tickets filed.

- 2026-08-12 re-verification on `0.35.0` (server 0.34.0 → 0.35.0; throwaway
  session `session_4b7556dd-...` in `/path/to/project`, guided by the
  upstream 0.34.0→0.35.0 diff — 24 commits; `packages/protocol` untouched;
  three kap-server commits, one wire-relevant: the WS heartbeat). Re-checked
  unchanged: meta (capabilities + `experimental_flags`; `backend:"v2"`),
  sessions list/create (`{"metadata":{"cwd":...}}`), session status (idle,
  `max_context_tokens:262144`, `thinking_level:""`), messages (empty
  `{"items":[],"has_more":false}`), WS handshake/subscribe/ack (cursor
  `{seq,epoch}` unchanged). Drift found (detailed inline): (a) `server_hello`
  gained `heartbeat_ms:10000` (always present); (b) new server→client `ping`
  frames every 10 s with a ULID `nonce`, and a server-initiated close
  (code `1001`, reason `"heartbeat timeout"`) after ~2 cycles (~20 s) of
  total client silence — observed live on a silent subscribed connection
  (pings at +10 s/+20 s, closed before +30 s); (c) the `last_turn_reason`
  persisted fallback (schema new in 0.34.0) is now observable on cold
  pre-restart sessions. Not re-triggered this run: prompts/steer/abort,
  compact, questions, approvals, sub-agents, TodoList, files, search — no
  upstream commits touched their shapes. App impact: the app parses none of
  the new frames (`ping` falls into the unknown-type ignore — harmless), but
  it never sends WS traffic while idle, so the heartbeat timeout now
  force-closes its sockets every ~20 s of silence — reconnect churn on both
  the chat and session-list sockets. Ticket 103 filed.

- 2026-08-06 re-verification on `0.34.0` (server 0.33.0 → 0.34.0; throwaway
  sessions in `/path/to/project`, guided by the upstream 0.33.0→0.34.0
  diff — 24 commits; protocol-relevant: the sub-agent model/effort
  surfacing, `/status` `max_context_tokens` optionality, persisted
  `last_turn_reason` for cold listings, the new `/api/v2/sessions` table,
  MCP-server tombstoning, skill-activation attachments). Re-verified
  unchanged, most byte-for-byte: meta (incl. `experimental_flags`), models,
  sessions create/get/list (multi-page `before_id`/`after_id` walks; unknown
  cursor → `{"items":[],"has_more":false}`), status idle/busy, snapshot
  (top-level keys, busy `in_flight_turn`, roster), workspaces + trust cycle,
  messages (incl. the interruption injection), transcript, prompts
  running/queued, steer (fresh-id splice, `40402`/`40001`), abort
  (`interruptReason:"user_cancelled"` + reminder splice), a full
  manual-approval round-trip (v2 + legacy frames, REST approve,
  `expires_at` = +24 h), questions (surface, poll, single/multi answers,
  dismiss, `40909`/`40902`, 404 on `/questions/{qid}`), TodoList write
  contract verbatim, compact `{}` and with `instruction` (full WS sequence,
  summary without `id`, `tokensAfter` == post-compaction `context_tokens`,
  both `40910`s), files upload/download/`Range` 206/delete + the
  `Attached file "…"` rewrite (em dash intact), search (v2 keyset tokens,
  same-generation replay, both `40001` token errors with `stack`,
  `index_state.stale:true` observed mid-rebuild), foreground + background
  sub-agent lifecycles (`subagent.*`/`task.*` + legacy aliases, REST `/tasks`
  list/get/cancel→killed/`40904`, snapshot roster), WS hello/subscribe/ack,
  cursor-resume replay (seq 44 → 45–47 in order), refused cursor (standalone
  `resync_required` + ack), zero heartbeat frames. Drift found (all detailed
  inline): (a) `subagent.spawned` gained `model`/`thinkingEffort`
  (camelCase); agent-kind `task.*` `info` gained the same pair; REST
  `/tasks` subagent objects and the snapshot roster gained
  `model`/`thinking_effort` (snake_case) — `"kimi-code/k3"`/`"high"`
  observed throughout; (b) foreground sub-agents now register in the task
  store while running — REST-listed, fetchable once terminal, `:cancel`-able
  while running, still no `task.*` frames, dropped from the list when
  terminal; (c) `/status` `max_context_tokens` is omittable per the upstream
  schema (never observed omitted — fresh sessions report the 262144
  default); fresh sessions now report `thinking_level: ""`; (d)
  `last_turn_reason` has a persisted fallback for cold sessions (upstream
  only — all 100 pre-restart sessions still omit it); (e) question items
  carry `multi_select` only when true now; (f) `GET /api/v1/tools` lists 27
  tools again — `ReadMediaFile` is back (26 on fresh never-prompted
  sessions); (g) the sub-agent first-message `<git-context
  status="unavailable"/>` prefix is gone; (h) new endpoint `GET
  /api/v2/sessions` (v1 envelope, v1-fingerprint keyset `next_page_token`,
  new error code `40922`, GET-only); (i) additive WS observations: new
  `agent.status.updated` phase kind `interrupted` during abort, new
  injection origin variant `permission_mode`. Not re-triggered this run:
  TodoList read-query, `event.config.warning`, the image url-source `id`
  field, MCP `removed` status. App impact: no breakage — every change is
  additive or already tolerated (`ignoreUnknownKeys`, unknown-frame ignore);
  the `/status` zero-limit handling and the foreground-subagent task-store
  registration degrade existing behavior — tickets 100 and 101 filed.

- 2026-08-05 re-verification on `0.33.0` (server 0.32.0 → 0.33.0; throwaway
  sessions `session_5921be1f-...` / `session_c9b9588a-...` in
  `/path/to/project`, guided by an upstream tree-diff of
  `packages/protocol` + `packages/kap-server` between the tags — only
  `events.ts` (an optional MCP `expiresAt`, out of scope), the search route,
  the sessions-list pagination internals, and the skills listing changed).
  Re-verified unchanged, most byte-for-byte: auth/401s, meta (incl.
  `experimental_flags`), models, sessions create/get/list (multi-page
  `before_id`/`after_id` walks after the keyset rewrite; unknown cursor →
  `{"items":[],"has_more":false}`; the `message_count`/`last_seq` stuck-at-0
  and all-zero `usage` quirks persist), status idle/busy, snapshot (top-level
  keys, busy `in_flight_turn`, roster), workspaces + trust cycle, messages
  (incl. the interruption injection), transcript, prompts running/queued,
  steer (fresh-id splice, `40402`/`40001`), a full manual-approval
  round-trip (v2 + legacy frames, REST approve), questions (surface, poll,
  answer, dismiss, `40909`/`40902`/404), TodoList write contract verbatim,
  foreground + background sub-agent lifecycles (`subagent.*`/`task.*` +
  legacy aliases, REST `/tasks` list/get/`40406`/cancel→killed/`40904`,
  snapshot roster), abort (`interruptReason:"user_cancelled"` + reminder
  splice), compact `{}` and with `instruction` (full WS sequence, summary
  message without `id`, `40910` ×2, `40401`, `40001`), files
  upload/download/`Range` 206/delete + the `Attached file "…"` rewrite (em
  dash intact), WS hello/subscribe/ack, cursor-resume replay (seq 218 →
  219–231 in order), refused cursor (standalone `resync_required` + ack),
  zero heartbeat frames. Drift found (all detailed inline): (a) search page
  tokens are now v2 keyset cursors pinned to an index generation (replay
  within a generation works; tampered → `40001 "pageToken is malformed"`;
  legacy v1 tokens still hit the v1 decoder — fingerprint-mismatch `40001`
  observed, end-to-end v1 acceptance unverifiable client-side);
  `index_state.stale:true` observed live mid-rebuild; `degraded` and the
  extended `incomplete` enum rest on the upstream diff; the search `40001`s
  carry a `stack`; (b) `GET /api/v1/tools` lists 26 tools —
  `ReadMediaFile` removed; (c) `last_prompt`/`patch.lastPrompt` redact
  session-dir paths to `/path/to/.[redacted].txt` (display-only);
  (d) `:compact` with `Content-Type: application/json` and a truly empty
  body now fails `50001` (body omitted entirely = no content-type, still
  fine). Not re-triggered this run: question `multi_select` variants,
  TodoList read-query, `event.config.warning` (none in force). No app
  breakage: the app never calls `/api/v1/search` or `/api/v1/tools`, and
  every other change is additive or already tolerated. No `todo/` tickets
  filed.

- 2026-08-05 re-verification on `0.32.0` (server 0.31.1 → 0.32.0; throwaway
  sessions `session_61335917-...` / `session_e70e0240-...` /
  `session_701f76d7-...` in `/path/to/project`, verified against the
  upstream 0.31.1→0.32.0 changelog — 20 commits; the protocol-relevant ones
  are the `/meta` experimental-flags exposure, the v1 message-history/snapshot
  move into kap-server, the colon-question-id fix, the Error2 refactor, the
  config-warning event, and the tokenCounting service). Re-verified unchanged:
  auth, sessions create/get/list/status (the `message_count`/`last_seq`
  stuck-at-0 and idle-zeroed `usage` quirks persist exactly as documented),
  workspaces list, config, models, global search, tools catalog (27 tools),
  messages history order, snapshot (top-level keys, idle `in_flight_turn:
  null`, busy `in_flight_turn` verbatim, message page OLDEST-first),
  transcript (`agents` roster, real turn `state`/`endedAt`/`durationMs`),
  a full prompt round-trip (TodoList write contract + `AskUserQuestion`
  surface + selected-option answer + dismiss + `40902` re-dismiss, every
  event payload byte-identical), prompts queued-while-busy + `prompts:steer`,
  mid-turn `:abort` (`interruptReason:"user_cancelled"` + interruption
  reminder splice), compact `{}` and with `instruction` (full WS sequence,
  context 26993→657), the empty-session and busy-session `40910`s, files
  upload/download/`Range` 206/delete + the `Attached file "…"` prompt rewrite
  (em dash intact), foreground sub-agent lifecycle (`agent.created` main +
  sub, `subagent.spawned`/`started`/`completed`, sub-agent-tagged frames),
  background sub-agent (`task.started`/`task.terminated` + the
  `background.task.*` legacy aliases, REST `/tasks` list/get, `:cancel` →
  `killed`, terminal `:cancel` → `40904`, snapshot roster `[]` for the
  background run), WS hello/subscribe/ack, cursor-resume replay (seq 2 →
  3–81 in order) and refused cursor (standalone `resync_required` frame +
  ack). Drift found (all detailed inline): (a) `/meta` gained
  `experimental_flags`; (b) new global WS event `event.config.warning`
  (`session_id:"__global__"`, both the warning-set and the clearing
  `warnings:[]` frames captured verbatim — triggered by temporarily adding
  the deprecated `[loop_control] max_retries_per_step` key to `config.toml`,
  restored byte-identical afterwards); (c) the server-side `stack` string now
  rides on every Error2 domain-error envelope (`40401`/`40402`/`40910`/
  `50001` observed; `40001`/`40406` still clean); (d) the error-code enum
  grew (agent/skill/task/mcp/storage/wire/cron/web codes); (e) upstream
  internals with no observed shape change: the tokenCounting service
  (`maxContextTokens` present on every capture; the omittable-when-unknown
  variant never seen), the message-history/snapshot move, the colon
  question-id resolve fix. Approvals could NOT be re-verified live (this
  server's `default_permission_mode` is `yolo` — no approval gate surfaces;
  last live capture 0.31.0). No app breakage: every change is additive or
  already tolerated (`ignoreUnknownKeys`, unknown-frame ignore, foreign-
  session drop). No `todo/` tickets filed.

- 2026-08-05 `session.usage` placeholder re-verified on `0.32.0` (real
  sessions, after a "ring shows 0/0 on cold open" bug report):
  `/snapshot`'s `session.usage` is the all-zero placeholder on EVERY read path
  — busy sessions included (`session_4ee7722f-...` busy with 68005 real
  context tokens per `/status`; idle `session_30836352-...` 48034/262144,
  `session_7c334bae-...` 121884/262144, both all-zero in the bundle; the
  sessions LIST's `usage` is likewise all-zero, `turn_count` included). On
  0.31.1 only idle sessions zeroed the context pair. kimi-web handles this
  explicitly (`isPlaceholderSessionUsage` + "re-read `/status` so the ring
  converges on the live value"); the Android app now does the same — the
  mapper drops a zero-limit usage (unknown, not a real 0/0) and the snapshot
  apply re-reads `/status`, seed-guarded against live
  `agent.status.updated` frames.

- 2026-08-02 snapshot `messages` order re-verified on `0.31.1` (real session
  `session_428cd0bf-...`, 375+ messages, after an inverted-timeline bug
  report): `/messages` newest page returns items newest-first (`..._000375` →
  `..._000326`, descending ids/`created_at`), while `/snapshot`'s `messages`
  returns the SAME newest page OLDEST-first (`..._000276` → `..._000375`,
  ascending ids/`created_at`, page size ~100 vs ~50 there). The 085 mapping had
  assumed `/messages` order and reversed the snapshot page — root cause of the
  cold-open inverted timeline (bottom pin mid-session, tool results orphaned
  before their Running calls, newest-id paging cursor). Fixed app-side
  (ChatMessageMapper keeps the snapshot wire order) and inline above.

- 2026-08-01 snapshot deep-dive on `0.31.1` (throwaway sessions in
  `/path/to/project`; the Android app adopted `/snapshot` as its
  cold-start/resync entry point — ticket 085). Captured inline (Sessions →
  Session snapshot): the full top-level key list; `session.usage` carries the
  context fill as `context_tokens`/`context_limit` (NOT the `/status`
  `max_context_tokens` naming); `messages` is the newest page with
  `has_more` (~100 items) but OLDEST-first item order — unlike `/messages`
  (newest-first); misreading it as newest-first inverted the Android cold-start
  timeline (ticket 085 follow-up, fixed 2026-08-02); `in_flight_turn` verbatim while busy (`turn_id`,
  `assistant_text`, `thinking_text`, `running_tools[{tool_call_id,name,args,
  description,display}]`, `current_prompt_id`), `null` when idle;
  `pending_approvals` items are the legacy `event.approval.requested` payload
  verbatim (`approval_id` == `tool_call_id`); `pending_questions` items are
  byte-identical to the `/questions?status=pending` poll's `items[]` (verified
  with a live AskUserQuestion); the `subagents` roster captured both while
  running (`status:"running"`/`subagent_phase:"working"`, no
  `completed_at`/`output_preview`) and terminal (both flip, `completed_at` +
  `output_preview` result-summary tail).

- 2026-07-31 re-verification on `0.31.1` (server 0.31.0 → 0.31.1; throwaway
  sessions `session_1cf6658d-...` / `session_ec77caa8-...` in
  `/path/to/project`, verified against the upstream 0.31.0→0.31.1 changelog
  — 19 commits, mostly an agent-core-v2 internal refactor). Spot-checked
  unchanged: meta, sessions create/get/list/status, workspaces list, config
  (`secondary_model` still `{}`), messages history, transcript `agent_id`
  paging, questions pending list, snapshot roster, global search, WS
  hello/subscribe/ack. Drift found (all detailed inline): (a) `turn.ended`
  gained optional `interruptReason` — a REST `:abort` reports
  `"user_cancelled"`; (b) interruption reminder: a user-cancelled turn appends
  a whole-message `<system-reminder>` user injection
  (`metadata.origin: {"kind":"injection","variant":"interruption"}`), visible
  in `GET .../messages` and pushed live as a `context.spliced` echo between
  `turn.ended` and the idle `work_changed` — the app's envelope stripper
  already hides it; (c) transcript: new `interruption` markers (warm AND cold
  path) and real terminal turn `state`/`endedAt`/`durationMs`/`error` on the
  cold rebuild (persisted `turn.ended` records; pre-0.31.1 journals keep the
  `completed` default); (d) `GET /api/v1/tools` answers `{"tools":[]}` when no
  session is live (verified empty right after the restart, 27 tools again once
  a session ran); (e) new endpoints, all out of the app's scope:
  `GET /api/v1/oauth/userinfo` (managed-account profile, verified 200),
  `POST /api/v1/workspace/fs:search` (session-less; verified, `40410` on an
  unknown workspace), and the workspace-trust routes
  `GET|POST .../workspaces/{id}/trust` + `POST .../untrust`
  (`{"trusted":bool}`; the missing-root error path leaks a `stack` field on
  `50001`); (f) the Agent/AgentSwarm `model` schema-parameter strip is
  invisible through `/api/v1/tools` (`input_schema: null`). No app breakage:
  every change is additive or already tolerated by the app's parsers
  (`ignoreUnknownKeys`, marker tolerance, envelope stripping, blank-part
  drop). No `todo/` tickets filed.

- 2026-07-30 full re-verification on `0.31.0` (server 0.29.2 → 0.31.0;
  throwaway sessions in `/path/to/project` — `kimi-web.service` now runs
  with `PrivateTmp=yes`, so the old `/tmp` throwaway cwd is invisible to the
  server). All core-loop REST shapes re-verified unchanged: meta, models,
  sessions CRUD + status + pagination, workspaces, messages, transcript,
  prompts, steer REST, abort, compact REST + WS + errors, questions
  answer/dismiss + WS events, approvals, TodoList write contract, files
  (incl. the attachment rewrite), tasks REST, transcript `agent_id` paging,
  snapshot `subagents` roster, WS hello/ack/cursor-resume. Drift found (all
  detailed inline): (a) the 50 MiB file-upload cap was removed — uploads
  stream to disk, a 55 MiB upload returns HTTP 200 with the exact `size`,
  413/41301 no longer occurs on `/files` (the code survives for session
  export); `expires_in_sec` now adds `expires_at` to the FileMeta response;
  (b) `GET`/`POST /api/v1/config` gained `secondary_model` (`{}` here);
  `default_model` reads `kimi-code/k3-256k` (config value, not protocol);
  (c) new endpoints `POST /api/v1/search` (global message search) and
  `GET /api/v1/tools` (tool catalog, `input_schema: null`, 27 builtin tools);
  (d) WS: `agent.created` now fires for the main agent at the head of the
  first prompt; new event type `turn.step.retrying` (LLM retry, e.g. provider
  429); `agent.status.updated` gained a nested-usage variant (`byModel` /
  `total` / `currentTurn`) and the streaming phase now also appears with
  `stream:"assistant"` (`turn.step.completed.usage` and
  `subagent.completed.usage` remain flat); right after `subagent.spawned` the
  server republishes the sub-agent's `agent.status.updated`; the Agent
  tool's `tool.call.started` carries `display.kind:"agent_call"`; sub-agent
  first internal message embeds `<git-context status="unavailable"
  reason="not-a-repo"/>` when the cwd is not a git repo; background-task
  completion is now delivered as a NEW main turn (`turn.started` origin
  `{"kind":"task",...}`) and the notification splice message has no `id` and
  origin kind `task` (the `<notification>` element gained attributes and an
  `<output-file>` child); the background Agent tool result text gained
  `next_step:`/`resume_hint:` blocks (Agent gained a `resume` parameter;
  `TaskOutput` lost `block`/`timeout`); the compact `context.spliced`
  summary message no longer carries `id: null` — the `id` key is absent;
  (e) environment: the old `/tmp` throwaway cwd replaced by
  `/path/to/project` in the examples. Two caveats: the steer WS mid-turn sequence could NOT be
  re-verified (the steered turn hung model-side and was aborted), and the
  TodoList read-query (no `todos` key) was not triggered live this run.

- 2026-07-30 compact round-trips on `0.30.0` (ticket 054; throwaway
  sessions `session_647d8a6d-...` / `session_abf63a9c-...` /
  `session_e658daa5-...` in `/path/to/project-compact-054`): `POST
  :compact` with `{}`, with `{"instruction":"..."}`, and with no body —
  instant `{"code":0,"data":{}}` ACK, compaction runs in the background; WS
  sequence `compaction.started` (`trigger:"manual"`, instruction echoed) →
  busy `event.session.work_changed` → `context.spliced` (`deleteCount` =
  whole context; kept user messages + summary with
  `origin.kind:"compaction_summary"` and `id:null`, wrapper prefix present
  only here) → `compaction.completed` (`result.summary` / `compactedCount`
  / `tokensBefore` / `tokensAfter` / `keptUserMessageCount`) → idle
  `work_changed`; `GET .../status` busy mid-compaction, `context_tokens`
  26518→386 and 25851→275 after; `GET .../messages` keeps the full
  transcript and appends the bare summary as a `role:"user"`
  `compaction_summary` message (pagination + `role=user` filter unchanged,
  two summaries after two compactions); double-compact silently no-ops (one
  `compaction.started` for two POSTs); errors: empty session `40910` "No
  messages to compact in current history.", busy session `40910` "Cannot
  compact while a turn is active...", approval pending same `40910`,
  unknown session `40401`, numeric `instruction` `40001` with `details`.
  **`event.session.history_compacted` never fired** — the web-bundle recon
  (`before_seq` / `reason` / `summary_message_id`) does not match this
  server. All captured with `websocat` 1.14.0 against
  `ws://127.0.0.1:58627/api/v1/ws` and `curl` against
  `http://127.0.0.1:58627/api/v1/...`.
- 2026-07-28 transcript round-trips on `0.29.2`: finished
  sub-agent (`agent-15`, cold rebuild), running then finished sub-agent
  (`agent-23`, throwaway session `session_59566ec0-...` — first prompt needed
  `"model":"kimi-code/k3"`, a fresh session without one fails silently with an
  empty completed turn), `page_size=1` two-page walk with `before_turn` (past
  the oldest → `items:[]` + `has_more:false`), `after_turn` forward page,
  `agent_id` omitted → `40001`, `page_size=0`/`101`/`200` → `40001`, default
  page (20 turns + 13 interleaved markers = 33 items), `swarm.enter`/`exit`
  and `undo` markers on the main transcript, `prompt` field on user-origin
  turns. All `curl` against `http://100.64.0.1:80/api/v1/...`.
- 2026-07-28 sub-agent round-trips on `0.29.2` (throwaway session
  `session_1525d049-...`; first prompt needed
  `"model":"kimi-code/k3"` — a fresh session has no model and fails with
  `model.not_configured`): foreground `Agent` spawn (full lifecycle —
  `agent.created`, `subagent.spawned`/`started`/`completed`, two internal
  turns of sub-agent-tagged frames, the Agent tool-result text), background
  spawn with `run_in_background:true` (`task.started`/`task.terminated` plus
  the `background.task.*` legacy aliases, `task.notified` +
  `<notification>` splice), REST `/tasks` list + `?status=` filter (invalid
  value → `40001`), get with `with_output`/`output_bytes`, unknown task
  (`40406`), unknown session (`40401`), empty list for the foreground run,
  `:cancel` on a running background sub-agent (`{"cancelled":true}`,
  `task.terminated` `status:"killed"` + `stopReason:"Aborted by the user"`,
  REST reads `"cancelled"`) and on a terminal one (`40904`), snapshot
  `subagents` roster (present after the foreground run, `[]` once the main
  agent started a new turn), history showing only the main transcript. All
  captured with `websocat` 1.14.0 against `ws://127.0.0.1:58627/api/v1/ws`.
- REST probes: `curl` against `http://127.0.0.1:58627/api/v1/...` (commands
  inline above), server `0.31.0` (`backend: v2`).
- Auth (re-verified 2026-07-27): `/api/v1/meta` → `401` without a token or
  with a wrong one, `200` with `Authorization: Bearer <token>`;
  `/api/v1/healthz` is public (always `200`). Auth is server-native (bearer
  token), enforced on all authenticated REST and WebSocket routes;
  `"dangerous_bypass_auth": false` in `/meta`.
- WS captures: websocat 1.14.0 (`~/tools/websocat-bin/websocat`, header passed
  as `-H="Authorization: Bearer <token>"`) against
  `ws://127.0.0.1:58627/api/v1/ws?client_id=...`, subscribing to throwaway
  sessions created for the captures. 2026-07-23 round-trips recorded on
  0.29.0: tool call with manual approval (approve path included), plain queued
  prompt, mid-turn steer of a queued prompt (`prompts:steer`), idle-session
  steer error (`code:40402`), empty `prompt_ids` error (`code:40001`), mid-run
  abort, cursor-resume replay (seq 70 → 71–78, seq 78 → later question
  events), unsubscribe ack, question surface + answer (selected option and
  free text), question dismiss (HTTP 200 with `code:40909`), `GET
  questions?status=pending` polling, missing `status` param error
  (`code:40001`), `GET questions/{qid}` confirmed 404, re-answer/re-dismiss of
  resolved questions (`code:40902` "already resolved"). Questions triggered by
  prompting the session to call its `AskUserQuestion` tool. No heartbeat
  frames observed.
- 0.29.1 → 0.29.2 drift found: **one shape change in the core loop** — the
  steered user message spliced via `context.spliced` carries an `id` again (a
  fresh ULID, not the queued prompt's id; 0.29.0/0.29.1 dropped it). Backward
  compatible with the Android app (`MessageDto.id` defaults to `""`). Also
  observed: `kimi-code/k3-256k`'s `display_name` is now `"K3-256k"`, and
  `GET /api/v1/config` `default_model` reads `kimi-code/k3` (config value, not
  protocol). Everything else — sessions/workspaces/messages/prompts/
  prompts:steer/approvals/questions/`:abort`/files REST shapes, every WS event
  payload, cursor-resume replay, and all error envelopes — is byte-for-byte
  identical to 0.29.0/0.29.1. Upstream also added provider write endpoints
  (`POST`/`PUT`/`DELETE /api/v1/providers`, `GET /api/v1/catalog/providers`),
  an `api_key` reveal on the single-provider GET, a `desktop` flag on session
  export, and a WS frame-flush fix — all outside the core loop; no Android DTO
  or parser needs updating.
- 2026-07-27 0.29.2 round-trips (throwaway session `session_43b9ba9b-...`):
  manual tool-call approval (approve path, both
  `permission.approval.*` and legacy `event.approval.*` shapes with
  `expires_at` +24 h), queued prompt while busy, `prompts:steer` (fresh-id
  splice capture), idle-session steer error (`code:40402`), empty
  `prompt_ids` error (`code:40001`), mid-run `:abort`, `AskUserQuestion`
  surface + selected-option answer + dismiss (HTTP 200 with `code:40909`) +
  re-answer/re-dismiss (`code:40902`), `GET questions?status=pending` polling,
  missing `status` param error (`code:40001`), `GET questions/{qid}` confirmed
  404, live `TodoList` capture (three-step prompt), file
  upload/download(`Range` 206)/delete, prompt with a `file` attachment
  (history confirmed the `Attached file "…"` notice wording, including the em
  dash, and `<sessionDir>/attachments/` materialization), WS cursor-resume
  (seq 135 → replayed 136–142 in order), `DELETE /api/v1/sessions/{id}`
  confirmed 404. All captured with `websocat` 1.14.0 against
  `ws://127.0.0.1:58627/api/v1/ws`; no heartbeat frames observed.
- 0.29.0 → 0.29.1 drift found: **none in the core loop**. REST shapes
  (`sessions`, `workspaces`, `messages`, `prompts`, `prompts:steer`,
  `approvals`, `questions`, `:abort`, `files`) and every WebSocket event
  payload the Android app consumes are byte-for-byte identical to 0.29.0.
  Changes are confined to server-side defaults and the models catalog:
  `GET /api/v1/config` now returns `default_model: "kimi-code/kimi-for-coding"`
  (was `kimi-code/k3`), and `GET /api/v1/models` adds `kimi-code/k3-256k` and
  refreshes `capabilities` to `["thinking", "always_thinking", "image_in",
  "video_in", "tool_use"]` (k3-256k omits `"video_in"`). No Android DTO or
  parser needs updating.
- 2026-07-25 0.29.1 round-trips (throwaway session `session_c42940aa-...`):
  manual tool-call approval (approve path), `AskUserQuestion`
  surface + answer via `POST .../questions/{qid}`, queued prompt while busy,
  `prompts:steer`, mid-run `:abort`, file upload/download/delete, and prompt
  with a `file` attachment (history confirmed the `Attached file "…"` notice
  wording, including the em dash, and `<sessionDir>/attachments/`
  materialization). All captured with `websocat` 1.14.0 against
  `ws://127.0.0.1:58627/api/v1/ws`; no heartbeat frames observed.
- Housekeeping notes: the `kimi-web.service` unit has `PrivateTmp=yes`, so a
  host-side `/tmp` directory is invisible to the server — throwaway sessions
  are created with cwd `/path/to/project` instead (see Sessions → Create). There is no session-delete endpoint (`DELETE` → 404, re-verified
  2026-07-27); throwaway sessions created for the captures were left in place.
- 2026-07-24 attachment round-trips on 0.29.0 (session `attach-spike`, cwd the
  repo root): upload/download (incl. `Range` 206 and `content-disposition`
  inline-vs-attachment)/delete of text and png files; prompt with
  `image`+`file`+`text` content items — ACK echo and `GET .../messages`
  history confirmed the `Attached file "…"` notice wording byte-for-byte, the
  `<sessionDir>/attachments/<fileId>-<name>` materialization (bytes readable on
  disk), and the image base64-vs-data-url shape difference between ACK and
  history. A 14.1 MB png was compressed with a `<system>` caption text part
  (original kept under `<sessionDir>/media-originals/`); a 3.2 MB png was not.
  Upload `media_type` is content-sniffed: valid mp4/WebM uploads return
  `application/octet-stream`, and a `video` prompt part referencing such a file
  is rejected with envelope `40001`, so the video path is unreachable on
  0.29.0. The uploaded test files were deleted afterwards; the spike session
  was left in place (no session-delete endpoint).
- 2026-07-22 round-trips on 0.28.1, 2026-07-19/20 round-trips on 0.27.0 and
  2026-07-17 round-trips on 0.23.3 (superseded shapes): see git history.
