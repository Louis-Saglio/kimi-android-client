# Make prompt sends retry-safe

- **ID:** 194
- **Created:** 2026-11-12
- **Depends on:** 198

## Context

Since server 2.6.0, a client-chosen `prompt_id` makes a prompt submission
idempotent, on `POST .../prompts` and on the direct `/steer` route. Sending
the same body with the same id again returns the first result without
submitting again (the same `prompt_id` and `created_at`); the same id with a
different body answers `40927` ("prompt_id '…' is already used by a different
request"). The records are kept in memory per session (256, cleared on a
restart). A request without `prompt_id` has no protection. The server's web
client sends a `prompt_id` with every prompt.

The app sends none (`ChatApi.postPrompt`). When the answer to a send is lost
on a mobile network, the composer reports a failure and keeps the text, and
the user's Retry creates a second turn for a prompt the server had already
accepted.

## Description

- Generate one prompt id per send (any unique string; the server treats it as
  opaque) and send it as `prompt_id`, on prompts and on steers (ticket 223).
- Keep that id for every retry of the same send: the snackbar's Retry
  resends the same body with the same id. An edited text or a changed
  attachment is a new send with a new id.
- A replayed success is the original acceptance: append the echo once.
- `40927` is terminal: show the server message and do not retry.
- The local echo is keyed by the prompt id, which the turn's `user_message`
  item carries in `prompt_ids`.
- Bench: a way to lose one answer between the app and the server (the app
  reaches the server through a bench port that forwards everything and, on
  request, drops the answer to the next matching request after the server
  produced it).

## Acceptance criteria

- [x] New `ChatTest` scenario: the answer to a send is lost; the composer
      keeps the text and offers Retry; after Retry the reply shows, the chat
      holds one bubble for the prompt, and the model received the prompt once
      (`Bench.requests(marker)` holds one request with that user text).
- [x] `ChatTest#aPromptSentDuringATurnSteersIt` and
      `TurnTest#theReplyStreamsIntoTheChat` still pass.

## Out of scope

- An offline queue.
- `/skills/{name}:activate` (unused by the app).

## Notes

- `docs/server-api.md` → Prompts → Send (idempotency).
- The bench port that drops an answer is a first step towards the deferred
  re-sync scenarios of `docs/e2e-coverage.md`, which need the bench to cut the
  connection.

## Implementation notes

**Built.**

- `data/chat/PromptRequest.kt`: one prompt submission, built once: `prompt_id`
  (`msg_` + 32 hex digits, the shape the server's web client generates), text,
  uploaded attachments, model, thinking, permission mode, swarm mode.
  `ChatRepository.newPrompt` reads the session's picks into it;
  `ChatRepository.sendPrompt` / `steer` and `ChatApi.postPrompt` take it and
  post it as is (`prompt_id` in the body).
- `ChatViewModel.onSend` keeps the send it is making (`UnsentPrompt`: draft
  text, staged attachment ids, route, request) until it succeeds. Sending the
  same draft again (the snackbar's Retry, or Send) skips the upload and reposts
  the same request on the same route; an edited text or attachment list builds
  a new request with a new id.
- A success appends the echo once: not when the conversation already carries
  the id, nor when an echo with that id is already shown (a queue read can
  list the prompt before a repeat's answer arrives).
- `40927`: `SendFailureRecovery` shows the server's message as
  `Effect.SendRejected` (snackbar without Retry), keeps the draft, and the
  ViewModel drops the kept request, so the next send gets a new id.
- Bench: the app reaches the server through a forwarding port
  (`KIMI_E2E_PROXY_PORT`, default 58742; `GET /bench` hands it out as
  `serverUrl`). It passes HTTP and WebSocket upgrades through; `POST /drop
  {method, path}` makes it cut the connection after the server has answered
  every matching request, until `POST /drop/stop` (which returns how many it
  dropped). Test side: `Bench.dropAnswers` / `Bench.passAnswers`.
- Scenario `ChatTest#aSendWhoseAnswerIsLostIsRetriedWithoutASecondTurn`.

**Decisions and deviations.**

- The whole request is frozen, not only the id: the server fingerprints the
  route and the full body, so re-reading the model, effort, permission mode or
  swarm mode on Retry (as the code did) would turn a pick changed in between
  into `40927`. A retry therefore runs with the picks of the first attempt; the
  new picks apply from the next prompt. Re-uploading attachments on Retry would
  change their `file_id`s for the same reason, so the uploads are kept too.
- The route is frozen as well (`UnsentPrompt.steer`): the fingerprint includes
  it. Today both routes post to `/prompts`; ticket 223 moves the steer to
  `/steer` and must keep a retried steer on it (noted in 223).
- The bench drops answers until told to stop instead of dropping one: OkHttp
  re-sends a POST whose connection is cut after the request went out
  (`retryOnConnectionFailure`), so dropping a single answer lets OkHttp's own
  re-send through and the app never sees a failure. The scenario saw five
  answers dropped for one tap. The app keeps OkHttp's re-sends: with the id
  they are safe.
- `40927` keeps the draft (the ticket says "show the server message and do not
  retry"; it does not say to clear it): the user can send it again as a new
  prompt.

**What the server does (2.8.1, source `beginPromptAttempt` and the bench).**

- The record's fingerprint is `{route, body}` with keys sorted; a repeat is
  answered with the first ACK, waiting for it when the first is in flight.
- A submission that fails before its prompt is enqueued forgets its record, so
  repeating the id after `40931`/`40932`/a validation error submits again.
  This is why the occupied and stale-session paths keep the same request.
- Without `prompt_id`, the same lost answer made the model receive the prompt
  in five turns (each of OkHttp's re-sends opened one); the scenario fails that
  way when `prompt_id` is left out of the body, and passes with it.
- `docs/server-api.md` → Prompts → Send gained the route fingerprint, the
  forgotten failures and what the app sends.

**Not covered by a scenario.**

- `40927` itself: the app never reuses an id with another body, so the bench
  cannot provoke it through the UI.
- A retried steer (see the gap in `docs/e2e-coverage.md`, ticket 223): its
  second request, `prompts:steer`, can answer `40402` for a prompt that ran.
- A retry with attachments (the attachment scenarios are deferred: system file
  picker).
- The server forgets its records on restart: a retry after a server restart
  submits again.

**Verified.** The new scenario, `ChatTest#aPromptSentDuringATurnSteersIt` and
`TurnTest#theReplyStreamsIntoTheChat` pass; so do all 100 scenarios of the
suite, run as two class lists (the forwarding port carries every scenario's
traffic). The new scenario fails with `prompt_id` left out of the body.
