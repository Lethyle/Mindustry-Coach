# Mindustry Coach

Mindustry Coach is a mod aimed at making base planning faster and easier.

It suggests drill layouts and conveyor routes for an ore vein and calculates construction costs and delivery rates. You can edit the routes on the map, then add the plan to your build queue.

![Copper mine on Ground Zero with two belts feeding a core, the production panel on the left and the layout controls on the right](docs/mining-plan.png)

The 24 drills above can produce **7.20 copper/s**. A single, normal conveyor carries at most 5. The two belts entering the core deliver **4.58 + 2.61 = 7.19 copper/s**. At the current rate of use, the core will fill in about 54 seconds.

## Installation

Requires Mindustry 160.9 or later on desktop. The planner is disabled in PvP.

1. Download **MindustryCoachDesktop.jar** from [Releases](https://github.com/Lethyle/Mindustry-Coach/releases).
2. In Mindustry, open **Mods → Import Mod**, choose the JAR and restart the game.

Alternatively, you can install the mod directly from the in-game mod browser.

## Planning a mine

1. On a map with a friendly core, press **Ctrl+P** or choose **Select vein** in the hammer panel, from the left side of the screen. Click an ore tile.
2. Use the floating toolbar's arrows to compare layouts. Check **Simulated** resource flow and **Cost**.
3. Clear any block you have selected. Drag a belt sideways to move it, drag a yellow square to change the destination, or **Ctrl+drag** from a belt to supply another building.
4. Choose **Queue plan** to add the layout to your unit's build queue. You can also build in stages, with **Drills only** or **Drills + collection**.

Press **Backtick** ( \` ) to bring the toolbar to your cursor. You can also left-drag anywhere on it to move it.

[Editing controls](docs/playing.md#editing-a-plan) · [Branches](docs/playing.md#branches) · [Reading flow rates](docs/playing.md#flow-simulation) · [Building in stages](docs/playing.md#building-in-stages)

## Read the overlay

Open **Settings → Mindustry Coach** to try the four styles, change contrast or choose what kind of flow rates to show. Switch between **Plan** and **Built** to see how the same layout works.

| Plan | Built |
| --- | --- |
| [![Green collection belts meet blue delivery belts at diamonds. Purple chevrons mark the bridge across the inlet.](docs/cove-plan.png)](docs/cove-plan.png) | [![The same mine with drills running and titanium moving over the water toward the core.](docs/cove-built.png)](docs/cove-built.png) |

Follow the top conveyor from the four drills on the left. The **green diamond** marks where collection ends, the **purple chevrons** represent bridges, and the **orange crosses** show junctions. See the full list of plan sprites in [placeholder].

The branches leading to the turrets reads **0.00/s** bacause they fill up with ammo and then stop accepting it. [How to read turret and factory forecasts](docs/playing.md#experimental-simulation).

## Reporting issues

This is still a Work-in Progress (WIP) project. Expect bugs and inconsistencies. You can [submit an issue](https://github.com/Lethyle/Mindustry-Coach/issues) with your Mindustry and Coach versions, what happened and what you expected. Screenshots also help enormously.

To share a reproducible case, click the **wrench → Export** while the problem is visible. [Review what the ZIP contains](docs/playing.md#local-files-and-case-exports) before posting it publicly.

Open an export in the [desktop map visualizer](tools/visualizer/README.md) to compare recommendations or inspect the route before and after each recorded change.

## Building from source

Use JDK 17 and the included Gradle wrapper. Run `./gradlew jar` on Linux or macOS, or `.\gradlew.bat jar` in Windows PowerShell. Import `build/libs/MindustryCoachDesktop.jar` as above.

[How the planner works](ARCHITECTURE.md) · [Running the tests](tests/README.md) · [Changelog](CHANGELOG.md)

## License

[GNU GPL v3 only](LICENSE) (`GPL-3.0-only`). See [NOTICE](NOTICE) for credits, including the Mindustry code adapted for the simulation.
