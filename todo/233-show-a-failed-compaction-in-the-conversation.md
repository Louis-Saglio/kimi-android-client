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

- [ ] Scenario (rewritten `ModelTest#aCompactionThatFails…`): the bench
      scripts a reply, then a failing summary request (`httpError: 400`); the
      user compacts from the menu. The chat shows "Context compaction did not
      finish" once, then a row "Context compaction failed" with the server's
      message (`testkit error 400`); no "Context compacted" text, no "Open
      compaction summary" button.
- [ ] Same scenario, continued: the user leaves the chat and opens the
      session again (app link); the "Context compaction failed" row is still
      there, after the reply that preceded it.
- [ ] The full suite passes on the pinned server, and the run's logcat has no
      "Dropping undecodable item".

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
