# Recover a worktree whose setup failed

- **ID:** 235
- **Created:** 2026-12-04
- **Depends on:** 234

## Context

A worktree session's setup can end `failed` (`failure.kind`:
`fetch_failed`, `fetch_timeout`, `conflict`, `disk_full`, `create_failed`)
or `stopped`. The session then has no worktree and any held prompt waits.
Server 2.9.0 offers four actions, each answering the updated session:
`POST /api/v1/sessions/{id}/worktree:retry` (optionally with a corrected
request), `:use_local` (continue in the project directory, status `local`),
`:cancel` (stop a running setup) and `:recreate` (a worktree that went
missing). Without them on the phone, a session whose setup failed is stuck
until the user reaches the web client.

## Description

- Chat: when `worktree.setup.status` is `failed` or `stopped`, show why
  (the failing step's kind and the failure kind, with the step's output
  when there is one) and two actions: Retry and Continue in the project
  folder. While the setup runs, a Stop action (`:cancel`).
- Each action shows the session it answers; a refusal (`40943`, worktree
  state invalid) shows its message.
- A held prompt shows as waiting while the setup is stopped or failed, and
  runs after Retry or Continue.
- Bench: find a way to make a setup fail (to verify first: `use_remote:true`
  on a repository without a remote, or `include_local_changes` with a
  conflicting change) and expose it to scenarios.

## Acceptance criteria

- [ ] Scenario: a worktree session whose setup the bench makes fail shows
      the failure; Continue in the project folder sends the held prompt, the
      model's reply shows, and the bench's `/requests` shows the prompt once.
- [ ] Scenario: same failure, Retry after the bench removed the cause; the
      session reaches `ready` and shows its branch.
- [ ] The full suite passes on the pinned server.

## Out of scope

- `:recreate` for a worktree deleted outside the app (no scenario can set it
  up cheaply; it can come with a later ticket).
- Editing the retry request (another branch, local changes).

## Notes

- `docs/server-api.md`, "Drift notes for 2.9.0" (setup states, failure
  kinds, error codes). The action routes are source-derived there: verify
  their answers on the bench first and record them in the verification log.
- Web client: `sessionWorktreeAction` (`retry`, `cancel`, `use_local`,
  `recreate`) in `web-dist/assets/index-*.js`.
