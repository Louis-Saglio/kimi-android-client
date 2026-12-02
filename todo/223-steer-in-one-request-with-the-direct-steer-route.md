# Steer in one request with the direct steer route

- **ID:** 223
- **Created:** 2026-11-10
- **Depends on:** 198

## Context

This ticket was filed as 185; `done/` already holds a ticket 185 (the Android
skills review), which the code and `docs/conventions.md` cite, so it was
renumbered.

Server 2.5.3 (upstream commit `e1912c80`) added
`POST /api/v1/sessions/{id}/steer`, a one-request steer. The body is the
prompt-submission schema (`content` with the same attachment parts, `model`,
`thinking`, `permission_mode`, `swarm_mode`, `prompt_id`, …) and the answer is
the prompt ACK. On a busy session it queues and steers atomically; on an idle
session it behaves exactly like `POST .../prompts`. The server's web client
steers through it.

The app's steer (ticket 014) is two requests: `POST .../prompts`, which queues
the prompt while the session is busy, then `POST .../prompts:steer` with the
returned id (`ChatRepository.steer` → `ChatApi.postPrompt` +
`ChatApi.postSteer`). If the running turn ends between the two,
`prompts:steer` answers `40402 "no active prompt to steer into"` while the
queued prompt stays on the server and runs as its own turn. The composer
reports a failure and keeps the text, and the user's retry sends the message
a second time. With the direct route the same race has one benign outcome:
the request starts a normal turn.

How a steer runs since 2.6.0, verified on a 2.8.1 bench (2026-12-01): the
active step ends `interrupted`, the turn ends `completed` with
`continuation:"turn"`, and the steered text opens the next turn as a
`user_message` with `placement:"opener"`. A steer sent while a tool runs
waits for the tool. There is no same-turn continuation.

## Description

- Add `ChatApi.postDirectSteer`: post the body `postPrompt` builds (one
  shared builder: content parts, `model`, `thinking`, `permission_mode`,
  `swarm_mode`) to `/api/v1/sessions/{id}/steer` and decode `data.prompt_id`.
- `ChatRepository.steer` makes that single call. Delete `ChatApi.postSteer`.
- The composer keeps its branch: idle sends `POST .../prompts`, busy sends
  the direct steer.
- Failure semantics are unchanged: a failed steer keeps the text and shows
  the retry snackbar; the echo is appended only after the ACK.

## Acceptance criteria

- [ ] `ChatTest#aPromptSentDuringATurnSteersIt` passes against the pinned
      server: the steer reaches the model and its reply shows.
- [ ] New `ChatTest` scenario: a steer sent while a command runs shows as a
      bubble once, and its reply follows the command's result.
- [ ] No source references `prompts:steer` or `postSteer`.

## Out of scope

- A scenario for the race itself: the turn cannot be made to end between two
  requests of the app on demand. The route removes the second request.
- Managing queued prompts (ticket 195).
- Moving the idle send to `/steer`.

## Notes

- `docs/server-api.md` → Steer → Steer message content.
- The ACK reads `status:"running"` even while the steer waits for an
  insertion point: trust the conversation, not the ACK.
- Ticket 194 (done) sends a `prompt_id` with every prompt and keeps the
  route a send took in the ViewModel's `UnsentPrompt.steer`: the server's
  fingerprint covers the route, so `postDirectSteer` must take the same
  `PromptRequest` and a retried steer must go to `/steer` again. Until this
  ticket, a retried steer reposts to `/prompts` (replayed) and then calls
  `prompts:steer` again, which answers `40402` when the first attempt was
  already steered or its turn ended: the retry reports a failure for a prompt
  that ran (gap listed in `docs/e2e-coverage.md`).
- Found in the review of ticket 198: a steer posted as a prompt that the server ACKs
  `queued` can see `prompts:steer` fail when the running turn ends at that moment (the
  server starts the queued prompt itself); `ChatRepository.steer` then reports a failure
  for a prompt that runs, and sending it again runs it twice.
