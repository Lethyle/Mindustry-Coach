# Testing Mindustry Coach

Run these commands from the repository root with JDK 17. On Windows use
`gradlew.bat` in place of `./gradlew`. The first run downloads Gradle,
test dependencies and the pinned Mindustry desktop JAR. To use a local
game installation, add `-PmindustryJar=/path/to/desktop.jar`.

## Run everything

Run `./gradlew testAll` (PowerShell `.\gradlew.bat testAll`). Gradle runs the
four phases in order and reuses unchanged compiled classes. Each phase runs
fresh without a separate `clean`.

1. Unit tests are grouped by package. Each row shows the class, test count,
   result and elapsed time.
2. Integration tests use the same format in a headless game world.
3. Benchmarks report the median, minimum and maximum for each routing policy.
4. Visual checks open a separate Mindustry window to render Copper Cove with
   desktop OpenGL. The window closes automatically. The matrix shows which
   captures succeeded. Review the images to judge visual correctness.

The summary lists passed, failed and skipped checks with timings for each
phase. An assertion failure prints the test and available source location.
The remaining suites still run and the build fails after the summary.
Compilation errors, timeouts and process launch errors can stop the run early.

- `./gradlew testAll -Pverbose` adds individual test names, benchmark samples
  and desktop game logs. The game log is also saved in `build/visual/game.log`.
- `./gradlew testAll --console=plain` disables color for copying or saving output.
- `./gradlew test integrationTest benchmark` runs the three nonvisual tasks
  without opening a game window. Individual tasks retain their normal caching.
  For headless CI use the build command below.

## Individual checks and CI

| Command | Coverage |
| --- | --- |
| `./gradlew test` | Routing, geometry, fixture replay, settings and label placement |
| `./gradlew integrationTest` | Headless game world, construction, history, crossings, flow and forecast checks |
| `./gradlew clean build integrationTest` | Both suites and desktop packaging, as run in CI |
| `./gradlew visualTest` | Launch desktop Mindustry in an isolated profile and capture Copper Cove |
| `./gradlew benchmark` | Time two routing scenarios with fresh inputs, two warmups and seven samples each |

Gradle writes HTML reports under `build/reports/tests/<task>/index.html`.
For a focused run use `./gradlew integrationTest --tests '*PlanHistoryTest'`.
The benchmark prints medians with no timing threshold. Compare runs on
the same machine with the same game and Java versions.

## Fixtures

Prefer a small synthetic grid. The two compressed Ground Zero scrap grids in
`fixtures/routing` preserve a five-tile scrap deposit after a nearby copper
operation was placed, with new bridges enabled and disabled. The original
regression budgets are two drills, full coverage, no overload and at most
75 or 74 links respectively. Replaying a serialized grid must preserve
placements and directed links. Different build orders can have different
obstacles and are separate inputs. Four additional grids cover copper and lead
in either order. Both deposits must retain full coverage on one stream with
no overload or junctions.

To replace a case, export the corresponding planning request, inspect the
grid and every neighbor with `LayoutFixture.read`, and gzip only the
validated grid bytes without filenames or timestamps. Check the interaction
strings for private information. Keep saves, diagnostic bundles, player
settings and game caches out of the repository.

## Desktop review

A working display and OpenGL are required. The task recreates `build/visual`
on each run. Its test plugin opens settings, renders the preview offscreen
and exits. Review the 20 style and flow combinations and the built view
there. The capture check rejects blank and loading frames. Inspect label
overlaps, direction markers, clipped corners and layering by eye.
The regular build ships neither the capture plugin nor the fixtures.
