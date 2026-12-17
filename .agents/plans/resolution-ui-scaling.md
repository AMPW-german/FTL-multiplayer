# Resolution and UI Scaling Plan

## Assumptions

- "Any resolution over the minimum" means any landscape monitor resolution with both dimensions at least 1920x1080, exposed through common presets plus the primary monitor's native size.
- The game keeps a logical layout at least 1920x1080. Wider/taller aspect ratios use the extra logical space rather than letterboxing or stretching.
- The window may be smaller than the selected target resolution because of the taskbar and window frame; rendering scales uniformly to fit instead of shrinking the logical layout below the minimum.
- The UI scale slider scales interface/HUD/menu elements, not ship or world sprites. Allied co-op ship panels have their own scale slider because their ship sprites are part of that presentation.
- The allied ship slider scales the whole panel and its hit tests together.

## Steps

1. Display modes: generate common presets plus the monitor-native suggested mode, fit windows into the work area without reducing the logical game size, and persist the selected target resolution compatibly.
   - Verify: compile plus focused display-mode logic inspection/tests where practical.
2. UI scale: persist a UI scale setting, expose it in Options, and apply it with matching input coordinates to the main menu and in-game HUD/windows/tooltips without scaling ship/world rendering.
   - Verify: compile and exercise focused tests/build; manually inspect coordinate math.
3. Allied fleet panels: persist a separate scale setting, expose it in the multiplayer options section, scale panels and contents together, and inverse-map clicks through the same transform.
   - Verify: compile and focused tests/build.
4. Run the relevant Gradle verification and report exactly what passed or failed.
