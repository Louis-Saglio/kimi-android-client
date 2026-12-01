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

- [ ] New `ChatTest` scenario: the answer to a send is lost; the composer
      keeps the text and offers Retry; after Retry the reply shows, the chat
      holds one bubble for the prompt, and the model received the prompt once
      (`Bench.requests(marker)` holds one request with that user text).
- [ ] `ChatTest#aPromptSentDuringATurnSteersIt` and
      `TurnTest#theReplyStreamsIntoTheChat` still pass.

## Out of scope

- An offline queue.
- `/skills/{name}:activate` (unused by the app).

## Notes

- `docs/server-api.md` → Prompts → Send (idempotency).
- The bench port that drops an answer is a first step towards the deferred
  re-sync scenarios of `docs/e2e-coverage.md`, which need the bench to cut the
  connection.
