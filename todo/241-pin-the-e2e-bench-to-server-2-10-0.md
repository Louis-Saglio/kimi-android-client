# Pin the end-to-end bench to server 2.10.0

- **ID:** 241
- **Created:** 2026-12-11
- **Depends on:** 240

## Context

The app follows the latest server only. Kimi Code 2.10.0 is the latest
release, and `e2e/versions.env` still pins 2.9.0 (ticket 240 moves it to
2.9.1). The drift from 2.9.1 to 2.10.0 (`docs/server-api.md`, "Drift notes
for 2.10.0") removes message search (`POST /api/v1/search` is a plain 404),
fixes the session index that left a new folder's session out of the list,
and adds `client_kind` / `visibility` to sessions and workspaces. No frame or
field the app reads changed shape.

The unchanged suite was run against 2.10.0 on 2026-12-11
(`KIMI_SERVER_VERSION=2.10.0 e2e/run.py`): 123 scenarios, 4 failures, 431 s,
no "Dropping undecodable" in logcat:

- `SearchTest#aSearchAcrossSessionsOpensTheMatchingSession` and
  `SearchTest#aSearchInsideTheSessionFindsItsMessage`: the screen shows
  "Unexpected server response (HTTP 404)". Ticket 242.
- `SessionListTest#aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags`
  and `#aSessionCreatedElsewhereInANewFolderKeepsItsGroupThroughARefreshWhileTheServerIndexLags`:
  "the server listed all of 10 sessions created in new folders", because the
  lag they need no longer happens. Ticket 243.

This ticket only moves the pin; the suite is green once 242 and 243 are in,
so the three merge together.

## Description

- Set `KIMI_SERVER_VERSION` to 2.10.0 in `e2e/versions.env` (the testkit
  commit drove 2.10.0 unchanged).
- `e2e/bench.mts`: drop `KIMI_CODE_GLOBAL_SEARCH: '1'` from the server's
  environment and its comment. 2.10.0 ignores the variable and logs a config
  warning for it.
- `docs/server-api.md`: the document now describes 2.10.0. Fold the "Drift
  notes for 2.10.0" block into the sections it touches: delete the Search
  section (`POST /api/v1/search`) and every mention of search in Scope and
  elsewhere; Sessions → List (the `query` filter matches title and last
  prompt; `client_kind`, `visibility`; what the list hides by client kind;
  the `:importable` and `:import` routes in one paragraph); Workspaces (the
  same two fields, `worktree_unavailable_reason` on the branches answer);
  WebSocket → Global events (the new fields on `session` and `workspace`).
  The block becomes the usual "The drift from 2.9.1 to 2.10.0 is …"
  paragraph; the header line and the protocol history name 2.10.0.
- `docs/e2e-coverage.md`: the header names the new pin.

## Acceptance criteria

- [ ] `e2e/run.py` prints `BENCH_READY server=2.10.0` with no version
      override.
- [ ] `grep -n 'GLOBAL_SEARCH' e2e/` finds nothing, and the bench log has no
      config warning about removed search settings.
- [ ] `grep -n 'api/v1/search' docs/server-api.md` finds only the
      protocol-history paragraph that says the route is gone.
- [ ] With tickets 242 and 243, the full suite passes against the new pin
      (0 failures).

## Out of scope

- Removing the app's search screens: ticket 242.
- Removing the guard for the old index lag: ticket 243.
- Searching sessions by title or last prompt: ticket 244.
- Reading `client_kind` / `visibility`: the app's lists already get only the
  sessions the server shows a web client, so nothing needs them today.

## Notes

- Drift review and probes: `docs/server-api.md`, "Drift notes for 2.10.0"
  and the verification log entry of 2026-12-11.
- Failing run: report `20261211-053052-working-tree` (local cache of the
  runner).
