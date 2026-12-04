# Apply the composer's picks through the session profile

- **ID:** 237
- **Created:** 2026-12-04
- **Depends on:** 232

## Context

The app stamps the composer's picks on every prompt: `model`, `thinking`,
`permission_mode` and `swarm_mode` in the body of `POST …/prompts` (and
`…/steer`). A pick reaches the server only with the next prompt, which is why
`SessionPicks` keeps "unsent" marks and must not let an `agent` frame
overwrite a pick made since (`docs/conventions.md`, "Model, effort,
permission mode and swarm mode").

Server 2.9.0's published schema marks those prompt fields as deprecated
(with `plan_mode`, `goal_objective`, `goal_control`). They still work: the
suite's pick scenarios pass on 2.9.0. But the server is moving them off the
prompt, and a later release may drop them, which would silently stop every
pick from reaching the server. The web client's main composer already sends
none of them: it writes a pick at once through `POST
/api/v1/sessions/{id}/profile {"agent_config":{…}}`, which accepts `model`,
`thinking`, `permission_mode`, `plan_mode` and `swarm_mode`, answers
`{session, agent}` and pushes an `agent` frame. 2.9.0 also adds
`profile_revision` to the `agent` frame, a number that changes whenever the
agent's model, thinking or modes change.

This is not a breakage today; it removes the dependency before the server
does. Filed now so the choice is made deliberately rather than on the night
the fields disappear.

## Description

- A pick (model, effort, permission mode, swarm mode) is written through the
  profile route when the user makes it, not stamped on the next prompt. The
  switch gates (model/effort confirmation dialogs) still run before the
  write.
- Prompts and steers no longer carry `model`, `thinking`, `permission_mode`
  or `swarm_mode`.
- With the write done at pick time, the `agent` frame becomes the source of
  truth: remove the "unsent" marks and the rules that exist only because a
  pick waited for the next prompt. A write that fails shows the error and the
  chip returns to the server's value.
- `docs/conventions.md`: rewrite the picks section; `docs/server-api.md`:
  Prompts and Session profile say which client uses which.

## Acceptance criteria

- [ ] Every existing scenario about model, effort, permission mode and swarm
      mode passes unchanged in what it asserts the model received
      (`/requests` options and tools).
- [ ] Scenario: the user picks another model without sending anything, leaves
      the chat and opens the session in another client (the bench reads the
      session's agent state): the agent already reads the new model.
- [ ] `grep -rn '"swarm_mode"\|"permission_mode"\|put("model"\|put("thinking"' app/src/main/java/fr/louissaglio/kimi/android/data/chat/ChatApi.kt`
      finds nothing in the prompt body builder.
- [ ] The full suite passes on the pinned server.

## Out of scope

- Plan mode and goals from the composer.
- Using `profile_revision` to order frames (no scenario can show a stale
  `agent` frame arriving after a newer one).

## Notes

- To confirm before implementing: this changes when a pick takes effect from
  "with the next message" to "at once", for every client watching the
  session, which is what the web client does. If a pick made while a turn
  runs should not touch that turn, check on the bench whether a profile
  write mid-turn changes the running turn's next model request.
- Server code: `packages/kap-server/src/protocol/rest-prompt.ts` (deprecated
  fields), `routes/sessionProfile.ts`, `transport/ws/v1/agentState.ts`.
