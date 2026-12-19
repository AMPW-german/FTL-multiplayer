# Screenshots

The screenshot generator runs a set of debug scenarios, saves each frame,
and quits. It requires a compatible `ftl.dat`.

```sh
XFTL_SCREENSHOTS=$PWD/dist/screenshots XFTL_SCREENSHOTS_SIZE=1920x1080 XFTL_RANDOMIZE=1 ./gradlew run
```

`XFTL_SCREENSHOTS` (or `-Dxftl.screenshots`) sets the output directory and
starts a new debug game. `XFTL_SCREENSHOTS_SIZE` (or
`-Dxftl.screenshots-size`) sets the window size; screenshots on high-DPI
displays use the framebuffer's full resolution. `XFTL_SCREENSHOTS_ONLY`
accepts comma-separated scenario names to rerun just selected frames.

The scenarios are defined in `ScreenshotDirector.defaultScenarios` in
`src/main/java/xyz/znix/xftl/devutil/ScreenshotDirector.kt`. They include
the menus, campaign map, combat, ship upgrades, cargo, stores and statistics.
A failed scenario is logged and skipped; the remaining scenarios continue.
