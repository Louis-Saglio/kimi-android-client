# Show a new workspace's group in the grouped session list

- **ID:** 230
- **Created:** 2026-12-02
- **Depends on:** 224

## Context

Found while doing ticket 224. On server 2.8.1 with its default session index
(`[database] base = true`), the grouped answer (`GET
/api/v1/sessions?view=by_workspace`) leaves out a new workspace's whole group
until the index reconciles, up to a minute later, as the flat list leaves out
its session (`docs/server-api.md` → Sessions → List, Index lag).

The grouped view inserts a new session only into a group it already holds:
`SessionListViewModel.insertRow` leaves out a session whose workspace has no
group yet ("the next grouped load brings it"), and ticket 224's kept rows go
the same way. So in the grouped view a session created in a new folder (from
the app or elsewhere) does not show until a refresh, and a refresh during the
lag does not show it either.

## Description

- When a session is inserted (create, fork, `created`/`restored` frame) or
  kept (ticket 224) and no group of the grouped view holds its workspace, add
  a group for it at its sorted place, with that session and a `total` of 1.
  The session object carries `workspace_id`; the domain `Session` does not
  yet.

## Acceptance criteria

- [x] New scenario: in the grouped view, a session created in a new folder
      (from the app) shows under a new group at once.
      `SessionListTest#aSessionCreatedFromTheGroupedViewInANewFolderShowsUnderANewGroup`.
- [x] New scenario: on a bench restarted with the server's session index
      (`Bench.restartServer(sessionIndex = true)`), a session created
      elsewhere in a new folder keeps its group through a pull to refresh
      while the server's grouped answer leaves it out (see
      `SessionListTest#aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags`
      for how to wait until the server leaves one out).
      `SessionListTest#aSessionCreatedElsewhereInANewFolderKeepsItsGroupThroughARefreshWhileTheServerIndexLags`.

## Out of scope

- Groups past the first page of groups.

## Notes

- `docs/server-api.md` → Sessions → List (Grouped answer, Index lag).

## Implementation notes

What was built:

- The domain `Session` carries `workspaceId` (the session object's
  `workspace_id`, mapped in `SessionDtos.toDomain`, kept in the disk cache's
  `CachedSession`). Null when the server sends none: such a session joins no
  group.
- `SessionListViewModel`'s `List<SessionGroup>.insertSorted` matches a group
  on `workspaceId` (it matched on the root before) and, when no group holds
  the session's workspace, adds `SessionGroup(workspaceId, cwd = root,
  [session], total = 1)` before the first group whose newest session is older,
  else at the end: the server orders groups by their first session's sort
  key. Every insert path goes through it: the app's create and fork, the
  `created`/`restored` frames, and ticket 224's kept rows in `applyGroups`.
- A grouped load replays the edits made while it ran with a new
  `List<SessionGroup>.replayEdits`, so a session inserted during the load
  gets its group too (the per-group replay, kept for "Show more", can only
  fill a group it already has). An insert replayed into an existing group now
  raises its `total`, as a live insert does.
- Bench: `GET /listed?cwd=…&grouped=true` counts a root's sessions in the
  server's `view=by_workspace` answer (`Bench.listedSessions(cwd, grouped =
  true)`).
- Docs: `docs/server-api.md` (List: what the app reads, the grouped insert,
  the grouped keep), `docs/conventions.md` (the grouped view's inserts),
  `docs/e2e-coverage.md` (two rows, the gap row removed, the scenario count:
  it read 108 while `main` held 110 scenarios; 112 now).

Scenarios:

- The app-create scenario loads the grouped view, waits for a known row (a
  create before the grouped load lands would come back with that load and
  prove nothing), creates the session in a new folder through the dialog,
  comes back from the chat and expects the `<folder> (1)` header with no
  refresh: the list loads nothing when it shows again.
- The index scenario follows ticket 224's. It creates a session before the
  restart: the restarted index lists that workspace, so the row showing in
  the grouped view proves the grouped load landed, and `awaitLiveList`'s probe
  sessions go into its group. Without it, on a fresh bench the default
  workspace is itself new and the server's grouped answer leaves its group out
  (seen in a run: the probes never showed). It then creates sessions in new
  folders until the server's *grouped* answer leaves one out, checks it still
  does right before the pull to refresh, and expects the witness row, the new
  group's header, its row, and the server listing it again.

Proof:

- With the new-group branch disabled, both scenarios fail: the app-create
  one at the header; the index one at the `created` frame's row, which no
  group takes. With only the kept rows' group creation disabled, the index
  scenario fails at the new group's header after the refresh (the witness
  showed, so the refresh landed during the lag).
- With the change, both pass in two separate runs.

Decisions:

- Groups are matched on `workspace_id`, the server's group key, rather than
  on the root: the session now carries it, and the root of an empty group
  falls back to its id.
- A new group is appended at the end when its session is older than every
  group's newest session, even if the server holds more groups than its first
  page: groups past the first page are out of scope.
- A group emptied by an archive or delete keeps its header (`… (0)`) until
  the next load, as before this ticket.

Not covered by a scenario: a fork or a `restored` frame into a new
workspace's group (same code path as the create), the replay of an insert
made during a grouped load.
