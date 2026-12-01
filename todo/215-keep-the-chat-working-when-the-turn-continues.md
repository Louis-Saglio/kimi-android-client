# Keep the chat working when the turn continues

- **ID:** 215
- **Created:** 2026-11-25
- **Depends on:** 198

## Context

Since server 2.8.0 (kap-server commits `ba2491ca` and `ecc92e33`) an ended
turn says what follows it: `turn.ended` and the turns pages carry
`continuation:"turn"|"background"|"none"`.

- `turn`: the loop opens another turn at once. Verified on a 2.8.1 bench
  (2026-12-01): a steered turn ended `outcome:"completed"`,
  `continuation:"turn"`, and the steer's `turn.started` followed.
- `background`: the main turn is over but a detached task or sub-agent still
  runs; the session reads `activity:"background"`.
- `none` (or absent): the session goes idle.

The app treats every turn end as the end of work
(`ChatViewModel.applySessionEvent` on `SessionEvent.TurnEnded`): it clears
`isWorking`, the running tool and the activity line. With `turn`, the composer
flips to Send and back to Stop between two chained turns.

## Description

- After ticket 198 decodes `turn.ended`, carry `continuation` on
  `SessionEvent.TurnEnded` (null when absent).
- `continuation == "turn"`: keep `isWorking`, the Stop button and the
  activity line; the next `turn.started` takes over.
- `continuation == "background"`: the main turn is over, so the composer goes
  idle as today. The jobs pill already shows the detached work; add no second
  indicator.
- `"none"` or absent: today's behaviour.

## Acceptance criteria

- [ ] New scenario, on the setup of `ChatTest#aPromptSentDuringATurnSteersIt`:
      from the steer until the steered reply shows, the composer never offers
      Send (polled on every frame while waiting for the reply).
- [ ] New scenario: a turn that starts a background sub-agent and ends leaves
      the composer on Send while the jobs pill shows the agent as running;
      when the agent finishes, the turn its completion opens shows its reply.
- [ ] `ChatTest#theActivityLineFollowsTheTurn` still passes.

## Out of scope

- Notifications when work completes.
- The session list's `activity` rendering (ticket 206).
- Guessing the continuation from timing or from the `agent` frame.

## Notes

- `docs/server-api.md` → Conversation → Turns (`continuation`) and Live
  conversation frames.
