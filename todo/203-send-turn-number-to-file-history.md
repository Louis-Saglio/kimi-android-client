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

- [ ] `ToolTest#aTurnsFileChangesListOpensBeforeAndAfter` passes against the
      pinned server.
- [ ] New scenario: after a compaction, a turn changes a file and "Files
      changed" lists that file (the turn's `ordinal` and `turn_number` differ
      there).
- [ ] No source sends `turn_id` to a file-history route.

## Out of scope

- New diff UI.

## Notes

- `docs/server-api.md` → Files → Turn file history.
- `recorded:false` means the turn's snapshot was not kept: an empty state, not
  an error.
