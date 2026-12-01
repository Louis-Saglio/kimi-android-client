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

- [ ] `SessionListTest#theGroupedViewGroupsByWorkspaceAndShowsMore` passes
      against the pinned server.
- [ ] No source references `/api/v2` or a `SessionV2*` DTO.

## Out of scope

- Paging the groups themselves beyond the first page (unchanged).
- The list's other filters (`activity`, `sort`, `fields`).

## Notes

- `docs/server-api.md` → Sessions → List (grouped answer).
- The envelope `total` counts groups; a group's `total` counts its sessions.
