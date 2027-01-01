# Mining planner

[Installation](../README.md#installation) · [Changelog](../CHANGELOG.md) · [Report an issue](https://github.com/Lethyle/Mindustry-Coach/issues)

## Comparing layouts

Press **Ctrl+P** and click on a vein. Use the arrows on the floating toolbar to cycle through layouts. Press **Backtick** ( \` ) to bring the toolbar to the cursor. If you have closed the toolbar via the X button, you can show it again by pressing the **Tools** button from the left panel.

Compare ore coverage, construction cost and simulated delivery.

## Overlay colours

![Copper drills and two delivery belts entering a core from the right and below](mining-plan-no-ui.png)

Start at the core and follow the **2.61** belt down to the diamond. Three lines meet there. The other belt enters the core from the right and carries **4.58** copper per second.

- **Yellow outlines** mark drills.
- The **Green diamonds** mark where delivery starts.
- **Yellow squares** mark the last belt on each route. The arrow shows which way it feeds items.
- **Purple chevrons** mark an item bridge.
- **Orange plus signs** mark junctions.

The colours correspond to construction stages. Green conveyors represent the **collection** part of the plan, while the blue ones **transport** the collected items towards the destination. You can queue each stage separately via the buttons in the floating toolbar.

In **Settings → Mindustry Coach**, hover over a style to preview it and click to save it. Enable **High contrast** if the lines seem too faint against the terrain. See the list of controls under the preview.

| Flow values | What appears on the map |
| --- | --- |
| Hidden | No flow rates. |
| Outputs only | Rates where collection ends and where items arrive. |
| Junctions | Adds merges and crossings. |
| Important values | Also shows bottlenecks and changes in supply. |
| Detailed | Repeats rates along longer belts. |

## Editing a plan

Clear any selected blocks. Hover over a conveyor to highlight the editable section, and drag to edit. Release to apply.

| Action | Control |
| --- | --- |
| Move a conveyor | Drag it sideways. To get rid of a detour, drag it back onto a straight line. |
| Move a corner | Drag left or right to move horizontally. Drag up or down to move vertically. |
| Keep the existing corners | Hold **Shift** while dragging. |
| Route through a tile | Hold **Alt** and drag to that tile. |
| Move an isolation junction | Drag it like a straight belt. The planner can replace it with a conveyor once the route clears nearby blockers. |
| Replace a junction with a belt | Click it. You can do this for a junction that blocks an unwanted side input, like when routing next to a factory or drill. A real crossing is protected. |
| Move a bridge | Drag either end. Both ends need a clear tile and the bridge has to reach. |
| Change where collection ends | Drag the green diamond. |
| Change where delivery ends | Drag the yellow square. Aim at the side of the building you want to feed, or near the centre to let the planner pick the best side. |
| Leave the belt on empty ground | Drag the destination and let go. Pick a direction.The middle button keeps the suggested one. |
| Trace an output | Hover over its bar in the left panel or endpoint on the map. Click to pin it. **Shift+click** to group multiple outputs. |
| Cancel a drag | **Esc** or **Right-click** |
| Undo or redo a plan edit | **Ctrl+Z** or **Ctrl+Y** |

Up to 50 manual edits are remembered.

A red preview indicates a blocked or invalid route. Check for queued buildings, occupied bridge endpoints and enough room to turn into the destination.

## Branches

**Ctrl+drag** from a conveyor to add a branch. Starting on an existing branch block keeps its type and sorter filter.

- **Ctrl+click** a conveyor to place a branch block without drawing a route.
- **Left-click** or **Ctrl+click** a branch block to change the block or its filter.
- Drag the branch block along the conveyor to move it.
- Right-click the branch origin or the last belt of a branch to remove it.

## Flow simulation

Rates are in items per second. A reading of **4.70 / 5.00** means the belt carries 4.70 items/s out of a capacity of 5.00.

- **Drill potential** shows how much the drills could produce with unrestricted outputs.
- **Simulated** shows sustained delivery once the belts settle. **Est.** or **~** marks an estimate.
- **Destinations** groups belts by receiving building.
- **No destination** means the belt ends without a receiver.
- **Undelivered** is the difference between drill potential and delivery.

The simulation counts whole items over a fixed interval. A small difference such as 4.14/s delivered out of 4.15/s potential can come from the timing of the last item.

A full core still shows the rate the route can deliver. Excess items may be destroyed.

## Experimental simulation

The simulation treats the plan as already built and includes connected buildings on the map. The forecast updates as conditions change while the preview is open.

### Turrets

An idle turret accepts relevant resourses until its ammo reserve fills. Once the branch backs, the remaining items can go to the core. The turret can show **0.00/s** _sustained_ delivery even if it received enough ammo to fill its reserve.

With a plan supplying an existing turret, click the button beside **Production** to cycle through the firing modes.

- **Live** follows the turret's current firing state.
- **Idle** simulates filling the reserve without firing.
- **Peak** simulates continuous firing.

**First delivery** and **Ammo full** measure time from the start of the simulation, excluding construction. **While filling** measures arrivals between the first and last item that supply the turret.

### Factories and storage

A container can receive items during the simulation and show **0.00/s** once full.

**Simulated use** counts the selected resource consumed by a building across all supply lines.

Orange messages flag missing ingredients, power shortages and blocked outputs. Adding an output belt while the preview is open updates the forecast.

### Simulation limits

The simulation follows the network connected to each destination. It covers ordinary item recipes, separate and linked storage, unloaders, standard conveyors, routers, gates, sorters, junctions and buffered item bridges.

- Basic pumps and conduits, batteries, combustion generators and steam generators are included.
- Planned powered drills assume normal power.
- Turrets use one ammo type. Burst costs are grouped by firing cycle. Cooling, targeting delays and future enemy movement are excluded.

Flow is measured over two simulated minutes after warm-up. Warm-up can take up to ten simulated minutes while inventories change and flow stabilises.

## Building in stages

Hover over each button to see which blocks it queues.

- **Drills only** queues the drills.
- **Drills + collection** adds the collection network.
- **Queue plan** includes delivery as well.

### Shared conveyors

Coach can route items onto a compatible conveyor that you have already built or queued.

- **Connected after construction** means the route depends on unfinished blocks. The count tells you how many transport blocks still need to be built.
- **Supporting route interrupted** means the connection is incomplete. Check for a removed belt or a cancelled queue.

## Local files and case exports

Click the **wrench** icon in the left panel and select **Export** while the issue is visible. Failed recommendations can be exported from the same menu. To include a corrected layout, use **Save solution** and **Finish case** when available.

Coach saves map snapshots as `TileData.npy` and `TileData_debug.json` under `mods/MindustryCoach/` in Mindustry's data directory. Exported ZIPs go in the `cases/` subfolder.

The exported ZIPs can include map tiles, buildings, queued blocks, rules, candidate plans, accepted and rejected route changes, simulation results and up to 256 recent planner interactions, including cursor positions, modifier keys and camera state.

Review the ZIP before sharing it. You can inspect it locally in the [Map Visualizer](../tools/visualizer/README.md). Drop the ZIP onto the window, select **Compare** and choose a plan for each side. **Difference** highlights which blocks moved, changed or disappeared.
