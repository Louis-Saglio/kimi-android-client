# Adapt to the 2.8 session object

- **ID:** 206
- **Created:** 2026-11-19
- **Depends on:** 222

## Context

Server 2.7.0 (commits `f538d534` and `2f33641b`) compacted the session
object, and 2.8.0 (commit `13b09d99`) named its project root. On 2.8.1 the
object served by list, get, create and fork is:

```json
{"id":"session_…","workspace_id":"wd_…","workspace_root":"/path/to/project",
 "cwd":"/path/to/project","environment_id":"local","title":"…",
 "created_at":"…","updated_at":"…","activity":"idle",
 "pending_interaction":"none","archived":false}
```

`busy`, `main_turn_active`, `last_turn_reason`, `agent_config`, `usage`,
`message_count` and `metadata.cwd` are gone. Runtime state is
`activity:"idle"|"turn"|"background"`; the last outcome is
`last_turn_outcome:"completed"|"interrupted"|"failed"`, absent before the
first ended turn. `workspace_root` is the canonical root; `cwd` is still sent
but deprecated in the wire schema.

`SessionDto` still decodes the 2.6 shape, so on 2.8.1 every row reads idle,
the interrupted badge never lights, and rows lose their workspace label: the
`title → cwd basename → id` fallback always ends at the id, in the list and
in the chat's top bar (an untitled session shows `session_<uuid>`).

The app also creates sessions with the legacy `{"metadata":{"cwd":…}}` body
(`SessionsRepository.createSession`). The server still accepts it, and its
own web client (2.8.1 bundle) still sends it and still reads `cwd`; the wire
schema is the ground truth, so the app uses `workspace_root` on both sides.
This ticket absorbs the former ticket 217 (create with `workspace_root`).

## Description

- In `SessionDto`, replace `busy` with `activity` and `last_turn_reason` with
  `last_turn_outcome`; add `workspace_root`, top-level `cwd` and
  `workspace_id`. Keep `pending_interaction`, `archived`, `archived_at`,
  `title`, `updated_at`.
- In `toDomain()` and `toArchivedDomain()`: the session's root is
  `workspace_root`, else `cwd` (the field is optional in the schema);
  `isRunning = activity != "idle"` (`background` is live work too);
  `isLastTurnInterrupted = last_turn_outcome == "interrupted"`; an absent
  `pending_interaction` reads as `"none"`.
- `createSession` posts `{"workspace_root": <root>}` plus the optional
  `title`; delete the `metadata.cwd` body.
- Update the DTO comments to the 2.8 field set.

## Acceptance criteria

- [x] `SessionListTest#aRowShowsItsTitleWorkspaceAndDate` passes against the
      pinned server.
- [ ] `SessionListTest#aStoppedLastTurnShowsTheInterruptedBadge` passes (its
      setup also needs tickets 198 and 209).
      Not yet: the scenario stops the turn with the chat's Stop button, which
      still posts the removed `:abort` (ticket 209), and the chat shows no
      turn to stop (ticket 198); it fails at `waitForText("Cancelled")`. The
      badge half is proven: the same scenario with the turn stopped through the
      bench (`Bench.sessionAction(id, "cancel")` instead of Stop, run once and
      reverted) passed against 2.8.1.
- [x] New scenario: an untitled session shows its workspace folder name as
      its row label and in the chat's top bar
      (`SessionListTest#anUntitledSessionIsNamedAfterItsWorkspaceFolder`).
- [ ] `SessionsTest#aSessionCreatedFromTheListOpensItsChat` passes, and its
      session shows the chosen workspace in its row.
      Not yet: the scenario's reply never shows because the chat receives no
      conversation frame on 2.8.1 (ticket 198); it fails at
      `waitForText("Ready in the new session")`. The workspace half is
      proven: the scenario without its send and reply steps (run once and
      reverted) created the session in a new folder, went back and found the
      row reading `<folder> · …`.
- [ ] No source references `last_turn_reason` or a `metadata.cwd` create
      body; the session DTO has no `busy` field.
      Met for the session DTO and the create body. `busy` and
      `last_turn_reason` remain in `WorkChangedPayload`, the payload of the
      list socket's `event.session.work_changed` frame, which 2.8.1 no longer
      sends; ticket 208 deletes it with the other global-event payloads and
      rewires the row's spinner and unread dot to the `session` frame.

## Out of scope

- A badge for `last_turn_outcome:"failed"`.
- Showing `last_prompt` or `git` in the row.
- The grouped list (ticket 207) and the live session frames (ticket 208).
- Remote environments (`environment_id`, `environment_cwd`).

## Notes

- `docs/server-api.md` → Sessions → List and Create.
- A create whose `workspace_root` and `cwd` disagree answers `40001`: send
  one spelling only.

## Implementation notes

What was built:

- `data/sessions/SessionDtos.kt`: `SessionDto` decodes the 2.8 session object
  (`workspace_id`, `workspace_root`, top-level `cwd`, `activity`,
  `pending_interaction`, `last_turn_outcome`, `archived`, `archived_at`,
  `title`, `updated_at`); `SessionMetadataDto` is deleted. Its `root` is
  `workspace_root`, else `cwd`. `toDomain()` maps `isRunning = activity !=
  "idle"` and `isLastTurnInterrupted = last_turn_outcome == "interrupted"`;
  `toArchivedDomain()` takes the same root.
- `SessionsRepository.createSession(settings, workspaceRoot, title)` posts
  `{"workspace_root": …, "title"?}`.
- The domain `Session.cwd` keeps its name (the route arguments, the list
  cache and the workspace labels use it) and now holds the workspace root.
- Scenarios: new `SessionListTest#anUntitledSessionIsNamedAfterItsWorkspaceFolder`
  (row label by exact text, then the chat opened by app link shows the folder
  name and not the id). `SessionsTest#aSessionCreatedFromTheListOpensItsChat`
  creates its session in a new folder and, after the reply, goes back and
  finds the row with `<folder> · `.

What the server turned out to do, and a bench change:

- `GET /api/v1/sessions` lags on 2.8.1. With the default `[database] base =
  true`, the list reads a session index the server rebuilds when a workspace
  appears: the session that created the workspace drops out of the list about
  0.3 s after its creation and returns at the next reconciliation, 20–60 s
  later (five trials), and sessions created just before can drop out with it.
  In the suite this failed every scenario that creates a session in a new
  folder and pulls to refresh (`aRowShowsItsTitleWorkspaceAndDate`, the new
  scenario, and `theListPagesInOlderSessions`, whose "Oldest" session is
  the one that creates its folder's workspace: it passed in ticket 222's run
  and failed in this ticket's first run), and later scenarios saw lists
  missing their own sessions. `e2e/bench.mts` now writes `[database] base = false` into the
  server config: the list then reads the session files and never lags
  (verified by the same probe; global search still finds a new session).
  Documented in `docs/server-api.md` (Sessions → List, verification log).
  The lag is real for users of a default server: ticket 224.
- A bench `/dir` that primed each new workspace with a throwaway session was
  tried first and dropped: on a server holding many sessions the rebuild
  outlasts the primer, and it would have made the gate directories of
  `AgentWorkTest` workspaces.
- The create answer and the list agree with the ticket's shape; an untitled
  session reads `"title":""`, and a turn stopped with `:cancel` reads
  `activity:"idle"`, `last_turn_outcome:"interrupted"`.

Decisions:

- `workspace_id` is decoded but not read yet (ticket 207 groups by it).
- The list socket's `WorkChangedPayload` is left as it is: its frame no
  longer exists, and ticket 208 replaces it.

Not covered by a scenario: `activity:"background"` reading as running (no
scenario leaves detached work after a turn and then refreshes the list), and
an archived row's workspace label (the archived scenario uses the bench
workspace, whose label the row shows but no assertion reads).

Verification (against the pinned 2.8.1 bench):

- `SessionListTest,SessionsTest`: `aRowShowsItsTitleWorkspaceAndDate`, the new
  scenario and every scenario that passes on `main` pass; the failures are
  the scenarios of tickets 198, 207, 208 and 209, each failing at a step
  those tickets own.
- `ConnectionTest,SettingsTest,ChatTest,SearchTest` (the bench config change
  reaches every class): 13 failures, all on the list that fails on `main`;
  every scenario that passes on `main` passes.
- A full compile prints the same 21 warnings as `main`, none in a file this
  ticket touches; ticket 225 clears them.
