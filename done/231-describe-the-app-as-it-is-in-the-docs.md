# Describe the app as it is in the docs

- **ID:** 231
- **Created:** 2026-12-02
- **Depends on:** none

## Context

The migration to server 2.8.1 is done: `todo/` is empty and the end-to-end
suite passes against the pinned server. The tickets kept the docs true as
they went, but they edited them in place, so the docs still read as a history
of the work rather than a description of the result:

- `docs/conventions.md` (614 lines) cites a ticket number in about 55 places
  ("ticket 176 adds…", "since 185", "after 165's live variant") and describes
  several areas as a sequence of changes. A reader has to replay the tickets
  to know what the code does today.
- `docs/e2e-coverage.md` ends with a section "Migration to server 2.8.1"
  written while the suite was red, and says a few routes still speak 2.5.3.
- A few leftovers break the repository's own rules (`AGENTS.md`: public repo
  hygiene, comments): two personal mentions in `docs/server-api.md`'s
  verification log ("…'s bug report"), a ticket number in a comment of
  `SessionListTest.kt`, a server version in a comment of `e2e/bench.mts`.

## Description

Documentation only: no change to the app's code or to a scenario's behaviour.
Before writing, invoke the `documentation` skill with the Skill tool and
follow it; where it and `AGENTS.md` disagree, `AGENTS.md` wins.

- Rewrite `docs/conventions.md` so that it describes the code as it is: the
  layout, the data layer, the session socket and its state, how the chat
  computes its rows, the feature collaborators, the session list, the test
  rules. Present tense, no ticket numbers, no server versions, no account of
  earlier designs. Check every statement against the code before keeping it:
  delete what is no longer true and what a reader can see at once in the
  code; keep the rules and the reasons that the code cannot show. It should
  end up clearly shorter.
- `docs/e2e-coverage.md`: remove the migration section; the header says what
  the suite covers and against which pin. The tables keep their ticket
  column (it points to `done/` and is the map's purpose), and the gaps section
  lists only gaps that are still open.
- `docs/server-api.md`: only the personal mentions. Its drift notes and its
  verification log are a dated record and stay.
- The two comments.
- `README.md` and `AGENTS.md`: read every claim against the code and the pin
  (`e2e/versions.env`), and correct what is false or stale. Do not add
  figures that go stale (ticket or scenario counts).

## Acceptance criteria

- [x] `docs/conventions.md` holds no ticket number and no server version, and
      every class, file or function it names exists (checked with a script
      or grep, result in the notes).
- [x] `git grep -n -i -E "<owner's first name>'s|\(ticket [0-9]+\)" -- docs e2e app/src`
      finds nothing outside `docs/e2e-coverage.md`'s ticket column.
- [x] `docs/e2e-coverage.md` has no migration section and every scenario it
      names exists in the test sources, and every scenario of the test
      sources is in the map (checked with a script, result in the notes).
- [x] The diff touches no file under `app/src/main`, and under
      `app/src/androidTest` and `e2e/` only comments.

## Out of scope

- Rewriting `docs/server-api.md`.
- Any behaviour change.

## Notes

- `AGENTS.md` → References lists the docs and what each is for.

## Implementation notes

**`docs/conventions.md`** is rewritten from the code (6,524 → 4,337 words, 614 →
479 lines). Sections: Layout, Data layer, The session socket (state, tasks over
the socket), The chat (data flow, sending, picks, feature collaborators,
background jobs, tool rows and detail screens), Sub-agents and swarms, Session
list, Search, Tests. Every statement kept was read against the source; what the
code shows at once (icon file names, per-tool chip layouts, the list of M3
components of the composer chips) is gone. Statements that were false and are
now corrected: "Files changed" opens the last main turn that has a
`turn_number` (not simply the last turn); the switch gates live in
`SessionPicks`, not `ChatViewModel`; dispatchers are injected in ViewModels and
collaborators, not "wherever a class picks one". Added what the doc missed:
`UnreadSessionsStore` (device-side unread marks), Stop all, the
`TaskOutputTail` assembly rules in one place.

Checks:

- `grep -c -E "[Tt]icket [0-9]|\b[0-9]+\.[0-9]+\.[0-9]+\b" docs/conventions.md` → 0.
- Name check: a script (kept out of the repository) extracts every backticked
  token of the doc and checks that each `Name.kt` exists under `app/src`, each
  path exists in the repository, and each CamelCase/camelCase identifier occurs
  in the Kotlin sources: 186 names checked, none missing (the only "miss" is the
  abbreviated path `app/src/androidTest/.../e2e`).
- `git grep -n -i -E "<owner's first name>'s|\(ticket [0-9]+\)" -- docs e2e app/src` → nothing.
- Coverage map: a script counts, per test class, the map rows naming it against
  its `@Test` methods, and checks every class the map names exists: 112 rows,
  112 scenarios, every class equal, none `@Ignore`d. Before the change four
  rows each covered two or three methods and one row (the interrupt reason) had
  no method of its own; they are now one row per scenario (the interrupt
  reason is asserted by `stopEndsTheRunningTurn`, so it joined that row).
- `git diff --stat -- app/src/main` is empty; under `app/src/androidTest` and
  `e2e/` the diff is the two comment lines.

**`docs/e2e-coverage.md`**: the migration section is gone; the header names the
pin (`e2e/versions.env`, 2.8.1); the gaps section keeps the one open gap (the
chained-turn state the bench cannot show, 215) and drops the two "fixed while
covering" rows.

**Decision — `docs/server-api.md`.** The ticket keeps the file out of scope
beyond its personal mentions, but its own grep criterion covers `docs/` and
matched 12 `(ticket N)` parentheticals there. They were all app-side asides
(which ticket consumed a field), not part of the server record, so they are
removed; in the 2.7.0 "App impact" bullet `(ticket 206)` became `(206)` like
its sibling references. The drift notes and the verification log are otherwise
untouched. One sentence about the app was false and is corrected: a 40932 send
failure posts `:reload` and asks the user to send again (the app does no
"snapshot resync"; snapshots no longer exist).

**README and AGENTS.md**: README no longer says `todo/` holds the work to reach
the latest release (the migration is done). AGENTS.md says the latest version
is the one pinned in `e2e/versions.env`, its run example uses a
`<version>` placeholder instead of the pinned number, and its References list
`docs/e2e-coverage.md` and describe `docs/conventions.md` as it now is. Every
other claim (stack and SDK versions, gitignored files, `e2e/run.py` options and
report files, token rotation command) was checked and is true.

**`documentation` skill**: its four-document model (USER_GUIDE, DEVELOPER_GUIDE,
CHANGELOG) is not applied: `AGENTS.md` fixes this repository's documents and
the ticket is scoped to making them true, not to restructuring them.

**Verification run**: the two comment edits touch the bench and a scenario, so
`SearchTest` (the bench's search flag) and
`SessionListTest#aForkFromTheListOpensWithTheHistory` were run: `RESULT=pass`,
build with zero warnings. No scenario covers documentation.

