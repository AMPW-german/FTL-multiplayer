# FTL Fleet Co-op: Frontend Implementation Plan

## Goal and assumptions

Implement the player-facing LAN co-op client in XFTL, following the game and
server design in [ftl-lan-coop.md](ftl-lan-coop.md) and the current backend
contract in [coop-server.md](../../doc/coop-server.md).

- The first client supports one to three captains on a trusted LAN or VPN.
- The server remains a separately started process for the first release. A
  player who creates a lobby connects to that server and becomes its lobby
  owner; the client does not silently launch or expose a listener.
- Use protocol version 7 and its current authority, revision, ballot, and
  transaction rules wherever they cover the UI. The explicit-leave extension
  requires a protocol-version bump before client/server integration. Do not
  duplicate game simulation or treat local input as a committed result.
- Reuse XFTL's existing main-menu, window, typography, art, and input patterns.
  This is a new mode, not a web-style redesign or a change to single-player.
- Co-op settings include a locally saved player name and fleet-view layout. Send
  the name when creating or joining a lobby; it remains fixed for that campaign.
- The wire contract is still being completed. Any necessary protocol additions
  are co-op-only and narrowly scoped; bump `COOP_PROTOCOL_VERSION` when wire
  compatibility changes. Do not change the desktop save format or single-player
  flow.

## Player-facing design

Keep the familiar FTL/XFTL presentation: dark space behind the game scene,
textured window frames and title tabs, compact high-contrast labels, and the
existing pixel-art controls. Co-op screens should read as part of the game,
not as a separate launcher. Reuse ship, room, crew, and item art loaded from
the player's local stock content. Clearly label connection state, the local
captain's seat, pending actions, and server rejections; never imply a command
has succeeded before the server confirms it.

### Main menu and connection

Add a `Multiplayer` entry alongside the existing main-menu actions. It opens a
co-op setup window with:

- Server address and port, captain name, and `Create fleet` / `Join by ID`
  actions. The default address/port should match the documented local setup,
  while remaining editable.
- A short note that the server must already be running and that this mode is
  for trusted LAN/VPN networks. Keep the server command and private-network
  warning in the co-op help/error area rather than presenting an unencrypted
  listener as public matchmaking.
- A `Co-op settings` entry, also reachable from the existing settings/options
  flow, for the saved player name and allied-ship view layout. Editing the name
  applies to the next lobby; it does not rename a captain mid-campaign.
- A clear connection sequence: `Connecting`, `Checking game version`, then
  `Connected`, or an actionable error with retry/back. Do not freeze rendering
  while connecting, handshaking, or reading the socket.
- One room-ID field and validation feedback. It accepts a new lobby's short
  invite code or a live/saved campaign's game ID; there is no separate
  reconnect button. Create-lobby success reveals the invite code with a
  copyable/selectable text treatment for sharing out of game.

### Fleet lobby

Present a wide fleet-board window: up to three seat cards in a row (stack them
when the display is too narrow), each showing captain name, connection/ready
state, and selected stock ship with a small local ship preview. Mark the local
seat and lobby owner distinctly. Empty seats should explain that another
captain can join with the invite code.

Selecting a seat's hull opens a stock-hull selector using existing ship
blueprints and previews. Guests get a `Ready` toggle; only the owner gets the
difficulty selector and `Start fleet`. Reflect server state, not local widget
state, as the final value. Explain why start is unavailable (for example,
guest not ready). Hull or difficulty changes clear guest readiness according
to the backend contract. When `GameStarted` arrives, transition once into the
co-op session and use the authoritative first state as the initial screen.

### Live fleet and battle

Keep every friendly hull visible and directly inspectable during combat. At a
normal desktop size, use the captain's ship as the large primary view and put
live allied hull panels in a side/top strip; at wider sizes, test a row/grid.
Switching the focused hull may enlarge it but must not hide the other surviving
friendly hulls. Enemy ships remain separate targets and follow the existing
sensor/boarding-visibility rules.

Each friendly ship panel should expose hull, shields when available, systems
and power, crew positions and ownership, boarding warnings, and visible
threats. Display player names/seat colors consistently on hulls and crew.
Show action pending/accepted/rejected feedback near the affected ship. Use
stable ship/room/crew/entity IDs from server state for all hit targets; never
use a panel index as an entity identity.

### Fleet-view settings and focus controls

Add a co-op display setting for where allied hulls sit relative to the local
captain's hull: left, right, above, or below. Support a screen-facing direction
for each allied view (left- or right-facing, and rotated orientation where the
renderer supports it). This is presentational only: ship/room IDs and
authoritative world state do not change. Map pointer hit tests through the same
transform used to draw the ship. Persist the choice locally and apply it without
a server round-trip.

Every smaller allied hull remains visible and directly
inspectable/interactable. Give each allied panel an `Enlarge` control. Pressing
it swaps that ship's display slot with the local ship's primary slot and focuses
the selected ship; the local ship moves into the allied ship's previous slot.
Repeated swaps must not hide any other surviving hull or discard current
orders. Room and crew interactions must still target the IDs rendered in the
small view, not just the enlarged view. Test actual hit areas at the minimum
supported resolution; if a click target is too small, provide a temporary
enlarged inspection interaction without removing the other live hulls.

The existing `BattleSnapshot` supplies ship/hull identity, room IDs, system
power, and crew identity/health/location, but it does not currently carry
enough state for the full visual promise above (notably shields and live
projectile/drone/threat details). First render everything the protocol really
provides. Add only the missing co-op presentation fields required for accurate
room interaction and readable live combat; source them from the authoritative
runtime and preserve stable IDs. Do not fabricate combat visuals or infer
committed state from a local simulation.

### Campaign, event, store, and pause presentation

- During navigation ballots, show the existing sector-map presentation with
  server-provided legal choices, each captain's vote, eligible-voter status,
  and the deadline. Mark the local choice as submitted, then show the
  authoritative result or rejection. A timeout without a majority reopens the
  ballot; it is not a local jump.
- For events, show the server's current `CampaignEventPresentation` text,
  visible choices, blue/enabled status, and typed reward preview. Show vote
  count and revision. The server chooses/applies the result once. Protocol v7
  currently sends prose directly; render it as received for this client rather
  than inventing content IDs or rerolling local event text.
- At a store, request and render the shared inventory, offers, free drone,
  and each seat's current resources. Purchases show pending state and the
  server's transaction result; stale/duplicate/insufficient-funds failures
  refresh from authoritative inventory/resources. Add a safe-beacon gift panel
  for resource, cargo-blueprint, and crew transfers, with a complete review
  step before sending the one atomic `FleetGift`.
- Tactical pause is a fleet overlay showing its owner and available actions.
  Any captain can request it; only its owner normally releases it, while the
  other captains can vote to release. Clearly distinguish tactical pause from
  the reconnect hold so players do not mistake one for the other.

## Control flows

1. **Create or join:** Main menu -> multiplayer setup -> connect to the entered
   server -> send `Hello` with protocol version, build version, and local
   gameplay fingerprint -> accept only a matching `HelloAccepted` -> send
   `CreateLobby` or `JoinLobby` -> retain the returned game/seat identity and
   rotating reconnect credential -> show the revisioned lobby state.
2. **Configure and start:** In the lobby, hull and ready/difficulty controls
   send `SelectHull`, `SetReady`, or `SetDifficulty`. Treat `LobbyState` as
   authoritative. The owner starts only when the server accepts `StartLobby`;
   transition on `GameStarted`, not on button press.
3. **Issue a battle order:** Convert a legal UI action to the matching
   `CoopCommandKind` and stable entity/value encoding. Attach a unique,
   increasing command ID and the current encounter/entity/revision. Keep the
   action visibly pending; reconcile on `CommandResult` and the next snapshot.
   On rejection, preserve the server state and show the reason. While paused,
   queued replaceable orders remain visibly queued and may be cancelled; never
   claim they have applied until resumed and confirmed.
4. **Vote on campaign state:** Submit `CampaignVote` with the displayed ballot
   ID, revision, and choice ID. Render updated `CampaignBallotState` and
   `CampaignVoteResult`; disable stale choices until a new revision arrives.
   Use the same flow for navigation and event ballots, while keeping their
   content-specific presentation distinct.
5. **Shop and gift:** Request inventory when entering a store. Send
   `StorePurchase` with a fresh action ID, current inventory revision, offer
   kind/slot/item/units. For a gift, validate the local form for usability,
   then send one complete `FleetGift` with the current revision. The server's
   transaction result and resource/inventory broadcasts determine the final
   display; local validation is never authorization.
6. **Disconnect and reclaim:** On socket loss, freeze local order input,
   preserve the last rendered state, and show the seat's reconnect deadline
   when `SeatReserved` is received. Do not expose a credential-based reconnect
   button in setup. To rejoin a live session within its grace period or a saved
   campaign, the player enters the game/continuation ID in the same room-ID
   field used for first-time joins and uses their original captain name; send
   `RestoreSeatClaim` and transition directly to the in-game state when
   `GameStarted` arrives. Show `CheckpointNotice` prominently because state may
   have rolled back to the last committed checkpoint. On grace expiry, present
   the eligible captains' resume/end vote
   and its resolution. After resume, remove absent seats/hulls as the server
   reports; do not create replacement hulls.
7. **Leave or end:** Add an explicit leave request and a reliable server
   departure notice in the version-bumped protocol. Before sending it, confirm
   that leaving is permanent: the server immediately removes that seat and
   hull/crew, revokes its reconnect credential, and excludes it from future
   checkpoints. Remaining clients receive a prominent notice such as
   `Captain <name> left the fleet; their ship and crew have been removed`,
   followed by authoritative state; unexpected socket loss continues to use
   the existing reconnect grace/hold flow. A pre-start guest leaving frees the
   seat; a pre-start owner leaving closes the lobby. In an active game, if the
   departing captain owned the primary hull, promote a surviving hull using the
   existing fallback rule. If no captains remain, close/end the session.

## Implementation steps

- [ ] Add a multiplayer entry and connection/setup screen to
  `game/MainMenuState.kt`, matching existing menu/window conventions. Keep the
  standalone `runCoopServer` workflow documented and distinct from client
  connection.
- [ ] Add co-op settings for locally saved player name and fleet-view
  placement/facing. Wire the name into create/join and keep visual layout
  preferences client-local.
- [ ] Add a small client transport/session layer under
  `coop/client/`: background socket reader/writer, framing through
  `CoopFrameCodec`, handshake/version/content checks, ordered reliable outbound
  actions, and a thread-safe state handoff to the render/input thread. Use v7
  until the leave extension lands, then integrate against the bumped version.
  Ensure disconnect and state shutdown close owned resources without blocking
  a frame.
- [ ] Add the lobby UI and state transitions. Populate available stock hulls
  from local game content, map seat IDs to local ship previews, and bind
  controls to the existing lobby messages and revisions.
- [ ] Add the co-op battle presentation and command adapter. Resolve snapshot
  blueprint/room IDs against local layouts; route interactions through
  `CoopMessage.Command`; render pending orders and authoritative corrections.
  Extend backend snapshot fields only where the frontend cannot accurately
  render or interact using the current contract, and bump protocol version for
  any changed wire shape.
- [ ] Add navigation/event/store/gift/pause overlays driven by the existing
  protocol messages. Keep ballots, purchases, pause, and reconnect holds as
  separate state so one overlay cannot accidentally clear another server hold.
- [ ] Add continuation reclaim through the normal room-ID join field, without a
  separate reconnect button. Keep any reconnect credential storage separate
  from `ContinueSave` and single-player profiles; replace credentials when
  `SeatReclaimed` supplies a fresh one.
- [ ] Add explicit leave confirmation, leave request, and departure notice.
  Extend the protocol/server session writer to remove a voluntary leaver
  immediately, revoke their reconnect credential, omit them from future
  checkpoints, broadcast the notice reliably with the authoritative state
  update, release a pre-start guest seat or close a pre-start owner lobby, and
  end an active session if nobody remains. Keep unexpected disconnects on the
  current reconnect-vote path.
- [ ] Add focused UI/session tests and a three-client loopback/LAN playtest.
  Test minimum supported desktop resolution and at least one wide layout before
  finalizing ship-panel sizing and hit areas.

## Verification and acceptance

- Handshake tests cover matching protocol/build/fingerprint and clear failures
  for mismatches, malformed frames, socket closure, and reconnect credentials.
- Session/client tests prove incoming messages are applied in order, replaceable
  snapshots do not block reliable results, stale revisions do not overwrite
  newer UI state, and shutdown cannot leave a reader thread or socket behind.
- UI/control tests cover host versus guest permissions, ready invalidation,
  command ID/revision assignment, command rejection, ballot majority/tie/timeout
  display, atomic purchase/gift result handling, pause owner/release vote, and
  reconnect resume/end states. Explicit-leave tests verify permanent seat/hull
  removal, pre-start owner/guest behavior, primary-hull promotion, last-player
  session end, and departure notice delivery to every remaining peer.
- Run focused tests, then `.\gradlew.bat test` and `.\gradlew.bat build` with
  the compatible local `ftl.dat` and `XFTL_DATAFILE` setup documented in
  [BUILD.md](../../BUILD.md). Record the known baseline failures already noted
  by the server plan rather than weakening or skipping those checks.
- Play one three-client session on loopback, then separate machines on a
  private LAN and trusted VPN. Verify create/join, hull choice/readiness/start,
  simultaneous battle orders, shared pause/resume, navigation/event voting,
  store purchase and gift, disconnect/reconnect, checkpoint reclaim, and
  absent-seat removal after resume.
- At the minimum supported resolution, confirm every surviving allied hull
  remains visible, room hit areas still match the displayed hull, boarding
  alerts remain visible when focus changes, and pending/rejected actions are
  distinguishable from committed state. Exercise each left/right/top/bottom
  placement and facing option, then enlarge each allied ship and verify the
  slot swap preserves visibility and interaction for all other ships.

## Risks and protocol notes

- The current snapshot is intentionally smaller than the complete fleet
  battlefield described by the design. The implementation must inspect actual
  runtime data before choosing the smallest safe snapshot extension.
- Event protocol v7 includes server-selected prose and typed rewards. A future
  locale-independent event-content contract is a separate protocol improvement;
  do not block this UI on it or fall back to locally rerolled event branches.
- Protocol v7 has no graceful leave/end message. Add typed voluntary-leave and
  departure-notice messages in protocol v8, keeping that path distinct from
  transport failure and its reconnect grace.
- The server is unauthenticated and unencrypted and seat reclaim after restart
  uses a game ID and player name. Keep warnings and connection flows scoped to
  trusted LAN/VPN use; do not implement public discovery, matchmaking, or
  internet-hosting claims in this frontend plan.
