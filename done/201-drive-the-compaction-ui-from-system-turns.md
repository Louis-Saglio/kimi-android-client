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

- [x] `ModelTest#compactingTheSessionOpensItsSummary` passes against the
      pinned server.
- [x] New scenario: a session compacted before the app opened it shows the
      divider, and the divider opens the summary.
      (`ModelTest#aSessionCompactedBeforeItOpenedShowsItsSummary`)
- [x] New scenario: "Compact session" on a session without a message shows
      the server's `40910` message.
      (`ModelTest#compactingASessionWithoutAMessageShowsTheServersRefusal`)
- [x] New scenario, if the bench can produce it: a compaction stopped while
      its model request is held clears the indicator, says it was cancelled
      and adds no divider. If the server does not send the notice in that
      case, correct `docs/server-api.md` and drop this criterion.
      Replaced, not dropped: no HTTP route stops a compaction (`:cancel`
      answers `cancelled:false` and the compaction completes), but a
      compaction whose held model request fails goes through the same
      server path and sends the notice.
      `ModelTest#aCompactionThatFailsSaysSoAndAddsNoDivider` holds the request,
      sees the pending divider, lets it fail with HTTP 400, and checks the
      snackbar, the indicator gone and no divider. See the notes.
- [x] No source references `CompactionMarkerPayload` or a compaction marker.

## Out of scope

- The auto-compaction trigger (server-side).
- Sending an `instruction` with `:compact`.
- Notice styling beyond this case (ticket 198 owns the banner).

## Notes

- `docs/server-api.md` → Compact → WebSocket sequence.
- The session's `activity` stays `idle` during a compaction: `compacting` on
  the `agent` frame is the only live signal.

## Implementation notes

What was built:

- **Data layer.** `Item.Compaction` (`Conversation.kt`) is a `system` item of
  kind `compaction`: `summary`, and the optional `tokens_before`,
  `tokens_after` and `compacted_count` (`ItemDto` gained `kind`, `summary` and
  the three counters; `ConversationMapper.item` maps them). Another `system`
  kind stays `Item.Other`. `SessionSocket` emits a `LiveCompaction` on a
  replay-less flow (`observeCompactions`, through `ChatRepository`) when an
  `item.started`/`item.ended` frame carries an ended compaction; a `turns`
  frame and an older page never emit one. `Turn.kind` (and `TurnDto.kind`) is
  deleted: nothing read it once the rows stopped skipping system turns.
- **Rows.** `ConversationRows` no longer skips system turns: a compaction item
  is a done `ChatItem.CompactionDivider` with its counters and summary, the same
  from a `turns` frame, an older page or live. The divider label lists what the
  server sent ("Context compacted (3 messages, 14.2k → 14.7k tokens)", or
  "Context compacted" without counters); the summary screen's top bar shows the
  same details. The sub-agent page renders the same rows, so its divider opens
  the summary too (`KimiNavHost` shares the action).
- **`ChatViewModel`.** The `agent` frame's `compacting` feeds the rows flow:
  while it is true the pending divider ("Compacting context…") is appended
  after the rows and echoes. The ACK of `:compact` no longer sets the state (the
  `agent` frame can say the compaction ended before the ACK lands, which would
  leave the indicator on). A live compaction of the main agent sends
  `Effect.ContextCompacted` ("Context compacted" snackbar). A `notice` with
  `code:"compaction.cancelled"` sends `Effect.CompactionFailed` with its title
  instead of becoming the banner; the `40910` refusals keep the same effect.
- **Bench.** `POST /session/<id>/compact` compacts a session as another client
  would and returns once its system turn is in the conversation
  (`Bench.compact`).

Already done by earlier tickets: `CompactionMarkerPayload`,
`CompactionResultDto`, the marker branch, `SessionEvent` (with
`CompactionStarted`/`CompactionCompleted`/`SessionWorkChanged`),
`ChatWorkChangedPayload` and `settleDroppedCompaction` were gone from the tree
(tickets 198 and 202); the grep criterion holds.

What the server turned out to do (2.8.1 bench, recorded in
`docs/server-api.md` → Compact and the verification log):

- The counters persist: a later `turns` frame and the REST page carry the same
  `summary`, `tokens_before`, `tokens_after` and `compacted_count` as the live
  item. The old comments that said history drops them are gone.
- **No HTTP route stops a compaction.** `POST :cancel` with the compaction's
  model request held answered `{"cancelled":false}`, and the compaction
  completed once the request was let go. The server cancels one only from its
  TUI or when the agent is removed; the web client has no stop either.
- A compaction whose model request fails (HTTP 400, not retried) goes through
  the same cancel path: `notice` `compaction.cancelled` (`level:"warning"`,
  title "Context compaction did not finish"), then `notice`
  `compaction.failed` (`level:"error"`, title the error, `detail` a JSON
  text), then `compacting:false`. The doc's "source-derived" example
  (`level:"error"`) was wrong and is replaced by the capture.

Decisions and deviations:

- **The cancelled scenario fails the compaction instead of stopping it**
  (above): it is the only way the bench can make the server send the notice,
  and the app's behaviour under test (indicator cleared, snackbar, no divider)
  is the same.
- The `compaction.failed` error notice that follows a failure stays the
  ordinary banner (ticket 198's), as any other error notice; the ticket keeps
  notice styling out of scope.
- `compacted_count` is shown ("N messages") along with the token delta, on the
  divider and on the summary screen.
- `ModelTest#compactingTheSessionOpensItsSummary` now holds the summary request
  to see the pending divider, then checks the "Context compacted" snackbar and
  that the pending divider goes. `#aSessionCompactedBeforeItOpenedShowsItsSummary`
  checks that a compaction a `turns` frame brings shows no snackbar.

Not covered by a scenario: a compaction item reaching the chat through an older
page (it uses the same row function as the `turns` frame), a compaction in a
sub-agent's conversation (only auto-compaction can produce one), a `system`
turn placed inside a running turn (auto-compaction), and a reconnect during a
compaction (the re-sent `agent` frame carries the current `compacting`).

Suite runs on the final tree: `ModelTest`, `ChatTest`, `AgentWorkTest` and
`SearchTest` (32 scenarios: 30 pass, 1 ignored, 1 fails:
`ModelTest#theContextRingShowsTheTurnsUsage`, ticket 210); earlier in the same
change, `ChatTest`, `AgentWorkTest`, `TurnTest`, `ToolTest`, `ApprovalTest`,
`QuestionTest`, `SessionsTest` and `ConnectionTest` (52 scenarios: 50 pass,
1 ignored, 1 fails: `ToolTest#aTurnsFileChangesListOpensBeforeAndAfter`,
ticket 203). Both failures fail on `main` too. The compiler warnings the build
prints are ticket 225's; this change adds none.
