# Headless co-op server

The server loads a local stock archive and constructs a headless XFTL campaign.
Sessions begin at the stock empty starting beacon and process its event before
combat starts. It does not initialize graphics or audio devices. `--ftl-dat`
defaults to `ftl.dat` in the working directory; the gameplay fingerprint is
calculated from the selected archive and edition.

Run it with an explicit private bind address:

```sh
./gradlew runCoopServer -PcoopServerArgs="--bind 127.0.0.1 --port 3035 --build dev --ftl-dat ftl.dat --edition ae --max-sessions 4 --max-connections 12"
```

Stable campaign boundaries are atomically checkpointed under
`coop-checkpoints/`; override the directory with `--checkpoint-dir <path>`.
On startup, up to `--max-sessions` `.coop.xml` files in that directory are
restored automatically; each restored campaign reclaims seats independently.
When captains end a campaign, a matching `.ended` marker prevents its last
checkpoint from being restored on the next server start.

The optional `--edition` is `standard` or `ae` (default `ae`). A legacy
`--fingerprint` argument is accepted only if it matches the calculated value.
Clients must use protocol version 17 and the same build and gameplay fingerprint.
TCP messages use a four-byte big-endian length prefix and a maximum frame size
of 256 KiB.

`--max-sessions` and `--max-connections` are positive finite integers, defaulting
to 4 and 12. They bound admitted lobbies and connected peers separately. For
four fully occupied lobbies, use at least twelve connections; larger values
allow more lobbies/peers but do not imply tested capacity. Each session has its
own bounded state writer, runtime, campaign holds, and checkpoint namespace;
the listener and admission queue are shared. The creator gets a five-minute invite,
controls lobby start, sets difficulty, and occupies seat 1. Each guest must
send Ready; the host's Start action is the host's commit. Changing a guest's
hull or the difficulty clears guest readiness.
Before start, a disconnected guest's seat expires immediately; a disconnected
host closes the lobby. After start, new joins are rejected. A disconnected
captain can reclaim their seat for 30 seconds using its separate, rotating
credential. At reconnect timeout, connected captains vote to resume or end the
session. Resuming removes every still-absent seat and its hull/crew; if the
primary hull's owner is removed, a remaining allied hull becomes primary.
Tactical pause ownership and majority release votes are server-coordinated.
Battle snapshots are sent at 15 Hz through a replaceable per-peer slot, so a
slow client cannot accumulate stale snapshots. Crew snapshots carry complete
authoritative skill progress, letting clients render accurate progression and
manning effects without simulating progression themselves. Each seat can select a
compatible stock player-ship blueprint before start. Hull selection, readiness,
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
after start. After restart, a captain reclaims a saved seat by sending the
campaign id and their player name; the server issues a fresh reconnect
credential and sends the committed-revision rollback notice. This is intended
for trusted LAN/VPN use: a reachable peer who knows a captain's name can claim
that seat, so do not expose the listener to an untrusted network.

Current campaign scope is intentionally incomplete, but sessions now begin on
the stock campaign's empty starting beacon and process its event before any
combat is spawned. Headless co-op uses the stock eight-sector map without
XFTL's midpoint. Once a battle resolves and every surviving hull is FTL-ready
with fuel, the server opens a revisioned navigation ballot. A strict majority
of connected captains with surviving hulls selects the next beacon or sector;
a successful jump charges fuel to every surviving hull and advances the fleet
together. Ballots time out and reopen without a majority. Stock events use
XFTL's existing event evaluation, eligibility, resource resolution, and effect
application through a headless dialogue path. Ship-scoped event costs and
effects are copied to every co-op hull, so each hull pays a listed cost and
receives the same item/reward; event randomness is resolved once for the fleet.
Randomly generated crew keep the same species but receive distinct names and
appearances per hull, while event-named crew are duplicated unchanged. Fleet
effects such as quests, counters, map reveal, and pursuit are applied once.
Resource costs are offered only when every hull can pay; a blue option is
eligible when any co-op hull meets its equipment requirement. Event text, legal choices,
and typed reward previews are sent in revisioned state; a strict majority
selects each choice, which is applied once. The current event payload includes
prose and still needs the planned locale-independent content-ID contract before
a client implementation. Profile-persistent ship unlock rewards are not
applied in headless sessions. Store beacons have one
shared, persistent inventory scaled by fleet size. The server serializes
resource and blueprint purchases, broadcasts stock and per-seat resources, and
rejects stale or duplicate transaction actions without charging the buyer.
Captains can send resources, unequipped cargo blueprints, and living crew as
auto-accepted gifts at safe beacons; the whole gift is validated before any
balance, inventory, or crew-ownership change is committed. Gifts are blocked
during reconnect holds; after resume, still-absent seats are removed under the
current lobby rule, so those seats cannot receive a post-resume rescue gift.
The runtime validates room
targeting, crew movement, weapon autofire, system power, and order cancellation
against the issuing seat's own hull. Powered teleporters can send owned crew to
allied hulls, and owners can recall those guests instantly when the session is
safe; ordinary guest movement does not change crew ownership. Versioned
checkpoint recovery has loopback coverage, including independent restores and
fresh credentials. Checkpoint persistence is enabled only when
`--checkpoint-dir` is configured. Client event/store rendering is not included.

The listener has no public discovery, encryption, NAT traversal, or remote
administration; do not expose it to an untrusted network. Protocol framing,
handshake, lobby, command de-duplication, pause/reconnect, snapshots, and
slow-client handling are covered by tests.
