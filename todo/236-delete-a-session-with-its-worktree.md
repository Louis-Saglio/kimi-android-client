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

- [ ] Scenario: a worktree session (created through the bench) is deleted
      from the list with both options on; the session leaves the list, and
      the bench reports the worktree directory and its branch gone.
- [ ] Scenario: the same with the options off; the worktree directory is
      still there.
- [ ] `SessionListTest`'s existing delete scenario passes unchanged.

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
