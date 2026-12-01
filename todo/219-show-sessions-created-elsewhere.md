# Show sessions created elsewhere

- **ID:** 219
- **Created:** 2026-12-01
- **Depends on:** none

## Context

Found by the end-to-end suite. A session created from another client reaches
the list through `event.session.created` and is inserted at the top (ticket
129), but the `LazyColumn` keeps its first visible row anchored: even with the
list scrolled to the very top, the new row lands just above the viewport
(the failure dump read `ScrollAxisRange(value=500.0)` with the new row in the
collection). The user does not see it unless they scroll up. The same happens
after a pull to refresh that brings in newer rows.

## Description

- When the list is at its top (first visible item 0, offset 0) and a row is
  inserted above, keep the list at the top so the new row shows.
- When the user has scrolled down, keep today's anchoring.

## Acceptance criteria

- [ ] An end-to-end scenario: with the list at its top, a session created
      through the bench shows on screen without scrolling.
- [ ] The scenarios in `SessionListTest` can drop `waitForInList` for rows
      created while the list is at its top.

## Out of scope

- A "new sessions" pill for a scrolled list.

## Notes

- `E2eTest.waitForInList` documents the current behaviour.
