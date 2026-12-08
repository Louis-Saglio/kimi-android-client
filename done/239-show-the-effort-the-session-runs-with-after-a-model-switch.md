# Show the effort the session runs with after a model switch

- **ID:** 239
- **Created:** 2026-12-08
- **Depends on:** 237

## Context

The model chip shows the session's effort only when the model catalog lists it
in the model's `support_efforts`; otherwise it shows the model's
`default_effort` (`UiState.effectiveEffort`). The server keeps the session's
`thinking` across a model switch, and accepts `off` for a thinking model even
though the catalog does not list it.

On the bench (2.9.0, 2026-12-08): a fresh session reports `thinking:"off"`.
Picking "Testkit Thinking" (`support_efforts = ["low", "high"]`,
`default_effort = "low"`) leaves the server on `"off"`, and the chip reads
"effort low". The next prompt runs with thinking off while the chip says low.
The same happens after any switch to a model whose efforts do not include the
current one.

The web client resolves it at the switch: when the model changes it writes the
new model's effort with it (`POST …/profile {"agent_config":{"model":…,
"thinking":<the model's default effort>}}`, its `ND` helper in the bundle).

## Description

- When the user switches models and the session's effort is not one the new
  model lists, the same profile write carries the new model's default effort,
  so the chip and the server agree.
- Decide whether to follow the web client fully (always reset to the new
  model's default) or only when the current effort is not listed; write the
  choice down.

## Acceptance criteria

- [x] Scenario: in a new session, pick "Testkit Thinking" and send without
      touching the effort: the chip reads "effort low" and the model request
      carries the low effort (`/requests` options).
- [x] The model and effort scenarios of `ModelTest` still pass.

## Notes

- `ModelTest#anEffortChangeShowsThePolicysHintFirst` reads "low → high" in the
  effort dialog today while the server is on `off`; it asserts only the last
  request.
- `SessionPicks.selectModel`, `SessionProfileWriter` (ticket 237).

## Implementation notes

- **Decision: reset only when the current effort is not listed.** The web client
  always writes the new model's default effort on a model change. The app writes
  it only when the new model lists efforts and the session's current effort is not
  one of them (`off`, none reported, or one only the old model had); an effort the
  new model lists is kept. Reason: the bug is the chip and the server disagreeing,
  which only happens for an unlisted effort; keeping a listed effort the user chose
  does not throw their choice away on every switch, and leaves the requests of the
  existing scenarios unchanged. A switch to a model without efforts writes the
  model alone (the server sets `off` itself), and so does a model whose catalog
  entry has no `default_effort`.
- **Where.** `ProfilePick.Model` takes an optional `effort`, which
  `SessionProfileWriter` writes in the same `agent_config` as the model.
  `SessionPicks.selectModel` computes it (`effortForSwitchTo`) and marks both the
  model and the effort as being written, so a frame that predates the write cannot
  show the old effort meanwhile; a failure says "Could not change the model" and
  shows the frame's values again. `SessionPicks.write` now takes the list of
  settings a write changes. The same path serves `bindDefaultIfModelMissing`.
- **What the server did** (bench, recorded in `docs/server-api.md`): before the
  change the new scenario failed with the request's
  `"thinking":{"type":"disabled"}` while the chip read "effort low"; with
  `{"model":"testkit-think","thinking":"low"}` in one write the request carries the
  low effort.
- **Scenarios.** New `ModelTest#aSwitchedModelRunsWithTheEffortItsChipShows`.
  `anEffortChangeShowsThePolicysHintFirst` now also asserts that the first turn,
  the "low" of its dialog's "low → high", ran with the low effort.
- **Runs.** The new scenario before the change: fail (as above). `ModelTest`:
  pass (16). `ModelTest`, `ApprovalTest`, `AgentWorkTest`, `SettingsTest`,
  `ChatTest`: pass (65). Build with no warnings.
- **Not covered by a scenario:** a switch that keeps a listed effort (the bench has
  a single model with efforts), a model with efforts but no `default_effort`, and
  a session whose effort another client changed to one the current model does not
  list (the chip still shows the model's default then, until the next switch).
