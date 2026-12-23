# Mindustry Coach

Java desktop mod for Mindustry 160.9. It scans the map automatically and suggests 2×2 footprints on a nearby resource vein. Scan recalculates from the last exported map. Suggestions can overlap or include unsuitable terrain. They do not place buildings.

## Build and install on Windows

Use JDK 17. Gradle prefers the installed itch.io desktop JAR at `../../Mindustry/Mindustry 160.9/jre/desktop.jar` relative to the project. Otherwise it requests the versioned dependencies from Maven repositories. The local JAR path was tested.

With the game closed, run these commands from the repository root in PowerShell.

```powershell
.\gradlew.bat clean jar
if ($LASTEXITCODE -eq 0) {
    Copy-Item .\build\libs\MindustryCoachDesktop.jar "$env:APPDATA\Mindustry\mods" -Force
}
```

Launch Mindustry, load a sandbox map with a friendly core and ore, then check the Scan button and yellow suggestions. The scanner writes TileData.npy and TileData_debug.json under the game's mods directory.

## Code and tools

- `src/mod/TileDetection.java` handles lifecycle, block caches, scanning and export. The 15-channel byte array contains playable terrain, ore, friendly and enemy cores, occupancy and factory data at indices 0, 1, 3, 4, 5 and 12.
- `src/mod/HeatmapGenerator.java` groups veins and searches for suggested footprints. GameGUI renders them. MenuGUI contains the startup placeholder.
- `src/mod/CheckTiles.java` inspects requested coordinates.
- `tools/npyVisualizer.py` opens the latest export with NumPy and Matplotlib. Use `python tools/npyVisualizer.py --file path/to/TileData.npy --save preview.png` for another snapshot.
- `tools/smoke/` contains a test-only companion mod. Compile Probe.java against desktop.jar and package Probe.class with its mod.hjson at the JAR root. Run only with a separate MINDUSTRY_DATA_DIR containing the probe and Coach in its mods directory. It loads Fork, clicks Scan, logs the placement count and exits the game. Never install the probe in the regular profile.
- `runtime/` holds local test outputs. The game may still write last_log.txt in the normal profile.
- `archive/previous/` preserves the old game builds, mod, source trees, AI and CNN experiments, development log and prior exports. The legacy scripts are also in `archive/legacy-scripts/`. Both archive and runtime are local and excluded from Git.
