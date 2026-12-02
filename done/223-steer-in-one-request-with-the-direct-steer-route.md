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

- [x] `ChatTest#aPromptSentDuringATurnSteersIt` passes against the pinned
      server: the steer reaches the model and its reply shows.
- [x] New `ChatTest` scenario: a steer sent while a command runs shows as a
      bubble once, and its reply follows the command's result.
      (`ChatTest#aSteerSentWhileACommandRunsLandsAfterItsResult`)
- [x] No source references `prompts:steer` or `postSteer`.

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

## Implementation notes

**What was built**

- `ChatApi.postDirectSteer` posts to `/api/v1/sessions/{id}/steer`; it and
  `postPrompt` share one private builder (`submitPrompt`: content parts,
  `prompt_id`, `model`, `thinking`, `permission_mode`, `swarm_mode`, and the
  ACK decoding). `ChatApi.postSteer` is gone.
- `ChatRepository.steer` is that single call. The ViewModel is unchanged: the
  route a send took stays in `UnsentPrompt.steer`, so a Retry reposts the same
  `PromptRequest` to `/steer`.
- `ApiClient.post`/`execute`/`executeResponse` take an optional per-call
  `readTimeout` (a derived OkHttp client sharing the pool). The steer reads
  with 10 minutes instead of the client's 30 s.
- Scenarios (`ChatTest`): `aSteerSentWhileACommandRunsLandsAfterItsResult`
  (gated Bash command, steer while it runs: the steer has one bubble, it sits
  between the command row and the reply, and the model's request for it holds
  the command's full output as its last tool result) and
  `aSteerWhoseAnswerIsLostIsRetriedWithoutASecondTurn` (the bench drops the
  answers to `/steer`; Retry; one steered reply, one bubble, the model got the
  steer once).

**What the server turned out to do (contradicts the ticket's Notes)**

The Notes said the ACK reads `running` while the steer waits for an insertion
point. On 2.8.1 the route does not answer before the steer lands: after
`sendNow` on a running session it awaits `handle.launched` (the server
source), and on the bench a `/steer` sent while a Bash command ran stayed open
until the command ended. Mid-reply the step is interrupted at once, so the
answer is immediate there. `docs/server-api.md` is corrected and the probe is
in its verification log. The server's web client does steer through `/steer`
(`steerPrompt` → `submitPromptToPath(…, "steer", …)`); it keeps
`prompts:steer` only to promote queued prompts.

**Decisions**

- The ticket's failure semantics stay: the echo is added after the ACK and a
  failed steer keeps its text. Consequence: while a tool runs, the steer stays
  in the composer with Steer disabled until the tool ends, where the old
  two-request steer cleared the composer at once. Showing a pending steer like
  the web client's "Waiting for the previous step to finish" receipt changes
  the echo and failure design, so it is filed as ticket 229.
- 10-minute read timeout for `/steer`: long enough for most tool runs, bounded
  so a dead connection does not hold the composer forever. Past it the
  composer offers Retry, which reposts the same body; the server then waits on
  the first attempt or returns its result, so the steer never runs twice.

**Not covered by a scenario**

- The race the ticket removes (the turn ending between two requests) cannot be
  provoked on demand, as the ticket says.
- A steer outliving the 10-minute timeout, and Stop pressed while a steer
  waits for a tool.
