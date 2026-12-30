# Mindustry Coach

Mindustry Coach is a mod aimed at making base planning faster and easier.

Pick a drill, select an ore vein and compare layouts by ore coverage, cost and simulated delivery rate. You can move conveyors, change destinations and add branches before queuing the plan.

![A copper vein with 75 of 81 tiles covered and two belts delivering a combined 6.92 copper/s to the core.](docs/mining-preview.png)

## Installation

Desktop only for now. The planner is disabled in PvP.

1. Download **MindustryCoachDesktop.jar** from [Releases](https://github.com/Lethyle/MindustryCoach/releases).
2. Open **Mods → Import Mod** in Mindustry, select the JAR and restart the game.

## Planning a mine

1. Load a map with a friendly core. Press **Ctrl+P** or click **Select vein** in the hammer panel, then click on a vein.
2. Use the arrows on the floating toolbar to compare layouts. Click the drill icon to change the drill type. **Tools** brings the toolbar back to your unit if it is offscreen or triggers its visibility on and off.
3. Drag a planned conveyor sideways to move it. **Ctrl+drag** from a conveyor to add a branch.
4. Select **Queue plan** to add the entire layout to the build queue. **Drills only** and **Drills + collection** let you build it in stages.

[Editing controls](docs/playing.md#editing-a-plan) · [Flow simulation](docs/playing.md#flow-simulation) · [Changelog](CHANGELOG.md)

The [player guide](docs/playing.md) covers the current branch. Features listed under [Unreleased](CHANGELOG.md#unreleased) aren't included in the desktop beta yet.

## Reporting issues

Click the **wrench** and select **Export** while the issue is visible. [Open an issue](https://github.com/Lethyle/MindustryCoach/issues) with your game and mod versions, the steps to reproduce it and the expected result. For routing issues, a screenshot with the intended route drawn on it helps.

[Review the contents of the case export](docs/playing.md#local-files-and-case-exports) before sharing it publicly.

Code contributions are closed for now.

## Building from source

Use JDK 17 and the included Gradle wrapper. Run `./gradlew jar` on Linux or macOS, or `.\gradlew.bat jar` in Windows PowerShell. The output is `build/libs/MindustryCoachDesktop.jar`.

To use a local Mindustry 160.9 JAR, add `"-PmindustryJar=/absolute/path/to/Mindustry.jar"` to the command. See the [architecture guide](ARCHITECTURE.md) for implementation details.

## License

[GNU GPL v3 only](LICENSE) (`GPL-3.0-only`). See [NOTICE](NOTICE) for credits, including the Mindustry code adapted for the simulation.
