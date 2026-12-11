# LAN Co-op Crew Movement and Shared Vision Plan

## Goal

Make multiplayer crew movement and enemy-ship visibility behave like the shared-fleet co-op design: crew can be ordered between rooms on allied and enemy ships, movement destination markers are visible and update immediately while paused, enemy interiors appear when fleet members can legally see them, and sensor/Slug/lifeform-scanner information is shared across the fleet.

## Decisions

- The server remains authoritative. Clients send intent and render authoritative snapshots; they do not simulate sensor assignment or visibility locally.
- While tactical pause is active, `MOVE_CREW` changes the authoritative destination immediately and broadcasts a fresh snapshot. Crew still do not walk until the simulation resumes. This intentionally changes the current rule that movement orders are only queued while paused.
- Shared crew control follows `ftl-lan-coop.md`: a captain may order their own crew anywhere, and may also order friendly fleet guests physically aboard that captain's own ship. A third captain cannot order that guest. Mind-controlled crew cannot receive ordinary friendly movement orders.
- Movement destination markers are shown for controllable fleet-owned crew on allied ships and enemy ships whenever the projection knows the destination, including while paused. Markers are not hidden merely because the destination room itself is not currently visible, matching the existing boarder-marker behavior.
- Fleet-shared sensors affect every sensor-dependent enemy display: room interiors at effective sensor power 2, enemy weapon charge at 3, and enemy power levels at 4.
- Sensor assignment is best-first coverage. Gather all sensor systems on surviving fleet ships in deterministic seat/system order; score them by effective power after damage, ion, manning, hacking, nebula, and Deep-Field Sensors rules, with blocked sensors scoring zero. Sort by descending score with deterministic ties. Assign the best unused sensor to each watched enemy in stable left-to-right encounter order before any overlaps. Extra sensors may overlap, especially when fewer enemies remain; they cannot stack, so the ship's reported power is the maximum assigned effective power.
- Watched enemy ships are active hostile ships first, followed by non-hostile opponent ships that still have fleet-owned boarders aboard, mirroring the vanilla surrendered-ship behavior.
- Shared lifeform-position detection comes from a Lifeform Scanner on a surviving fleet hull or from a living, non-mind-controlled Slug owned by any fleet ship, wherever that Slug is currently aboard. If any fleet ship qualifies, every client can see living crew positions on enemy ships.
- Wire compatibility with older co-op builds is not required. Bump `COOP_PROTOCOL_VERSION` for the snapshot schema change. Single-player simulation, saves, and desktop behavior must remain unchanged outside co-op-only hooks.

## Implementation steps

- [ ] **Server movement authority.** In `src/main/java/xyz/znix/xftl/coop/server/HeadlessBattleRuntime.kt`, update `moveCrew` so the destination only has to be on the crew member's current ship and that ship must still be present in the encounter. Remove the player-seat-ship restriction that blocks enemy-room movement. Enforce the shared-control permission rule and reject mind-controlled crew. Add focused runtime tests proving: a boarder can move between enemy rooms; both owner and receiving captain can move a guest aboard the receiving ship; an unrelated captain cannot; illegal cross-ship and stale-ship destinations fail.

- [ ] **Paused movement application.** In `src/main/java/xyz/znix/xftl/coop/server/CoopServer.kt`, treat `MOVE_CREW` as an immediate held-state order like targeting and power orders, so accepted paused moves update the authoritative target and trigger a snapshot broadcast without advancing walking. Update paused-order tests: use a still-queued order kind for queue/cancel coverage, and add coverage that paused movement is accepted immediately and appears in the broadcast snapshot while crew position remains frozen.

- [ ] **Client movement command routing.** In `src/main/java/xyz/znix/xftl/coop/client/CoopBattleState.kt`, make right-click room hit-testing recognize the focused primary ship, hostile ship windows at their actual positions, and small allied panels through the same inverse transform used for rendering. For each selected crew member, send `MOVE_CREW` only when the member is on the clicked ship and the local captain has command rights under the shared-control rule. Never fall through to the single-player local mutation path for a co-op room click. Reuse the existing room/entity-ID mapping; do not add client-side prediction because the server now broadcasts the authoritative target immediately.

- [ ] **Shared-control crew selection.** In `src/main/java/xyz/znix/xftl/game/InGameState.java`, include friendly fleet guests physically aboard the local projection ship in `playerCrew` so the receiving captain can select them. Keep ownership unchanged and do not include enemy intruders. Add or update projection/crew-list tests, including the existing remote-allied crew coverage.

- [ ] **Movement marker rendering.** In `src/main/java/xyz/znix/xftl/layout/Room.kt`, treat co-op fleet-member ships like the player ship for reserved crew-slot destination rendering. Keep enemy-ship boarder markers using the existing intruder-slot path. Add focused coverage where practical and manually verify allied-ship and paused markers with `runMultiplayerDev`.

- [ ] **Visibility protocol.** In `src/main/java/xyz/znix/xftl/coop/protocol/CoopProtocol.kt`, bump `COOP_PROTOCOL_VERSION` and add narrowly scoped snapshot fields: per-room `visible`; per-ship `sensorPower` (the fleet sensor power observing that ship); and per-ship `lifeformScanned`. Update encoding, decoding, server snapshot conversion, and `CoopFrameCodecTest` round-trip data.

- [ ] **Server fleet vision.** In `src/main/java/xyz/znix/xftl/Ship.kt` and `src/main/java/xyz/znix/xftl/layout/Room.kt`, add a nullable co-op fleet sensor-power hook that is null in single-player. When non-null, room sensor vision uses that authoritative power instead of the single-player `game.player.sensorsFor` assignment; all non-sensor vision sources remain the existing stock room logic. In `HeadlessBattleRuntime.kt`, compute and install fleet sensor assignments before simulation ticks using the best-first coverage rule above, including zero power for unwatched opponent ships so stale single-player sensor logic cannot leak into co-op. Snapshot allied rooms as visible and hostile rooms from authoritative room vision plus the current sensor assignment. Compute fleet-wide lifeform detection from scanners and Slugs and publish it in snapshots.

- [ ] **Client vision projection.** In `CoopBattleState.kt`, remove the incorrect client-side `bestSensors` reconstruction and apply per-room authoritative `visible` values. Store authoritative `sensorPower` and `lifeformScanned` on projection ships through narrow co-op override hooks in `Ship.kt`. In `src/main/java/xyz/znix/xftl/game/HostileShipUI.kt` and `src/main/java/xyz/znix/xftl/systems/Weapons.kt`, use authoritative co-op sensor power for enemy power-level and weapon-charge displays when present, falling back to the current single-player path only when the hook is null.

- [ ] **Focused tests.** Add or update tests covering: enemy-boarder movement; shared guest-control permissions; paused immediate target snapshots; protocol round-trip; sensor distribution across multiple enemies and reassignment/overlap when fewer enemies remain; sensor power thresholds 2/3/4; room visibility from fleet boarders; fleet-shared Slug/scanner lifeform detection; and allied-room visibility. Keep tests narrowly scoped and do not weaken or suppress the known baseline failures.

- [ ] **Verification.** Run focused Gradle tests first, then `.\gradlew.bat test`. If the known `ConsoleCommandTableTest` and `StoryTest` baseline failures remain the only failures, report them as baseline rather than changing them. Run `.\gradlew.bat build` or explain the baseline blocker. Smoke-test with `.\gradlew.bat runMultiplayerDev` where practical: move boarders between enemy rooms, order crew on allied ships, pause and retarget movement, verify markers/interiors, and check sensor sharing with multiple enemies.

## Risks and constraints

- Immediate paused `MOVE_CREW` is a deliberate co-op behavior change approved for this task; other order kinds remain queued while paused.
- Sensor assignment is recomputed from current authoritative state, so damaged, hacked, ionised, unmanned, or nebula-blocked sensors can lose coverage dynamically.
- Client-side reconstruction of hacking, bombs, boarders, adjacent Slugs, and sensor state would duplicate substantial game logic and is explicitly rejected in favor of server-computed room visibility.
- The existing full-suite baseline failures must not be hidden or weakened; report them separately if they persist.
