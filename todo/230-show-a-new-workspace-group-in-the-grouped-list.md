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

- [ ] New scenario: in the grouped view, a session created in a new folder
      (from the app) shows under a new group at once.
- [ ] New scenario: on a bench restarted with the server's session index
      (`Bench.restartServer(sessionIndex = true)`), a session created
      elsewhere in a new folder keeps its group through a pull to refresh
      while the server's grouped answer leaves it out (see
      `SessionListTest#aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags`
      for how to wait until the server leaves one out).

## Out of scope

- Groups past the first page of groups.

## Notes

- `docs/server-api.md` → Sessions → List (Grouped answer, Index lag).
