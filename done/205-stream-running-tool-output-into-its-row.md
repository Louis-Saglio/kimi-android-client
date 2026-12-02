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

- [x] New `ToolTest` scenario (the one `docs/e2e-coverage.md` describes): the
      command prints a line, waits for a directory the bench creates, then
      prints another. The first line shows in the row while the second does
      not; after `Bench.createDirectory`, the finished row shows both.
- [x] `ToolTest#aBashRowShowsItsDescriptionThenItsOutput` still passes (a call
      without live output renders as today).
- [x] The "Bash output streams live" row of `docs/e2e-coverage.md` is ✅.

## Out of scope

- The job screen and `task.watch`.
- Streaming a tool's arguments (`input_text`).

## Notes

- `docs/server-api.md` → Conversation → Items and Live conversation frames.

## Implementation notes

What was built:

- **Data (`data/chat/Conversation.kt`).** The reducer's `item.delta` case for
  `field:"output"` keeps only the last 8 KiB of a call's live output
  (`LIVE_OUTPUT_LIMIT`, counted in UTF-16 chars; the cut never splits a
  surrogate pair). `item.ended` replaces the item, so the final output is whole.
- **Rows (`ui/chat/ConversationRows.kt`, `ChatItem.ToolActivity.liveTail`).** A
  row whose call is running in a running turn with `stage:"executing"` carries
  the last four lines of its output (trailing blank lines trimmed); any other
  row, including `stage:"input"`, `awaiting_approval`, a call without deltas and
  a finished call, carries none.
- **UI (`ui/chat/components/ToolRows.kt`, `LiveOutputTail`).** The tail shows
  under the row's header in monospace `bodySmall`, one ellipsized `Text` per
  line so a long line cannot push the others out. It is hidden while the row is
  expanded: the expanded details already show the live output, pinned to its
  bottom. The sub-agent page shares `ToolRow`, so its rows stream too.

Decisions:

- "8 KiB" is counted in chars, not UTF-8 bytes: the cap bounds memory and
  re-enrichment work per delta, and chars are what the string holds.
- No live region on the tail: announcing every printed line to TalkBack would
  drown the screen reader.
- The job screen and `task.watch` are untouched.

What the server did: the new scenario shows the first line of a Bash command
in its row while the command waits for a directory and the second line is not
printed yet, so `item.delta` output arrives live as the ticket's probe said.
The scenario fails with the tail's rendering disabled (timeout waiting for the
first line) and passes with it. `docs/server-api.md` (Conversation → Items)
records the behaviour and what the app keeps.

New scenario: `ToolTest#aRunningBashRowStreamsItsOutput`. Not covered by a
scenario: the 8 KiB cap (it would take a command printing more than 8 KiB while
held) and output with carriage-return progress lines (`lines()` splits on `\r`,
so each redraw shows as a line).

