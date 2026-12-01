# Consume the unified global events on the session-list socket

- **ID:** 208
- **Created:** 2026-11-19
- **Depends on:** 206

## Context

The session list keeps its rows live through its own socket
(`OkHttpSessionListSocket`), which is cut off on 2.8.1 in two ways.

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

In `OkHttpSessionListSocket` and `data/sessions/SessionDtos.kt`:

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

- [ ] `SessionListTest#sessionsCreatedArchivedOrDeletedElsewhereUpdateTheList`
      passes against the pinned server.
- [ ] `SessionListTest#aTurnRunningElsewhereShowsASpinnerThenAnUnreadDot`
      passes.
- [ ] `SessionListTest#aSessionWaitingForAnApprovalNeedsAttention` passes
      (with ticket 222's command).
- [ ] New scenario: a session restored through the bench reappears in the
      list without a pull to refresh.
- [ ] New scenario: after the default model is changed through the bench, a
      session created in the app starts on that model.
- [ ] No source references `event.session.`, `session.meta.updated`,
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
