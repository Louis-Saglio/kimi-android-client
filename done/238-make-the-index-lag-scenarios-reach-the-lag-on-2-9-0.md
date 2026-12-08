# Make the index-lag scenarios reach the lag on server 2.9.0

- **ID:** 238
- **Created:** 2026-12-07
- **Depends on:** 232

## Context

Two scenarios of `SessionListTest` need the server's session index to leave a
new workspace's session out of `GET /api/v1/sessions` for a while
(`createSessionsUntilTheServerLeavesOneOut`, used by
`aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags`
and its grouped twin). The helper creates up to 5 sessions, each in a new
folder, and fails when the server lists every one of them within 2 s.

With the bench on 2.9.0, the full suite failed once on exactly that: "the
server listed all of 5 sessions created in new folders". The same scenario
then passed 3 times in a row when run alone. So the scenario fails because the
state it tests never occurred, not because the app misbehaved, and whether
the lag occurs depends on timing the scenario does not control.

## Description

- Find out, from the 2.9.0 server source in the bench cache
  (`~/.cache/kimi-android-e2e/server-2.9.0/`) and from probes against a
  hand-started bench, when the 2.9.0 session index leaves a new workspace's
  session out of the list and when it does not (index rebuild timing, the
  reconcile delay after start, what puts a session back).
- Make the scenarios produce the lag deterministically from what that shows
  (for example by creating the session at a moment the index is known not to
  have read it yet), instead of retrying until it happens.
- If 2.9.0 no longer leaves such a session out at all, the app's handling of
  the lag has no server behaviour left to answer: remove the scenarios and the
  app code that only exists for it, and correct `docs/server-api.md` and
  `docs/conventions.md`.

## Acceptance criteria

- [x] The cause of the run that saw no lag is stated in the implementation
      notes, with the probe or source line that shows it.
- [x] `SessionListTest` passes 3 runs in a row, and the scenarios that need
      the lag either reach it every time or are gone with the code they
      covered.
      Reached in all 10 runs of the final code (each holding one or both
      scenarios), but not on demand: the drop is a race inside the server
      that no client can order (see the notes). The scenarios keep their
      attempts, now with better odds and enough time per attempt. An
      intermediate version (5 attempts of 5 s, the bench's own workspace
      left to the probes) missed it once in four class runs.
- [ ] The full suite passes after the change (run by the gate).
      Not run here, as instructed: the gate runs it.

## Notes

- The failing run's report: the full-suite gate of ticket 232
  (`SessionListTest.kt:518` ← `:279`).

## Implementation notes

What the server turned out to do (2.9.0 source in the bench cache, `dist/main.mjs`,
and probes against a hand-started bench and through the suite, timed against the
server log and the index's dirty marks):

- A new workspace in the catalog makes `FileSessionIndex.refreshPrimaries` call
  `ensureProjection`, which re-projects a whole generation from a fresh scan
  (`SessionIndexProjector.project` → `scanAuthoritative`). The scan starts
  before the new workspace's session is written: every generation such a
  workspace triggered lacked its session (the log's `sessions=` count).
- Each write of the session's metadata goes through `SessionIndexMirror`, a
  write-behind queue flushed on a 100 ms `IntervalTimer` tick
  (`FLUSH_INTERVAL_MS = 100`) into the generation current at flush time; the
  list merges what is still queued (`mergePending`). So the session drops out
  only when the tick flushes it into the old generation before the new one is
  published. Seen through the suite: a session written at 48.879–.896 s with
  the generation published at .933 s stayed listed; one written at
  51.977–.996 s with the generation published at 52.035 s dropped out (dirty
  marks `sessions/.index-dirty/<id>.<ms>`, one per record, against `session
  index generation published`). Nothing a client sees tells which way it
  will go, and nothing it does orders it.
- A second race: refreshes are chained (`primaryRefreshTail`), so a workspace
  created while another one's re-projection runs is re-projected after it,
  from a scan that already holds its session: it never drops out.
- The odds per attempt right after a restart: 1 in 8 with a few workspaces,
  7 in 8 with 100 more, 25 in 28 with 200 (hand probes); about 1 in 2 through
  the app's scenarios with 100 more (12 of 22 attempts). More workspaces
  lengthen the scan, hence the window. The drop comes 0.05–0.45 s after the
  create on a fresh server, up to 2.2 s on one holding 120 workspaces and 90
  generations.
- A read that misses the index (`getFromReadModel` → `getLegacy`) re-records
  the session, and a loaded session re-records itself when its workspace's
  catalog entry changes (`projectInfo.onDidChange` → `mirrorToReadModel`):
  both put it back. The reconciliation every 60 s from the start does too.

Cause of the run that saw no lag: its five attempts all lost the flush race
above, or dropped after the 2 s each attempt watched. The failing run's server
log is gone, so which of the two cannot be told; both happen. In hand probes
on a fresh bench, first attempts dropped 1 time in 8, and through the suite
every first attempt of six class runs lost the race. On a long-running server
the drop came up to 2.2 s after the create. Run alone, the flat scenario also
lost its first attempt for the chaining reason: on a fresh bench
`awaitLiveList`'s first probe creates the bench's own workspace, and the first
attempt's re-projection waited for that one (generations 2 and 3, 0.4 s apart,
the second holding the session).

What was built:

- Bench: `POST /workspaces {count}` (`Bench.ensureWorkspaces`) makes sure the
  server holds `count` filler workspaces with one session each, named
  `filler-workspace-<i>`; a later call adds none. Both index scenarios call it
  with 100 before restarting with the index (made while the index is off, they
  cost no re-projection; about 15 s the first time in a run).
- `SessionListTest`: the flat scenario creates a session in the bench's own
  workspace before the restart, so the probes create no workspace. The grouped
  one creates its titled session after the fillers, so its group stays in the
  server's first page of groups (50 groups; created before them, it fell out
  of it and the scenario failed at its first row). The helper keeps its
  attempts (now 10) with a 3 s window each (`INDEX_LAG_ONSET_MS`; each
  scenario finishes inside the minute before the reconciliation).
- Docs: `docs/server-api.md` (Sessions → List, Index lag: the mechanism on
  2.9.0; verification log of 2026-12-08). Comments in `e2e/bench.mts` and
  `Bench.kt` no longer say every new workspace's sessions drop out.

Decisions and deviations:

- **Not deterministic.** The ticket asked to create the session at a moment
  the index is known not to have read it. The two orders that decide the drop
  (scan vs. the session's first write, queue tick vs. publish) are internal to
  the server and visible to no client; the bench could only reach into the
  server's data directory, which would no longer test a real server. So the
  scenarios still retry, with what the source and probes showed: no other
  workspace's re-projection in flight, 100 fillers to widen the window, a 3 s
  window per attempt (the old 2 s could miss a late drop) and 10 attempts. At
  the odds measured through the suite (1 in 2 per attempt), all 10 lose about
  once in a thousand runs.
- **Not removed.** 2.9.0 still leaves such a session out, so the app's kept
  rows still have a job; removing them would bring the vanishing row back on a
  real server.
- The filler sessions stay for the rest of a run, untitled and older than the
  scenarios' own.

Verification (pinned 2.9.0 bench):

- `SessionListTest` three runs in a row on the final code: pass, pass, pass
  (23 scenarios each). Before that, with temporary per-attempt logs, four more
  class runs and two runs of the pair passed, the drop needing 1 to 4
  attempts.
- `SessionListTest,SessionsTest,SearchTest,SettingsTest,ModelTest,ConnectionTest`:
  46 scenarios, all pass.
- The androidTest sources compile with no warning.

Not covered: whether the full suite's heavier bench changes the odds (the gate
runs it).
