# The browser version

The game also runs in a browser, compiled to JavaScript by
[TeaVM](https://teavm.org) (0.17), from the same JVM bytecode as the
desktop version. It's at https://chonkestrel.gitlab.io/play/, and

```sh
make web    # Builds it (./gradlew :web:site) and serves it on http://localhost:8000
```

The page asks for the player's `ftl.dat`, which it reads in the browser
(it's never uploaded), and starts the game full
screen. It remembers the file (unless the player unticks "Remember it in
this browser"), in an IndexedDB database of its own, `xftl-ftl-dat`, so
next time a click plays. The page shows the version and build date in its corner too
(`:web:site` writes them in, from the game's `xftl-build.properties`),
and asks for `web.js` with them in the URL, so a new build
isn't missed for a cached old one. It needs WebGL 2, and about 0.4 GB of memory. As the desktop
version, it shows its version and build date in the bottom right corner,
and, as a prototype, the frames a second in the bottom left
(`xftl.show-fps`, set by `WebMain`).

## How it works

`web/` is a Gradle module with the TeaVM plugin. It compiles against a
copy of the game's jar (and JDOM's) without the classes it has its own
versions of (`replacedClasses` in `web/build.gradle.kts`), so the game's
own code is compiled as it is:

- **Graphics:** `org.lwjgl.opengl.GL11` and `GL30`, the OpenGL functions
  the game uses, on WebGL 2 (`WebGL` keeps OpenGL's numbered objects).
  The shaders' `#version 330 core` becomes `#version 300 es`, so they
  have to keep to what GLSL ES allows (no comparing a float with an int).
- **Sound:** `org.lwjgl.openal.*` on WebAudio (`WebAudio`): buffers are
  `AudioBuffer`s, and sources queues of them, each played by a node
  scheduled for when the one before ends; a source's state is worked out
  from the audio clock when the game asks.
- **The window and input:** `WebGameContainer` (a 1920x1080 canvas,
  scaled to fit) and `WebInput` (the page's keys, numbered as GLFW's).
- **Files:** TeaVM's in-memory file system. `WebMain` writes `ftl.dat`
  into it. `WebSaves` keeps `/saves` in IndexedDB.
  As the saves are out of the player's reach there, the options have
  Export Save and Import Save (`WebSaveTransfer`, the game's
  `SaveTransfer`): Export downloads the saved game
  (`chonkestrel-save.xml`; the game being played's, saved first), greyed
  out with none, and Import, only in the main menu (a game being played
  would save over it), reads one the player picks, checks it's a saved
  game (`ContinueSave.import`), and goes back to the main menu to continue
  it. The desktop game has neither: its saves are files already.
- **Replaced classes:** `PlatformSpecific` (the saves in `/saves`),
  `Cursor` (the browser's own), and JDOM's `SAXBuilder` (Slipstream's
  parser, as JDOM's needs the JDK's).
- **`DesktopOnlyStubs`:** a TeaVM compiler plugin that empties the
  methods the browser version never runs and that use parts of Java TeaVM
  hasn't got: the mods' XML cache and XSLT patches, zipped mods, the
  `ftl.dat` picker, WAV sounds and so on.
  A method added to the game that uses one of them (TeaVM says which when
  it fails to compile) needs adding there, or doing another way.
- **The debug console** (the backtick key) works too: its commands aren't
  found by reflection, which TeaVM can't do, but listed in a table in
  `DebugCommands`, which `ConsoleCommandTableTest` writes from their
  annotations (and fails if it's out of date).
- **`GameResources`:** the game's resources TeaVM embeds, for
  `getResourceAsStream` (`ClassLoader.getResource`, a URL, doesn't work).

TeaVM's class library has a few differences from the JDK the game's had
to allow for: no reflection on fields, regexes that recurse for each
character a group with a lookahead matches (Slipstream's parser), an
inflater that won't inflate before it's given its input (`PNGDecoder`),
and `Files.createDirectories` throwing for a directory that's there
(`Utils.createDirectories`).

## Publishing it

The site's `build.py` copies `web/build/site` to `/play`, without its
source maps and the sources they point to, if it's been built: run
`./gradlew :web:site` before deploying the site.
