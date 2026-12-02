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

The app treats every turn end as the end of work: it clears `isWorking`, the
running tool and the activity line. With `turn`, the composer
flips to Send and back to Stop between two chained turns.

## Description

- Carry `continuation` on the turn of ticket 198's conversation (null when
  absent).
- The chat is working while the last turn runs, or ended with
  `continuation == "turn"`: `isWorking`, the Stop button and the activity
  line stay; the next `turn.started` takes over.
- `continuation == "background"`: the main turn is over, so the composer goes
  idle as today. The jobs pill already shows the detached work; add no second
  indicator.
- `"none"` or absent: today's behaviour.

## Acceptance criteria

- [x] New scenario, on the setup of `ChatTest#aPromptSentDuringATurnSteersIt`:
      from the steer until the steered reply shows, the composer never offers
      Send (polled on every frame while waiting for the reply).
      `ChatTest#aSteeredTurnKeepsTheComposerWorkingUntilTheNextTurnReplies`. It
      passes, but it passes without the fix too: the server sends the two turns'
      frames within one millisecond (see the notes).
- [x] New scenario: a turn that starts a background sub-agent and ends leaves
      the composer on Send while the jobs pill shows the agent as running;
      when the agent finishes, the turn its completion opens shows its reply.
      `AgentWorkTest#aTurnLeavingABackgroundSubAgentFreesTheComposerUntilItsCompletionTurn`.
- [x] `ChatTest#theActivityLineFollowsTheTurn` still passes.

## Out of scope

- Notifications when work completes.
- The session list's `activity` rendering (ticket 206).
- Guessing the continuation from timing or from the `agent` frame.

## Notes

- `docs/server-api.md` → Conversation → Turns (`continuation`) and Live
  conversation frames.

## Implementation notes

What was built:

- `Turn.continuation` was already carried (ticket 198); its comment now names
  the three values. `Turn.continuesWithNextTurn` (`data/chat/Conversation.kt`)
  says an ended turn reads `continuation:"turn"`.
- `ChatViewModel.refreshTurnState`: the chat works while the last turn runs,
  while it ended with `continuation:"turn"` (Stop stays, the activity line
  keeps "Thinking…" from that turn's start until the next `turn.started` takes
  over), or while a sent prompt waits. `background`, `none` and an absent value
  leave it idle, as before. The prompt-queue read after a turn's end uses the
  same property.
- `UiState.activityStatus` shows while the chat works, not only while the
  `agent` frame reads `running`: that frame reads `idle` between two chained
  turns, so the line would have dropped there. A side effect: "Thinking…" now
  shows from the moment a sent prompt is acknowledged, before the agent frame.

What the server turned out to do (2.8.1 bench, 2026-12-02, in
`docs/server-api.md`'s verification log):

- Steer (post, `queued`, then `prompts:steer`): on release `turn.ended`
  (`continuation:"turn"`), `agent` `status:"idle"`, the next `turn.started` and
  its `user_message` arrived within the same millisecond.
- A turn that started a background sub-agent ended
  `continuation:"background"`, then `agent` `status:"idle"` and `session`
  `activity:"background"`. The `agent` frame does not stay `running` during
  background work: the comment in `SessionSocket` that said so is corrected, and
  the `agent` frame's section in `docs/server-api.md` says it.

Decisions and deviations:

- The steered-turn scenario holds the steered reply after its first chunk and
  waits for that chunk, not the whole reply. Waiting for the whole reply raced
  the 100 ms row throttle: the turn's end (and Send) reached the composer before
  the reply's row, and the scenario failed without any gap between turns.
- The scenario steps the Compose clock frame by frame (`autoAdvance = false`,
  `advanceTimeByFrame` in a loop) so no composed frame goes unchecked.
- It cannot fail on the bench without the fix: with `refreshTurnState`
  reverted it passed (run on this branch, stash of `app/src/main`), because the
  two turns' frames arrive together and the app's state conflates them before
  any frame renders. The rule matters when the frames are split by a slow
  network; no scenario can show that. Recorded in `docs/e2e-coverage.md`, gaps.
- The background scenario already passed before the change (the composer was
  already idle after a `background` turn); it guards that behaviour.
- `pressBack` moved from `ModelTest` to `E2eTest` (the background scenario
  closes the jobs sheet with it); `E2eTest.isDescriptionShown` was added.

Not covered by a scenario: a `turns` page whose last turn ended
`continuation:"turn"` with the next one not started yet (cold open in the gap),
and the activity line between chained turns. If a turn ended `turn` and the
next never started, the chat would stay working until the next `turns` page;
the server was never seen doing that.
