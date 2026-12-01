# Read small future dates as now

- **ID:** 220
- **Created:** 2026-12-01
- **Depends on:** none

## Context

Found by the end-to-end suite: session rows read "In 0 minutes" (and archived
rows "Archived In 0 minutes") when the device clock is a few seconds behind
the server's. The platform's relative dates (ticket 113) format a timestamp
slightly in the future as a future time.

## Description

- Before formatting a relative date, read a timestamp up to one minute in the
  future as now. The rule lives where the relative date is built, so the
  session list and the archived list share it.

## Acceptance criteria

- [ ] New scenario: a session just created through the bench never reads
      "In …" in its row (it reads "0 minutes ago" or the platform's "now").
- [ ] Same for a session just archived, in the archived list.

## Out of scope

- Syncing the device clock with the server's.

## Notes

- Seen in `SessionListTest` failure dumps on the emulator.
- The scenario only catches the bug when the emulator's clock lags the
  host's, which it did by a few seconds in those runs.
