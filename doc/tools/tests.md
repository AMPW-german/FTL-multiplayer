# The tests

What the automated tests (`src/test/java`) cover, as of 2026-10-25: 239
tests in 62 classes, all passing. Run them with:

    make test

(that is, `XFTL_DATAFILE=$PWD/ftl.dat ./gradlew test`) with JDK 17.
`make test TESTS='*CrewTest'` runs only some of them. The totals are in `build/test-results/test/*.xml`.

Most of them (197) use the test kit, `testkit/InGameTest`: a small fake
datafile (`src/test/resources/test_assets`) with a test ship, plus whatever
blueprints, events and animations the test adds as XML. They're fast and
don't need the game. The kit has stand-ins for every crew animation, so
`addCrew` (in `testkit/TestCrew.kt`) puts real crew aboard, made and
saved as the game does them, and the `noCrewAI` debug flag keeps every
ship's crew AI from moving them, so a test can stage a fight. The other 42 load the real game data (`ftl.dat`,
through `VanillaDatafile.createWithDefaultPath()`): the mod's tests (31),
with the Chonkestrel mod applied, to check its own data, and
`BXMLTest`.

Of the 60 classes, 6 come from XFTL's original author (2023, 8 tests:
`BXMLTest`, `TestFriendlyCrewAI`, `CCDTest`, `EventsTest`, `BeamTest`,
`WeaponsTest`), and the rest were written for the Chonkestrel, between
2026-10-18 and 2026-10-25.

## By category

| Category | Tests | Classes |
|---|--:|--:|
| [The fight and the enemy ships](#the-fight-and-the-enemy-ships) | 35 | 7 |
| [Sectors and the map](#sectors-and-the-map) | 30 | 6 |
| [The Chonkestrel mod's data](#the-chonkestrel-mods-data) | 31 | 10 |
| [Drones and augments](#drones-and-augments) | 26 | 4 |
| [Debugging and tools](#debugging-and-tools) | 26 | 5 |
| [The ship's systems](#the-ships-systems) | 19 | 8 |
| [Crew](#crew) | 18 | 6 |
| [Weapons](#weapons) | 18 | 7 |
| [Environments](#environments) | 12 | 3 |
| [Saving and loading data](#saving-and-loading-data) | 20 | 4 |
| [Stores](#stores) | 4 | 2 |
| **All** | **239** | **62** |

### The fight and the enemy ships

35 tests: the several enemy ships a bigger player ship fights (the main
one and its wingmen, see `game/Opponent.kt`), how many and how big, how
they're built, and what they give.

| Class | Tests | What it checks |
|---|--:|---|
| `game/WingmanTest` | 21 | Wingmen spawn with the enemy ship and arrive with its event; a wingman's surrender (later than the main ship's) is for itself, and the leader's can be for them all; wingmen escape; the player fights all of them, and they fight the player; how many by the ship sizes, ramping up through the game; three at once; a wingman takes over when the enemy ship's destroyed, and the others move over, keeping their AI; ships at peace take no damage; left to right order, and a sensors system for each; bigger ships' hull and fuel; the boarding multiplier |
| `game/FightPlanTest` | 5 | The plan of a fight: which shapes (normal, long, wide) fit, only allowed fights, big ships only with the chance, wide ships in fights of three, and through the game |
| `shipgen/HybridSectorShipTest` | 4 | In a hybrid sector, the pair's hybrids are most of the ships, rolled in order, with always some others, and vanilla ships getting rarer through act 2 |
| `game/FleetRewardsTest` | 2 | A fight's plain rewards wait for the end, and a special event is shown once |
| `ai/EnemyShieldsTest` | 1 | Enemy ships start with their shields up |
| `ai/ShipAIPowerTest` | 3 | Enemy ships have the reactor for all their systems; short of it, the AI powers its weapons before everything but the shields; a destroyed ship doesn't eat asteroids back to life |

### Sectors and the map

30 tests: the 16-sector map in two acts, its hazards, and the events'
scaling.

| Class | Tests | What it checks |
|---|--:|---|
| `sector/HunterBossTest` | 10 | The hazardous sectors' hunting bosses (`xftlHunter`): one sets out from an ordinary exit with its environment, with no fleet behind the player; it jumps a beacon at a time towards the player, so many times in a row and then stopping for one, taking its environment with it, until it's caught up; once beaten it's gone, half its sector's hazardous beacons have a hazard fewer, and the Rebel fleet takes up the chase from a few jumps behind (a game saved after beating it before this catches up on its next jump); it's saved; the Blockade Line's three exits all have its boss |
| `sector/HazardSectorTest` | 12 | The hazardous sectors: every beacon has hazards (two or three in catastrophic sectors, three or four in apocalyptic ones), few at once in the first sectors and never four in the first quarter, more later; a calm start beacon, and a start and an exit in every sector; quests and stores without them; normal nebula sectors left alone |
| `sector/SectorActsTest` | 8 | The two acts: the midpoint, act 2 twice as big, its sectors and progress, the finish event, the event filters, no repeated sector in a row |
| `sector/SectorCountTest` | 5 | All 16 sectors are on the map, its columns are linked, the difficulty is spread out, the rewards grow every sector, and vanilla's length is unchanged |
| `sector/SectorSizeTest` | 2 | Sectors are bigger for big ships, with vanilla's columns scaled |
| `sector/EventsTest` | 1 | An event can add a crew member with a given name |
| `sector/QuestPlacementTest` | 3 | A quest marked `xftlAhead` goes a few jumps on towards the exit, as near it as it can be, and never behind the player; with nowhere ahead, it waits for the next sector. One marked `xftlHidden` isn't marked on the map, and is saved |

### The Chonkestrel mod's data

31 tests, on the real game data with the mod applied: the mod's ships,
sectors, events and changes to vanilla's blueprints.

| Class | Tests | What it checks |
|---|--:|---|
| `mods/KestrelModTest` | 8 | The bigger enemy ships and hybrids; more crew names; the campaign's sectors |
| `mods/HybridSectorsTest` | 7 | One hybrid sector for each pair of races, only in act 2 and hostile, with each pair's hybrids to fight, their own events, and each race's pool; each start event marks its CONCORD relay, and every way of taking it gives a code |
| `mods/NebulaQuestsTest` | 1 | Each nebula sector's start event marks its quest, whose first beacon leads to the second, whose reward is an augment found nowhere else |
| `mods/StoryTest` | 5 | The story's events load, with more further in; the omens and the chorus; the reveal; the new sectors |
| `mods/CivilianSectorsTest` | 2 | The act 2 civilian sectors: at most one of each, one quest each and no vanilla ones, marked for the debug map; the quests' rewards are few enough to fit on the screen |
| `mods/StartEventsTest` | 3 | Every sector has its own start event, which only describes it, and the hazardous sectors take more fuel |
| `mods/FuelTest` | 1 | The fuel stations scale with the ship |
| `mods/ModTextTest` | 4 | The mod's data has no text written into it (see `tools/extract_mod_text.py`), every key it refers to has English, its own keys aren't vanilla's, and every language loads with every text |
| `mods/StoreSystemsTest` | 1 | Piloting, oxygen and doors aren't sold, and the engines cost 60 |
| `mods/RaceAugmentsTest` | 1 | The race augments are sold everywhere, rarely, and mostly in their race's sectors (hybrid sectors too) |

### Debugging and tools

26 tests: debug mode, the screenshot and video tools, finding the game,
and the UI kit.

| Class | Tests | What it checks |
|---|--:|---|
| `DebugStartTest` | 9 | Debug mode's start: everything maxed out and powered, within the system limit, with random weapons, drones and augments (or Zoltan shields filling them), picked when the ship's made, and no self-targeting bombs |
| `sys/FTLFinderTest` | 6 | Finding FTL's datafile: next to the game, from the game's directories or executable, recognising datafiles and rejecting other files |
| `devutil/ScreenshotDirectorTest` | 5 | The screenshot scenarios (and the ships' ones), their sizes and file names, and flipped frames |
| `sys/ScreenTooSmallTest` | 3 | The game refuses a screen that's too small, unless a window size is chosen |
| `ui/RemoveWidgetsTest` | 3 | Removing widgets from a box and a free container |

### The ship's systems

19 tests: the systems, and ships with several of a system.

| Class | Tests | What it checks |
|---|--:|---|
| `game/BackupBatteryTest` | 3 | Several batteries add up, including past the reactor limit, and work with the debug reactor |
| `systems/EngineEvasionTest` | 3 | Evasion as in vanilla, big ships needing two engines, fractional levels |
| `game/SystemSlotTest` | 2 | A second slot for a system is used, and empty rooms are preferred |
| `SystemLimitTest` | 2 | The number of systems a ship can have, by default and raised |
| `systems/OxygenTest` | 2 | Two oxygen systems refill at their average, and one at level 1 only keeps the air in |
| `SensorsWatchingTest` | 2 | Which sensors systems watch the enemy ships: the best ones, in order |
| `weapon/MultipleShieldsSystemsTest` | 2 | Several shields systems' layers stack, and hits take the most charged one |
| `weapon/MultipleDronesSystemsTest` | 3 | Each drones system has its own slots, drones don't move between them, and new ones fill them in order |

### Weapons

9 tests: firing, and ships with several weapons systems.

| Class | Tests | What it checks |
|---|--:|---|
| `weapon/MultipleWeaponsSystemsTest` | 3 | The hardpoints are split between weapons systems, which power their own, and weapons don't move between them |
| `weapon/AutofireTest` | 2 | Autofire keeps firing, and without it a weapon fires once |
| `weapon/WeaponSlotTest` | 1 | Weapons can skip slots |
| `weapon/WeaponsTest` | 1 | Weapon power management |
| `weapon/BeamTest` | 1 | A beam's start time |
| `projectile/CCDTest` | 1 | Continuous collision detection for fast projectiles |

### Environments

12 tests: the beacons' hazards, including the new nebulas and several
at once.

| Class | Tests | What it checks |
|---|--:|---|
| `environment/NebulaTest` | 7 | The nebula types (strange, thick, dark, mirage), dark nebulas cutting off drones (and hacking), big ships leaving a wake, nebula sectors |
| `environment/AntiShipBatteryTest` | 6 | An event's Anti-Ship Battery: who it fires at (the player, the enemy, both), whether it's a danger on the map, its shots, and that it's saved; the fleet's beacons have its battery, and that and their being taken are saved; its shots go through a Zoltan shield and breach |
| `environment/MixedEnvironmentTest` | 4 | Two, three or all four hazards at once survive saving, and are stronger |
| `systems/SensorsNebulaTest` | 1 | The sensors show they're blocked in a nebula |

### Drones and augments

26 tests.

| Class | Tests | What it checks |
|---|--:|---|
| `augments/AugmentEffectsTest` | 18 | What each augment does: Titanium System Casing (the system takes no damage, the hull does), Rock Plating (the other way round), Reverse Ion Field (on the super shield too), Crystal Vengeance (a shard at the enemy), FTL Recharge Booster (25% faster), FTL Jammer (the enemy's escape twice as slow), Mantis Pheromones (the crew walk 25% faster), Slug Repair Gel (breaches seal themselves), Engi Med-bot Dispersal (only while the medbay's powered), Stealth Weapons, Drone Recovery Arm, Repair Arm (15% less scrap, two hull), Adv. FTL Navigation and Distraction Buoys; the chance ones with a value of 1, so they always work; and weapons stunning the crew (the Stun Bomb's, and a stun chance); Radiation Shielding (radiation hurts no one aboard), Phantom Projector (more evasion against an enemy for the first 12 seconds of the fight with it) |
| `drones/RepairDroneTest` | 2 | The system repair drone goes to fires and hull breaches in rooms without a damaged system, and fixes them |
| `drones/IonIntruderTest` | 2 | The Ion Intruder boards, ionises the enemy's system with one strong discharge and not again until it's worn off, raising its wings once each; it is saved |
| `drones/ZoltanBoardingTest` | 2 | Boarding drones and Ion Intruders aren't launched while every enemy ship has a super shield up (no parts spent), and then go only to the ships without one |
| `drones/DoorBashingTest` | 4 | Behind an enemy's locked doors, a boarding drone and an Ion Intruder stop at the door and shoot it until it breaks, then go on to the system; the later enemies always have locked doors (level 3 at the end), unless they've no room for them |
| `drones/BoardingDroneSabotageTest` | 2 | A boarding drone breaks a system by shooting at it, never punching |
| `drones/ShieldDroneTest` | 7 | The shield drone adds a super shield point every charge, one row per drone, not recharging the Zoltan rows, nothing unpowered; drones deploy out of combat, and a defence drone in an asteroid field |
| `augments/ZoltanShieldTest` | 6 | Zoltan shields stack (up to a cap), losing one lowers the maximum, and selling them all removes the super shield; stores sell them more often later on; boarding two shielded ships in a fight gives one |
| `game/OverCapacityTest` | 1 | Every augment the ship has no room for waits in the over capacity box until the jump, and is kept in a saved game |

### Saving and loading data

20 tests: saved games, the achievements' progress, and reading the game's data.

| Class | Tests | What it checks |
|---|--:|---|
| `game/SaveLoadTest` | 7 | A whole game saved and loaded (without the UI): a fight with several ships, a beaten wingman or main enemy ship, no fight, saving again gives the same game, and optional attributes older saves don't have, and the out-of-fuel distress beacon staying on |
| `game/GameRecordTest` | 4 | A finished game's score (by its stats, the difficulty and a win), its record saved and loaded, the profile's top games (the best 20, by score) saved with it, and the stats saved with the game |
| `game/AchievementTrackerTest` | 11 | The tracked achievements: goals parsed (a kind's default target, an unknown kind left untracked); a count or a best unlocks one once reached, at the game's difficulty; the win unlocks the win's achievements, and a loss nothing; event values at least (or at most) the target; the progress saved with the game (and none in an older save); the best progress kept in the profile and saved with it; the target in the description; the artillery's hull damage to the enemy counted (not other weapons', nor on the player); surrenders accepted, and a win with only humans and no hacking or mind control; shots dodged, cloaks one straight after another, and the sectors reached without shields |
| `game/PeaceMissTest` | 1 | An enemy's shots still on their way miss the player once it's made peace (or surrendered), but not those without a known shooter, nor the player's own |
| `bxml/BXMLTest` | 2 | Reading the binary XML of the game's data (all of it, and the Kestrel's) |
| `BrokenBlueprintTest` | 1 | A blueprint that can't be read is skipped, rather than stopping the game |

### Crew

18 tests: living crew fighting aboard ships, boarding, and the crew list.

| Class | Tests | What it checks |
|---|--:|---|
| `crew/CrewCombatTest` | 6 | Fist fights end with one dead; boarders are shot across a room; stunned crew don't fight back, and stay stunned in a saved game; the crew list keeps the order they joined in; crew saved outside the rooms are put back on loading |
| `crew/BoardersTest` | 6 | Boarders break down a locked door to get through; the doors shut, and can't be worked, with the doors system destroyed; they can't be worked either, but stay as they were, with it ionised to no power; boarders stop sabotaging a ship that's beaten; the teleporter only brings home its own crew (not the enemy's, nor anyone else's boarders); there's no boarding a beaten ship |
| `crew/CrewNamePresetTest` | 3 | The crew name presets, the game's own names by default |
| `crew/LockdownTest` | 10 | A Crystal's lockdown seals its room's doors (shut, can't be worked or broken down) until it wears off, and the doors are left as they were; crew sent in or out (from the far side of the ship too) shoot at the door in vain, and go through once it's lifted; it recharges, and a jump recharges it; it's saved (a ready Crystal's too); the Lockdown Bomb locks the room it hits down; the enemy's Crystals lock a fight down, and the player's wait to be told |
| `crew/CrewLimitTest` | 2 | The crew limit, by default and raised |
| `crew/SlugTelepathyTest` | 1 | Slugs see into the rooms next to them |
| `systems/HackCloakTest` | 3 | A hacking pulse on a cloaked ship's cloaking (the main enemy's or a wingman's) ends its cloak; a probe held off by a cloak shows where it's going |
| `systems/MindControlVisionTest` | 4 | Mind control only reaches the crew a ship can see: through its sensors, or anywhere with the Lifeform Scanner or a Slug, for the player and enemies alike |
| `systems/ClonebayBoardersTest` | 3 | The player's boarders aboard an enemy ship that's destroyed or gets away die with it and are cloned; without a clonebay they're lost |
| `systems/PowerRestoreTest` | 4 | A system gets its power back once it's repaired or the ion wears off, as far as the reactor allows, even at its starting level; the shields keep whole layers; weapons turn back on |
| `ai/TestFriendlyCrewAI` | 1 | Hurt crew run to the medbay |

### Stores

5 tests (and two of the mod's, above).

| Class | Tests | What it checks |
|---|--:|---|
| `game/StoreProfileTest` | 2 | The more dangerous the sector, the fewer stores, with less in them but rarer |
| `game/StoreSizeTest` | 2 | The sections are full, and only the systems the ship can buy are sold |
| `game/StoreRoomTest` | 1 | A drone's only sold with a drone slot or cargo free for it, whatever weapon slots are free |

## What isn't tested

- **The UI:** `PlayerShipUI`, `HostileShipUI`, `ShipEquipmentPanel`,
  `ShipWindow`, `StoreWindow`, the windows and the dialogues can't be
  created in a test, as they draw with OpenGL (an attempt crashes the test
  run with "No context is current"). So the over capacity boxes' drag and
  drop, the crew selection, the event window's layout and so on are only
  checked by playing. Moving layout and decisions out of the drawing code
  would let them be tested.
- **Some of living crew's fights:** mind control, hacking a teleporter (and
  the Hacking Stun), and a crewmember walking out of the rooms while
  moving (the case that once stopped the game; loading a save with one
  outside them is tested) aren't tested.
- **The automatic playtest** (`devutil/AutoplayDirector.kt`), and the
  video and trailer tools, only run in the game.
- **A few augments:** the Explosive Replicator (it needs a missile weapon
  firing), the Hacking Stun, the Drone Reactor Booster and the Lifeform
  Scanner (which only changes what's drawn) are only checked by playing,
  as are the systems' new levels in a fight.
- **The sector map's saving** (`GameMap.saveToXML`) is only covered as part
  of a whole saved game.
- **Older saves:** `SaveLoadTest` checks a save made and loaded by the
  same version, and the optional attributes; there's no saved game from
  an older version to load.
