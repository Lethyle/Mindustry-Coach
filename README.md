# Mindustry Coach

Pick an ore vein and preview a working mine. Compare drill layouts, drag belts around obstacles and see how much ore could reach your core before you queue a single block.

**Desktop beta · Tested on Mindustry 160.9 · [Download](https://github.com/Lethyle/MindustryCoach/releases) · [Player guide](docs/playing.md) · [Changelog](CHANGELOG.md)**

![Coach previewing a copper mine with two belts feeding the core. The left panel shows 75 of 81 ore tiles covered and a simulated 6.92 items per second.](docs/mining-preview.png)

## Try it in a minute

1. Download **MindustryCoachDesktop.jar** from [Releases](https://github.com/Lethyle/MindustryCoach/releases). Choose the JAR, leaving the source archives for developers.
2. Open **Mods → Import Mod** in Mindustry, select the JAR and restart the game.
3. Load a non-PvP map with a friendly core. Press **Ctrl+P** and click an ore vein, or open the hammer panel and choose **Select vein**.
4. Use the arrows in **Tools** to compare layouts. Check the cost, ore coverage and delivery rate. Drag a conveyor sideways to change its route.
5. Choose **Queue plan** when you're happy with the preview. To start smaller, choose **Drills only** or **Drills + collection**.

Coach uses Mindustry’s construction queue. You decide what to build. The planner is disabled in PvP.

## Three edits worth trying

| Goal | Gesture |
| --- | --- |
| Make room for a building | Drag a belt sideways. At a corner, the direction of your drag picks the segment. |
| Supply a turret from a core line | **Ctrl+drag** from the belt to a compatible turret. Try lead and a Scatter. |
| Change how a branch splits items | **Click** or **Ctrl+click** the splitter to choose a block or filter. Drag the splitter along the line to move it. |

**Ctrl+Z** undoes a draft edit. **Ctrl+Y** redoes it. If dragging starts placing buildings, clear Mindustry’s selected block first.

[See all controls, flow readings and troubleshooting](docs/playing.md)

## Something went wrong?

Open the **wrench** in the planner and choose **Export** while the problem is visible. [Report an issue](https://github.com/Lethyle/MindustryCoach/issues) with your game version, what you tried and what you expected. A screenshot is particularly helpful for drag gestures.

Case exports can contain map data, buildings, construction orders and recent planner input. [Review what gets saved](docs/playing.md#local-files-and-case-exports) before sharing.

## Build from source

Use JDK 17 and the included Gradle wrapper. Run `./gradlew jar` on Linux or macOS, or `.\gradlew.bat jar` in Windows PowerShell. The desktop mod is written to `build/libs/MindustryCoachDesktop.jar`.

To use a local Mindustry 160.9 JAR, append `"-PmindustryJar=/absolute/path/to/Mindustry.jar"` to the build command. See the [architecture guide](ARCHITECTURE.md) for technical details.

Bug reports are welcome. I’m not accepting code contributions yet.

## License

Mindustry Coach is distributed under the [GNU General Public License version 3 only](LICENSE) (`GPL-3.0-only`). See [NOTICE](NOTICE) for attribution, including the Mindustry code adapted for the simulation.
