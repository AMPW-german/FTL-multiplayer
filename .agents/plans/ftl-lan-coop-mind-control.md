# Co-op mind control

- [x] Route room picks from `CoopBattleState` to the server using the system and room IDs. Validate that the system belongs to the sending seat and the room belongs to its ship or a hostile ship.
- [x] Store the order on the server immediately, even while paused. Let `MindControl.update` execute it on an unpaused tick once the target is uncloaked, using existing targeting rules.
- [x] Project the pending room through battle snapshots and preview it locally on click. Reuse the existing marker on the player's hull and in enemy windows. Bump the co-op protocol version for the new command and snapshot field; leave saves and single-player behavior unchanged.
- [x] Verify protocol round trip, immediate acceptance during pause, seat validation, and deferred activation with Gradle tests.
- [ ] In a two-client smoke test, visually verify marker placement and removal as play resumes or the cloak expires.
