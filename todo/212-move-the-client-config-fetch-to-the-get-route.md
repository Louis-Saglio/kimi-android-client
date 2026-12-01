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

- [ ] New `ModelTest` scenario: switching to the model the policy names shows
      the policy's hint and waits for a confirmation; confirming switches the
      model, and the next prompt reaches the model under its name.
- [ ] New `ModelTest` scenario: changing the effort in a session that already
      has a message shows the effort policy's hint before applying it.
- [ ] `ModelTest#theChosenModelAndEffortReachTheModel` still passes without a
      prompt in its way (give the stub's rules a model or a session type the
      scenario does not hit, or confirm in the scenario).
- [ ] No source references `/api/v1/client_configs`.
- [ ] The "Cloud-gated model guidance" row of `docs/e2e-coverage.md` leaves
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
