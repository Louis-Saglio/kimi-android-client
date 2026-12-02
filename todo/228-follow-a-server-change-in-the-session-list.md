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

- [ ] New scenario: with the list open, change the server in Settings (to the
      bench again, through a different but equivalent URL if needed), come
      back, run a turn elsewhere and see its unread dot.
- [ ] `SessionListTest#aTurnReadInTheChatLeavesNoUnreadDot` no longer needs
      to reopen the list first.

## Out of scope

- Keeping several servers' lists side by side.

## Notes

- `docs/e2e-coverage.md` → Gaps found while covering.
