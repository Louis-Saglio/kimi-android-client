# Drop the guard for the session index lag

- **ID:** 243
- **Created:** 2026-12-11
- **Depends on:** 241

## Context

Up to 2.9.x, the server's default session index could leave a session
created in a new folder out of `GET /api/v1/sessions` for up to a minute.
The app guards against it (tickets 224, 230, 238): a page that lacks a
session the list inserted in the last 90 s keeps its row
(`RecentlyAddedSessions`), then checks it with
`SessionsRepository.findUnarchivedSession`. The bench runs the server with
the index off (`[database] base = false`) so that other scenarios do not
flake on the lag, and two scenarios restart it with the index on to reach
the lag.

Server 2.10.0 fixes the cause ("keep sessions created during a session
index rebuild", commit `b9dcf32`) and replaces the index with one on
`node:sqlite`. On the bench (2026-12-11): 10 sessions each created in a new
folder stayed in the list over 20 s of polling every 0.5 s, and the two lag
scenarios, 10 attempts each with the filler workspaces that made the drop
happen about one attempt in two on 2.9.x, never saw it. They fail with "the
server listed all of 10 sessions created in new folders".

Ticket 238 set the rule for this case: if the server no longer leaves such
a session out, remove the scenarios and the app code that only exists for
it.

## Description

- Delete `RecentlyAddedSessions` and its uses in `SessionListViewModel`
  (the keep-on-refresh in the flat and grouped views), and
  `SessionsRepository.findUnarchivedSession` if nothing else calls it. Keep
  what ticket 230 added for a socket insert of a new workspace's session
  (the new group at its sorted place): that does not depend on the lag.
- Delete the two scenarios
  `aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags`
  and `aSessionCreatedElsewhereInANewFolderKeepsItsGroupThroughARefreshWhileTheServerIndexLags`,
  `createSessionsUntilTheServerLeavesOneOut` and its constants.
- Bench: run the server on its default session index, as a real server
  does. Remove the `[database] base` line from `writeConfig`, the
  `sessionIndex` option of `POST /restart` and of `Bench.restartServer`, and
  the filler workspaces (`POST /workspaces`, `Bench`'s helper) if nothing
  else uses them.
- `docs/conventions.md`: delete the "Lagging index" bullet.
  `docs/e2e-coverage.md`: delete the two lag rows (224, 230).

## Acceptance criteria

- [ ] `grep -rn 'RecentlyAddedSessions\|ServerIndexLags\|sessionIndex\|\[database\]' app/src e2e/ docs/conventions.md`
      finds nothing.
- [ ] `SessionListTest` passes 3 runs in a row against 2.10.0 with the
      bench on the server's default index, including the scenarios where a
      session is created elsewhere in a new folder and the user pulls to
      refresh.
- [ ] With ticket 241, the full suite passes against 2.10.0 on the default
      index (0 failures). If a list scenario flakes on it, keep `base = false`,
      write the cause in the bench's comment, and say so here.

## Out of scope

- Anything about `client_kind` / `visibility`: ticket 241 records why the
  app does not need them.

## Notes

- Probe and source: `docs/server-api.md`, "Drift notes for 2.10.0" (the
  session index bullet) and the verification log entry of 2026-12-11.
