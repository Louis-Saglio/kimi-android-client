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

- [x] Scenario: a worktree session whose setup the bench makes fail shows
      the failure; Continue in the project folder sends the held prompt, the
      model's reply shows, and the bench's `/requests` shows the prompt once.
      (`SessionsTest#aWorktreeWhoseSetupFailedContinuesInTheProjectFolder`)
- [x] Scenario: same failure, Retry after the bench removed the cause; the
      session reaches `ready` and shows its branch.
      (`SessionsTest#aWorktreeWhoseSetupFailedIsRetriedOnceTheCauseIsGone`)
- [ ] The full suite passes on the pinned server. Not run here, as asked: the
      full run follows this ticket. The classes the change can affect passed
      (see Implementation notes).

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

## Implementation notes

What was built:

- Bench (`e2e/bench.mts`, `Bench.kt`): `POST /dir` takes `failCheckout:
  true`, a `post-checkout` hook that exits 1 ("bench: checkout refused") until
  the directory `<path>-fixed` exists; with `holdCheckout` too it first waits
  for `<path>-go`. `git worktree add` exits with the hook's status, so the
  server's setup ends `failed` (`create_failed`). `POST /session` takes
  `worktreeBranch`, so a scenario creates a worktree session the short way and
  opens it with an app link. Of the ticket's two candidates, `use_remote` on a
  repository without a remote is not what the app sends, and
  `include_local_changes` would need the app to send it too; the hook fails
  the setup the app itself starts, and the bench removes the cause with one
  call.
- Data: `SessionWorktree` gained `step` (the step in state running, failed or
  stopped, else the first pending one: kind, ref, output) and `failure` (kind,
  remote ref, conflict files, timeout), and `SessionWorktree.Action` (Retry,
  UseLocal, Cancel); `SessionsRepository.actOnWorktree` posts
  `…/worktree:<action>` with `{}` and maps the answered session.
- Chat: `WorktreeSetupCard` above the composer. While the setup runs, a row
  with the running step ("Creating the worktree from main…") and Stop setup.
  Once failed or stopped, a card: a title from the failure kind (or "The
  worktree setup was stopped"), the failure's details, "Failed at: <step>",
  the last six lines of the step's output, "Your message waits until you retry
  or continue in the project folder." while a prompt is held, and Continue in
  the project folder and Retry. `ChatViewModel.onWorktreeAction` posts one
  action at a time (the buttons wait meanwhile); a refusal is a snackbar with
  the server's message (`Effect.WorktreeActionFailed`).

Decisions and deviations:

- The answer of an action is applied as a session update: it shows unless a
  `session` frame arrived while the action was out (the frames carry the later
  steps, which can come before the answer), and it counts like a frame against a session read that is out, so a
  stale read does not bring back the failed setup.
- "A held prompt shows as waiting": its bubble stays and the card says the
  message waits; the activity line does not say "Waiting for the worktree…"
  and the chat does not count as working while the setup is failed or stopped,
  since nothing progresses until the user acts (as ticket 234 left it). After
  Retry the setup runs and both come back; after Continue the prompt counts as
  working until its turn starts.
- The card's titles follow the web client's (fetch failed, fetch timed out,
  conflict, disk full, creation failed, stopped), in the app's sentence case.
  The web client's "View Raw Output" toggle became the output's last lines,
  always shown: on a phone the error is what matters.
- `:recreate` and editing the retry request stay out of scope, as the ticket
  says; Retry sends `{}`.

What the server turned out to do (2.9.0 bench, also in `docs/server-api.md`,
Sessions → Worktree actions, and its verification log):

- Each route answers the session object; a request with a JSON content type
  and no body answers `50001`, so the app always sends `{}`.
- `:retry` answers `running` (new branch name); `:use_local` answers `local`
  with `held_prompt` still set (the turn then starts in the project root and
  the next frame drops it); `:cancel` kills the running git command and
  answers `stopped`. A call that does not fit the state answers `40943` with
  a readable message (e.g. "worktree setup is running; only a failed or
  stopped setup can be retried").
- A setup that ended `local` keeps its `failure`; a failed create removes the
  directory and the branch, so `:retry` is allowed.
- A prompt sent after the failure is held as well (it answered `queued` and
  ran after Retry), which the doc listed as source-derived.

Not covered by a scenario: a refused action (`40943`) and the failure kinds
other than `create_failed` (deferred in `docs/e2e-coverage.md`), a step other
than create, and an action whose answer arrives after a frame.

A third scenario covers Stop:
`SessionsTest#aRunningWorktreeSetupIsStoppedThenRetried` (a setup held by the
bench is stopped from the chat, says it stopped, and Retry reaches the
branch).

Suite runs on this branch: the three `SessionsTest` scenarios above, 3/3
pass; then `SessionsTest`, `ChatTest`, `SessionListTest`, `TurnTest`, 57/57
pass.
