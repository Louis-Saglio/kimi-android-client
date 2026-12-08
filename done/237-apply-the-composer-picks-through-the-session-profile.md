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

- [x] Every existing scenario about model, effort, permission mode and swarm
      mode passes unchanged in what it asserts the model received
      (`/requests` options and tools).
- [x] Scenario: the user picks another model without sending anything, leaves
      the chat and opens the session in another client (the bench reads the
      session's agent state): the agent already reads the new model.
- [x] `grep -rn '"swarm_mode"\|"permission_mode"\|put("model"\|put("thinking"' app/src/main/java/fr/louissaglio/kimi/android/data/chat/ChatApi.kt`
      finds nothing in the prompt body builder.
- [ ] The full suite passes on the pinned server.
      Not run here: the brief leaves the full run to after this ticket. Every
      class the change can reach passed (see Implementation notes).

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

## Implementation notes

- **Writes.** New `data/chat/SessionProfileWriter.kt`: `ProfilePick` (model,
  effort, permission mode, swarm mode) and the writer, which posts
  `POST …/profile {"agent_config":{<one field>}}` on the application scope, one
  write at a time per session (a fair `Mutex` per session), in the order the
  picks were made; `awaitWrites` lets a send wait for them.
  `ChatRepository.writePick` exposes it; `sendPrompt` and `steer` call
  `awaitWrites` first, so a pick made just before Send is applied before the
  prompt. The writer reads the server settings itself, once the write's turn
  comes (a `suspend () -> ServerSettings` passed by the caller): the write is
  queued the moment the pick is made, so a pick made just before leaving the
  chat still lands, and stays ahead of a later send.
- **Prompts.** `PromptRequest` is now `{promptId, text, attachments}`;
  `ChatApi.submitPrompt` sends `prompt_id` and `content` only, on `/prompts`
  and `/steer` alike.
- **Source of truth.** `SessionPicks` shows a pick at once and writes it; the
  `agent` frame drives the four settings (`onServerStatus`). While writes of a
  setting are unanswered, the frame's value for that setting is not shown. A
  success keeps the pick shown; a failure sends `Effect.PickFailed` ("Could not
  change the model: …") and returns the selector to the frame's last value.
  Deleted: `SessionPrefsStore` (the stored model, effort and permission mode,
  and the "unsent" marks), `UnsentPicks`, `seedStoredPermission`,
  `onPromptSent`, `onModelRemoved`, `SessionNotice.removedModel`, the socket's
  `clearModel` on the notice, `ModelsRepository.cachedSupportEfforts`, the
  repository's `get/set/pickSession*`. The values the old store left in the
  DataStore are not read any more and are left there (a few bytes per session;
  a clean-up would be code for an older app version).
- **What the server turned out to do** (bench probes, recorded in
  `docs/server-api.md`, Session profile and the verification log): each write
  answers `{session, agent}` and pushes the same `agent` frame, which reached a
  subscriber before the HTTP answer every time; a model write while a turn runs
  leaves that turn on its model (its next model request still used the old one),
  so a pick made mid-turn applies from the next turn, which is what the app
  now says. Switching to a model without efforts resets `thinking` to `off`.
- **Deviation: a send on a session whose model left the config first writes the
  default model.** With the model no longer on the prompt,
  `ModelTest#aSessionWhoseModelWasRemovedFallsBackToTheDefault` failed: on
  2.9.0 a prompt that names no model on such a session starts a turn that fails
  with `Model "testkit-think" is not configured in config.toml.` (the doc said
  it ran on the default; corrected). The old app passed because it stamped the
  default model on the prompt. The web client marks the model unavailable and
  asks the user to pick one. The app keeps its behaviour (the chip shows the
  default, the next message runs on it): it now reads the frame's 2.9.0
  `missing_model`, and `onSend` calls `SessionPicks.bindDefaultIfModelMissing`,
  which writes the default model through the profile before the send, which
  waits for it. The write is tied to the user's send, not to opening the
  session, so merely viewing a session changes nothing for other clients.
- **Effort on a model switch.** A model pick writes the model only, as the old
  app sent no `thinking` when the stored effort did not fit the new model, so
  the existing scenarios' requests are unchanged. The chip can then show the
  model's default effort while the server keeps another one (`off` after
  picking the thinking model in a fresh session): pre-existing, filed as
  ticket 239.
- **Scenarios.** New in `ModelTest`: `aPickReachesTheSessionBeforeAnyMessage`
  (model and effort picked, chat left, the bench's new `GET
  /session/<id>/agent`, a fresh WebSocket subscribe like another client, reads
  `testkit-think`/`high` with no prompt sent) and
  `aPickTheServerNeverGetsGoesBackToTheSessionsModel` (the bench refuses the
  profile POST: the snackbar shows and the chip is back on `testkit-model`, the
  server still on `testkit`). `Bench.agentSettings` is the test-side client.
- **Runs.** `ModelTest` alone: pass (15). `ApprovalTest`, `AgentWorkTest`,
  `ChatTest`, `SettingsTest`, `TurnTest`, `ToolTest`, `QuestionTest`,
  `ConnectionTest`: pass (72). After the last edits, `ModelTest`,
  `ApprovalTest`, `SessionsTest`, `SessionListTest`: pass (50). Build with no
  warnings.
- **Not covered by a scenario:** a failed effort, permission-mode or swarm-mode
  write (same code path as the model's), several picks of one setting in
  flight at once, and a pick made while a turn runs.

