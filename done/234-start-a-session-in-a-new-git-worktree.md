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

- [x] Scenario: in a workspace the bench created as a git repository, the
      user starts a session with Worktree on branch `main` and sends a prompt
      at once. The chat says the worktree is being prepared, then shows the
      model's reply; the session shows a branch starting with `kimi/`; the
      bench's `/requests` shows the model received the prompt once.
      (`SessionsTest#aSessionStartedInANewWorktreeRunsThePromptSentDuringItsSetup`)
- [x] Scenario: in a workspace that is not a repository, the new-session flow
      shows no Worktree choice, and a session is created as today.
      (`SessionsTest#aFolderThatIsNoRepositoryOffersNoWorktree`)
- [ ] The full suite passes on the pinned server. Not run here, as asked: the
      full run follows this ticket. Every class that opens a chat or the
      session list passed on this branch (see Implementation notes); only
      `ConnectionTest` and `SettingsTest` were not run.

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

## Implementation notes

What was built:

- Bench (`e2e/bench.mts`, `Bench.createDirectory`): `POST /dir` takes
  `git: true` (a repository on `main` with one commit, git run with the
  bench's own HOME so the machine's git config stays out) and `holdCheckout:
  true`, a `post-checkout` hook that waits for the directory `<path>-go`. The
  server's setup runs `git worktree add`, which runs the hook, so a scenario
  holds the setup at `running` and releases it with
  `createDirectory("<name>-go")`. Without the hold the setup is ready in
  about 150 ms, before the chat could show it.
- Data: `SessionDto.worktree` → `Session.worktree` (`SessionWorktree`: branch,
  setup status, held prompt id); `SessionsRepository.listGitBranches`
  (`GET /api/v1/workspaces/{id}/git/branches`) and `createSession(…,
  worktreeSourceBranch)` (`worktree:{source_branch}`). `SessionSocket` keeps
  the session object of the global `session` frames about its own session in
  `SessionState.session`.
- New-session dialog (`SessionListViewModel`, `SessionsScreen`): when the
  directory field names a known workspace's root, its branches are read; for
  a repository, an "Environment" segmented choice Local (default) / Worktree,
  and for Worktree a read-only "Source branch" dropdown (default
  `head_branch`). Create opens the chat at once, as before.
- Chat (`ChatViewModel`, `ChatScreen`): the top bar's subtitle says
  "Preparing the worktree…" while the setup runs and "Worktree · <branch>"
  once ready (the project directory otherwise); the activity line says
  "Waiting for the worktree…" while a sent prompt waits for the setup. The
  prompt queue read keeps the echo of a held prompt: while the setup runs,
  and for the id `held_prompt` names.

Decisions and deviations:

- The worktree comes from `GET /api/v1/sessions/{id}` at start (as the title
  already did), again after a reconnect (frames sent during the gap are lost),
  and from the session frames. A frame that arrives while the read is out wins
  over its answer, and a frame retained from before a restart is not shown.
  Only the worktree is taken from the frames: taking the title too made the
  top bar follow the server's automatic rename after the first prompt, which
  broke `ChatTest#aSendWhoseAnswerIsLostIsRetriedWithoutASecondTurn` (it counts
  the prompt's text on screen) and is outside this ticket.
- The echo rule keys on the setup still running as well as on
  `held_prompt`: the `session` frame naming the held prompt can arrive just
  before or just after the prompt's `queued` answer, and the queue read
  follows that answer at once. Proven: with the rule disabled, the worktree
  scenario fails at "Waiting for the worktree" (the echo is dropped, the chat
  reads "No messages yet").
- The branches route takes a workspace id, so the choice shows only for a
  directory the server already has a workspace for (one where a session was
  made). A path typed for a new folder offers no worktree, as the web client
  only offers it for a known project. The scenarios register the workspace
  with `Bench.createSession(cwd = …)` before opening the dialog.
- No "checking" text. A directory that is not a repository says "The current
  project is not a Git repository." (the web client's line), so the
  not-a-repository scenario waits for the read's answer before Create. A
  failed read shows nothing and is tried again at the next edit naming that
  workspace.
- The held prompt's bubble is built from the text parts of `held_prompt`
  only: the mapping stays in `data/sessions`, which does not depend on the
  chat's content model. A held prompt's image attachments do not show until
  its turn starts.

What the server turned out to do (2.9.0 bench, also in `docs/server-api.md`):

- `GET …/prompts` never lists the held prompt (`{"active":null,"queued":[]}`
  right after the `queued` answer).
- At `ready` the server sends the whole subscription bootstrap again without a
  new `subscribe` (`task.list`, `agent`, `context`, `goal`, `todo`, an empty
  `turns` page), then the `ready` session frame, then the held prompt's turn.
  The app takes it as a new page; nothing else was needed.
- `branch` and `path` are set as soon as the create step ran, while the setup
  still reads `running`.
- A workspace that is not a repository answers `{"is_repo":false, "dirty":
  false, "remotes":[], "branches":[]}`.

Not covered by a scenario: the reconnect re-read of the session, the source
branch dropdown with more than one branch (the bench repository has only
`main`), a create refused for an unknown branch (`40001`, shown as the
create-failed snackbar like any refusal), a held prompt whose release fails
(deferred in `docs/e2e-coverage.md`: a restart during the setup leaves it
`stopped`, not failed), and a failed or stopped setup's top bar line.

Suite runs on this branch:

- `SessionsTest`, `SessionListTest`, `ChatTest`, `TurnTest`, `ModelTest`,
  `ApprovalTest`, `QuestionTest`, `ToolTest`, `AgentWorkTest`, `SearchTest`:
  110 scenarios, 1 failure (the `ChatTest` one above), fixed by taking only
  the worktree from the frames.
- Then `SessionsTest`, `ChatTest`, `SessionListTest`, `TurnTest`: 54
  scenarios, all pass; and `SessionsTest` again after a last cleanup: 4, all
  pass.

### Review fixes

- D1 (fixed): while the worktree holds prompts (setup not `ready`/`local`, or
  a `held_prompt` without failure), a send goes to `…/prompts`, never
  `…/steer`, and the composer offers Send instead of Steer. Chosen over holding
  the send in the app: the server's `40943` refusal shows with the draft kept,
  which needs no local queue. Verified on the bench that a steer during the
  hold ran at once in the project root, before the held prompt. Scenario
  step: a second prompt is refused, its text stays in the composer, and the
  model never gets it; with the old rule put back the scenario fails at that
  step (the steer ran during the setup).
- D2 + U1 (fixed): `held_prompt` decodes `content` (text parts) and `failure`.
  A held prompt without failure shows from the session object, keyed by its
  prompt id; one with a failure is reported once ("Your message did not
  run: …"), its bubble goes and its text returns to an empty composer.
  Scenario step: back to the list during the hold and open the chat again,
  the prompt shows once with "Waiting for the worktree…"; with the
  session-object echo disabled the scenario fails there ("No messages yet").
  The failure path has no scenario (deferred: the bench cannot make a release
  fail).
- D3 (fixed): the queue is read again when the held prompt goes or the setup
  stops running. Verified: at release `held_prompt` stays until the turn has
  started and the queue then lists it as `active`, so the re-read never drops
  a released prompt; an abort clears `held_prompt` while the setup goes on.
- D5 + U2 (fixed): one session read at a time; a newer read cancels the older.
- U3 (fixed): `Chat.preparingWorktree`, set from the created session, seeds
  the chat with the setup running before the first read answers.
- U4 (fixed): the dialog says "The current project is not a Git repository."
  once the read says so, and the scenario waits for it and checks no
  Environment choice shows.
- U5 (fixed): the bench logs the requests its forwarding port answered
  (`GET /answered`); the scenario waits until a queue read was answered after
  the prompt's answer, and counts the held bubble after the second send's
  refusal, a further round trip later.
- U6 (fixed): a failed branches read clears the remembered workspace, so the
  next edit naming it reads again.
- U7 (fixed): the create dialog's column scrolls.
- D4 (fixed): the hook's loop ends once `-go` exists, its repository is gone
  or 120 s passed; the scenario releases the hold in a `finally`. A loop
  orphaned by the mutation run of the first pass was found still running on
  this machine, which confirmed the finding.
- D6 (fixed): `docs/server-api.md` lists the four facts, the 40943, steer,
  release, abort and restart behaviours verified on the bench and
  `held_prompt.failure` as source-derived (the bench restart gave `stopped`
  with the prompt held, never `failure`).
- D7, U8 (fixed): one KDoc on `Bench.createDirectory`; the setup-status and
  "Offered for a git repository only" comments are gone.
- Ticket 235's boundary: a failed or stopped setup says so in the top bar and
  its held prompt no longer counts as waiting (no "Waiting for the worktree…",
  no working state); the retry and use-local actions stay for 235.

Suite runs for the review fixes: `SessionsTest` 4/4 pass; `SessionsTest`,
`ChatTest`, `TurnTest`, `SessionListTest`, `ApprovalTest`, `ModelTest` 79/79
pass; `SessionsTest`, `QuestionTest`, `AgentWorkTest`, `ToolTest`,
`SearchTest` 35/35 pass.
