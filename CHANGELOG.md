# Changelog

## 2026-12-20: version 0.1.2 — Headless co-op server update

### Changes

- Default the headless co-op server to listen on all network interfaces and
  always use Advanced Edition. Use `--bind` to restrict it to a specific
  address.

## 2026-12-19: version 0.1.1 — Co-op reliability update

### Changes

- Improve reconnect and checkpoint handling so started sessions remain
  recoverable and saves capture completed navigation.
- Add co-op crew dismissal and improve synchronization of crew, pause and
  resource state across clients.

## 2026-12-19: version 0.1.0 — First multiplayer release

The first early-access release of FTL Multiplayer, built on XFTL and each
player's own compatible stock `ftl.dat`.

### Changes

- **Play together over a trusted LAN or VPN:** create a fleet lobby, invite up
  to two other captains, choose stock ships, and play through the shared FTL
  campaign. The server is authoritative for combat and campaign decisions.
- **Coordinate the fleet:** captains share tactical pause, vote on campaign
  choices, assist allied ships with crew, and manage separate ships and
  resources. Safe-beacon stores, gifts, and campaign checkpoints support
  continued co-op runs.
- **Run a dedicated headless server:** host with `runCoopServer` on a private
  interface. The host and every client need matching builds and gameplay
  content; see [README.md](README.md) and [doc/coop-server.md](doc/coop-server.md)
  for setup and network limitations.
- **Early-access limits:** networking is plain TCP for trusted LAN/VPN play
  only; public matchmaking and untrusted internet hosting are not supported.
