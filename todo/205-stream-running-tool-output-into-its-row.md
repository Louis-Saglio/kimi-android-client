# Stream a running tool's output into its chat row

- **ID:** 205
- **Created:** 2026-11-17
- **Depends on:** 198

## Context

Since server 2.6.0 a running tool call streams its output on the conversation
as `item.delta` with `field:"output"`, before `item.ended` carries the final
`output`. Verified on a 2.8.1 bench (2026-12-01): a Bash call that prints a
line, waits for a directory and prints another sent the first line as a delta
while it was still running, and the second after the directory appeared.

The chat's tool row shows a spinner while the call runs and the output only
when it ends, so a long build or test run is opaque on the phone. The job
screen already streams task output with `task.watch` (ticket 180); the chat
row does not. Server 2.5.3 sent a tool's output only at its end, which is why
`docs/e2e-coverage.md` defers the "Bash output streams live" scenario.

## Description

- Ticket 198's conversation state already appends `item.delta` chunks whose
  `field` is `output` to the tool item's `output`, in arrival order (the
  chunks carry no offset). This ticket shows them.
- While the call is `stage:"executing"`, show the live output's last four
  lines in the row, in monospace.
- Keep at most the last 8 KiB of live output per call. `item.ended` replaces
  it with the final output, and expanding the row works as today.
- Show no tail for `stage:"input"` or for a call without deltas.
- Leave the job screen's `task.watch` stream alone.

## Acceptance criteria

- [ ] New `ToolTest` scenario (the one `docs/e2e-coverage.md` describes): the
      command prints a line, waits for a directory the bench creates, then
      prints another. The first line shows in the row while the second does
      not; after `Bench.createDirectory`, the finished row shows both.
- [ ] `ToolTest#aBashRowShowsItsDescriptionThenItsOutput` still passes (a call
      without live output renders as today).
- [ ] The "Bash output streams live" row of `docs/e2e-coverage.md` is ✅.

## Out of scope

- The job screen and `task.watch`.
- Streaming a tool's arguments (`input_text`).

## Notes

- `docs/server-api.md` → Conversation → Items and Live conversation frames.
