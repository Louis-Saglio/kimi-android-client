# Drive the compaction UI from system turns

- **ID:** 201
- **Created:** 2026-11-17
- **Depends on:** 198

## Context

Server 2.6.0 (commit `1dd55786`) replaced the transcript's
`marker:"compaction"` items with a `system` turn. `:compact` sets
`compacting:true` on the main agent's `agent` frame; the result arrives as
`turn.started` (kind `system`, already `status:"ended"`), one `item.ended` of
type `system` with `kind:"compaction"` (`trigger`, `instruction?`, `summary`,
`tokens_before?`, `tokens_after?`, `compacted_count?`), and `turn.ended`. The
system turn has no `turn_number`. A cancelled or failed compaction leaves
nothing in the conversation and pushes a `notice` with
`code:"compaction.cancelled"` (source-derived: not yet seen live).

The app's compaction UI runs on the removed markers
(`CompactionMarkerPayload`, `CompactionStarted` / `CompactionCompleted`), and
ticket 198 removes the marker fold.

## Description

- The compaction indicator follows `compacting` in the main agent's status
  (the state ticket 198 keeps): no event starts or clears it. While it is
  true, the chat appends the pending divider ("Compacting context…") after
  the computed rows, the way it appends a sent prompt's echo.
- The row function (ticket 198) turns a `system` item of kind `compaction`
  into the divider, with the summary and, when present, `tokens_before`,
  `tokens_after` and `compacted_count`. The counters are optional: the
  divider must render without a token delta. Being a row of the
  conversation, it shows the same from the `turns` frame, from an older page
  and live.
- The "Context compacted" snackbar shows when such an item arrives while the
  chat is open, not for the ones a `turns` frame or an older page brings.
- Remove `SessionEvent.CompactionStarted` / `CompactionCompleted`.
- On a `notice` with `code:"compaction.cancelled"`, show a snackbar with the
  notice title. The indicator clears with the status, and no divider is
  added.
- Remove `CompactionMarkerPayload`, `CompactionResultDto` and the marker
  branch.
- Remove the chat socket's `event.session.work_changed` branch with
  `ChatWorkChangedPayload`, `SessionEvent.SessionWorkChanged` and
  `settleDroppedCompaction`. That frame no longer exists, and the fallback it
  fed (ticket 181: end a compaction whose completed marker never came) is not
  needed: the `agent` frame is re-sent after every subscribe with the current
  `compacting` value.
- Keep the `40910` messages of `:compact` on the snackbar.

## Acceptance criteria

- [ ] `ModelTest#compactingTheSessionOpensItsSummary` passes against the
      pinned server.
- [ ] New scenario: a session compacted before the app opened it shows the
      divider, and the divider opens the summary.
- [ ] New scenario: "Compact session" on a session without a message shows
      the server's `40910` message.
- [ ] New scenario, if the bench can produce it: a compaction stopped while
      its model request is held clears the indicator, says it was cancelled
      and adds no divider. If the server does not send the notice in that
      case, correct `docs/server-api.md` and drop this criterion.
- [ ] No source references `CompactionMarkerPayload` or a compaction marker.

## Out of scope

- The auto-compaction trigger (server-side).
- Sending an `instruction` with `:compact`.
- Notice styling beyond this case (ticket 198 owns the banner).

## Notes

- `docs/server-api.md` → Compact → WebSocket sequence.
- The session's `activity` stays `idle` during a compaction: `compacting` on
  the `agent` frame is the only live signal.
