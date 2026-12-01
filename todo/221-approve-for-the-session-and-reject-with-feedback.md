# Approve for the session and reject with feedback

- **ID:** 221
- **Created:** 2026-12-01
- **Depends on:** none

## Context

The approval card (tickets 007, 171) offers only Allow and Deny. The web client
also lets the user approve a tool for the rest of the session (the next ask is
skipped) and reject with feedback the model reads (its scenarios
`approve-for-session-skips-the-next-ask` and
`reject-with-feedback-tells-the-model`). Noticed while covering approvals.

## Description

- Add "Allow for this session" to the approval card, answered with the
  server's session-scope approval.
- Let Deny carry an optional message that reaches the model.

## Acceptance criteria

- [ ] An end-to-end scenario: after "Allow for this session", a second command
      of the same kind runs without a card.
- [ ] An end-to-end scenario: a rejection's message appears in the tool result
      the model receives (`Bench.requests(marker)[1].toolResult`).

## Out of scope

- Editing permission rules from the app.

## Notes

- Check the response route's body for the session-scope answer and the
  feedback field in `docs/server-api.md` → Interactions.
