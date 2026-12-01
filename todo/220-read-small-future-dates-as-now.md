# Read small future dates as now

- **ID:** 220
- **Created:** 2026-12-01
- **Depends on:** none

## Context

Found by the end-to-end suite: session rows read "In 0 minutes" (and archived
rows "Archived In 0 minutes") when the device clock is a few seconds behind the
server's. Platform relative dates (ticket 113) format a timestamp slightly in
the future as a future time.

## Description

- Clamp timestamps up to a minute in the future to now before formatting them.

## Acceptance criteria

- [ ] An end-to-end scenario: a session just created through the bench reads
      "0 minutes ago" (or the platform's "now"), never "In …".

## Out of scope

- Syncing the device clock with the server's.

## Notes

- Seen in `SessionListTest` failure dumps on the emulator.
