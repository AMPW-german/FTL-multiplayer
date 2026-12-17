# Fullscreen and Sharp Resolution Scaling Plan

## Decision

Replace the fractional resolution-scaling model with the proven `origin/main` model:

- Logical game resolution is integer-divided only. Below 2x 1920x1080, one game pixel is one screen pixel and extra resolution becomes extra logical space.
- Interface text therefore renders at native or integer pixel density and remains sharp with the existing bitmap fonts.
- Combat ships/windows/effects render in a smaller view coordinate space through `ViewLayer`, then composite with sharp bilinear filtering.
- Mouse input is inverse-converted into that combat-view space.
- Explicit windowed, borderless-fullscreen, and exclusive-fullscreen modes are added on top. Borderless uses the monitor's current video mode; exclusive uses the closest matching fullscreen video mode.

## Constraints

- Preserve the independent UI-scale slider and co-op fleet-panel slider.
- Do not discard unrelated uncommitted co-op/hangar work in the working tree.
- Keep changes surgical; do not port unrelated `origin/main` map/crew/gameplay changes.

## Steps

1. Port `ViewLayer`, sharp-bilinear shaders, integer `gameSizeFor`, and combat-view scaling/input conversion.
   - Verify: compile; focused scaling tests.
2. Adapt UI-scale and co-op overlay/allied-panel coordinate conversions so raw, combat-view, and interface coordinates stay distinct.
   - Verify: compile; inspect hit-test paths.
3. Add a persisted window mode with windowed/borderless/exclusive implementations and display-options controls.
   - Verify: compile; inspect GLFW paths and run smoke test if practical.
4. Run full Gradle build/tests and report manual-visual checks still needed.
