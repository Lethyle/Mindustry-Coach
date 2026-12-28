# Mindustry Coach

Plan a mine before spending resources. Select an ore vein, compare drill layouts and see how much each belt could carry to your core or another destination.

## Install on desktop

1. Download **MindustryCoachDesktop.jar** from the [latest release](https://github.com/Lethyle/MindustryCoach/releases/latest).
2. In Mindustry, open **Mods**, choose **Import Mod** and select the JAR.
3. Restart the game and open a map with a friendly core. Tested on Mindustry 160.9.

## Plan your first mine

Press **Ctrl+P** and click an ore vein. Use the arrows to compare layouts by coverage, cost and output. Simulated rates show what the planned belts can carry under the assumed demand. A tilde (~) marks an estimate when detailed simulation is unavailable. Yellow outlines mark drills. Teal belts collect ore and cyan belts deliver it. The gold diamond marks where collection ends and delivery begins.

Choose **Queue plan** to build everything. To build in stages, use **Drills only** or **Drills + collection**, then add delivery when ready. Hover over a partial build button to see which blocks it includes.

## Edit a preview

| To do this | Use this control |
| --- | --- |
| Highlight an output | Hover over its bar or endpoint. Click to pin it. |
| Select several outputs | Shift-click their bars, then choose a destination. |
| Change the number of delivery lines | Use the minus and plus buttons beside **Connected**. |
| Move a segment | Drag a belt sideways. At a corner, the drag direction selects the segment. |
| Preserve corners | Hold Shift while dragging. |
| Route through a tile | Hold Alt and drag through the desired tile. |
| Move the collection point | Drag the gold diamond on a connected line. |
| Move a destination | Drag the last belt. On open ground, choose an arrow or the center bullseye to keep the suggested direction. |
| Add a branch | Ctrl-drag a belt or an available side of a planned distribution block. |
| Remove a branch | Right-click the end of a branch you added. |
| Cancel or undo | Esc cancels a preview. Ctrl+Z and Ctrl+Y undo and redo draft edits. |

If a drag starts placing blocks, clear the selected building first. Move the pointer off the planner panel to zoom the map. Edits affect the preview only. Existing construction orders stay in the game's queue.

## Read the numbers

**Potential** is what the drills could produce. **Estimated out** is what the planned routes could deliver if the destination keeps accepting items. The numbers along the belts are estimates in items per second. A merge can leave one input waiting even while the output runs at capacity.

Open the mod settings to change the overlay style or how many flow values appear. See [what changed](CHANGELOG.md) for recent updates.

## Report a routing problem

Reproduce the issue, then open **Debug** and choose **Export**. Include what you expected to happen. The ZIP contains the map and build state, the plan, and up to 192 recent interactions while the plan was open. These include pointer positions, modifier keys, camera and interface state, and route decisions. Coach does not record typed messages. Review the export before sharing it.

## Development

See the [architecture guide](ARCHITECTURE.md) for the planning pipeline, editing controls, build instructions and verification steps.
