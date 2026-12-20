# Headless co-op server

The server loads a local stock archive and constructs a headless XFTL campaign
using the Advanced Edition. Sessions begin at the stock empty starting beacon
and process its event before combat starts. It does not initialize graphics or
audio devices. `--ftl-dat` defaults to `ftl.dat` in the working directory; the
gameplay fingerprint is calculated from the loaded archive.

Run it on the host machine:

```sh
./gradlew runCoopServer -PcoopServerArgs="--port 3035 --build dev --ftl-dat /path/to/ftl.dat --max-sessions 4 --max-connections 12"
```

`--port` and `--build` are required. Set `--build` to the game build version
that clients use (for example, the `xftlVersion` value in `gradle.properties`).
`--ftl-dat <path>` selects the local FTL data archive; it defaults to
`ftl.dat` in the working directory. `--bind <address>` controls the network
interface and defaults to `0.0.0.0`, which listens on all interfaces. For
example, use `--bind 192.168.1.10` to listen only on that LAN interface. The
edition is always Advanced Edition.

Campaign starts, jump arrivals, and stable campaign boundaries are atomically checkpointed under
`coop-checkpoints/`; override the directory with `--checkpoint-dir <path>`.
Jump checkpoints include the destination's open event, if any. Checkpoint files
are not loaded at startup and do not consume session capacity while they sit on
disk. When a captain claims a saved seat, the matching checkpoint is loaded and
the session becomes live; when the host saves and leaves, the session becomes
disk-only again. Each restored campaign reclaims seats independently. When
captains end a campaign, a matching `.ended` marker prevents its last
checkpoint from being restored.

`--final` is a development shortcut: new campaigns start in the sector before the last stand,
which is topped up to at least six stores, and each fleet hull starts with
100,000 scrap, one Vulcan, and two Flak I guns instead of its usual weapons.
A legacy `--fingerprint` argument is accepted only if it matches the calculated value.
Clients must use protocol version 64 and the same build and gameplay fingerprint.
TCP messages use a four-byte big-endian length prefix and a maximum frame size
of 256 KiB.

`--max-sessions` and `--max-connections` are positive finite integers, defaulting
to 4 and 12. They bound live sessions and connected peers separately. A live
session that loses every connection keeps its seats reserved and still counts
against the session limit while the server runs. For
four fully occupied lobbies, use at least twelve connections; larger values
allow more live sessions/peers but do not imply tested capacity. Each session has its
own bounded state writer, runtime, campaign holds, and checkpoint namespace;
the listener and admission queue are shared. The creator gets a five-minute invite,
controls lobby start, sets difficulty, and occupies seat 1. Each guest must
send Ready; the host's Start action is the host's commit. Changing a guest's
hull or the difficulty clears guest readiness.
Before start, a disconnected guest's seat expires immediately; a disconnected
host closes the lobby. Explicit pre-start leaves use the same rules: guests are
removed and the host closes the lobby for everyone, disconnecting the other
captains after their session-ended notice is sent. After start, new joins are
rejected. An explicit non-host leave is permanent: the server removes that
seat, hull, and crew and broadcasts the departure to the remaining captains.
When the host explicitly leaves, the server writes a fresh checkpoint even
during combat or an open event. If a committed jump is in progress, the save is
made at its destination. The server ends the live session and sends the
continuation ID only after saving succeeds; if saving fails, the fleet stays
connected instead of silently falling back to an older checkpoint.
The host may instead restart the campaign while every captain is connected;
restart creates a fresh runtime for the same seats and broadcasts a restart
notice before writing the new campaign's checkpoint.

A transient disconnect is different from an explicit leave. The campaign stays
paused and disconnected captains can reclaim their seats without a time limit.
Connected captains can keep waiting, or vote to resume without absent captains
or end the campaign. Resuming removes every still-absent seat and its hull/crew;
if the primary hull's owner is removed, a remaining allied hull becomes primary.
Tactical pause ownership and majority release votes are server-coordinated.
Weapon target orders and system, weapon, and drone power orders apply
immediately during tactical and reconnect holds, with their resulting battle
snapshots broadcast while the simulation remains held; a newly enabled drone is
deployed and consumes its drone part when the simulation resumes. Battle
snapshots are sent at 15 Hz through a replaceable per-peer slot, so a slow
client cannot accumulate stale snapshots. Room snapshots carry authoritative
system level, damage, repair progress, sabotage progress, ion timer, and ion
power limit for both systems and subsystems. Ship snapshots carry each system's
usable power and the exact ship power reserve. Crew snapshots carry complete
authoritative skill progress and animation action/playback state, letting
clients render accurate progression, stock manning effects, and locally looping
crew animations without simulating progression or exact animation frames
themselves. Co-op disables the XFTL Drones and Life Support manning
extensions for every ship. Battle snapshots
also carry the beacon's resolved backdrop images, fleet-background placement,
environment types, nebula cloud layout, flare/pulse/asteroid animation timers,
and Anti-Ship Battery target timing so clients render the same authoritative
hazards without running their gameplay effects locally. Each seat can select
a compatible stock player-ship blueprint before start. Hull selection, readiness,
difficulty, and seat ownership appear in revisioned lobby/battle state.
All stock player hulls and variants are selectable by every captain; the
headless server does not perform profile unlock checks.
In multi-hull co-op, each hostile ship independently retargets among surviving
player hulls on its own randomized 5-to-under-20-second cycle; multiple enemies
may concentrate on one hull. Enemy external drones initially follow their
owner's AI target and follow later changes after about one second. An invalid
or removed drone target is replaced immediately. Single-player targeting keeps
the stock behavior.
The shared tick scheduler dispatches work to each session writer, so one
session's command/tick backlog does not hold up another; sustained-load
isolation still needs profiling.

An opt-in interface-bind smoke test is available:

```sh
COOP_TEST_BIND_ADDRESS=192.168.100.3 ./gradlew test --tests \
  "xyz.znix.xftl.coop.server.CoopServerTest.bindsAndAcceptsHandshakeOnConfiguredPrivateInterface"
```

Use an address assigned to the local machine. This verifies a listener and
handshake on that local interface, not access from another device. Real LAN and
VPN validation still requires separate client machines and an operator-managed
firewall/VPN route:

1. Bind to the server machine's private LAN address and connect three clients
   using matching protocol, build, and gameplay fingerprint.
2. Repeat from a second machine over the trusted VPN address.
3. In both cases verify lobby readiness, start, pause/resume, a disconnect,
   reconnect, and that no new seat can join after start.

This describes the backend contract only. The client hangar/setup screen and
Ready/difficulty controls are not implemented here.

Player names are unique case-insensitively within a campaign and remain fixed
after start. To reclaim a disconnected live-session seat or to continue a saved
campaign, a captain sends the game/continuation
ID (the campaign ID) and their player name; the server issues a fresh reconnect
credential. Saved-campaign claims also receive the committed-revision rollback
notice. Seats permanently removed before the host save cannot be reclaimed.
This is intended for trusted LAN/VPN use: a reachable peer who knows the game
ID and a captain's name can claim that seat, so do not expose the listener to
an untrusted network.

Current campaign scope is intentionally incomplete, but sessions now begin on
the stock campaign's empty starting beacon and process its event before any
combat is spawned. Headless co-op uses the stock eight-sector map without
XFTL's midpoint. Once a battle resolves and every surviving hull is FTL-ready,
the server opens a revisioned navigation ballot. Jump routes are offered only
when every surviving hull has fuel; waiting at the current beacon is always
offered. Every connected captain with a surviving hull must vote; a strict
majority then selects the route. A successful jump charges fuel to every
surviving hull and advances the fleet together. A successful wait resets every
surviving hull as after a jump, advances the fleet without charging fuel, and
opens the same hazard-escape or no-fuel event as single-player waiting,
including the distress-beacon variant when the shared beacon is enabled,
unless a mobile boss has moved onto
the beacon, in which case its encounter opens instead. While any surviving
hull lacks enough fuel to jump, campaign snapshots expose that fleet-wide
fuel state together with the shared distress-beacon state. Only the lobby
owner can toggle the beacon; other captains receive the state read-only.
Ballots time out and
reopen without a majority. Stock events use
XFTL's existing event evaluation, eligibility, resource resolution, and effect
application through a headless dialogue path. Most events remain shared:
ship-scoped event costs and effects are copied to every co-op hull, so each
hull pays a listed cost and receives the same scalar rewards and any item
explicitly named by the event. Random item slots are independently rerolled
for each hull from the same allowed pool; duplicates appear only when those
independent rolls choose the same blueprint. Randomly generated crew keep the
same species but receive distinct names and appearances per hull, while
event-named crew are duplicated unchanged. Fleet effects such as quests,
counters, map reveal, and pursuit are applied once. Positive scrap from
combat victories is instead pooled across the defeated hostile hulls and
split evenly across the fleet; an indivisible remainder stays in the pool
for later combat rewards rather than being copied to every hull.
Campaign-map snapshots carry the server-computed scan visibility for every
beacon; Long Range Scanners and Chorus-piercing vision are shared across
surviving hulls, so one scanner or scout affects every captain's map.
Resource costs are offered only when every hull can pay; a blue option is
eligible when any co-op hull meets its equipment requirement. Event text, legal choices,
and typed reward previews are sent in revisioned state; every eligible captain
must vote before a strict majority selects each choice, which is applied once.

Ship-local transaction events are instead presented independently to every
surviving captain: refuelling, repair, missile and drone-part sales,
resource barter, crew hire, reactor/system-upgrade trades, Lanius traders and
crafting, the miner exchange, the crystal scrap offer, Slocknog's rescue, and
the peaceful no-fuel trader/refugee events. These per-player events do not
open an event ballot. Each captain's choices, costs, equipment requirements,
rewards, hull repairs, crew, items, and upgrades are evaluated and applied
only against their own hull; the campaign remains event-held until every
recipient has closed their independent dialogue. Mixed waiting events that can
start combat remain shared, as do quests, stores, bribes, combat avoidance,
map/pursuit effects, and all other fleet-affecting events. The current event
payload still carries prose rather than a planned locale-independent
content-ID contract. Profile-persistent ship unlock rewards are not
applied in headless sessions. Store beacons have one
shared, persistent inventory assembled from one or two independently
generated retail store pages for each captain's hull: every page has two
sections stocked at multiplayer's full six-slot width, duplicate section
types from different captains remain separate page contributions, retail
resource rolls are summed, crew races are drawn from the weighted pool
without deduplicating repeated races, and the per-player offers are
concatenated so every captain can buy stock generated from any hull. The server serializes resource and blueprint purchases,
equipment sales, and hull repairs;
broadcasts stock and per-seat resources; and rejects stale or duplicate
transaction actions without charging the buyer.
Captains can send resources, equipment blueprints from weapon, drone, cargo,
augment, or overflow slots, and living crew as
auto-accepted gifts at safe beacons; the whole gift is validated before any
balance, inventory, or crew-ownership change is committed. Gifts are blocked
during reconnect holds; after resume, still-absent seats are removed under the
current lobby rule, so those seats cannot receive a post-resume rescue gift.
The runtime validates room
targeting, crew movement, weapon autofire, and order cancellation
against the issuing seat's own hull. System-power orders carry a whole-ship
redistribution plan, which the server validates against usable power, locked
systems, forced power, and the ship's global power budget before applying it
atomically. Powered teleporters accept room-targeted send and retrieval
orders for hostile ships, and can send owned crew to allied fleet hulls at any
time; allied fleet super-shields do not block either direction. Captains can
move their own crew within the allied hull those crew currently occupy.
Owners can also recall those guests instantly when the session is safe;
ordinary guest movement does not change crew ownership. Versioned
checkpoint recovery has loopback coverage, including independent restores,
fresh credentials, host-save continuation, permanent guest departure, restart,
and restoring open events. Checkpoint persistence is enabled only when
`--checkpoint-dir` is configured.

The listener has no public discovery, encryption, NAT traversal, or remote
administration; do not expose it to an untrusted network. Protocol framing,
handshake, lobby, command de-duplication, pause/reconnect, snapshots, and
slow-client handling are covered by tests.
