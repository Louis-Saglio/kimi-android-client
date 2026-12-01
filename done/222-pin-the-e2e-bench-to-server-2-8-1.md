# Pin the end-to-end bench to server 2.8.1

- **ID:** 222
- **Created:** 2026-12-01
- **Depends on:** none

## Context

The app follows the latest server only, but it still speaks the 2.5.3 protocol
and `e2e/versions.env` pins the bench to 2.5.3. The latest server is 2.8.1
(`docs/server-api.md`). Tickets 198–212 migrate the app, and a ticket is done
when its scenarios pass against the pinned server (`docs/conventions.md`,
Tests). So the pin moves first, on the migration branch, and the branch merges
when the whole suite passes.

The unchanged suite was run against 2.8.1 on 2026-12-01
(`KIMI_SERVER_VERSION=2.8.1 e2e/run.py`): 65 scenarios, 9 pass, 55 fail,
1 ignored, 16 minutes (each failure waits out a 15 s timeout). Passing:
`ConnectionTest` (both), `SettingsTest#anUnreachableServerIsReportedAsSuch`,
`SettingsTest#theDefaultModelAppliesToNewSessions`,
`ChatTest#theSessionTitleShowsInTheTopBar`,
`SessionListTest#anArchivedSessionCanBeRestored`,
`#aDeletedSessionIsGoneForGood`, `#longPressingARowRevealsItsFullName` and
`#theListPagesInOlderSessions`. Each failing scenario is named in the
acceptance criteria of the ticket that fixes it.

The bench and four scenarios also lean on 2.5.3 server behaviour that changed
and that no app change brings back (all verified on a 2.8.1 bench,
2026-12-01):

- `e2e/bench.mts` `runTurn` waits for the session's `busy` field. 2.7.0
  replaced it with `activity`, so `busy` reads `undefined` and `runTurn`
  returns when the model request finished, not when the turn ended.
- The bench creates sessions with `{"metadata":{"cwd":…}}`, deprecated in 2.8.0
  in favour of `workspace_root`.
- Since 2.8.0 a read-only Bash command runs without an approval, even in
  `manual` mode. `echo plain`, `ls` and `cat <file>` ran at once;
  `echo ran-$((40 + 2))`, `touch f`, `mkdir d` and `echo x > f` still asked.
  Four scenarios expect an approval for a plain `echo`:
  `TurnTest#aToolCallRunsOnceAllowed`,
  `ApprovalTest#parallelToolCallsAskOneAfterTheOther`,
  `SessionListTest#aSessionWaitingForAnApprovalNeedsAttention` and
  `AgentWorkTest#aSubAgentsApprovalNamesTheAskingSubAgent`.
- Two parallel tool calls now wait for approval at the same time: both
  interactions are pending after the model's reply, where 2.5.3 raised the
  second only once the first was answered.

## Description

- Set `KIMI_SERVER_VERSION` to 2.8.1 in `e2e/versions.env`.
- `e2e/bench.mts`: `runTurn` waits until the session reads
  `activity:"idle"`; sessions are created with `workspace_root`.
- Give the four approval scenarios a command the server asks about (the suite
  already uses `echo ran-$((40 + 2))`, whose output `ran-42` differs from its
  text).
- `ApprovalTest#parallelToolCallsAskOneAfterTheOther`: keep the user story (the
  app shows one card, then the next), and rewrite its comment, which describes
  the 2.5.3 server.
- Update what the docs say about the pinned version (`docs/e2e-coverage.md`).

## Acceptance criteria

- [x] `e2e/run.py` prints `BENCH_READY server=2.8.1` with no version override.
- [x] The nine scenarios listed in Context pass.
- [x] `Bench.createSession(prompts = …)` returns only once the session reads
      `activity:"idle"`: a scenario that opens the session right after sees
      the whole turn.
- [x] The four approval scenarios script a command for which the 2.8.1 server
      raises an approval (they pass with ticket 198).

## Out of scope

- Making the 55 failing scenarios pass: tickets 198–212.
- Running the suite against two server versions.

## Notes

- A full run stays slow while most scenarios fail (15 s per failure): use
  `e2e/run.py --class <FQCN>` for the area a ticket works on.
- `docs/server-api.md` → Interactions → Approval flow (read-only Bash), Sessions
  → List (`activity`), Sessions → Create (`workspace_root`).

## Implementation notes

- `e2e/versions.env` pins 2.8.1. A full run prints `BENCH_READY server=2.8.1`
  and gives the expected picture: 65 scenarios, the nine listed in Context
  pass, 55 fail, 1 is ignored.
- `e2e/bench.mts`: `runTurn` returns once the session's `activity` is no longer
  `"turn"`, not once it reads `"idle"`: a turn that leaves a background job
  running ends with `activity:"background"`, and waiting for `"idle"` would
  time out on it. Sessions are created with `workspace_root`.
- The four approval scenarios script a command with an arithmetic expansion
  (`echo …-$((40 + 2))`), which the server asks about in `manual` mode.
  `parallelToolCallsAskOneAfterTheOther` keeps its story; its comment says
  that both calls wait at once on the server and the app shows one card at a
  time. They stay red until ticket 198: the chat receives nothing yet.
- `docs/e2e-coverage.md`: the section about the next server version describes
  the migration in progress.
