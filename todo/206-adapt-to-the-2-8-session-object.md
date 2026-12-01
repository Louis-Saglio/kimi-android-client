# Adapt to the 2.8 session object

- **ID:** 206
- **Created:** 2026-11-19
- **Depends on:** 222

## Context

Server 2.7.0 (commits `f538d534` and `2f33641b`) compacted the session
object, and 2.8.0 (commit `13b09d99`) named its project root. On 2.8.1 the
object served by list, get, create and fork is:

```json
{"id":"session_…","workspace_id":"wd_…","workspace_root":"/path/to/project",
 "cwd":"/path/to/project","environment_id":"local","title":"…",
 "created_at":"…","updated_at":"…","activity":"idle",
 "pending_interaction":"none","archived":false}
```

`busy`, `main_turn_active`, `last_turn_reason`, `agent_config`, `usage`,
`message_count` and `metadata.cwd` are gone. Runtime state is
`activity:"idle"|"turn"|"background"`; the last outcome is
`last_turn_outcome:"completed"|"interrupted"|"failed"`, absent before the
first ended turn. `workspace_root` is the canonical root; `cwd` is still sent
but deprecated in the wire schema.

`SessionDto` still decodes the 2.6 shape, so on 2.8.1 every row reads idle,
the interrupted badge never lights, and rows lose their workspace label: the
`title → cwd basename → id` fallback always ends at the id, in the list and
in the chat's top bar (an untitled session shows `session_<uuid>`).

The app also creates sessions with the legacy `{"metadata":{"cwd":…}}` body
(`SessionsRepository.createSession`). The server still accepts it, and its
own web client (2.8.1 bundle) still sends it and still reads `cwd`; the wire
schema is the ground truth, so the app uses `workspace_root` on both sides.
This ticket absorbs the former ticket 217 (create with `workspace_root`).

## Description

- In `SessionDto`, replace `busy` with `activity` and `last_turn_reason` with
  `last_turn_outcome`; add `workspace_root`, top-level `cwd` and
  `workspace_id`. Keep `pending_interaction`, `archived`, `archived_at`,
  `title`, `updated_at`.
- In `toDomain()` and `toArchivedDomain()`: the session's root is
  `workspace_root`, else `cwd` (the field is optional in the schema);
  `isRunning = activity != "idle"` (`background` is live work too);
  `isLastTurnInterrupted = last_turn_outcome == "interrupted"`; an absent
  `pending_interaction` reads as `"none"`.
- `createSession` posts `{"workspace_root": <root>}` plus the optional
  `title`; delete the `metadata.cwd` body.
- Update the DTO comments to the 2.8 field set.

## Acceptance criteria

- [ ] `SessionListTest#aRowShowsItsTitleWorkspaceAndDate` passes against the
      pinned server.
- [ ] `SessionListTest#aStoppedLastTurnShowsTheInterruptedBadge` passes (its
      setup also needs tickets 198 and 209).
- [ ] New scenario: an untitled session shows its workspace folder name as
      its row label and in the chat's top bar.
- [ ] `SessionsTest#aSessionCreatedFromTheListOpensItsChat` passes, and its
      session shows the chosen workspace in its row.
- [ ] No source references `last_turn_reason` or a `metadata.cwd` create
      body; the session DTO has no `busy` field.

## Out of scope

- A badge for `last_turn_outcome:"failed"`.
- Showing `last_prompt` or `git` in the row.
- The grouped list (ticket 207) and the live session frames (ticket 208).
- Remote environments (`environment_id`, `environment_cwd`).

## Notes

- `docs/server-api.md` → Sessions → List and Create.
- A create whose `workspace_root` and `cwd` disagree answers `40001`: send
  one spelling only.
