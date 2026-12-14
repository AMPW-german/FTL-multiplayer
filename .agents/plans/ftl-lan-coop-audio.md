# LAN Co-op Audio Plan

## Goal

Make multiplayer audio match single-player for the local captain's ship while keeping other players' ships unobtrusive:

- The local ship uses the same sound effects, looped sounds, volumes, and combat/explore music behavior as single-player.
- Weapon/exterior sounds originating from other players' ships play at 50% volume.
- Internal ship sounds from other players' ships are not played at all. Examples include fires, hurt/low-health crew, doors, crew brawling/extinguishing, medbay/clonebay/oxygen sounds, and crew lasers. This suppression applies only to other player-controlled allied hulls, not to enemy ships.
- Music is synchronized by track title across clients. Playback position does not need to be synchronized.
- Enemy ships preserve single-player visibility/audibility behavior as closely as the replicated presentation state allows.

## Direction from the design review

Ship sounds must be produced on the client from local input/presentation events and received authoritative state changes: door opening, weapons firing, fires starting/stopping, projectile impacts, system transitions, crew state, and similar events.

The server is **not** an audio-event authority and must not grow a sound-cue recording/rebroadcast system. Its audio-related responsibility is essentially limited to music synchronization state. Combat sound playback remains a client presentation concern.

## Decisions

- Implement a client-side co-op audio director/mixer. It observes local UI/presentation hooks and diffs authoritative snapshots/projection state; it does not simulate gameplay outcomes.
- Do not send sound-effect cue messages on the wire.
- Prefer the combat state already present in `BattleSnapshot`: weapon states, projectiles, beams, room fire/breach cells, door states, crew actions/health, system states, floating animations, damage text, drones, environment state, and ship ownership.
- If a sound cannot be inferred accurately because neutral combat/presentation data is missing, add the smallest stable combat-state field needed (for example weapon/source identity on a projectile) rather than adding audio commands. Any such wire change bumps `COOP_PROTOCOL_VERSION`.
- Protocol compatibility with older co-op versions is not required. Mismatched peers already fail the handshake.
- Do not change the desktop save format, checkpoint format, or single-player behavior. Core hooks must default to unchanged single-player behavior.
- Do not decode audio media on the server. Clients resolve all sound and music IDs against their local FTL data.
- Other-player weapon/exterior attenuation is a fixed linear scale of `0.5f`, applied in addition to the normal sound-spec and user volume.

## Current problem

`CoopBattleState` builds its scene with `InGameState.forMainMenu`, so sector music is never started. It also never calls `RealSoundManager.updateMusic`, `setCombatMusic`, or `updateLoopedSounds`. One-shot sounds directly triggered by client UI code can still play, which explains the current partial-audio behavior.

The server uses `SilentSoundManager`. That can remain unchanged: this plan does not record or rebroadcast server-side sound playback.

## Client audio architecture

Add a focused `CoopAudioDirector` under `coop/client/`, owned and updated by `CoopBattleState`.

It receives three kinds of input:

1. **Local input/UI events** already produced by the client: hover/click sounds, power changes, autofire, upgrade/shop sounds, pause/menu interactions, and local weapon targeting feedback. These mostly already work and must not be duplicated by snapshot inference.
2. **Projection lifecycle/state events** observed while syncing or updating `ProjectionShip` objects: weapon firing animation crossings, beam activation, door transitions, projectile disappearance/impact, system activation, crew low-health transitions, clone/teleport/lockdown transitions, and environment warnings.
3. **Continuous replicated state** evaluated every frame: fire counts, breaches/air leaks, crew fighting/extinguishing, medbay/clonebay state, hacking pulses, and similar looped-sound sources.

For each projected ship, derive an audio role from the snapshot and local seat:

- `LOCAL_PLAYER`: the ship whose `ownerSeatId` equals the local session seat. Full volume; internal sounds enabled.
- `OTHER_PLAYER`: another allied ship with a different owning player seat. Internal sounds disabled; weapon/exterior shooting sounds scaled to `0.5f`.
- `ENEMY_OR_NEUTRAL`: non-player-controlled hostile or neutral ships. Preserve single-player-like exterior behavior and existing visibility-sensitive interior behavior.
- `GLOBAL`: environment-wide events not attributable to one ship.

Keep this policy in one tested place rather than scattering volume/filtering conditions through projection classes.

## Event inference mapping

Implement inference in small, testable mappers rather than one monolithic snapshot diff.

### Weapons and impacts

- Projectile weapon firing: use replicated `SnapshotWeapon.firing`/`firingProgress` and the projection weapon's animation clock. Emit the weapon blueprint's launch sound when the visual firing animation crosses its fire frame, not merely when the boolean first changes. This covers repeated shots as accurately as the existing firing-animation projection allows.
- Beam firing: use `SnapshotBeam` appearance and pre-fire/fire/contact transitions with its `blueprintId`.
- Projectile impacts: correlate projectile disappearance with nearby/current-ship shield flashes, hull/system damage, explosion floating animations, and `text_miss` damage text. Prefer weapon-specific hit/shield/miss sounds when the weapon can be identified confidently; otherwise use the corresponding vanilla generic hit/miss sound.
- Simultaneous impacts are inherently ambiguous at snapshot rate. Correlate by ship, time, position, projectile visual type, and target location; never fabricate damage outcomes. If correlation is ambiguous, choose the least specific exterior impact sound rather than inventing a weapon-specific one.
- Drone-launched weapons use drone blueprint/charge/projectile state where available.

### Doors and internal ship state

- Door open/close: hook the client-side door animation/render state. Enable it only for `LOCAL_PLAYER`; other player hulls must not inherit sound merely because they use player-ship blueprints.
- Fires: derive loop contribution count from replicated room fire cells. Fires on `LOCAL_PLAYER` contribute normally; fires on `OTHER_PLAYER` are silent.
- Air leaks: derive from replicated breaches/open airlock doors and room oxygen, matching the conditions in `OxygenTransfer` as closely as possible.
- Crew brawling/extinguishing: derive from replicated crew actions/animation state such as `FIGHTING`, `FIRE_FIGHTING`, punching, and shared hostile cells.
- Low-health crew: detect health crossing the existing low-health threshold for crew whose owner is the local ship. Other owners are silent. Preserve the existing local level-up sound logic.
- Medbay/clonebay: infer healing/clone-broken loops from system power, crew location/health, cloning queue, progress, and dying progress already replicated.
- Lockdown/teleport/crew lasers: infer from replicated lockdown timers, teleporting crew animation/action transitions, and combat animation state where possible. Mark any case that cannot be made reliable as a follow-up rather than playing frequent false positives.

### Ship systems and environment

- Infer shield up/down, cloak/decloak, mind-control start/end, hacking launch/land/start/loop, teleporter use, drone launch/explosion, engine on/off, and FTL jump-away from replicated system/ship/drone state transitions.
- Infer asteroid/ASB impacts and pulsar/solar warning or pulse sounds from replicated environment timers and projectile/visual state. Treat them as exterior/global unless they clearly belong to the local hull.
- Keep store, upgrade, power, hover, and other direct UI sounds local-only. Do not echo another player's shop or UI interactions.

This is an inference system, so exact random sound variants and sub-snapshot timing cannot always be identical to a local simulation. The implementation should prioritize correct category, ownership, timing approximate to the visual event, and avoidance of duplicates/false positives over perfect parity in obscure simultaneous-event cases.

## Playback policy

For each inferred sound:

1. Determine the originating ship and its audio role.
2. If the sound is internal and the role is `OTHER_PLAYER`, discard it.
3. If the sound is weapon/exterior shooting audio and the role is `OTHER_PLAYER`, play it with volume multiplied by `0.5f`.
4. Otherwise play it normally, subject to existing visibility rules and the user's sound volume.
5. Never double-play an event already produced by a local UI action.

The initial internal-sound set should cover at least: `fire`, `airLeak`, `healing`, `extinguish`, `brawling`, `lowCrewHealth`, `doorOpen`, `doorClose`, `crewLaser1`-`crewLaser3`, `cloneArrive`, and `cloneBroken`. Audit all IDs in `data/sounds.xml` during implementation and explicitly classify them as internal, weapon/exterior, system/exterior, UI-only, or global.

For volume scaling, setting `SoundInstance.volume` immediately after `play()` may be sufficient. Verify whether this prevents a full-volume first frame. If it does not, add a small volume-aware playback API to `FTLSound`/`RealSoundManager` rather than exposing OpenAL details to co-op code.

## Looped audio mixing

Use the existing `LoopHandle`/`RealSoundManager` aggregation where possible:

- Each frame, the audio director contributes loop counts inferred from current projection state.
- `RealSoundManager.updateLoopedSounds` is called with the co-op tactical/presentation pause state so loops pause and fade correctly.
- Loop contributions for other player ships are filtered before contribution, so internal loops never become audible.
- Enemy loop behavior follows the same player-only/visibility semantics as single-player as closely as projection state permits.

If the existing `LoopHandle` count-only API cannot represent a required attenuation case without changing single-player behavior, keep the co-op mixing logic in the audio director and make the smallest sound-manager extension needed. Do not refactor the sound system broadly.

## Music title synchronization

The server's audio responsibility is limited to providing authoritative music timing/state. Extend the battle snapshot with:

- whether the server currently considers the fleet in danger, matching `InGameState.isInDanger` as closely as possible;
- the tick at which the current sector's soundtrack playlist started.

`CampaignMapSnapshot.sectorType` already identifies the sector type. On the client:

1. Resolve the sector type through the local `GameMap` and its soundtrack titles.
2. Convert `(snapshot.tick - playlistStartTick) / 60` into playlist elapsed time.
3. Use cached local OGG duration metadata for the explore versions of the sector tracks to determine which track title should be active. Do not decode or stream audio on the server.
4. If the computed title differs from `RealSoundManager.currentMusic`, switch to that title from its beginning. This synchronizes title, not playback position.
5. Apply combat/explore switching locally from the authoritative danger flag using the existing `setCombatMusic` crossfade behavior.
6. Update music streaming and user volume every frame while `CoopBattleState` is active; stop or hand off music when leaving the state, matching main-menu behavior.

If a checkpoint restore does not preserve the original sector-start tick, restarting the sector playlist from its first title is acceptable for this implementation; do not change checkpoint format for music.

## Implementation steps

- [ ] Add the co-op audio runtime in `coop/client/CoopBattleState.kt`: call `updateLoopedSounds`, `setCombatMusic`, `updateMusic`, and apply profile sound/music volumes every frame. Verify music starts in a co-op session and single-player behavior is unchanged.
- [ ] Add server music timing state in `coop/server/HeadlessBattleRuntime.kt`, carry it through the internal snapshot, `coop/protocol/CoopProtocol.kt`, and client session. Include the authoritative danger flag. Bump `COOP_PROTOCOL_VERSION`. Verify with codec round-trip tests.
- [ ] Implement client title-synced music selection, including cached local OGG duration lookup and sector-change handling. Keep this logic pure/injectable enough to unit-test without opening OpenAL.
- [ ] Create `CoopAudioDirector` and the ship-audio role/policy model. Add tests for local/other-player/enemy classification, internal suppression, 50% weapon attenuation, and duplicate prevention.
- [ ] Implement weapon-fire inference from projection firing animation state and beam state transitions. Verify against single-fire, multi-shot, chain/charge, artillery, and drone-launched cases as far as current snapshot data supports them.
- [ ] Implement projectile-impact inference using disappearance plus shield/hull/explosion/miss correlation. Add neutral combat metadata only where accurate inference is impossible; bump the protocol version if wire state changes.
- [ ] Implement local-only door sounds and replicated-state inference for fires, breaches/air leaks, brawling/extinguishing, low-health crew, medbay/clonebay, lockdowns, teleporters, shields, cloak, mind control, hacking, drones, engines, jump-away, and environment events.
- [ ] Implement continuous loop mixing and pause/fade behavior through the existing `RealSoundManager` loop aggregation.
- [ ] Audit all sound IDs and call sites in `data/sounds.xml`, `weapons/`, `systems/`, `crew/`, `layout/`, `environment/`, and `game/` to classify coverage and avoid double-playing local UI sounds.
- [ ] Add focused tests for snapshot-event inference, loop contribution calculation, codec round trips/bounds, music title calculation, volume policy, and stale encounter handling.
- [ ] Run `.\gradlew.bat test` and `.\gradlew.bat build`. Do not weaken or skip failing checks; report unrelated baseline failures separately.
- [ ] Run `.\gradlew.bat runMultiplayerDev` and manually verify with two clients: sector music starts and uses the same title, combat/explore variants switch, local fire/low-health/door/system sounds are audible, allied ship fire/low-health/internal sounds are silent, allied weapon fire and impacts are perceptibly quieter, and enemy combat sounds remain audible.

## Acceptance criteria

- Both clients in a multiplayer dev session hear music. After sector changes and reconnects they converge on the same track title, though playback positions may differ.
- The local ship is acoustically close to single-player for normal combat, damage, crew, systems, doors, environment, and UI interactions.
- Another player ship's fires, low-health crew, doors, and other internal sounds produce no audible output on the local client.
- Another player ship's weapon launch/hit/miss exterior sounds play at half the local equivalent's volume.
- Enemy weapon and impact sounds remain audible; visibility-sensitive interior enemy behavior is not broadened beyond what the fleet could perceive.
- No dedicated sound-effect cue messages or server-side audio playback recording exist.
- Single-player tests and manual behavior remain unchanged.
- No retail audio or media data is sent over the network; only compact authoritative combat/music state is transmitted.

## Risks and constraints

- Snapshot-rate inference cannot perfectly reproduce every sub-tick event. Multi-shot weapons, simultaneous impacts, and projectile intersections are the highest-risk cases.
- Some stock sounds are render-side rather than simulation-side. Doors are the known case; use narrow client hooks rather than fabricating server events.
- Impact correlation must avoid false positives when multiple projectiles finish in the same snapshot interval. Generic fallback sounds are preferable to incorrect weapon-specific sounds.
- Track-duration probing must be cached and limited to the active playlist to avoid frame hitches when entering a sector.
- The internal/exterior sound classification is a policy boundary and must be explicit and tested. Unknown allied-ship sounds should not silently disappear without a deliberate classification.
