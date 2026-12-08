# Show a failed compaction in the conversation

- **ID:** 233
- **Created:** 2026-12-04
- **Depends on:** 232

## Context

On server 2.9.0, a compaction whose model request fails leaves a trace in the
conversation: a `system` turn with one `system`/`compaction` item whose
`outcome` is `"failed"` and whose `error` is an object (`code`, `message`,
`name?`, `status_code?`, `request_id?`, `retryable?`,
`provider_error_code?`). It comes live (`item.ended`) and in the turns page,
so it is still there after the session is reopened. The two notices the
server already sent (`compaction.cancelled`, "Context compaction did not
finish", and `compaction.failed`) still follow.

The app decodes an item's `error` as a string, the shape of a tool call's
error, so it drops the whole item and logs "Dropping undecodable item"
(seen in the suite's logcat on 2.9.0). Today the user sees the "did not
finish" message once, and the conversation keeps no trace of the failure: on
reopening the session, or on another device, nothing says the compaction
failed or why. The web client renders the item as a row "Context compaction
failed" ("Auto-compaction failed" when the server compacted on its own), with
the error's message and details. The app follows it.

Rejected: treating the failed item as a compaction divider. A divider tells
the user the context was compacted, which is false.

## Description

- Data layer: decode an item's `error` whether it is a string (tool call) or
  an object (system item), without dropping the item. `Item.Compaction`
  carries the outcome and, when failed, the error's message.
- Chat rows: a failed compaction renders as its own row, not as the
  "Context compacted" divider: "Context compaction failed" (or
  "Auto-compaction failed" when its `trigger` is not `manual`), with the
  error's message under it. It has no summary to open.
- The live path: a failed compaction item must not raise the "Context
  compacted" message (`observeCompactions` emits only completed ones). The
  "did not finish" message from the notice stays as it is.
- Rewrite `ModelTest#aCompactionThatFailsSaysSoAndAddsNoDivider` into the
  scenario below; update its row in `docs/e2e-coverage.md` and remove the gap
  row of ticket 233.

## Acceptance criteria

- [x] Scenario (rewritten `ModelTest#aCompactionThatFails…`): the bench
      scripts a reply, then a failing summary request (`httpError: 400`); the
      user compacts from the menu. The chat shows "Context compaction did not
      finish" once, then a row "Context compaction failed" with the server's
      message (`testkit error 400`); no "Context compacted" text, no "Open
      compaction summary" button.
- [x] Same scenario, continued: the user leaves the chat and opens the
      session again (app link); the "Context compaction failed" row is still
      there, after the reply that preceded it.
- [ ] The full suite passes on the pinned server, and the run's logcat has no
      "Dropping undecodable item". Not run here: the full suite runs after
      this ticket. The classes this change can affect passed on 2.9.0
      (`ModelTest`, 13 scenarios; `ToolTest`, `ApprovalTest`, `ChatTest`,
      `TurnTest`, `AgentWorkTest`, `QuestionTest`, 66 scenarios), and neither
      run's logcat has "Dropping undecodable item".

## Out of scope

- An automatic compaction failure scenario: the bench has no way yet to make
  the server compact on its own; the label is covered by the `trigger` rule
  only.
- Showing `provider_error_code` or the error's other details.

## Notes

- `docs/server-api.md`, "Drift notes for 2.9.0" (verbatim frames) and the
  verification log of 2026-12-04.
- Web client: strings `compactionFailed`/`compactionFailedAuto` in the
  bundle (`web-dist/assets/index-*.js`).
- App: `ConversationDtos.kt` (`ItemDto.error`), `ConversationMapper.kt`,
  `ConversationRows.kt`, `CompactionDividerRow.kt`,
  `SessionSocket.kt` (`compactions.tryEmit`).

## Implementation notes

- Data layer: `ItemDto.error` is a `JsonElement`, and the new `trigger` field
  is decoded. `ConversationMapper.errorText` reads a string `error` (a tool
  call's) as it is and an object `error` (a failed compaction's) as its
  `message`; tool calls and `item.updated` patches go through it too.
  `Item.Compaction` gained `manual` (`trigger == "manual"`) and `error`; the
  outcome was already on the item.
- Live path: `SessionSocket` emits to `observeCompactions` only for a
  completed compaction, so a failed one raises no "Context compacted"
  snackbar. The `compaction.cancelled` notice still shows its "did not
  finish" snackbar, and the `compaction.failed` error notice still shows in
  the notice banner, as it did before and as the web client still does.
- Chat rows: a failed compaction maps to the new `ChatItem.CompactionFailed`,
  rendered by `CompactionFailedRow` (`ui/chat/components/CompactionFailedRow.kt`):
  centered, "Context compaction failed" / "Auto-compaction failed" in the
  error color, the server's message under it, one merged semantics node, no
  summary to open. A sample is in the chat preview.
- Scenario: `ModelTest#aCompactionThatFailsSaysSoAndAddsNoDivider` is now
  `aCompactionThatFailsLeavesAFailedRowAndNoDivider`. It checks that the
  label and `testkit error 400` are in the same row node, so the error
  banner's copy of the message cannot satisfy it. It also checks that
  "Context compaction did not finish" shows once, that there is no divider
  and no summary button, and, after reopening through the session list and
  the app link, that the row is still there and below the reply.
- What the server did matched `docs/server-api.md`. Verification log entry
  of 2026-12-08 added; the "app cannot decode" sentences now describe the
  row.
- Not covered by a scenario: the "Auto-compaction failed" label (the bench
  cannot make the server compact on its own). It is a Deferred row in
  `docs/e2e-coverage.md`.
