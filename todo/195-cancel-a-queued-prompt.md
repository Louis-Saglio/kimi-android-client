# Cancel a queued prompt from its bubble

- **ID:** 195
- **Created:** 2026-11-12
- **Depends on:** 198

## Context

`POST /api/v1/sessions/{id}/prompts/{prompt_id}:abort` (server 2.5.0,
unchanged on 2.8.1) withdraws a queued prompt: it answers `{"aborted":true}`,
the prompt leaves the queue at once, and no WebSocket frame follows. A second
call, or an unknown id, answers `40402` (`prompt … not found`). On the running
prompt the same route stops the turn. The server's web client uses it.

The app shows a queued prompt as a bubble with its position ("Queued #N") but
offers no way to withdraw it: a prompt queued by mistake can only be waited
out.

The app's own sends during a turn are steers, not queued prompts. A queued
bubble comes from a prompt another client queued (read from
`GET .../prompts` when the chat opens) or from a send the server queued
(ACK `status:"queued"`: the agent turned busy first, or a compaction was
running).

## Description

- Add "Cancel" to the long-press menu of a queued bubble.
- `ChatApi.abortQueuedPrompt(settings, sessionId, promptId)` posts `{}` to
  `.../prompts/{prompt_id}:abort`.
- On success, remove the bubble locally (no frame will do it) and renumber
  the remaining queued bubbles.
- On `40402`, remove the bubble without an error: the prompt started or was
  withdrawn elsewhere.
- A running prompt's bubble gets no Cancel: the Stop button is the way to
  stop the turn (ticket 209).

## Acceptance criteria

- [ ] New `ChatTest` scenario: behind a held turn, another client queues a
      prompt; the opened chat shows it as "Queued #1"; Cancel from its menu
      removes the bubble; when the held turn ends, the model never receives
      the cancelled prompt (`Bench.requests` for its marker is empty).
- [ ] New `ChatTest` scenario: with two queued prompts, cancelling the first
      leaves the second as "Queued #1".
- [ ] An ordinary user bubble has no "Cancel" in its menu.

## Out of scope

- Reordering the queue.
- Steering a queued prompt from its bubble (`prompts/{id}:steer`).

## Notes

- `docs/server-api.md` → Prompts → Send (per-prompt actions) and Queue
  snapshot.
