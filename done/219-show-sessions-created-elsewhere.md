# Show sessions created elsewhere

- **ID:** 219
- **Created:** 2026-12-01
- **Depends on:** none

## Context

Found by the end-to-end suite. A session created from another client reaches
the list through the server's created event and is inserted at the top
(ticket 129), but the `LazyColumn` keeps its first visible row anchored: even
with the list scrolled to the very top, the new row lands just above the
viewport (the failure dump read `ScrollAxisRange(value=500.0)` with the new
row in the collection). The user does not see it without scrolling up. The
same happens after a pull to refresh that brings in newer rows.

The behaviour is in the list's UI, whatever the server version; the suite
works around it with `E2eTest.waitForInList`.

## Description

- When the list is at its top (first visible item 0, offset 0) and a row is
  inserted above, keep the list at the top so the new row shows.
- When the user has scrolled down, keep today's anchoring.

## Acceptance criteria

- [x] New scenario: with the list at its top, a session created through the
      bench shows on screen without scrolling.
- [x] New scenario: with the list scrolled down, a session created through
      the bench does not move the rows on screen.
- [x] The `SessionListTest` scenarios drop `waitForInList` for rows created
      while the list is at its top.

## Out of scope

- A "new sessions" pill for a scrolled list.

## Notes

- `E2eTest.waitForInList` documents the current behaviour.
- The live insert needs the list's socket: on the 2.8.1 migration branch it
  works again with ticket 208. The pull-to-refresh case does not depend on
  it.

## Implementation notes

- `SessionsScreen.kt`: `StayAtTopWhenRowsArriveAbove(listState, firstKey)` is called
  by the flat list (key: the first session's id) and the grouped list (key: the first
  group's workspace id; the grouped list now holds its own `LazyListState` for that).
  When the first key changes while the list shows its top (first visible item 0,
  offset 0), it calls `LazyListState.requestScrollToItem(0)` during composition, which
  runs before the layout that applies the new rows: that layout then puts the new
  first row at the top instead of keeping the old first row anchored. A list scrolled
  down is left to the `LazyColumn`'s key anchoring, so its rows stay put.
- Decision: request only when the first key changes, not on every composition at the
  top. `requestScrollToItem` stops a scroll in progress (checked in the foundation
  1.11.4 bytecode), so calling it on any recomposition (a status update of a row)
  could cut a user's drag at the top short.
- Decision: the grouped view gets the same rule. Live inserts only reach existing
  groups (a new row lands under its header, which stays first), but a refresh can
  bring a new workspace group above the first one.
- New scenarios in `SessionListTest`:
  `aSessionCreatedElsewhereShowsAtTheTopOfTheList` (live insert, row displayed
  without scrolling) and `aSessionCreatedElsewhereLeavesAScrolledListInPlace` (30
  rows, scroll to an old one, create a session, then rename the old one through the
  bench: frames arrive in order on the list's socket, so the rename showing means the
  insert was handled; the renamed row's top is unchanged and the new row is not on
  screen until the list is scrolled up).
- `SessionListTest` waits for rows created while the list is at its top with
  `waitForRow` (no scrolling); `waitForInList` stays for the archived screen, the
  renamed row after returning from a chat and the new row above a scrolled list.
  `E2eTest.waitForInList` no longer documents the gap. `SessionsTest` keeps
  `waitForInList`: it is outside this ticket's criteria and scrolling there is
  harmless.
- Proofs: with the screen change reverted, `aSessionCreatedElsewhereShowsAtTheTopOfTheList`
  and `sessionsCreatedArchivedOrDeletedElsewhereUpdateTheList` fail (the row never
  shows without scrolling); with a request on every first-key change regardless of
  the position, `aSessionCreatedElsewhereLeavesAScrolledListInPlace` fails.
  `aRowShowsItsTitleWorkspaceAndDate` (row brought in by a pull to refresh) passed
  even without the change, so the refresh case is only covered as a regression guard.
- Not covered by a scenario: the grouped view's new-group case.
- `docs/e2e-coverage.md`: the two scenarios added, the gap removed, and the scenario
  count corrected (95, none ignored).

