# Find a session by its title or last prompt

- **ID:** 244
- **Created:** 2026-12-11
- **Depends on:** 242

## Context

Server 2.10.0 removed message search (ticket 242). The search it still has
is the session list's text filter: `GET /api/v1/sessions?query=<text>`
keeps the sessions whose title or last prompt contains the text,
case-insensitively, in the flat and the grouped (`view=by_workspace`)
answers. Verified on the bench: a session titled "Otter notes" whose prompt
was `walrus-prompt please` and whose reply mentioned "narwhal" matched
`query=otter` and `query=walrus`, not `query=narwhal`. The web client
offers a "Search sessions and projects" dialog (Ctrl/Cmd+K) in its sidebar.

With many sessions, finding an older one by its name is the common need
message search used to serve. The server filters the whole list, so the app
finds sessions that are not loaded yet, which a filter over the loaded rows
would miss.

## Description

- The session list's top bar gets a search action (where "Search messages"
  was, ticket 242) that opens a search field over the list. Typing filters
  the list through `GET /api/v1/sessions?query=` (debounced; a new text
  cancels the load in flight), in the current view (flat or grouped), with
  the usual paging. Clearing or closing the field returns to the full list.
- No result: "No sessions match \"<text>\"". Tapping a result opens the
  session, as a row does.
- Check how the web client's dialog searches (server `query` or the rows it
  holds) in the bundle and follow it where it differs; say what you found
  in the implementation notes.
- `docs/conventions.md` and `docs/e2e-coverage.md` get the feature.

## Acceptance criteria

- [ ] New `SessionListTest` scenario: the bench creates "Otter notes" (its
      prompt mentions "walrus", its reply "narwhal") and another titled
      session; typing "otter" shows only Otter notes, "walrus" shows it too,
      "narwhal" shows the empty message, clearing the field shows both.
- [ ] Same scenario in the grouped view: the match shows inside its
      workspace group.
- [ ] A match beyond the first page of the full list (more sessions than a
      page, the match the oldest) shows at once.
- [ ] Each scenario fails once with the filter turned into a no-op.

## Out of scope

- Searching inside replies or older messages: the server has no route for
  it.
- Searching workspaces by name ("and projects" in the web dialog): a
  follow-up if wanted.

## Notes

- `docs/server-api.md`, "Drift notes for 2.10.0" (session list text
  filter); the `query` parameter is in the contract of 2.9.x and 2.10.0.
