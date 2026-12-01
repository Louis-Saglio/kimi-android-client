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

- [ ] New scenario, on a bench that keeps the server's default index
      (`[database] base = true`, a bench option): a session created from the
      app in a new folder is still in the list after a pull to refresh made
      right after creating it.

## Out of scope

- Reporting the lag upstream.

## Notes

- Reproduce: create a session with a `workspace_root` the server has never
  seen, then poll `GET /api/v1/sessions` every 250 ms.
