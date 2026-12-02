# Move the client-config fetch to the GET route

- **ID:** 212
- **Created:** 2026-11-20
- **Depends on:** 222

## Context

Server 2.7.0 (commit `b9574579`) replaced `POST /api/v1/client_configs` with
body `{"name": …}` by `GET /api/v1/client-configs/{name}`. The old path is a
plain HTTP 404; the `{name, config}` answer is unchanged.

`ModelsRepository.fetchClientConfig` still posts the old route. `ApiClient`
maps the 404 to `DataError.Http(404)` and the chat discards the failure
(`getOrNull()`), so the regression is silent: the `model_switch_confirm` gate
(ticket 167) never fires and the `effort_switch_confirm` guidance (ticket 170)
disappears.

Client configs are cloud policy: the server fetches them from Kimi's managed
service on every request. The bench points the server at a local stub that
answers 404 to everything, which is why `docs/e2e-coverage.md` defers the
"cloud-gated model guidance" scenarios. Serving the two configs from that
stub makes this ticket, and tickets 167 and 170, verifiable.

## Description

- `fetchClientConfig` calls `api.get` on
  `/api/v1/client-configs/<name, URL-encoded as one path segment>` and keeps
  the `ClientConfigData` decode and its mappers.
- Update the KDoc in `ClientConfigs.kt` and `ModelsRepository.kt` that names
  the POST route.
- Keep the contract: `config:null` or any failure means no policy, with no
  error shown, and a fresh fetch per chat model-data load.
- Bench: the managed-services stub serves a `model_switch_confirm` config
  whose rule matches a switch to the bench's second model, and an
  `effort_switch_confirm` config with a confirmation rule. Verified on 2.8.1
  (2026-12-01): the server asks the service with
  `POST <KIMI_CODE_BASE_URL>/client_configs`, body `{"name": <name>}`, no
  credentials, and passes on the `config` of an answer shaped
  `{"name": <name>, "config": {…}}`.

## Acceptance criteria

- [x] New `ModelTest` scenario: switching to the model the policy names shows
      the policy's hint and waits for a confirmation; confirming switches the
      model, and the next prompt reaches the model under its name.
- [x] New `ModelTest` scenario: changing the effort in a session that already
      has a message shows the effort policy's hint before applying it.
- [x] `ModelTest#theChosenModelAndEffortReachTheModel` still passes without a
      prompt in its way (give the stub's rules a model or a session type the
      scenario does not hit, or confirm in the scenario).
- [x] No source references `/api/v1/client_configs`.
- [x] The "Cloud-gated model guidance" row of `docs/e2e-coverage.md` leaves
      the deferred table for what these scenarios cover.

## Out of scope

- New client-config names, a cache or a TTL.
- The effort descriptions: the app shows them for the managed Kimi provider
  only (`MANAGED_KIMI_PROVIDER`), which the bench does not have.
- The model-upgrade guidance of ticket 166 (model catalog metadata, not a
  client config).

## Notes

- `docs/server-api.md` → Client configs. Rule ids are upstream model ids
  (`testkit-think-model` on the bench), not picker aliases.

## Implementation notes

- `ModelsRepository.fetchClientConfig` reads
  `GET /api/v1/client-configs/<name>`, the name encoded as one path segment
  (`Uri.encode`). The `ClientConfigData` decode, the mappers and the chat's
  handling (`getOrNull()`, a fresh fetch per model-data load) are unchanged.
  Neither KDoc in `ClientConfigs.kt` nor in `ModelsRepository.kt` named the
  POST route, so they stay as they are.
- Bench (`e2e/bench.mts`): the managed-services stub answers
  `POST /client_configs {"name"}` with `{name, config}` for the two registered
  names, everything else still 404. `model_switch_confirm` has one rule,
  `* → testkit-think-model` for `old` sessions, with a hint and a warning;
  `effort_switch_confirm` has English descriptions for `low` and `high` and one
  `* → *` rule for `old` sessions with a hint. Gating `old` sessions only keeps
  every scenario that picks in a fresh session
  (`theChosenModelAndEffortReachTheModel`,
  `aModelPickedJustBeforeLeavingStaysWithTheSession`) free of a dialog.
- Server, verified on a hand-started 2.8.1 bench: the GET route returns the
  stub's config inside the usual envelope, an unregistered name answers
  `config:null`, and the old `POST /api/v1/client_configs` is a plain 404.
- New `ModelTest` scenarios: `aModelSwitchThePolicyNamesWaitsForAConfirmation`
  (a session with a message; picking Testkit Thinking shows the hint and the
  warning, the chip stays on the old model until Continue, and the next prompt
  reaches `testkit-think-model`) and `anEffortChangeShowsThePolicysHintFirst`
  (thinking model picked in a fresh session, one prompt, then `high` shows the
  hint and `low → high`, applies only on Continue and reaches the model). Both
  fail with the old POST route (the new bench, the old `ModelsRepository`) and pass
  with the GET.
- `docs/server-api.md` → Client configs says what the app reads and what the
  server asks the managed service; `docs/e2e-coverage.md` lists the two
  scenarios and keeps only ticket 166 deferred.
- Not covered by a scenario: Cancel in the dialogs, `new`/`all` session types,
  and the effort descriptions, which show for the managed Kimi provider only
  (out of scope: the bench has no such provider).
