# Send `turn_number` to the file-history routes

- **ID:** 203
- **Created:** 2026-11-17
- **Depends on:** 198

## Context

Server 2.6.0 (commits `961b90f9` and `13590cde`) renamed the file-history turn
parameter from `turn_id` to `turn_number` and dropped the alias.
`FileHistoryApi` still sends `?turn_id=N`; the server answers `40001`
(`"turn_number: Invalid input"`), so the turn-changes screen and the
before/after viewer show an error for every turn.

`turn_number` is a field of the conversation turn header: the engine's turn
number, starting at 0. It is not the turn's `ordinal`, and `system` turns (a
compaction) have none.

## Description

- Carry `turn_number` in the ticket-198 turn model.
- `FileHistoryApi.getChanges` and `getContent` send `turn_number=<n>`.
- "Files changed" resolves its turn to that turn's `turn_number`, not to its
  position in the list; `TurnChangesViewModel` and `TurnFileContentViewModel`
  receive that number. A turn without a `turn_number` has no file changes.
- The answer DTOs (`changes[]`, `recorded`, `content`) are unchanged.

## Acceptance criteria

- [x] `ToolTest#aTurnsFileChangesListOpensBeforeAndAfter` passes against the
      pinned server.
- [x] New scenario: after a compaction, a turn changes a file and "Files
      changed" lists that file (the turn's `ordinal` and `turn_number` differ
      there).
- [x] No source sends `turn_id` to a file-history route.

## Out of scope

- New diff UI.

## Notes

- `docs/server-api.md` → Files → Turn file history.
- `recorded:false` means the turn's snapshot was not kept: an empty state, not
  an error.

## Implementation notes

- `FileHistoryApi.getChanges` / `getContent` take a `turnNumber` and send
  `?turn_number=N`; `ChatRepository`, the `TurnChanges` / `TurnFileContent`
  routes, `TurnChangesViewModel`, `TurnFileContentViewModel` and the chat's
  `OpenTurnChanges` effect carry that number instead of the turn's ordinal.
  The turn-changes screen's subtitle ("Turn N") shows the turn number.
- `Turn.turnNumber` already came from the ticket-198 turn header; no model
  change was needed beyond saying that null means a system turn.
- Decision: "Files changed" opens the newest main turn **that has a
  `turn_number`**, not the newest turn. A compaction right before the tap would
  otherwise leave the user on a turn that can change no file. With no such turn
  it shows the existing "No turns yet" snackbar.
- What the server does (2.8.1, hand probe on the bench): a turn, a manual
  compaction, then a turn that writes a file gave ordinal 0 / `turn_number` 0,
  ordinal 1 / system (no `turn_number`), ordinal 2 / `turn_number` 1;
  `changes?turn_number=1` lists the file, `changes?turn_number=2` answers
  `{"changes":[],"recorded":false}`. A system turn does not advance the engine
  number. Recorded in `docs/server-api.md` → Turn file history.
- New scenario `ToolTest#aTurnAfterACompactionListsItsFileChanges`: a session
  with one turn, compacted through the bench, then a prompt sent from the app
  writes a file. "Files changed" must show "Turn 1" and the file, and the
  before/after viewer opens it. Sending the ordinal (2) would list nothing.
- Docs: `docs/server-api.md` (route section and verification),
  `docs/conventions.md` (`FileHistoryApi` line), `docs/e2e-coverage.md` (new row).
- Not covered by a scenario: the "No turns yet" snackbar for a session whose
  only held turn is a system turn. The bench cannot compact an empty session,
  and the server refuses with 40910.
- The build's 18 Kotlin warnings are the same on `main` (none in the lines
  this ticket touches); ticket 225 tracks them.
