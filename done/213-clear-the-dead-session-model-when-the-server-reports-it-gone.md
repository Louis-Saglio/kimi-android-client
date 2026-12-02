# Clear the dead session model when the server reports it gone

- **ID:** 213
- **Created:** 2026-11-23
- **Depends on:** 198

## Context

Since server 2.7.3 (kap-server commit `2348f531`) a session whose saved model
alias was removed from `config.toml` opens again. The main agent's `agent`
frame omits `model` / `thinking`, and after the `turns` frame the server sends
one warning notice per subscribe:
`{"type":"notice","level":"warning","title":"<removed alias>",
"code":"model.not_configured"}`. This is source-derived from the 2.7.3
contract test: producing it takes a config edit and a server restart. The
server keeps the stored alias; a prompt that does not name a model runs on
the default one.

Ticket 198 shows the notice as a banner. The app still fails every following
prompt when it stored its own pick for the session:
`ChatRepository.promptModel` returns the per-session preference before the
server default, so the removed alias is stamped on each prompt. Nothing clears
the preference, and the failure repeats until the user happens to pick a model
again.

The notice is the signal to act on, and it names the alias. An absent
`agent.model` alone also means "never configured".

## Description

- When a main-agent notice carries `code:"model.not_configured"` and its
  `title` equals the session's stored model, delete that stored choice: add
  `SessionPrefsStore.clearModel(sessionId)`.
- Leave the preference alone for any other code, for a sub-agent's notice and
  for a title that is not the stored model.
- Keep the ticket-198 banner and add no second message: the model chip
  falling back to the server default is the visible result.
- Do not touch the stored effort: `promptThinking` already drops an effort
  the effective model does not support.
- Bench: a way to restart its server with a model alias removed from the
  config.

## Acceptance criteria

- [x] New scenario: a session whose model was picked in the app; the alias
      is removed and the server restarted; the reopened chat shows the notice
      and the default model on its chip, and the next prompt reaches the
      default model (`Bench.requests(marker)` names it) and is answered.
- [x] `ModelTest#theChosenModelAndEffortReachTheModel` still passes (a
      configured pick is never cleared).

## Out of scope

- Choosing a replacement model for the user.
- Clearing the alias the server stored.
- Clearing on an absent `agent.model` without the notice.

## Notes

- `docs/server-api.md` → WebSocket → Session frames (`notice`, `agent`).
- The scenario is the first live observation of this notice: correct
  `docs/server-api.md` if the frame differs.
- The bench restart is the capability the deferred re-sync scenarios of
  `docs/e2e-coverage.md` also wait for.

## Implementation notes

- **Server behaviour, now observed live on 2.8.1** (bench probe, 2026-12-02):
  the frame is exactly the one the doc derived from the contract test. A new
  `subscribe` gives `response`, `task.list`, an `agent` frame without
  `model`/`thinking`, `context`, `goal`, `todo`, `turns`, then
  `{"type":"notice","level":"warning","title":"testkit-think",
  "code":"model.not_configured",…,"agent_id":"main"}`. A prompt naming the
  removed alias answers `40001` `Model "<alias>" is not configured in
  config.toml.` — the failure this ticket removes. `docs/server-api.md` marks
  the notice verified, documents the `40001` on the prompt route and gains a
  verification-log entry.
- **Where the store is cleared.** In the data layer, not the screen:
  `SessionSocket` handles the notice frame and calls
  `SessionPrefsStore.clearModel(sessionId, model)` before emitting it. The
  notice is sent once per subscribe and the notices flow is replay-less, so a
  reconnect while no chat observes the session (the connection outlives its
  last screen by 5 s, a sub-agent page can hold it) would otherwise lose it.
  `SessionNotice.removedModel` holds the rule (main agent, code
  `model.not_configured`, the alias in `title`) for both callers.
- **Deviation: `clearModel(sessionId, model)`, not `clearModel(sessionId)`.**
  The compare ("title equals the stored model") runs inside the store's write,
  under its mutex, so a pick written in between is never deleted. It also drops
  the model's "unsent" mark (ticket 227), else the chip would ignore the
  server's reports until a prompt carried a pick that no longer exists.
- **The chip.** `SessionPicks.onModelRemoved` sets `sessionModel` to null when
  it is the removed alias (and resets the in-memory pending flag), so the chip
  shows the server default; it also remembers the alias so a store read that
  started before the clear (`loadModels`) cannot put it back. The ticket-198
  banner is unchanged (it reads the alias); no second message. The stored
  effort is untouched.
- **Bench.** `POST /restart {removeModels?}` (`Bench.restartServer`): stops
  the server, rewrites `config.toml` without those aliases and starts it again
  on the same port and data directory (the token and sessions survive); with
  no aliases it restores the full config. An open WebSocket keeps the server
  from exiting on SIGTERM, so the bench kills it after 3 s; a restart takes
  about 2 s without client sockets, about 4.5 s with the app connected.
- **Scenario** `ModelTest#aSessionWhoseModelWasRemovedFallsBackToTheDefault`:
  pick Testkit Thinking, send (the request reaches `testkit-think-model`),
  leave for the session list, restart without `testkit-think`, reopen: the
  banner reads `testkit-think`, the chip `Model: testkit-model`, and the next
  prompt reaches `testkit-model` and is answered; `finally` restores the
  config. It waits 6 s after leaving before reopening, as `ChatTest` and
  `ApprovalTest` do: the connection outlives its last screen by 5 s, and
  reusing it would bring no new subscribe, so no banner. With the app change
  reverted it fails at the chip (banner shown, chip still "Testkit
  Thinking").
- **Not covered by a scenario:** the reconnect path while the chat stays open
  (same code), a notice whose alias is not the stored one (the store keeps
  it), a sub-agent's notice (ignored).
- The restart is the bench capability the deferred "stalled socket,
  session-lock takeover" row of `docs/e2e-coverage.md` waits for; the row now
  says so.
