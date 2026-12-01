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

- [ ] New scenario: with the list at its top, a session created through the
      bench shows on screen without scrolling.
- [ ] New scenario: with the list scrolled down, a session created through
      the bench does not move the rows on screen.
- [ ] The `SessionListTest` scenarios drop `waitForInList` for rows created
      while the list is at its top.

## Out of scope

- A "new sessions" pill for a scrolled list.

## Notes

- `E2eTest.waitForInList` documents the current behaviour.
- The live insert needs the list's socket: on the 2.8.1 migration branch it
  works again with ticket 208. The pull-to-refresh case does not depend on
  it.
