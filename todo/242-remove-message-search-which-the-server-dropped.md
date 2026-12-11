# Remove message search, which the server dropped

- **ID:** 242
- **Created:** 2026-12-11
- **Depends on:** 241

## Context

Server 2.10.0 removed global full-text search: `POST /api/v1/search` no
longer exists, whether global or scoped to one session, and answers a plain
HTTP 404 (`{"message":"Route POST:/api/v1/search not found",…}`, verified on
the bench, `docs/server-api.md`, "Drift notes for 2.10.0"). The `[database]
global_search` setting that turned it on is ignored. No setting brings it
back, and the server's own web client never called the route.

In the app both search screens now fail: the session list's "Search
messages" button and the chat's in-session search open a screen that shows
"Unexpected server response (HTTP 404)" and a Retry that fails the same way.
Before 2.10.0 a server with search off (the default since 2.5.0) gave the
clear "Search is disabled on this server"; now the user gets an error that
looks like a bug. The two `SearchTest` scenarios fail on it.

Options considered:

- Keep the screens and map the 404 to "Search is not available on this
  server": rejected. The route will not come back, the app follows the
  latest server only, and an entry point that can never work is clutter.
- Remove message search entirely, and offer the search the server still has
  (sessions by title or last prompt) as its own feature: chosen. That
  feature is ticket 244, so this ticket stays a deletion.

## Description

- Delete `data/search/` (`SearchApi`, `SearchRepository`), `ui/search/`
  (`SearchScreen`, `SearchViewModel`), the search route and its navigation
  arguments and `DataError.SearchDisabled`. Keep `SearchIcon`: the chat's
  tool rows use it too, and ticket 244 reuses it.
- Remove the entry points: the "Search messages" action of the session
  list's top bar and the in-session search entry of the chat.
- Delete `SearchTest` and any bench or test helper only it uses.
- `docs/conventions.md`: delete the Search section and the
  `SearchDisabled` mention in the error list.
- `docs/e2e-coverage.md`: delete the rows "Search messages across sessions"
  (146), "Search inside the session" (147) and the deferred row
  "\"Search is disabled\" explained" (183).
- `README.md`: remove any mention of message search.

## Acceptance criteria

- [ ] `grep -rn 'api/v1/search\|SearchDisabled\|Search messages' app/src docs/conventions.md docs/e2e-coverage.md README.md`
      finds nothing.
- [ ] `SessionListTest` and `ChatTest` pass against 2.10.0 (the top bars
      without the search entries).
- [ ] The build has zero warnings, and with ticket 241 the full suite
      passes against 2.10.0.

## Out of scope

- Finding a session by its title or last prompt: ticket 244.

## Notes

- To confirm before implementing: this removes a feature users had (it only
  worked on a server with the search index turned on). The replacement,
  ticket 244, searches titles and last prompts only, not replies or older
  messages, because that is all the server offers.
