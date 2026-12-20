# FTL Multiplayer

A work-in-progress multiplayer reimplementation of FTL: Faster Than Light,
built on XFTL and running on the game's original `ftl.dat`. This branch aims
to stay as close as possible to retail FTL, changing the rules only where
multiplayer requires it.

Current release: **v0.1.1** (early access).

Co-op uses the stock eight-sector campaign, stock player ships, sectors,
events, enemies and equipment.

## Multiplayer

- One to three captains play together, each with their own stock ship.
- The fleet shares one sector map, beacon, timeline and encounter. Captains
  vote on jumps, event choices and retreats.
- Combat multiplies a non-boss encounter's enemy ships by the surviving
  player hulls, up to three simultaneous enemies, with every allied hull
  visible and directly inspectable. Retail difficulty controls how hard
  those enemies are.
- Crew can assist allied ships, including through teleporters, without
  changing ownership. Resources, equipment and crew can be gifted at safe
  beacons.
- Tactical pause is shared and coordinated by the server.
- Stores have one shared inventory scaled for the fleet, while captains keep
  their own ships, resources and equipment.
- Campaigns can be checkpointed and continued later.

These are multiplayer adjustments, not a new content expansion: the intended
baseline is retail FTL, including Advanced Edition content when selected.

## Building and running

You need JDK 17 and a compatible copy of FTL's `ftl.dat` (the tests need it
too). The game looks for `ftl.dat` next to the project or in the path given
by `XFTL_DATAFILE`. See [BUILD.md](BUILD.md) for the full setup.

```sh
XFTL_DATAFILE=/path/to/ftl.dat ./gradlew build   # Build and run the tests
XFTL_DATAFILE=/path/to/ftl.dat ./gradlew run     # Start the game
```

### Local multiplayer test

Put or symlink `ftl.dat` in the repository directory, then run:

```sh
./gradlew runMultiplayerDev
```

This starts a loopback server and two game instances. Use
`-PmultiplayerInstances=3` for three captains. In each game window, open
`Multiplayer`; one captain creates a fleet and the others join with its
invite code. Stop the Gradle task to close the server and all instances.

### LAN or trusted VPN server

Start the standalone server on the machine hosting the game:

```sh
BUILD_VERSION=$(sed -n 's/^xftlVersion=//p' gradle.properties)
./gradlew runCoopServer -PcoopServerArgs="--port 3035 --build $BUILD_VERSION --ftl-dat /path/to/ftl.dat"
```

`--bind` defaults to `0.0.0.0` (all network interfaces). To limit access to a
specific interface, add `--bind 192.168.1.10` with the server machine's private
LAN/VPN address. `--build` is required and should match the game build; the
example reads it from `gradle.properties`. `--ftl-dat` selects the FTL data
archive and defaults to `ftl.dat` in the working directory. The server always
uses the Advanced Edition. Every player starts the normal game, opens
`Multiplayer`, and enters the server address and port. The server and every
client need their own compatible `ftl.dat` and matching build/content
fingerprints.

The server is intended only for trusted LAN/VPN play. It has no encryption,
NAT traversal, public discovery or matchmaking, and a reachable peer who
knows a campaign ID and captain name can claim that seat. Do not expose it
to untrusted networks. See [doc/coop-server.md](doc/coop-server.md) for the
full server contract and checkpoint behaviour.

## Documentation

- [doc/coop-server.md](doc/coop-server.md): running the server, multiplayer
  rules, networking limits and checkpoints.
- [doc/coop-server-performance.md](doc/coop-server-performance.md): server
  performance measurements and capacity notes.
- [BUILD.md](BUILD.md): build prerequisites and detailed setup.
- [doc/tools/parameters.md](doc/tools/parameters.md): environment variables,
  debug mode and the automatic playtest.
- [doc/tools/tests.md](doc/tools/tests.md): what the automated tests cover.
- [doc/tools/web.md](doc/tools/web.md): the browser version prototype.
- [doc/tools/translations.md](doc/tools/translations.md): where the game's
  text is, and how to translate and check it.

The multiplayer-specific guides are listed above. The remaining guides in
`doc/tools` describe XFTL implementation details.

## Credits and licence

- **XFTL:** this project is built on
  [XFTL](https://gitlab.com/znixian/xftl) by Campbell Suter (ZNix), the
  clean-sheet reimplementation of FTL's engine, with contributions from
  Kommandant_Julk and The Dumb Dino. This branch adds the multiplayer server,
  client and campaign rules.
- **Slipstream:** Slipstream mod support uses part of the
  [Slipstream Mod Manager](https://github.com/Vhati/Slipstream-Mod-Manager)
  by Vhati, in [slipstream/](slipstream/README.md).
- **Code from other projects, in this repo:** parts of
  [JOrbis](http://www.jcraft.com/jorbis/) by ymnk, JCraft, Inc. (LGPL v2,
  in `src/main/java/com/jcraft/jorbis`), and of
  [Slick2D](https://slick.ninjacave.com/) by Kevin Glass, with Matthias
  Mann's PNG decoder (BSD, in `src/main/java/org/newdawn/slick`), changed
  for XFTL, with their notices in the files.
- **Libraries:** [LWJGL](https://www.lwjgl.org/) (with GLFW, OpenAL Soft,
  stb and tinyfiledialogs), Slick2D, JOrbis, JDOM, the Kotlin standard
  library, and Slipstream's dependencies, each under its own licence.
- **Licence:** the GNU General Public License, version 2, as XFTL's
  ([LICENCE.txt](LICENCE.txt)).
- **FTL: Faster Than Light** and its art, music and data belong to
  [Subset Games](https://subsetgames.com/). This project isn't made or
  endorsed by them and holds none of FTL's files: it runs on the `ftl.dat`
  of your own copy of FTL.

# AI Disclaimer

This mod was created using AI and only partially reviewed. It may or may not work properly for you. Use it at your own risk.
It tries to replicate retail FTL with multiplayer adjustments where necessary.
