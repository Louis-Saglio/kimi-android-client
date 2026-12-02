# Consume the unified global events on the session-list socket

- **ID:** 208
- **Created:** 2026-11-19
- **Depends on:** 206

## Context

The session list keeps its rows live through its own socket
(`SessionListSocket`), which is cut off on 2.8.1 in two ways.

**Heartbeat (2.6.0).** The server sends a bare `{"type":"ping"}` every 10 s
and closes a connection silent for 20 s. The socket answers only a ping with
a `nonce`, so it is dropped every 20 s and reconnects. `server_hello` is gone
too. (This is the list-socket half of the former ticket 196; ticket 198 has
the chat socket's.)

**Global events (2.7.0, commit `2f33641b`).** Every global push is now a flat
frame with `event_created_at`; the `{session_id:"__global__", timestamp,
payload}` envelope is gone:

- `event.session.created|archived|restored|deleted` →
  `{"type":"session","change":"created"|"updated"|"archived"|"restored"|"deleted","session":<session object>}`;
- `session.meta.updated` and `event.session.work_changed` → the same frame
  with `change:"updated"`, carrying the full session object (`activity`,
  `pending_interaction`, `last_turn_outcome`, `last_prompt`, `title`);
- `event.config.changed` / `event.config.warning` →
  `{"type":"config","config":…,"warnings"?}`;
- `event.model_catalog.changed` → `{"type":"invalidated","kind":"models"}`.

The app's branches for the old types never match. The list no longer updates
a row's spinner, pending badge, title, interrupted badge or unread dot, never
removes archived or deleted rows, never inserts sessions created elsewhere
(forks included), and never invalidates the config and models caches.

Restores pushed nothing before 2.6.0, so the app has no live path for them.
The `session`/`restored` frame now carries the session (this replaces the
former ticket 204).

## Description

In `SessionListSocket` and `data/sessions/SessionDtos.kt`:

- Answer every `{"type":"ping"}` with `{"type":"pong"}`. Delete the nonce
  parsing, `pongFrame(nonce)`, the `server_hello` case and
  `ServerHelloPayload`. Once neither socket calls it, delete
  `SocketStallWatchdog.onServerHello`; the watchdog keeps its 10 s default.
- Parse the flat frames (fields beside `type`, no `payload`) and decode
  `session` with ticket 206's `SessionDto`.
- `created`: insert the session at its sorted place. `updated`: for a loaded
  id, replace the row from the frame (title, `updated_at`, running, pending
  badge, interrupted badge, unread dot rules as today); ignore ids the list
  never loaded. `archived` and `deleted`: remove the row. `restored`: insert
  it from the frame, without a REST fetch.
- `config` emits the existing `ConfigChanged`; `invalidated` with
  `kind:"models"` emits `ModelCatalogChanged`.
- Delete `SessionMetaUpdatedPayload`, `WorkChangedPayload`,
  `SessionArchivedPayload`, `SessionDeletedPayload`, `SessionCreatedPayload`,
  the envelope fields of `SessionListWsFrame` and their branches.
- Bench: a way to change the server's default model as another client would.

## Acceptance criteria

- [x] `SessionListTest#sessionsCreatedArchivedOrDeletedElsewhereUpdateTheList`
      passes against the pinned server.
- [x] `SessionListTest#aTurnRunningElsewhereShowsASpinnerThenAnUnreadDot`
      passes.
- [x] `SessionListTest#aSessionWaitingForAnApprovalNeedsAttention` passes
      (with ticket 222's command).
- [x] New scenario: a session restored through the bench reappears in the
      list without a pull to refresh
      (`SessionListTest#aSessionRestoredElsewhereReappearsWithoutARefresh`).
- [x] New scenario: after the default model is changed through the bench, a
      session created in the app starts on that model
      (`SettingsTest#aDefaultModelChangedElsewhereAppliesToSessionsCreatedInTheApp`;
      see the notes: it also checks Settings, the part only the invalidation
      drives).
- [x] No source references `event.session.`, `session.meta.updated`,
      `event.config.`, `event.model_catalog.`, `server_hello` or a ping
      `nonce`.

## Out of scope

- The chat socket (tickets 198 and 201).
- `workspace` and `event.host.changed` frames.
- Closing the chat when its session is deleted elsewhere.

## Notes

- `docs/server-api.md` → WebSocket → Heartbeat and Global events.
- Global events are never replayed: after a reconnect the list refreshes over
  REST, as today.
- The OkHttp protocol ping (`pingInterval`) is a transport keepalive and can
  stay.

## Implementation notes

What was built:

- `data/sessions/SessionListSocket.kt` answers every `{"type":"ping"}` with
  `{"type":"pong"}` and reads the flat global frames: `session` becomes
  `SessionAdded` (`created`, `restored`), `SessionUpdated` (`updated`, with the
  session's `last_turn_outcome`) or `SessionRemoved` (`archived`, `deleted`);
  `config` and `invalidated` kind `models` both become `ConfigInvalidated`.
  `workspace` and the other global frames are logged and ignored.
- `data/sessions/SessionDtos.kt`: `SessionListWsFrame` is the flat frame
  (`type`, `change`, `session` decoded with ticket 206's `SessionDto`, `kind`).
  The envelope fields, the nonce pong and the five payload classes are deleted;
  `SessionListEvent` is rewritten around the three session events.
- `ui/sessions/SessionListViewModel.kt`: `SessionAdded` inserts at the
  `updated_at` place (`insertRow`, also used by the app's own create and fork),
  never appended past the last row while older pages remain; `SessionUpdated`
  replaces a loaded row whole and in place (`replaceRow`), ignoring ids the
  list does not hold; the unread dot lights when a session the open socket saw
  running (`turn` or `background`) turns idle with
  `last_turn_outcome:"completed"`; `SessionRemoved` removes the row. Row changes
  made while a load is in flight are replayed on its page.
- `e2e/bench.mts` `POST /config {defaultModel}` and `Bench.setDefaultModel`
  change the server's default model through `POST /api/v1/config`, as another
  client would; `POST /session/<id>/title` and `Bench.renameSession` rename a
  session through `POST /api/v1/sessions/{id}/profile {"title"}`.
- Docs: `docs/server-api.md` (what the app reads of the global events, the
  config and delete passages, verification log), `docs/conventions.md` (the
  list socket), `docs/e2e-coverage.md` (two new rows, the migration counts).

Decisions and deviations:

- The socket no longer takes the flow of loaded session ids. It filtered
  frames for sessions the list never loaded; every `session` frame now carries
  its id and the whole session, and the ViewModel's replace already ignores an
  id it does not hold, so the filter had nothing left to do.
- `SocketStallWatchdog.onServerHello` was already gone (ticket 198); the
  watchdog keeps its 10 s heartbeat.
- `onArchiveSession` now reads the row's place before the archive request.
  With the `archived` frame live again, the socket can remove the row before
  the REST answer arrives; the old code then found no row and dropped the undo
  snackbar. This is the race the ticket's change brings back, so it is fixed
  here; no scenario taps Undo.
- `onUndoArchive` keeps its own reinsertion: the `restored` frame may arrive
  first, and the reinsertion skips a row already listed. The archived screen's
  restore keeps its silent refresh: the list's socket is closed while that
  screen shows, so it misses the frame.
- The model scenario. On 2.8.1 a new session's chat shows the model the server
  reports for its main agent, so "a session created in the app starts on that
  model" holds even without the cache invalidation: run once with the `config`
  branch disabled, the chip and the model the fake model received were both
  right. The scenario therefore also opens Settings, which reads the cached
  config: with the branch disabled it failed there (`Default model,
  testkit-model`); with it, it passes. It also asserts the first request
  reached `testkit-think-model`, and puts the default back through the app's
  Settings so the app's cache cannot keep the bench's value.
- Both new scenarios first wait for the list's socket to be live: a session
  created elsewhere must show without a refresh. In `SettingsTest` the list has
  just been relaunched, and the first run created that session before the
  socket opened (no `session` frame in logcat), so `E2eTest.awaitLiveList`
  creates sessions until one shows, two seconds each.
- `SessionListViewModel.kt` compiles without the `debounce` preview warning and the
  two needless `!!` of its old patch function; a clean build prints no warning.

What the server does (2.8.1, from the app's logcat over a 28-scenario run):
every create sends `session` `created`, usually after a `workspace`
`updated`; a config write from another client sends one `config` frame;
archive, restore and delete send their `session` frame with the session
object. With bare pongs the socket was never dropped.

Not covered by a scenario: `invalidated` kind `models` (the bench cannot
refresh a provider's catalog), the unread dot after `background` work, the
grouped view's handling of these frames (ticket 207 rewrites that view), the
archive undo snackbar, and the replay of row changes on a page in flight (see
Review fixes, R3).

Verification (pinned 2.8.1 bench):

- `SessionListTest,SettingsTest,SessionsTest,ConnectionTest,ModelTest`: 28
  scenarios, 2 fail, both on the baseline list
  (`theGroupedViewGroupsByWorkspaceAndShowsMore`, ticket 207;
  `theContextRingShowsTheTurnsUsage`, ticket 210). The three scenarios of
  this ticket and the two new ones pass.
- `ChatTest,SearchTest,TurnTest,ApprovalTest,QuestionTest`: 33 pass.
- `AgentWorkTest,ToolTest`: 17 scenarios, 1 skipped, 1 fails on the baseline
  list (`aTurnsFileChangesListOpensBeforeAndAfter`).

### Review fixes

- **R1 (fixed).** `insertSorted` leaves out a new session older than every
  loaded row while older pages remain (`hasMore` for the flat list, `sessions
  < total` for a group); its own page brings it. Inserting into or removing
  from a group now moves its `total`, so "Show more" stays right; the app's own
  create goes through the same `insertRow`. New scenario
  `SessionListTest#anOldSessionRestoredElsewhereLeavesNoGapInTheOlderPages`
  (53 sessions, the second oldest archived then restored elsewhere while the
  first page shows): before the fix it failed, the session created between the
  two never showing; after it, scrolling shows all three.
- **R2 (fixed).** The dot lights only for a session the open socket saw
  running (an `updated` or `created` frame, or a REST page that landed while it
  was open); the set is cleared when the list stops. Proved by
  `SessionListTest#aTurnReadInTheChatLeavesNoUnreadDot`: the turn ends while
  the user reads it in the chat, then the bench renames the session (a hand
  probe found that `POST .../profile {"title"}` sends `updated` with the kept
  `last_turn_outcome:"completed"`). Before the fix the dot lit on return; the
  scenario failed at its assertion. Finding it showed that the list reads unread
  marks for the server it was opened with, which hid the dot when the scenario
  ran first in its process: the scenario reopens the list, and ticket 228 fixes
  the list. A turn already running when the list reopens and ending while it
  shows gets no dot unless a refresh saw it running (the reviewer's stated risk).
- **R3 (fixed, no scenario).** Row changes (insert, replace, remove) made while
  a load is in flight are recorded and replayed, in order, on each page as it
  lands (first page, next page, group pages); the record is dropped when no load
  is in flight. The bench cannot hold a list response while a frame passes, so
  no scenario shows it; the scenarios that load and receive frames still pass.
- **R4 (fixed).** `ConfigChanged` and `ModelCatalogChanged` are one
  `ConfigInvalidated`, emitted for `config` and for `invalidated` kind `models`.

Verification of the review fixes (pinned 2.8.1 bench): `SessionListTest,
SessionsTest,SettingsTest` 21 scenarios, 1 fails (the grouped view, ticket
207); `SessionListTest` again, 15 scenarios, the same single failure;
`ConnectionTest,ModelTest,ChatTest,SearchTest,TurnTest` 28 scenarios, 1 fails
(the context ring, ticket 210). Both new scenarios were first run against the
unfixed code and failed there.
