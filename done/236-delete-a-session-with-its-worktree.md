# Delete a session with its worktree

- **ID:** 236
- **Created:** 2026-12-04
- **Depends on:** 234

## Context

Deleting a worktree session leaves its worktree and branch on the server's
disk: `POST …:delete` with no body keeps them. Server 2.9.0 takes
`{remove_worktree, delete_branch}` on that route and answers what happened
(`worktree.outcome`: `removed`, `kept_in_use` when another session still uses
it, `missing`, `failed`, plus `branch_deleted` and `other_sessions`). The web
client asks the user. From the phone, worktrees would pile up under
`~/.kimi-code/worktrees/` with no way to clean them.

## Description

- When the session being deleted has a worktree (`worktree.path`), the delete
  confirmation offers "Also remove its worktree" (on by default) and "Also
  delete branch <name>" (off by default).
- Send the choices in the delete body; after the delete, say what the server
  did when it is not what was asked (`kept_in_use`: another session uses it;
  `failed`: the server's output).
- A session without a worktree keeps today's dialog and request.

## Acceptance criteria

- [x] Scenario: a worktree session (created through the bench) is deleted
      from the list with both options on; the session leaves the list, and
      the bench reports the worktree directory and its branch gone.
      (`SessionListTest#aWorktreeSessionIsDeletedWithItsWorktreeAndBranch`)
- [x] Scenario: the same with the options off; the worktree directory is
      still there.
      (`SessionListTest#aWorktreeSessionDeletedWithoutItsWorktreeLeavesItOnDisk`)
- [x] `SessionListTest`'s existing delete scenario passes unchanged.

## Out of scope

- The worktree inventory and removing worktrees without a session
  (`GET /api/v1/worktrees`, `POST /api/v1/worktrees:remove`).
- Archive: an archived session keeps its worktree.

## Notes

- Verified on the bench: `{remove_worktree:true, delete_branch:true}`
  answered `{"deleted":true,"worktree":{"outcome":"removed","branch_deleted":true}}`;
  `{}` answered `{"deleted":true}`.
- Web client: `deleteSession(t, {removeWorktree, deleteBranch})` in
  `web-dist/assets/index-*.js`.

## Implementation notes

What was built:

- Bench (`e2e/bench.mts`, `Bench.kt`): `GET /session/<id>/worktree` waits for
  the session's setup to be `ready` and answers its `{path, branch}`;
  `GET /worktree?repo=&path=&branch=` answers whether the directory and the
  branch still exist (`Bench.readyWorktree`, `Bench.worktreeState`). The git
  helper of `initRepository` became `gitIn`, shared by both.
- Data: `WorktreeDto.path` → `SessionWorktree.path`, and
  `SessionWorktree.hasDirectory` (a path, setup not `local`).
  `SessionsRepository.deleteSession(…, worktree: WorktreeCleanup?)` posts
  `{remove_worktree, delete_branch}` when given, `{}` otherwise, and answers
  the decoded `worktree` outcome (`WorktreeRemoval`: `Removed`, `KeptInUse`,
  `Missing`, `Failed`), null when the server touched none. The unused
  `SessionDeleteData.deleted` is gone.
- List (`SessionsScreen`, `SessionListViewModel`): for a session with a
  worktree directory, the delete confirmation adds two checkbox rows, "Also
  remove its worktree" (on, "Uncommitted changes in it are lost.") and "Also
  delete branch <name>" (off). After the delete, when the answer is not what
  was asked — `kept_in_use`, `failed`, or a branch kept though asked to go —
  `Effect.WorktreeNotRemoved` shows a long snackbar ("Session deleted. Its
  worktree is kept: another session works in it.", "Session deleted, but its
  worktree could not be removed: <last line of the output>"). The row goes in
  every case: the session is deleted.

Decisions and deviations:

- The branch option is disabled (and reads off) while "Also remove its
  worktree" is off: the server reads `delete_branch` only with
  `remove_worktree` (source, and verified: `{remove_worktree:false,
  delete_branch:true}` kept the branch). A dialog that lets the user ask for
  something the server ignores would mislead.
- The options show when the session has a `worktree.path` and its setup is
  not `local` (as the web client's "worktree" environment). A session gone
  `local` no longer works in a worktree and the server removes nothing for
  it. A worktree session whose options are off still sends both flags
  (`false`), as the web client does; a session without a worktree sends `{}`.
- The web client always removes the worktree and only asks about the branch;
  the app follows the ticket (both choices).
- A `failed` outcome shows the last non-blank line of `output`: a snackbar is
  no place for git's full output.
- A third scenario, not asked for, covers `kept_in_use`
  (`SessionListTest#aWorktreeAnotherSessionWorksInIsKeptAndTheListSaysSo`):
  the bench creates a second session whose workspace root is the worktree
  directory, which is all the server needs to keep it.

What the server turned out to do (2.9.0 bench, recorded in
`docs/server-api.md`, Sessions → Delete and the verification log):

- A removal that fails does not answer `40937` as the doc said: the session
  is deleted and the answer is code 0 with `worktree.outcome:"failed"`,
  `reason` and `output` (source). `40937` is `POST /api/v1/worktrees:remove`'s.
  The doc is corrected.
- A dirty worktree is removed all the same (the server forces it), hence the
  warning under the option.
- List and grouped-list items carry the whole `worktree` object, `path`
  included, so the list needs no extra read.

Verified the scenarios can fail: with the app always posting `{}`, the
both-options scenario failed at the bench's state (directory and branch still
there) and the `kept_in_use` one at its snackbar.

Not covered by a scenario: a `failed` removal and a branch kept though asked
to go (deferred in `docs/e2e-coverage.md`: the bench cannot make git's
forced removal fail, and the branch is only kept for a worktree that has
none), and the `missing` outcome (no message by design).

Suite runs on this branch: the four delete scenarios of `SessionListTest`,
4/4 pass; then `SessionListTest`, `SessionsTest`, `ChatTest`, 54/54 pass.
