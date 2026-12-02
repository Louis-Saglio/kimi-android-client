# Keep a new workspace's session in the list while the server's index lags

- **ID:** 224
- **Created:** 2026-12-02
- **Depends on:** 208

## Context

Found while doing ticket 206. On server 2.8.1 with its default config
(`[database] base = true`), `GET /api/v1/sessions` reads a session index
that the server rebuilds when a workspace appears. The session that creates a
new workspace is listed at once, is missing from the list about 0.3 s later,
and is listed again only at the next reconciliation, 20–60 s later. Sessions
created in the seconds before can go missing with it. `GET
/api/v1/sessions/{id}` keeps answering. Measured on the bench:
`docs/server-api.md` → Sessions → List (Index lag) and the verification log
of 2026-12-02.

For a user: a session created from the app in a folder never used before
shows in the list (the app inserts it from the create answer), then vanishes
at the next pull to refresh or socket reconnect, and comes back up to a
minute later. The bench sets `[database] base = false` so the suite does not
see the lag; a real server does.

## Description

- When a list refresh answers without a session the app created (or received
  a `session`/`created` frame for, ticket 208) less than about a minute ago,
  and nothing archived or deleted it, keep its row.
- Drop the kept row once the server lists it, or once the session is gone
  (`GET /api/v1/sessions/{id}` answers `40401`).

## Acceptance criteria

- [x] New scenario, on a bench that keeps the server's default index
      (`[database] base = true`, a bench option): a session created from the
      app in a new folder is still in the list after a pull to refresh made
      right after creating it.
      Met with a session created **elsewhere** in a new folder, which the list
      inserts from its `session` `created` frame:
      `SessionListTest#aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags`.
      A session created from the app cannot show the lag reliably: see the
      implementation notes.

## Out of scope

- Reporting the lag upstream.

## Notes

- Reproduce: create a session with a `workspace_root` the server has never
  seen, then poll `GET /api/v1/sessions` every 250 ms.

## Implementation notes

What was built:

- `ui/sessions/RecentlyAddedSessions.kt` remembers, for 90 s, every session
  the list inserts through `SessionListViewModel.insertRow`: the app's own
  create and fork, and the `session` `created` and `restored` frames.
  `removeRow` (the app's archive and delete, the `archived`/`deleted` frames)
  forgets it.
- `SessionListViewModel.applyFirstPage` and `applyGroups` (pull to refresh,
  Retry, the first load, the silent refresh on a socket reconnect) read which
  of those sessions the server's answer lacks, forgetting the listed ones,
  and keep their rows at their sorted place: the row as the list shows it,
  else as it was inserted. In the grouped view a kept row goes only into a
  group the answer holds, as `insertRow` does.
- Each kept row is then read with the new
  `SessionsRepository.findUnarchivedSession` (`GET /api/v1/sessions/{id}`):
  null for `40401` or `archived:true` removes the row (the list's socket is
  closed while another screen shows, so an archive or delete there goes
  unseen), otherwise the row is replaced.
- Bench: `POST /restart {sessionIndex: true}` restarts the server with its
  default index (`Bench.restartServer(sessionIndex = true)`); `GET
  /listed?cwd=` (`Bench.listedSessions`) counts a workspace root's sessions
  in the server's first list page.
- Docs: `docs/server-api.md` (List: the index lag as measured, what the app
  does; Get one: an archived session answers; verification log),
  `docs/conventions.md` (the list's kept rows), `docs/e2e-coverage.md` (new
  row, the gap moved to ticket 230, the scenario count).

What the server turned out to do (2.8.1, bench restarted with the index):

- The index reconciles every 60 s from the server's start
  (`RECONCILE_INTERVAL_MS = 6e4` in `FileSessionIndex`), so a lag lasts at
  most a minute; 90 s leaves a margin for the reconciliation itself.
- The drop is racy. In hand probes a session created in a new folder left
  the list 0.15–0.3 s after its create every time (8 of 8); through the
  suite, one bench-created session in four stayed listed.
- `GET /api/v1/sessions/{id}` of a dropped session puts it back in the list
  at once (2 of 2). The app's read of a kept row therefore heals the
  server's list too, and the scenario asserts it.
- A `subscribe` to the dropped session usually puts it back as well.
- The grouped view leaves out the new workspace's whole group during the
  lag.

Decisions and deviations:

- **The scenario creates the session elsewhere, not from the app.** The
  app's create opens the chat, whose `subscribe` reaches the server about
  0.4 s after the create, close to the 0.3 s at which the index drops the
  session. On the first run, with the app creating the session (and the keep
  disabled), the server listed the session the whole 15 s the scenario
  waited for the drop. The keep does not care where the session came from
  (`insertRow` serves both), so the scenario uses the other path the ticket
  names, the `created` frame, with a session nobody opens or reads. Even
  then the drop is racy, so the scenario creates sessions in new folders
  (up to five) until the server's list leaves one out. It restarts the
  server first, which puts the next reconciliation a minute away. It checks
  that the server still lacks the session right before the pull to refresh.
  A witness session, created while Settings shows (the list's socket
  closed), proves the refresh has landed. Then the row must still show, and
  the server must list the session again.
- Proof: with `keptRows` returning nothing, the scenario failed at the row
  check after the refresh (the witness showed, the row was gone); with the
  keep it passed twice in a row.
- The keep also covers `restored` frames and forks, since `insertRow` serves
  them too. It costs nothing when the server lists them.
- The 90 s run from the insert, not from the refresh.
- The kept set lives in the ViewModel, not the disk cache: a cold start
  during the lag shows the cached rows and does not refresh by itself
  (ticket 112), so the next refresh in a new process can still drop the
  row. The app's read of a kept row usually heals the server's list before
  that.

Filed: ticket 230. The grouped view leaves out a new workspace's group during
the lag, and the app never adds a group for a workspace the view does not
show yet.

Not covered by a scenario: the grouped view's keep (only into an existing
group), the removal of a kept row that was archived or deleted while the
list's socket was closed, and the app's own create path, which the server
does not reproduce reliably.

Verification (pinned 2.8.1 bench):

- The new scenario alone: pass, pass (with the keep disabled: fail at the
  row check, as above).
- `SessionListTest,SessionsTest,SettingsTest,ModelTest,ConnectionTest`
  (the list, the bench restart that `ModelTest` also uses, Settings): 41
  scenarios, all pass.
- The build adds no compiler warning (the 18 left are ticket 225's).
