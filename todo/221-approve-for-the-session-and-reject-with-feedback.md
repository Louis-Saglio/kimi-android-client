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

- [ ] New `ApprovalTest` scenario: after "Allow for this session", a second
      command of the same kind runs without a card (both must be commands
      the server asks about: since 2.8.0 a read-only command never raises a
      card).
- [ ] New `ApprovalTest` scenario: a rejection's message appears in the tool
      result the model receives (`Bench.requests(marker)[1].toolResult`).
- [ ] `ApprovalTest#aDeniedCommandDoesNotRun` still passes.

## Out of scope

- Editing permission rules from the app.
- Feedback on an approval.

## Notes

- What "the same kind" covers is the server's rule: check on the bench which
  second command the session rule lets through before writing the scenario.
