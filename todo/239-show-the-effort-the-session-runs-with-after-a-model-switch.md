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

- [ ] Scenario: in a new session, pick "Testkit Thinking" and send without
      touching the effort: the chip reads "effort low" and the model request
      carries the low effort (`/requests` options).
- [ ] The model and effort scenarios of `ModelTest` still pass.

## Notes

- `ModelTest#anEffortChangeShowsThePolicysHintFirst` reads "low → high" in the
  effort dialog today while the server is on `off`; it asserts only the last
  request.
- `SessionPicks.selectModel`, `SessionProfileWriter` (ticket 237).
