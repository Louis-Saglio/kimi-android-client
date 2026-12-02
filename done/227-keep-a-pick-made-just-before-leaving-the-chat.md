# Keep a pick made just before leaving the chat

- **ID:** 227
- **Created:** 2026-12-02
- **Depends on:** none

## Context

The chat stores the user's picks for a session on the device: the permission
mode, the model and the effort. `SessionPicks` shows the pick at once and
writes it to the store from a coroutine of the chat's ViewModel
(`scope().launch { chatRepository.setSessionPermission(…) }`, and the same
for the model and the effort).

When the user leaves the chat right after picking, the ViewModel's scope is
cancelled and the write may not have happened. The pick is lost: on the next
visit the chip shows what the server reports, which is the mode of the last
prompt, not the pick.

`ApprovalTest#thePermissionModeStaysWithTheSession` does exactly this (pick
"Never Ask", open the session list, open the session again). It fails now and
then in a full run and passes when its class runs alone: in the full run of
2026-12-02 the reopened chat read "Permission mode: Always Ask".

## Description

- A pick the user made is stored even when the chat is left right after: the
  write does not belong to the screen's scope. The data layer owns it (the
  repository, on the application scope), for the permission mode, the model
  and the effort alike.
- The chip keeps showing the pick at once, as today.

## Acceptance criteria

- [x] `ApprovalTest#thePermissionModeStaysWithTheSession` passes 5 times in a
      row in a run of the whole `ApprovalTest` class, and passes with the
      write artificially delayed (a temporary delay in the store's write,
      removed before the commit), which fails before the change.
- [x] A scenario shows the same for the model pick: pick another model in a
      new session, leave for the session list at once, come back, and the
      chip still reads the picked model (extend an existing `ModelTest`
      scenario or add one).
- [x] No pick is written to the store from a ViewModel-scoped coroutine in
      `SessionPicks`.

## Out of scope

- What the server reports for the mode and when the app follows it
  (`SessionPicks.onServerPermission`).

## Notes

- `docs/conventions.md` describes the picks and the store.

## Implementation notes

- **Writes owned by the store.** `SessionPrefsStore` (data layer, `@Singleton`)
  takes the `@ApplicationScope` scope and makes its setters non-suspending: each
  write is launched there, undispatched, inside one fair `Mutex` that every read
  takes too. So a write lands even when the chat's ViewModel is cleared right
  after the pick, writes keep the order they were made in, and a read returns
  every write made before it (the reopened chat reads the pick even if the write
  is slow). A failed write (`IOException`) is logged instead of crashing the
  app scope. `ChatRepository`'s `setSession*` are plain functions now, and
  `SessionPicks` calls them directly: no `scope().launch` around a store write
  is left.
- **Deviation: the store, not the repository, owns the scope.** The ticket
  says "the repository, on the application scope". The ordering and
  read-after-write guarantees belong where the reads and writes happen, so the
  store holds them; the repository is still the chat's only entry point to it.
- **What the server turned out to do, and the extra change it required.** With
  the writes fixed, the model scenario still failed: on the reopened chat the
  chip read the server's model. The `agent` frame of a session that has not
  run a prompt yet already carries the server's default model and thinking
  (captured on the bench: `"model":"testkit","thinking":"off"`), and the guard
  that keeps a pick over the report (`pendingModelPick`/`pendingEffortPick`)
  lived in the ViewModel only, so it was gone on the next visit and the report
  overwrote the pick (and wrote it through to the store). A pick is now stored
  with an "unsent" mark (`pickSessionModel`/`pickSessionEffort` →
  `SessionPrefsStore.pickModel`/`pickEffort`); `ChatRepository` clears the
  marks when a send or steer is accepted (running or queued, not refused), the
  same moment `SessionPicks.onPromptSent` clears its in-memory flags;
  `SessionPicks.onServerModel` (now `suspend`) skips a value whose mark is set.
  The in-memory flags stay for a pick made while the marks are being read. The
  permission mode needed nothing more: its store holds only local picks, which
  always win (out of scope here). `docs/server-api.md` now says what a fresh
  session's `agent` frame reports.
- **Consequence:** a model or effort picked and never sent keeps winning over
  the server's reports for that session (a binding made from another client is
  not followed) until a prompt from this device carries it — the same rule the
  permission pick already follows.
- **Scenarios.** New `ModelTest#aModelPickedJustBeforeLeavingStaysWithTheSession`.
  With a temporary 3 s delay in the store's write, both it and
  `ApprovalTest#thePermissionModeStaysWithTheSession` failed on the code before
  the change and pass after it (delay removed before the commit).
  `ApprovalTest` passed 5 runs in a row. `ModelTest`, `ChatTest`, `TurnTest`,
  `SettingsTest`, `QuestionTest`, `ToolTest`, `AgentWorkTest` and
  `SessionsTest` pass except the two baseline failures
  (`ModelTest#theContextRingShowsTheTurnsUsage`,
  `ToolTest#aTurnsFileChangesListOpensBeforeAndAfter`).
- **Not covered by a scenario:** the effort pick across visits (same code path
  as the model), and a store write failing.
- The build still prints the compiler warnings ticket 225 covers; the files
  this ticket touches add none.

