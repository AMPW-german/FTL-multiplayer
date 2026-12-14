# LAN Co-op Map Scanning Plan

## Goal

Make the co-op navigation map match single-player scanning, with fleet-shared vision: a Long Range Scanner installed on any surviving player hull gives every captain the scanner map effect, and `<reveal_map/>` scouting visibly reveals the sector for every captain.

## Decisions

- The server remains authoritative for scan visibility. It computes the same basic/advanced scan state as single-player and sends the resulting per-beacon visibility plus the semantic beacon facts needed for presentation.
- Long Range Scanners and Chorus-piercing vision are fleet-shared when present on any surviving player hull, including a disconnected captain's hull while that hull remains in the fleet. Destroyed or removed hulls do not contribute.
- Wire compatibility with older co-op builds is not required. Bump `COOP_PROTOCOL_VERSION` for the snapshot schema change.
- Single-player behavior remains unchanged; share the scan calculation where practical rather than copying it.
- Multiplayer uses only stock beacon dangers: at most one event-authored hazard per beacon, namely a nebula or ion storm (a nebula variant), nearby sun, asteroid field, pulsar, or ASB. XFTL's radiation, mirage and dark nebulas and stacked hazard combinations are impossible, so the co-op wire and map UI do not need special cases for them.

## Implementation steps

- [x] Extract the single-player beacon scan calculation into a reusable model/helper and use it from `JumpWindow`.
- [x] Extend `CampaignMapBeacon` with authoritative scan visibility, ship/hazard display state, hazard/ASB/distress/repair/base facts, environment types, Chorus state, and will-be-overtaken state. Update encoding, decoding, protocol version, and round-trip coverage.
- [x] Populate those fields in `HeadlessBattleRuntime` using fleet-shared scanner/Chorus vision and the existing reveal-map state.
- [x] Update the co-op navigation map renderer and tooltip to use the authoritative scan state, including ship and hazard icons, distress/repair/store labels, stock environment descriptions, ASB lines, and overtake flashing where required by scan visibility.
- [x] Add focused tests proving scanner vision is shared across hulls and a reveal-map event visibly scans all beacons in snapshots.
- [x] Run focused co-op tests, then the broader relevant test suite if practical.

## Verification

- `.\gradlew.bat test --tests "xyz.znix.xftl.coop.protocol.CoopFrameCodecTest" --tests "xyz.znix.xftl.coop.server.CoopMapScanningTest"`
- Focused existing campaign snapshot coverage in `HeadlessGameContentTest` if affected.
