# Building FTL Multiplayer

## What it needs

- **JDK 17** (the build doesn't work with newer ones yet).
- **FTL's `ftl.dat`**, from the game (Steam, GOG, Epic Games or the macOS
  app). The build and tests use `XFTL_DATAFILE` if it's set, or else
  `ftl.dat` in the repository directory: copy it there, or link it
  (`ln -s /path/to/ftl.dat ftl.dat`); git ignores it.
- **Python 3 with Pillow** only if you want to regenerate the application
  icons for a packaged release:

  ```sh
  python3 -m pip install pillow
  ```

## Build and run

```sh
make run       # Play
make debug     # Debug mode (see doc/tools/parameters.md)
make test      # Run the tests
```

or with Gradle itself:

```sh
XFTL_DATAFILE=/path/to/ftl.dat ./gradlew build   # Build and run the tests
XFTL_DATAFILE=/path/to/ftl.dat ./gradlew run     # Play
```

Without `XFTL_DATAFILE`, the game finds `ftl.dat` itself: next to the game,
in the path it saved last time (`ftl-path.txt` in the saves directory), or
in Steam, GOG, Epic Games or an FTL app on macOS. If it finds more than one,
or none, it asks, and the player can browse for `ftl.dat` (or the game's
executable or app), or drop it onto the window.

## Multiplayer development

With `ftl.dat` in the repository directory:

```sh
./gradlew runMultiplayerDev
```

starts a loopback co-op server and two game instances. Use
`-PmultiplayerInstances=3` for three. See [README.md](README.md) and
[doc/coop-server.md](doc/coop-server.md) for LAN/VPN hosting.

## The icons

```sh
make icon
```

It renders the default player ship as it looks in the hangar with the game,
then makes the app's icons from it: `tools/release/icon/ftl-multiplayer.png`,
`.icns` (macOS) and `.ico` (Windows), and the window icon,
`src/main/resources/assets/img/xftl_icon.png`. Without them the game still
runs, with the default window icon.

## A release

```sh
make release
```

It makes the icons first if they're missing, then packages the game for
players with its own Java: a .dmg for macOS, a .zip for Windows and a
`.tar.gz` archive for Linux. See
[doc/tools/release.md](doc/tools/release.md).

## What's left out of git

`.gitignore` leaves out `ftl.dat`, if it's in the repository directory, and
everything `make icon` and release packaging make:

- `tools/release/ftl-multiplayer-hangar.png` and `tools/release/icon/`;
- `src/main/resources/assets/img/xftl_icon.png`;
- `dist/`.
