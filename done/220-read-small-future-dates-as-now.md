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

- [x] New scenario: a session just created through the bench never reads
      "In …" in its row (it reads "0 minutes ago" or the platform's "now").
- [x] Same for a session just archived, in the archived list.

## Out of scope

- Syncing the device clock with the server's.

## Notes

- Seen in `SessionListTest` failure dumps on the emulator.
- The scenario only catches the bug when the emulator's clock lags the
  host's, which it did by a few seconds in those runs.

## Implementation notes

- `formatTimestamp` (`ui/common/Formatters.kt`) reads a timestamp 1 ms to one
  minute ahead of the device's clock as now before handing it to
  `DateUtils.getRelativeTimeSpanString`. Every relative date goes through it, so
  the session list, the archived list, the search results and the chat bubble
  captions share the rule. Further in the future still reads as a future time:
  a clock wrong by more than a minute is not hidden.
- Scenarios, in `SessionListTest`:
  `aSessionJustCreatedReadsAsNowWhenTheDeviceClockLags` and
  `aSessionJustArchivedReadsAsNowWhenTheDeviceClockLags`. Each asserts the row
  reads "0 minutes ago" (positively, which also rules out "In …").
- Deviation from the Notes: rather than rely on the emulator's clock happening
  to lag, the scenarios move the device's clock half a minute back
  (`withDeviceClockBehind`: `settings put global auto_time 0`, then
  `cmd alarm set-time`, through the instrumentation's shell) and put it back
  afterwards, auto time included. The bench's server runs on the emulator's
  host, so its stamps are then always in the device's future and the scenarios
  catch the bug on every run. Proof: with the fix stashed, both failed on the
  rows reading "In 0 minutes" (seen in the failure dumps); with it, both pass.
- The archived scenario restores its session in a `finally`: the existing
  archive scenario expects to be alone in the archived list.
- Not covered: the chat bubbles' and the search results' captions (same
  function, no scenario of their own for a lagging clock).
