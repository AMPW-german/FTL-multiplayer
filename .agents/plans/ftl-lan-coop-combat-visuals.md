# LAN Co-op Combat Visual Parity Plan

## Goal

Make LAN co-op battles visually feature-equivalent to single-player for combat-relevant transient state: weapon projectiles, beams, drones, explosions, fires, breaches, weapon firing animations, and damage numbers. The server remains authoritative; clients render and locally interpolate projection state between authoritative battle snapshots.

## Decisions

- Use server path + correction: snapshots carry positions, velocities/targets, animation clocks, and stable entity IDs. Clients locally extrapolate/interpolate between snapshots, matching the existing crew projection model.
- Protocol compatibility is not required. Change the wire format freely and bump `COOP_PROTOCOL_VERSION` for every incompatible wire-format revision.
- Do not duplicate gameplay outcomes on clients. Client-side objects are visual projections only; hit resolution, damage, deaths, drone loss, and fires remain server-authoritative.
- Keep changes co-op-scoped. Single-player simulation and save-game formats must not change.

## Assumptions

- Full parity means all stock environmental hazards as well as ship weapons: lasers, missiles, flak, bombs, asteroids, ASB shots, hacking probes, drone beams, and defence-drone interceptor shots.
- Interior drones must be represented as visible moving pawns, but they do not need independent combat decisions on the client.
- Perfect frame-for-frame equality is not required; visually correct motion/effects with server correction is the target.
- Snapshot size pressure is real, so lists are bounded and absent/unchanged entities are incrementally removed rather than emitted as events forever.

## Implementation steps

1. Extend the protocol to v17 with bounded per-ship combat visual collections:
   projectiles, beams, external drones, floating animations, damage numbers, and room fire/breach masks. Verify with protocol codec tests.
2. Add narrowly scoped co-op projection/visual hooks to the core visual classes where private state is required (for example projectile animation clocks and drone flight-controller state). Verify by compiling the game.
3. Extract authoritative server state in `HeadlessBattleRuntime` using stable entity IDs and send it in `BattleSnapshot`. Verify or extend server snapshot tests.
4. Build client-side projection objects in `CoopBattleState`:
   - reconcile by stable ID;
   - interpolate/extrapolate movement between snapshots;
   - render animation frames from synchronized animation clocks;
   - remove entities absent from authoritative snapshots.
   Verify with unit tests around reconciliation/projection state where practical.
5. Sync room fire/breach occupancy without triggering client-side spread/damage logic. Verify with focused tests and compile.
6. Run `gradlew test` and at least a compile/dev harness smoke check. Report any baseline failures separately rather than weakening checks.

## Explicit risks

- Beam rendering is structurally different from projectile rendering and may require either projection `BeamInstance` objects or a co-op-only beam visual renderer.
- Interior drones overlap the existing crew projection path but have different lifecycle and rendering behavior.
- Exact stock animation behavior is distributed across weapon/projectile subclasses; a generic visual projection must not lose special cases such as asteroid spin, flak spin/blast, bomb fall animation, hacking probes, and beam contact effects.

## Status: implemented and verified

All six implementation steps are complete. Verification results:

- `./gradlew test`: 577 tests, all co-op tests pass (80 tests across 11 co-op test classes, 0 failures), including the protocol codec round-trip, server snapshot tests (`runtimeSnapshotPublishesBattleVisualState`), and client projection tests.
- `./gradlew runMultiplayerDev` smoke check: server and two game instances start cleanly; server listens on 127.0.0.1:3035, no startup exceptions.
- Two pre-existing failures are unrelated to this work: `StoryTest.testSilentCapital` (missing `img/stars/xftl_capital_*.png` art assets in this checkout, deterministic) and `ConsoleCommandTableTest` (flaky in the full-suite context; passes standalone and the generated table is byte-identical to the committed one).
- Remaining manual step: interactive in-game playtest of a co-op battle (lasers, missiles, drones orbiting, beams, explosions, fires, damage numbers) — requires a human at the machine.
