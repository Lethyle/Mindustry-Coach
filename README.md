# Mindustry Coach

Java desktop mod for Mindustry 160.9. Yellow outlines show mechanical drills, teal arrows show collection, cyan arrows show delivery, gold diamonds mark collection exits, magenta marks item bridges and green marks core outlets. Matching footprints, belt directions and bridge links count as progress. Completed suggestions disappear. Conflicts trigger replanning with the current vein first. World changes refresh the preview automatically. The grid button hides or restores the current toolbar. Drills + collection keeps the preview open for Queue delivery. Hover over either partial queue action to see its cost and highlight the included blocks. Moving away restores the full preview.

## Build and install on Windows

Use JDK 17. Gradle prefers the installed itch.io desktop JAR at `../../Mindustry/Mindustry 160.9/jre/desktop.jar` relative to the project. Otherwise it requests the versioned dependencies from Maven repositories. The local JAR path was tested.

With the game closed, run these commands from the repository root in PowerShell.

```powershell
.\gradlew.bat clean jar
if ($LASTEXITCODE -eq 0) {
    Copy-Item .\build\libs\MindustryCoachDesktop.jar "$env:APPDATA\Mindustry\mods" -Force
}
```

Launch Mindustry, load a sandbox map with a friendly core and ore, then press Ctrl+P and select a vein to preview the yellow suggestions. The scanner writes TileData.npy and TileData_debug.json under the game's mods directory.

## Code and tools

- `src/mod/TileDetection.java` connects game events to the scan and export pipeline. `HeatmapGenerator` coordinates automatic planning and user selections, publishing completed results to the renderer.
- `PlanningEvents` requests work on tile, construction, rotation, configuration, core, team and unlock events. Palette choices are read after keyboard, mouse and touch input. A one-shot timer collects changes for 25 ms and spaces capture starts at least 100 ms apart. New changes join the outstanding batch without postponing it. Game thread availability and outstanding exports can delay capture. Idle worlds produce no periodic exports. The renderer draws cached steps every frame and only validates after a change.
- `world/` owns the scheduler, cached block registry, tile classification, counts and packed snapshot. `TileChannels` defines the 15 byte offsets. The game thread marks old and new footprints in a BitSet. Capture updates the packed buffer and cached counts. Exports borrow that buffer until both files finish writing. Planning runs independently and copies the tensor only for a new search. The NPY file is published whole to avoid torn reads.
- `io/` owns NumPy v1 reading and writing, JSON statistics and temporary-file replacement. The first exported row is the highest world Y. The automatic scan plans directly from the exported bytes in memory.
- `planning/` provides a shared BuildPlan, PlanStep, PlanProgress and PlanResolver. Supply block anchors and optional orientation, configuration checks, outputs and context checks. Each strategy supplies its own search. The overlay consumes the shared steps.
- `planning/layout/` packs square footprints and routes their outputs to supplied destinations. LayoutGrid accepts a Block or explicit dimensions. Use lower-left grid indices as candidates, assign scores, and mark destinations and available transport tiles. LayoutSearch returns game anchors. Set requireRoute=false for packing alone. ItemRoutes captures standard conveyor and bridge rules.
- Live mining defaults to the mechanical drill. Selecting another floor drill changes the footprint and mining rules. Switching to a belt keeps the most recent drill. World reload resets the selection. Offline NPY replay has no selection metadata and uses the legacy mechanical footprint.
- Ranked alternatives are held in memory for the active objective. Removing an obstruction lets the previous layout compete again. On load, PlanRecovery matches friendly footprints to candidate areas. CollectionRoutes checks the installed directed network before proposing missing work. This uses the world itself and does not add fields to saves. The bounded search uses a fixed seed and stable candidate order.
- `mining/` searches nearby veins for non-overlapping drills connected to a core. It tries belts off ore, belts anywhere, mixed routes with bridges off ore, then unrestricted mixed routes. A bridge on ore must improve connected ore coverage. The bounded search estimates output from mined tiles and does not simulate congestion or prove optimality.
- `ui/` handles the menu, toolbar toggle and route overlays. `debug/` watches for tile requests and writes inspection results.
- `tools/npyVisualizer.py` opens the latest export with NumPy and Matplotlib. Use `python tools/npyVisualizer.py --file path/to/TileData.npy --save preview.png` for another snapshot.
- `tools/smoke/` contains a test-only companion mod. Compile Probe.java against desktop.jar and package Probe.class with its mod.hjson at the JAR root. Run only with a separate MINDUSTRY_DATA_DIR containing the probe and Coach in its mods directory. It creates fork.msav on first run, replays that save on subsequent runs, records coordinates and exits. Never install the probe in the regular profile.
- `runtime/` holds local test outputs. The game may still write last_log.txt in the normal profile.
- `archive/previous/` preserves the old game builds, mod, source trees, AI and CNN experiments, development log and prior exports. The legacy scripts are also in `archive/legacy-scripts/`. Both archive and runtime are local and excluded from Git.


## Compare two desktop builds

For each test process set both APPDATA and MINDUSTRY_DATA_DIR to the same fresh, absolute test directory. Each directory needs its own mods folder with Coach, the probe and a TileCheck.txt containing `10,10`. First generate a fixture in a third test profile. Copy its fork.msav into both comparison directories before launching each client separately. Fork randomizes ore deposits on fresh starts.

After both clients exit, run `python tools/smoke/compare.py <baseline-directory> <candidate-directory>`. This compares the save, tensor, statistics, tile inspection and ordered placements byte for byte and reports event capture timings by batch size in microseconds. Older periodic builds report milliseconds after three warm-ups.

For a planner-only check run `python tools/smoke/replay.py <desktop.jar> <baseline.jar> <candidate.jar> [snapshots.npy ...]` with JDK 17 and NumPy. The harness compares ordered results across 250 deterministic cases plus any exported maps you supply.

## Incremental scanner regression

Use a disposable profile named `incrementalTest` with a copy of Ground Zero as `fork.msav`. This test edits tiles and team buildings. Never run it in the player profile. Compile `tools/smoke/IncrementalProbe.java` with `src/mod/world/*.java` and `src/mod/io/*.java` against desktop.jar in a separate probe output directory. Set the test mod's main class to `mod.world.IncrementalProbe` in a copy of the smoke manifest. Install just the probe and Coach in the test profile and set both environment variables as above. Check the game log for `PARITY PASS`. Each NPY and debug JSON comparison reports -1 for identical files. BENCH uses 12 warm-ups and 41 timed samples, including marking. WRITE measures both atomic file writes separately from classification.

## Recovery regression

Use a disposable game profile named `resumeTest` with both environment variables set as above. Copy the Ground Zero fixture containing 28 unconnected copper drills into `fork.msav`. Compile tools/smoke/RecoveryProbe.java against desktop.jar in a dedicated companion mod with main class RecoveryProbe. It tests a cold load and plan stability, isolates the core, constructs only transport in the test world, and monitors drill inventories and core deliveries. For a second run use the generated partial.msav as fork.msav in a separate disposable profile. For a third use complete.msav with completed.flag present. Never load the probe into the normal profile.
