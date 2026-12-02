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

- [x] New `ChatTest` scenario: behind a held turn, another client queues a
      prompt; the opened chat shows it as "Queued #1"; Cancel from its menu
      removes the bubble; when the held turn ends, the model never receives
      the cancelled prompt (`Bench.requests` for its marker is empty).
- [x] New `ChatTest` scenario: with two queued prompts, cancelling the first
      leaves the second as "Queued #1".
- [x] An ordinary user bubble has no "Cancel" in its menu.

## Out of scope

- Reordering the queue.
- Steering a queued prompt from its bubble (`prompts/{id}:steer`).

## Notes

- `docs/server-api.md` → Prompts → Send (per-prompt actions) and Queue
  snapshot.

## Implementation notes

What was built:

- `ChatApi.abortQueuedPrompt` posts `{}` to `.../prompts/{prompt_id}:abort`.
  `ChatRepository.withdrawQueuedPrompt` wraps it and reads `40402` as success:
  the prompt is out of the queue either way (it started or was withdrawn
  elsewhere), so the ViewModel never sees that code.
- `ChatViewModel.onCancelQueuedPrompt` drops the echo and its id from the queue
  order on success, which renumbers the bubbles behind it, then refreshes the
  turn state (a prompt left in the echoes but not in the queue would read as a
  send waiting to start). A queue read still in flight may predate the
  withdrawal and bring the bubble back, so it is read again. Any other failure
  shows a snackbar (`Effect.CancelQueuedFailed`) and the bubble stays.
- `UserBubble` adds "Cancel" under "Copy" in its long-press menu only when the
  row has a queue position (`ChatItem.UserMessage.queued`); the callback goes
  through `MessageList` and `ChatContent`. The sub-agent page passes none, and
  its rows are never queued.

Decisions:

- The route stops the turn of a running prompt. A bubble keeps its "Queued #N"
  until the next queue read or until the conversation carries its id, so a
  prompt that started a moment earlier can still show as queued. The ViewModel
  ignores a Cancel for a prompt the conversation already carries; the window
  left (the prompt started, its `user_message` not received yet) is the time a
  frame takes to arrive, and the server's own web client takes the same risk.
- The bubble goes on the server's answer, not optimistically: the answer comes
  back at once, and a failure would otherwise make the bubble come back.
- The label is "Cancel", as the ticket says.

What the server does (bench, 2.8.1): `{"aborted":true}` at HTTP 200; no
WebSocket frame follows; the snapshot drops the prompt and the next one moves
up; a second call or an unknown id answers `40402` at HTTP 200 (the code is in
the envelope, as for every route); an empty body works like `{}`; when the
held turn ends the model receives the prompt behind the withdrawn one and
never the withdrawn one. Recorded in `docs/server-api.md` → Prompts → Send
(per-prompt actions).

Scenarios: `ChatTest#aQueuedPromptCanBeCancelledFromItsBubble`,
`ChatTest#cancellingTheFirstQueuedPromptMovesTheNextUp` (two prompts queued
behind the held turn; the second one runs once the turn ends), and
`ChatTest#aPromptCanBeCopied` now also checks that its menu has no "Cancel".

Not covered by a scenario: a failed withdrawal (the snackbar), the `40402`
path (the bench cannot make the prompt start between the queue read and the
tap), and cancelling a prompt this client sent that the server queued (an
own send during a turn is a steer, so it is never queued while a turn runs).
