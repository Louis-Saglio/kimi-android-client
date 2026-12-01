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

- [ ] New scenario: a session whose model was picked in the app; the alias
      is removed and the server restarted; the reopened chat shows the notice
      and the default model on its chip, and the next prompt reaches the
      default model (`Bench.requests(marker)` names it) and is answered.
- [ ] `ModelTest#theChosenModelAndEffortReachTheModel` still passes (a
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
