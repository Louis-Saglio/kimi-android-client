# Follow a server change in the session list

- **ID:** 228
- **Created:** 2026-12-02
- **Depends on:** none

## Context

Found while proving ticket 208's unread-dot rule on the bench.
`SessionListViewModel` reads `settingsRepository.current().serverUrl` once, in
`init`, for two things: the disk cache it loads and the unread marks it
collects (`unreadStore.unreadIds(serverUrl)`). Every later write (the cache
writer, `unreadStore.mark` and `clear`) reads the current URL instead.

So when the user changes the server in Settings and comes back to the list
(same ViewModel), the marks go to the new server's key while the list keeps
showing the old server's: a turn that ends on the new server never shows its
unread dot until the list screen is recreated.

On the bench this hits the first scenario of a run: the list is created before
the suite connects the app to the bench. `SessionListTest#aTurnReadInTheChatLeavesNoUnreadDot`
reopens the list to avoid it; `#aTurnRunningElsewhereShowsASpinnerThenAnUnreadDot`
would fail if it ran first.

## Description

- Make the list follow the current server: collect the unread marks of the
  server the settings currently hold, and on a server change drop the rows,
  load the new server's cache and reload, as a cold start does.

## Acceptance criteria

- [x] New scenario: with the list open, change the server in Settings (to the
      bench again, through a different but equivalent URL if needed), come
      back, run a turn elsewhere and see its unread dot.
- [x] `SessionListTest#aTurnReadInTheChatLeavesNoUnreadDot` no longer needs
      to reopen the list first.

## Out of scope

- Keeping several servers' lists side by side.

## Notes

- `docs/e2e-coverage.md` → Gaps found while covering.

## Implementation notes

- `SettingsRepository.serverUrl` is the stored server URL as a distinct flow (never
  the pre-read defaults that `settings` holds).
- `SessionListViewModel` collects it with `collectLatest`. The first value loads that
  server's disk cache, as before. A later value is a server change (`dropServer`):
  it cancels the flat, more and group loads in flight, forgets the recently added
  rows, the running set and the undo slot, resets the state to an empty list (the
  view mode is kept), loads the new server's cache, reloads, and restarts the socket
  if it is open. Each value then collects that server's unread marks.
- `UiState.serverUrl` records the server the rows belong to. The cache writer saves
  under it rather than under the current settings, so a debounced write of the old
  server's rows can never land in the new server's file; `mark` and `clearUnread`
  write under it too. The cache and unread-store reads moved to `Dispatchers.IO`.
- Decision: a server change always reloads, even when the new server's cache is
  warm, as the ticket asks: the cache of a server the app left may be old.
- New scenario `SessionListTest#aServerChangedInSettingsShowsItsUnreadDots`: it saves
  the bench URL with a trailing slash (the HTTP and socket clients strip it; the cache
  and unread keys do not), runs a turn elsewhere, sees the spinner then the dot, and
  puts the plain URL back. With the app code of `main` it fails (the dot never
  shows); with this change it passes. `E2eTest.saveServer` is shared with the run's
  first connection.
- `#aTurnRunningElsewhereShowsASpinnerThenAnUnreadDot` run alone (so first in its
  run, the list created before the bench connection) passes.
- Not covered by a scenario: a load in flight when the server changes (Settings is
  another screen, so the list is stopped and its loads have normally finished).

