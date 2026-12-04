# Start a session in a new git worktree

- **ID:** 234
- **Created:** 2026-12-04
- **Depends on:** 232

## Context

Server 2.9.0 can give a session its own git worktree: a separate checkout of
the project on a new branch, so that two sessions on the same repository do
not edit the same files. The web client offers it in its new-session flow (an
"Environment" choice, Local or Worktree, with a source branch picker) when the
project is a git repository. From the phone, the user can only start sessions
in the project directory itself, so two agents running on one repository
collide.

How the server does it (verified on the bench, `docs/server-api.md`, "Drift
notes for 2.9.0"): `GET /api/v1/workspaces/{id}/git/branches` says whether the
project is a repository and lists its branches; `POST /api/v1/sessions` with
`worktree:{source_branch}` answers at once with `worktree.setup.status:
"running"` and the project root as `cwd`; session `updated` frames follow each
setup step; at `ready` the session's `cwd` is the worktree and
`worktree.branch` names the new branch (`kimi/<MMDD>-<hex>`). A prompt sent
before that is held (`status:"queued"`, `worktree.held_prompt`) and runs once
the setup is ready.

## Description

- Bench: `POST /dir` can create the directory as a git repository with one
  commit (`{name, git: true}`), so a scenario has a project with a branch.
- New-session flow: when the picked workspace is a git repository (from the
  branches route), offer Local (default) or Worktree, and for Worktree a
  source branch (default `head_branch`). Not a repository: no choice shown.
- Create with `worktree:{source_branch}`; open the chat at once, as today.
- Chat: while `worktree.setup.status` is `running`, the top bar or a banner
  says the worktree is being prepared; once `ready`, the session shows its
  branch (session info or top bar). Take the session object from the session
  frames the chat already receives.
- A prompt sent during the setup shows as waiting, then runs; the app must
  not report it as failed because no queue frame names it (it is held on the
  session, not in the prompt queue).
- `docs/conventions.md` and `docs/e2e-coverage.md` describe the flow.

## Acceptance criteria

- [ ] Scenario: in a workspace the bench created as a git repository, the
      user starts a session with Worktree on branch `main` and sends a prompt
      at once. The chat says the worktree is being prepared, then shows the
      model's reply; the session shows a branch starting with `kimi/`; the
      bench's `/requests` shows the model received the prompt once.
- [ ] Scenario: in a workspace that is not a repository, the new-session flow
      shows no Worktree choice, and a session is created as today.
- [ ] The full suite passes on the pinned server.

## Out of scope

- A setup that fails or is stopped (retry, continue locally): ticket 235.
- Removing the worktree when the session is deleted: ticket 236.
- `include_local_changes`, `use_remote`, remote branches, the worktree
  inventory (`GET /api/v1/worktrees`) and moving a running session into a
  worktree.

## Notes

- Web client: `getWorkspaceGitBranches`, the `environment` strings
  ("Worktree", "Create an independent Worktree for this session", "The
  current project is not a Git repository.") in `web-dist/assets/index-*.js`.
- An unknown source branch answers `40001`
  (`"worktree.source_branch: branch nope does not exist"`).
- Server code: `packages/kap-server/src/routes/sessions.ts` (create),
  `services/worktrees/`, `protocol/worktree.ts`.
