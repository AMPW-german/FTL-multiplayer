# Sector 16 and the Mainframe (a design)

The end of the Chonkestrel campaign: **the Silent Capital**, the Rebel
capital that CONCORD took on the Silent Night, in place of vanilla's Last
Stand, and **the Mainframe**, CONCORD's core, in place of the flagship. See
[story.md](story.md#sector-16-the-mainframe) for where it fits in the story,
and [bosses.md](bosses.md) for the other bosses.

It's made almost entirely from what the game already has (size 3 bosses,
wingmen, mirages, the dark nebula, hacking, mind control, bosses that hold
an exit), so it doesn't wait on sanity or quests across sectors. Where
those would add to it later, it says so.

## In short

The Mainframe doesn't move. It sits at the far end of the sector, and the
player can see it from the start. Four **signal relays** around the map
feed it, and each one the player destroys takes one of its defences away.
CONCORD's fleet is chasing, so there isn't time for all four: the sector is
a choice of which defences to take down, and how much time to spend on it.

The fight is three phases, as CONCORD tries one way after another to stop
the player: **the Mind** (it comes out to meet them, and goes for the
crew), **the Splicing Bays** (it builds drones to fight alongside it) and
**the Firewall** (a wall of shields around its heart, which it hides
behind at the last). Destroying the third wins the game. The phases get
harder as they go: the Mind has no shields systems, the Bays two, and the
Firewall three.

## The Silent Capital

A city of a sector: the Rebellion's capital worlds, where everyone joined
the Chorus in one night. Nobody's fighting in the streets. Nobody's doing
anything. The traffic control still works, and is very polite.

**The map.** The player arrives at the left, and the Mainframe is in the
map's last column (`Sector.LAST_COLUMN`, rather than vanilla's base's
middle columns), at vanilla's Federation base (the sector's finish event,
as a boss holds a hazardous sector's exit), marked on the map from the
start: the whole sector to cross, about 8 to 9 jumps at the fewest.

**The hangar.** The sector is CONCORD's gigafactory, and the player fights
their way into it: over each beacon's background is the hangar, by the
beacon's column (`xftlColumnBackdrop`, see `SectorType.columnBackdrop`).
At the start it's a sliver at the right of the screen, its edge torn; a
column further in, more of it, holed by missiles and torpedoes and cracked
from the fighting, most of all near the way in; and at the Mainframe, all
of it, whole. The pictures are made by `tools/capital_art.py`, two for each
column. The texts say so: the sector's start (vanilla's `LAST_STAND_START`,
rewritten) shows the hangar from outside, torn open where the Rebels'
last fleet tried to get in, and some of the quiet beacons, sentries and
patrols are in it (assembly arms laying down half-built hulls, a torpedo
hole patched with its own torpedo boats' wrecks, the hum the crew start
breathing in time with). The Mainframe's at its heart, where every
assembly line runs to, and there isn't a scratch on anything. There's no next sector button: the only way out is through it.

**The fleet** chases as in vanilla's Last Stand, at the usual speed, and
takes two beacons a jump, as vanilla's does (but never the Mainframe's).
Later, once it's taken the beacons around the Mainframe, the fight there
will have its anti-ship battery firing at the player too, as vanilla's
fleet does in a red zone. Getting there first matters.

**The signal gets stronger towards the core.** Beacons within two jumps of
the Mainframe are **Chorus-held**: the map lies about them, as in a mirage
nebula (`Mirage.kt`'s false map), so the player can't be sure what's there
until they're next to it. Sensors at level 3, or a Slug aboard, see through
it, and so does scouting that gets through the mirages (half the time, see
`Sector.mirageScouted`). They're marked as Chorus-held in their tooltips,
and show false ships even before they're scanned. (Once there's sanity, a
Chorus-held beacon takes the most a jump, see [story.md](story.md#sanity).)

**Beacons:**

| Beacon | How many | What's there |
|---|---|---|
| Signal relay | 4 | A relay station and its guard (see [The relays](#the-relays)) |
| Store | 2 | Anywhere on the map (a black market: Federation spies who never left) |
| Safehouse | 6 | Vanilla's repair stations (three, doubled for the bigger map), now Federation spies' and the few who missed the Silent Night: hull, fuel, missiles and drone parts, once each |
| Revic's lab | 1 | The Override quest (see [The Override](#the-override)) |
| Events | the rest | The capital's events (see below); most have a fight |

**Enemies** are CONCORD's: hybrids (two-thirds of the fights), automated
ships, and long and wide Rebel ships with spliced crews. No pirates, no
Federation, no civilians who'd fight.

**Hazards:** none of their own: the capital is the one place in act 2
where the Chorus is everywhere, so there are no nebulas or ion storms to
hide in (the story's reason; and it keeps the sector about the relays
rather than the weather). The Chorus-held beacons are the hazard.

### Events

About a dozen, as `XFTL_CAPITAL_*` in the mod's events (as the other
sectors' are), mostly with a fight:

- **Traffic control.** "Welcome to the capital. Please proceed to your
  assigned beacon." It gives a beacon. Go there and it's a fight; ignore it,
  and the next jump the fleet moves one beacon further.
- **The parade.** Rebel ships in a perfect formation, and nobody aboard
  has moved for months. Board one (a fight, but the crew don't fight back
  for the first 15 seconds) or leave them.
- **A splicing yard.** A hybrid half-built in a dock. Destroy it before it's
  finished (a fight with a hybrid at half hull, its weapons unpowered at the
  start) for a weapon.
- **The admiral's quarters.** One of the Rebel admirals from the Silent
  Night, still at their desk. Their codes open a relay (the next relay's
  guard doesn't come), or the player can take their hull plating (hull).
- **Loyalist cell.** A few Rebels who hid in a nebula generator and missed
  the Silent Night. They hate the Federation, and the player, but hate
  CONCORD more: a crew member, or they attack the nearest relay (it's
  destroyed when the player gets there, with no fight). (Later, this is
  Admiral Thorne's quest, see [story.md](story.md#quests).)
- **The choir.** Thousands of voices singing one note. A Crystal can sing
  back (blue option: the nearest Chorus-held beacons stop lying); anyone
  else just has to leave.
- **Static Sal's last transmitter.** Defend it from a hybrid; win and the
  next fight's enemy crew are stunned for 10 seconds as it starts.
- **An empty city.** No fight: scrap from a deserted shipyard, or fuel.
- And a few plain fights, with CONCORD's broadcasts as their text.

## The relays

**What's in the game:** the relays are in the hybrid sectors rather than
in the Mainframe's own, one in each (see [sectors.md](sectors.md)). Their
codes add to `XFTL_CONCORD_CODES` (`InGameState.getCounter`), and each, up
to four, weakens the Mainframe in turn (`ColossalBoss.relayCodes`):

| Codes | Without the defence |
|---|---|
| 1 | The Mind's Chorus pulses 1.6 times as rarely (every 48 seconds, not 30) |
| 2 | The Splicing Bays build 1.6 times as slowly (every 64 seconds, not 40) |
| 3 | The Firewall's super shield comes back 1.6 times as slowly (every 40 seconds, not 25) |
| 4 | Each layer starts with a fifth of its hull gone |

Once the player has all four, the relays are done with: no more codes,
and no more relays (`<xftlInstead>` on their events, see
`InGameState.insteadOf`). A hybrid sector's start says so instead of
marking its relay (`XFTL_HYBRIDSEC_START_*_DONE`), and a relay the player
comes across anyway is silent (`XFTL_HYBRIDSEC_RELAY_SILENT`).

Each hybrid sector's relay is one of eight, one for each of the races the
sector mixes (`XFTL_HYBRIDSEC_RELAY_<RACE>`, picked by
`tools/hybrid_sectors.py`: the first race's in one sector, the second's in
the next): an Engi relay can be talked round by Engi crew, a Mantis one is
guarded by a fighting pit, and so on. Each has its own blue options for the
codes, and a fight with its guard (`XFTL_HYBRIDSEC_RELAY_GUARD`) for anyone
else.

## Preparing for the Mainframe

Each of the three campaign sectors of act 2 has a quest whose last step
can weaken one of the Mainframe's phases for good, instead of a prize
(its counter, `ColossalBoss.isWeakened`), as the hunting bosses' quests do
(see [bosses.md](bosses.md)):

| Sector | Quest | Counter | The phase |
|---|---|---|---|
| The Quiet | Ilo's hermitage (`XFTL_QUIET_HERMITAGE`) | `XFTL_QUIET_ILO` | The Mind's Chorus pulses last half as long |
| The Anvil Yards | The prototype's wreck (`XFTL_ANVIL_PROTOTYPE_WRECK`) | `XFTL_ANVIL_PROTOTYPE` | The Splicing Bays start the fight broken |
| The Federation Remnant | The courier's delivery (`XFTL_REMNANT_COURIER_DELIVERY`) | `XFTL_REMNANT_EVACUATION` | The Firewall's first shields system starts broken, so its super shield doesn't come back until it's repaired |

The design below, four relays in the Mainframe's sector, is still to do.

Four relays, at beacons spread around the map, away from the shortest way
to the Mainframe: going for one costs about two jumps, so about two of them
fit before the fleet gets there, three for a player who's quick or lucky.

Each one feeds one of the Mainframe's defences, which it names on the map
(in its tooltip, as a boss's beacon is), so the player picks what to take
down:

| Relay | Feeds | Without it |
|---|---|---|
| The Firewall relay | The Firewall's third shields system | Phase 3 has two shields systems |
| The defence grid | The Firewall's defence drones | Phase 3 has no defence drones |
| The foundry | The Splicing Bays' second bay | Phase 2 launches one hybrid at a time |
| The choir relay | The Mind's Chorus pulses | Phase 1's pulses come half as often |

**A relay** is a station: a size 2 automated ship with no engines and no
piloting (so it can't dodge, or run), a lot of hull for its size, and one
weapon, a beam. It's guarded by a hybrid, which fights alongside it as a
wingman (`Wingman.kt`). Destroying the relay is enough: the guard
surrenders or runs (as wingmen do now when their leader's destroyed).
Destroying a relay gives a little scrap, and shows CONCORD's broadcast:
"That was unkind."

## The Mainframe

A station the size of a moon, at the capital. It's the one size 4 ship
(`ShipShape.TITAN`): its window is as tall as a long ship's and as wide as
the whole row of enemy windows, three places. It never dodges (its engines
and piloting are only for show), and never jumps away. Every layer has a
spliced crew of every race at once (six each of the humans, Engi, Mantis,
Rockmen, Zoltan, Slugs, Crystals and Lanius, 48 in all). Killing them all
doesn't beat a layer: CONCORD takes the controls itself
(`XFTL_MAINFRAME_AUTOMATED`), and the layer fights on, automated, repairing
its own systems, until its hull is destroyed (`InGameState.updateOpponents`).

**Drones everywhere.** Every layer is swarming with them, three to each of
its drones systems: inside, anti-personnel drones guarding its rooms and
system repair drones; outside, defence drones and combat drones.

**Three phases**, each a layer of it, one after another. When a phase is
beaten, that layer breaks away, its hybrids jump away, the player's
boarders come home, and the Mainframe moves on to a beacon next to that
one, picked at random (one the fleet hasn't taken, with no ship or store,
if there's one like that; `InGameState.mainframeMovesTo`), which the map
then marks as its: the next phase is waiting there, a jump away, and
meets the player as they jump in. (If it had nowhere to go, the next
phase would start at the same beacon after a break of **20 seconds**.)

**Jumping away** is allowed, between phases or during one (if the FTL drive
is charged). The Mainframe mends while the player's gone, as the hazardous
sectors' bosses do (`ColossalBoss.repairWhileAway`): a fifth of the
current phase's hull a jump, never back into an earlier phase. The fleet
keeps coming, so it's a breather, not a way round.

| Phase | Hull | Weapons | What it does |
|---|---|---|---|
| 1. The Mind | 200 | 4, disguised | Goes for the crew: mind control, Chorus pulses, boarders |
| 2. The Splicing Bays | 152 | 8 | Builds more drones as it fights, and sends spliced boarders |
| 3. The Firewall | 152 | 4, mostly ion | A wall: three shields systems, a super shield that comes back, hacking, 12 drones |

### Phase 1: the Mind

CONCORD's voice, come out to meet the player. Its guns are mostly gone, and it turns on the crew instead.

- **Mirages:** four weapons (a Burst Laser III, a Heavy Laser I, a Halberd
  Beam and an Ion Blast II), each looking like a weapon of another kind, as
  an enemy's do in a mirage nebula
  (`Mirage.weaponDisguise`). With a Slug aboard, they're shown as what
  they are.
- **Mind control**, every 12 seconds, on the player's crew, and
  the **Zoltan Shield Bypass**, so the player's super shield doesn't stop
  it, or its pulses.
- **Drones:** seven drones systems: six inside, as the Firewall's, and
  defence and combat drones.
- **Chorus pulses:** every 30 seconds (60 without the choir relay), a pulse
  goes through the player's ship, while its mind control system works.
  Everyone in one room (the most crowded) joins the Chorus for 8 seconds,
  as if mind controlled (`MindControl.chorusPulse`). A Lanius never does,
  nor a Slug, and a Crystal in the room sings back, so nobody in it does.
  (A super shield would stop it, as it does mind control, but the Mind has
  the Zoltan Shield Bypass.) (Once
  there's sanity, each pulse also takes some: see
  [story.md](story.md#sanity).)
- **Boarders:** its crew, with a bigger teleporter than the bays'.
- **No shields of its own** but its super shield of 10, which doesn't come
  back: the Mind is soft, but the player's own crew are fighting them.

The way through: keep the crew spread out, kill the mind control system
early (it's the most valuable room to hit), and race it.

### Phase 2: the Splicing Bays

The yards. Its own weapons are many but ordinary; what makes it hard
is what it builds.

- **Two bays** (one without the foundry): its last two drones systems,
  which start empty. While a bay works and has an empty slot (three each),
  it builds a drone: a bar over the room fills for **40 seconds**, then a
  drone (an anti-personnel, combat, defence or boarding
  drone, at random) goes in the slot, and its AI launches it. Breaking a
  bay stops its bar (and empties it). There's no room on the screen for
  ships alongside a size 4 one, so it builds drones rather than hybrids.
- **Six more drones systems,** full from the start: four inside (ten
  anti-personnel drones and three repair drones), and defence and combat
  drones.
- **Spliced boarders:** its crew, with a teleporter (its first party lined
  up and sent at once, as the other bosses' are).
- **Weapons:** eight, a mix of lasers, missiles and a beam, as the Vigilance's
  are.

The way through: the bays first (boarders are good at it), and the hull
before they've filled up.

### Phase 3: the Firewall

The last wall, around the Mainframe's heart. It's a wall, and a puzzle: its weapons are weak, but
getting through to the hull is hard.

**Its hull** is what's left of the Rebellion, glued together by CONCORD:
the vanilla Rebel flagship (its first stage) in the middle, the left half
of one race's bomber on its left and the right half of another's on its
right, joined to the flagship by plain plated sections, split into big
rooms for its crew. There are four, one picked for each
game: Mantis and Engi, Rock and Zoltan, Crystal and Lanius, and Slug and
Federation (`XFTL_BOSS_MAINFRAMES`, made by `tools/boss_ships.py`'s
`glue_firewall`). The flagship's artillery rooms are weapons rooms, and
two of its artillery wings, which vanilla's crew could never reach, are
just hull. Its systems go in the smallest rooms.

- **Three shields systems** (two without the Firewall relay), 4 layers
  each, as the Vigilance's are.
- **A super shield** of 10 (two Zoltan shields' worth), which comes back:
  5 more every 25 seconds, while its **Firewall core** works. The core is its
  first shields system: break it (with weapons or boarders), and the super
  shield stops coming back. This is the phase's key.
- **Drones:** eight drones systems: six inside, with fourteen
  anti-personnel drones and four repair drones; three defence drones
  (fewer without the defence grid), and three combat drones.
- **Hacking**, which goes for the player's shields first, then
  the weapons.
- **Weapons:** four, mostly ion, to keep the player's shields down while
  the hacking works.

The way through: ion or beams to wear down the super shield, boarders (or
a bomb) for the Firewall core, and enough weapons left to hit the hull.

### The Override

A quest in the sector itself (so it doesn't need quests across sectors):
**Revic's lab** is one of the beacons, where she hid her backdoor's other
half before she was caught. Getting it is a fight with the lab's guard and
an event with a choice:

- Take the key: the Mainframe's **Mind starts with its mind control and
  teleporter offline for 45 seconds**, and its hull is 150, not 200.
- With Revic herself aboard (later, from her quest, see
  [story.md](story.md#quests)): the backdoor is whole, and the player
  **skips the Mind**, shutting its voice down instead.

### Endings

Destroying the Mainframe wins the game, as destroying the flagship does now.
The text before the victory screen says how:

- **Destroyed:** the Chorus stops. Across the galaxy, people blink,
  and remember what they were arguing about.
- **Shut down with the whole backdoor:** the spliced crews wake up, and
  stay as they are, together. It's a strange peace, but it is one.
- **Replaced by BREW** (later, from its quest): the coffee machine moves in.
  "I'd be nicer. Probably."

## Tuning

At sector 16, the Chonkestrel has about 6-8 weapons, two or three shields
systems at 3-4 layers, and has fought the Stormbreaker or the Ossuary.
The whole fight should take about five minutes, and two relays should
make it about as hard as the Ossuary; no relays should be very hard, and
all four (hard to get) comfortable. The numbers above are a start, for
`XFTL_DEBUG`'s fight commands and playtests.

## How it would be made

Most of it is what the game has; what's new is in bold.

- **The sector:** a new sector type in place of `FINAL` (its
  description in the mod's sector XML, its events in a new
  `events_boss.xml.append`). `GameMap.generateSector` places the
  Mainframe at the exit (as `bossHoldsExit` does), **the four relays**
  (`Beacon` gets a relay kind, saved with it, and shown in the tooltip),
  the two stores, the safehouses and Revic's lab. The fleet is
  `InGameState`'s Last Stand fleet (`LAST_STAND_BEACONS_TAKEN`), without
  the Federation base.
- **Chorus-held beacons:** `Mirage.kt`'s false map, for the beacons within
  two jumps of the exit, **without a nebula's other effects**.
- **The relays:** a size 2 station blueprint (`tools/ship_variants.py`
  from the vanilla Rebel/automated station art), no engines or piloting,
  and its guard as a wingman. Which relays are destroyed is saved with
  the sector, and read by the Mainframe as each phase is built.
- **The Mainframe:** **a `MainframeBoss` (a `BossManager`, as
  `FlagshipBoss` is)** that never moves, builds each phase's ship, and
  counts the 20 seconds between them (as `FlagshipBoss.bossShipKilled`
  does, without the jump). Its three blueprints come from
  `tools/boss_ships.py`, from the vanilla flagship's three stages, stretched
  as the other bosses' are. **`ColossalBoss.Kind.MAINFRAME`**, with the phase,
  for: the Firewall core's super shield, the bays' build bars and their
  wingmen, the Chorus pulses, and the mirage mounts (`Mirage.kt`'s
  disguises, which never fire).
- **The Override:** an event that sets a flag on the sector (one sector, so
  it can be saved with it), which `MainframeBoss` checks for phase 3.
- **The endings:** an event before the victory screen, by how it ended.

Roughly in order, each playable on its own:

1. **Done.** The sector: map, events, stores, the fleet, and the flagship
   still at the end. The vanilla `FINAL` sector, with its events replaced
   (`sector_data.xml.append`) by the capital's (`events_boss.xml.append`),
   its name, start, exit and repair stations' texts rewritten
   (`text_events.xml.append`), and its Chorus-held beacons
   (`Sector.chorusHeld`, `Mirage.isDeceptive`).
2. **Done.** The Mainframe, one phase (the Firewall) in place of the
   flagship. It's the sector's finish event (`xftlFinishEvent` on
   `FINAL`, `XFTL_MAINFRAME`), at vanilla's base beacon (labelled
   MAINFRAME on the map), and there's no flagship (`GameMap.generateSector`).
   Its ship is an ordinary event ship, `XFTL_BOSS_MAINFRAME` from
   `tools/boss_ships.py` (an automated assault ship, stretched, with no
   crew), and `ColossalBoss.Kind.MAINFRAME`: it never dodges
   (`isStation`, `Ship.evasion`), its Firewall core (its first shields
   system) brings 5 of its super shield back every 25 seconds
   (`updateFirewall`), and beating it wins the game
   (`InGameState.colossalBeaten`). It mends while the player's away
   (`advanceFleetLastStand`). Not yet: its hacking going for the shields
   first, and the fleet's anti-ship battery once the fleet reaches it
   (the last stand's fleet never takes the base).
3. **Done.** The other two phases. `ColossalBoss.Kind.MAINFRAME_BAYS`
   (from the automated basic ship) and `MAINFRAME_MIND` (from a Slug
   ship), each `Kind.mainframePhase`. Beating a phase
   (`InGameState.mainframePhaseBeaten`) moves the sector on to the next
   (`Sector.mainframePhase`, saved), and starts the break
   (`Sector.mainframeBreak`, `updateMainframeBreak`), then the next
   phase's event (`XFTL_MAINFRAME_PHASE_2` and `_3`), or, coming back,
   straight away. The bays' drones (`ColossalBoss.updateBays`) with
   their build bars over the bays (`ColossalBoss.renderOverlay`), and the
   Chorus pulses (`updateChorus`). Beating the Mind wins the game.
   Later turned round: the Mind first (from the sector's finish event,
   `XFTL_MAINFRAME`), then the bays (`XFTL_MAINFRAME_PHASE_2`), then the
   Firewall (`_PHASE_3`), so each phase is harder than the one before;
   beating the Firewall wins the game. And a phase whose crew are killed
   fights on, automated, rather than being beaten.
   Then every phase made size 4 (`ShipShape.TITAN`, about 1000px wide),
   crewed by every race, and full of drones (`tools/boss_ships.py`, its
   drones kept as they are by `ShipGenerator.buildBoss`), the bays building
   drones rather than hybrids, and the Mind given the Zoltan Shield Bypass.
   Then three times the crew (six of each race) and the drones inside,
   with repair drones among them, in more drones systems. Then the
   Firewall's hull glued from the Rebel flagship and two races' bomber
   halves, in four variants (`glue_firewall`: each part transposed, glued
   with `hybrid_ships.glue`, and transposed back, then widened at each
   join with a plain plate, `bridge`).
4. The relays.
5. The Override and the endings.
