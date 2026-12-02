# Approve for the session and reject with feedback

- **ID:** 221
- **Created:** 2026-12-01
- **Depends on:** none

## Context

The approval card (tickets 007, 171) offers Allow and Deny. The response
route takes more (`docs/server-api.md` → Interactions → Respond): with
`decision:"approved"`, `scope:"session"` remembers the rule for the rest of
the session, and any decision can carry `feedback`, free text handed to the
agent. The server's web client sends both (its "approve for session" answer
is `{decision:"approved", scope:"session"}`). Noticed while covering
approvals.

## Description

- Add "Allow for this session" to the approval card: answer
  `{"kind":"approval","decision":"approved","scope":"session"}`.
- Let Deny carry an optional message, sent as `feedback` with
  `decision:"rejected"`. A plain Deny stays one tap.
- Plan-review cards keep their own actions.

## Acceptance criteria

- [x] New `ApprovalTest` scenario: after "Allow for this session", a second
      command of the same kind runs without a card (both must be commands
      the server asks about: since 2.8.0 a read-only command never raises a
      card).
- [x] New `ApprovalTest` scenario: a rejection's message appears in the tool
      result the model receives (`Bench.requests(marker)[1].toolResult`).
- [x] `ApprovalTest#aDeniedCommandDoesNotRun` still passes.

## Out of scope

- Editing permission rules from the app.
- Feedback on an approval.

## Notes

- What "the same kind" covers is the server's rule: check on the bench which
  second command the session rule lets through before writing the scenario.

## Implementation notes

**What the server does (bench, 2.8.1).** A session-scoped approval stores the
call's own approval rule. For `Bash` that rule is the literal command
(`literalRulePattern("Bash", command)`), so "the same kind" means *the identical
command*: after `echo ran-$((40 + 2))` was allowed for the session, the same
command ran with no interaction later in the turn and in a later turn, while
`echo ran-$((40 +2))`, `echo ran-$((1 + 2))`, `echo other > f.txt`, `touch`,
`mkdir` and `rm` each asked again. In the server's source, file tools store the
literal path and most other tools the tool name; that part was not probed.
`feedback` on a rejection ends the model's tool result with
`… rejected the approval request. Reason: <feedback>`. Both facts are in
`docs/server-api.md` (Interactions → Respond, and the verification log).

**What was built.**

- `data/chat/ApprovalDecision.kt`: `Approve`, `ApproveForSession`,
  `Reject(feedback)`. `ChatApi.postApprovalDecision` / `ChatRepository` take it
  and post `{"kind":"approval","decision":"approved"}`, the same plus
  `"scope":"session"`, or `{"decision":"rejected"}` plus `feedback` when there is
  one.
- `ChatViewModel.onAllowForSession()` and `onDeny(feedback)`: a blank message
  is trimmed to none, so the field is omitted, as the web client does.
  `ApprovalQueue.decide` takes the decision.
- The approval card (`components/Cards.kt`): the buttons are in a `FlowRow`
  that wraps on a narrow screen: "Deny with message…" (text button), "Deny",
  "Allow for this session", "Allow". "Deny with message…" swaps the buttons for
  a focused "Message to Kimi" field with Cancel and Deny. A plain Deny stays one
  tap. The draft is `rememberSaveable` inside the card's existing
  `key(approvalId)`, so it survives rotation and the next approval opens with
  no draft.
- Plan reviews keep Allow and Deny only. `PendingApprovalRequest` /
  `PendingApproval` gain `isPlanReview` (tool `ExitPlanMode` or a `plan_review`
  display), because a plan review can arrive without its plan body.

**Decisions.**

- Feedback goes through a separate "Deny with message…" button that opens a
  field, like the web client's "Feedback" button. The other option was a field
  that is always visible on the card, which would cost space on every approval
  and pull up the keyboard. Submitting the field empty sends a plain
  rejection.
- No feedback on approvals, and none on plan reviews: out of scope. The web
  client's plan "Revise" flow (`selected_label:"Revise"` plus feedback) is not
  ported.

**Scenarios.** `ApprovalTest#aCommandAllowedForTheSessionRunsAgainWithoutAsking`
(a second prompt runs the identical command; a card would hold the turn, so the
reply only comes if it ran unasked; it fails when the app leaves out
`scope:"session"`, checked once by hand) and
`ApprovalTest#aDenialsMessageReachesTheModel` (the message is in
`Bench.requests(marker)[1].toolResult`, and the command did not run).

**Not covered by a scenario:** Cancel on the message field, the draft
surviving rotation, the plan-review card hiding the two new buttons (only
Allow on a plan review is exercised), and how the buttons wrap on narrow
screens.
