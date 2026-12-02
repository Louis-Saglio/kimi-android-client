# Move the grouped session list to `/api/v1/sessions`

- **ID:** 207
- **Created:** 2026-11-19
- **Depends on:** 206

## Context

Server 2.7.0 (commit `f538d534`) deleted the `/api/v2` session plane:
`GET /api/v2/sessions` is a plain HTTP 404. The grouped projection moved to
the v1 list, `GET /api/v1/sessions?view=by_workspace`, with `group_page_size`
instead of `group.page_size`.

`SessionsRepository.listSessionGroups` still calls
`/api/v2/sessions?view=by_workspace&group.page_size=5` and decodes the v2 DTOs
(`SessionGroupDto`, `SessionV2Dto`, `SessionV2WorkspaceDto`,
`SessionV2MetaDto`, `SessionV2ActivityDto`), so the grouped screen fails to
load on 2.8.1.

The v1 grouped answer is `{groups:[{workspace_id, sessions:[<session
object>], total}], total, has_more, next_page_token?}`: no nested workspace
object, ISO timestamps, and the session object of ticket 206.

## Description

- `listSessionGroups` calls
  `GET /api/v1/sessions?view=by_workspace&group_page_size=5`.
- Replace the v2 DTOs with `SessionGroupListData { groups, total, has_more,
  next_page_token }` and `SessionGroupDto { workspace_id, sessions:
  List<SessionDto>, total }`; map the sessions with ticket 206's
  `SessionDto.toDomain()`.
- The group's root is its first session's root (the sessions of a workspace
  share it); an empty group falls back to its `workspace_id`.
- "Show more" keeps paging the rest of a group through the flat list filtered
  by `workspace_id` (unchanged).
- Delete the v2 DTOs and their mapping, and rewrite the function's KDoc (it
  describes the v2 route and names the maintainer's workspaces).

## Acceptance criteria

- [x] `SessionListTest#theGroupedViewGroupsByWorkspaceAndShowsMore` passes
      against the pinned server.
- [x] No source references `/api/v2` or a `SessionV2*` DTO.

## Out of scope

- Paging the groups themselves beyond the first page (unchanged).
- The list's other filters (`activity`, `sort`, `fields`).

## Notes

- `docs/server-api.md` → Sessions → List (grouped answer).
- The envelope `total` counts groups; a group's `total` counts its sessions.

## Implementation notes

What was built:

- `data/sessions/SessionDtos.kt`: `SessionGroupListData { groups, total,
  has_more, next_page_token }` and `SessionGroupDto { workspace_id, sessions:
  List<SessionDto>, total }` replace the v2 DTOs; `SessionV2Dto`,
  `SessionV2WorkspaceDto`, `SessionV2MetaDto` and `SessionV2ActivityDto` are
  deleted.
- `SessionsRepository.listSessionGroups` calls
  `GET /api/v1/sessions?view=by_workspace&group_page_size=5` and maps each
  group's sessions with the flat list's `SessionDto.toDomain()`, so grouped
  rows now carry the interrupted badge and `activity:"background"` reads as
  running, like the flat rows. The v2 `SessionV2Dto.toDomain()` mapper is
  deleted; the KDoc is rewritten.
- `SessionGroup.cwd` documents its fallback.
- Docs: `server-api.md` (Sessions → List: what the grouped screen reads),
  `conventions.md` (the grouped view's paragraph), `e2e-coverage.md`
  (the migration summary and the grouped row's tickets).

Decisions:

- The group's root is the first session root found among its sessions
  (`firstNotNullOfOrNull`) rather than strictly the first session's: the
  sessions of a workspace share the root, and a session without
  `workspace_root`/`cwd` (both optional in the schema) does not then turn the
  header into the workspace id. An empty group falls back to `workspace_id`.
- `total`, `has_more` and `next_page_token` are decoded but not read: the
  groups are not paged (out of scope).

What the server does: the 2.8.1 route validates `group_page_size` (1–100,
requires `view=by_workspace`), and its web client lists groups through the
same route with the same parameter. The scenario's header
`group-<marker> (7)` proves the group's root and `total` decode as described.

Not covered by a scenario: an empty group (a workspace with no listed
session) and a group whose sessions carry no root.
