# Difficulty

The three difficulties: vanilla's Easy, Normal and Hard. New games offer
them in the hangar. Every value is a property of `Difficulty`
(`game/Difficulty.kt`), so the rest of the game asks the difficulty rather
than checking which one it is. Where Hard inherits vanilla behaviour shared
with easier difficulties, the code asks `Difficulty.atLeast(HARD)`.

The difficulty's saved by its name, in the game, the profile's unlocks and
the statistics.

## The effects

| | Easy | Normal | Hard | Where |
|-|-|-|-|-|
| Enemy ships' sector (`sectorOffset`) | -1 | 0 | 0 | `ShipGenerator.buildShip` (`effectiveSector`) |
| Scrap rewards' sector (`rewardSectorOffset`) | +1 | 0 | -1 | `LootDropGenerator` |
| Starting scrap, per ship size (`startingScrapPerSize`) | 30 | 10 | 10 | `Ship.startingScrap` |
| Enemies' optional system chance in the first sector, +10% a sector (`optionalSystemBaseChance`) | 10% | 20% | 30% | `ShipGenerator.buildShip` |
| Enemies' extra general power (`extraGeneralPower`) | 0 | 0 | +1 | `ShipGenerator.buildShip` |
| An optional (non-offensive) system's power cost (`cheapOptionalSystems`) | 2 | 2 | 1 | `ShipGenerator.buildShip` |
| Most random extra bars on an enemy's system (`systemPowerOffsetMax`) | 1 (0 in the first sector) | 2 | 2 | `ShipGenerator.pickSystemPowerLimit` |
| Zoltan shields on the first sector's enemies | removed | kept | kept | `ShipGenerator.buildShip` |
| Attacks to break a level 2/3/4 door (`doorHealths`) | 12/16/20 | 8/12/18 | 6/10/15 | `Door.maxHealth` |
| The map's sector: hazards at once, early boarders (`mapSectorOffset`) | -1 | 0 | +1 | `GameMap.effectiveSectorNumber` |
| Bigger enemies' boarders' sector (`boardingSectorOffset`) | -1 | 0 | +1 | `ShipScaling.boardingMultiplier` |
| The last stand's exit, in vanilla columns | 2-3 | 2-3 | 3-4 | `Sector` (`exitRange`) |
| The fleet's event at an overtaken exit | `FLEET_EASY_BEACON` | `_DLC` | `_DLC` | `InGameState` (the jump's events) |
| Crew AI: shields manned before engines | no | no | yes | `FriendlyCrewAI` (`ManningTask`) |
| Score multiplier (`scoreMultiplier`) | 0.5 | 1 | 1.5 | `GameRecord.score` |
| Counts for `winHard` (Against All Odds) | no | no | yes | `AchievementTracker.gameOver` |
| Name (`startButtonKey`) | `easy_button` | `normal_button` | `hard_button` | `StartGameButton`, `PauseWindow`, `StatisticsWindow` |
| Achievement unlocked on it (`achievementUnlockKey`) | `ach_easy` | `ach_normal` | `ach_hard` | `PauseWindow`, `AchievementsWindow` |
