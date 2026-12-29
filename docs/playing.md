# Playing with Mindustry Coach

[Installation and quick start](../README.md) · [Report a problem](https://github.com/Lethyle/MindustryCoach/issues)

## Compare plans

Press **Ctrl+P** and select a vein. Open **Tools** to bring the floating toolbar back to your unit if it goes off screen. The arrows cycle through recommendations. **Connected** controls how many outputs have delivery routes.

A plan covering more ore can deliver less if too many drills share a belt. Compare **Drill potential** with **Simulated**, then look at the individual destination bars. If a belt is nearly full, try another output before adding more drills.

| Overlay | Meaning |
| --- | --- |
| Yellow outline | Planned drill footprint |
| Green belts and green diamond | Collection route and handoff point |
| Blue belts and yellow square | Delivery route and final belt |
| Purple span | Item bridge |

The colours show construction stages. A belt can still collect from a drill along the delivery route.

## Edit the preview

Clear the building selected in Mindustry before you drag. Hover over the draft to see editable runs. Release to apply a valid preview.

| Action | Control |
| --- | --- |
| Move a straight run | Drag it sideways. Drag a detour back onto the line to straighten it where there is room. |
| Choose a leg of a corner | Drag horizontally to move the vertical leg, or vertically to move the horizontal leg. |
| Preserve corners | Hold **Shift** during the drag. |
| Route through the cursor | Hold **Alt** and drag to a waypoint. |
| Adjust a bridge | Drag a bridge endpoint within its permitted span. Both ends need clear tiles. |
| Move a collection point | Drag its green diamond. |
| Change a destination | Drag the final belt. Aim at a building edge to pick a face, or near its centre to let Coach choose the approach. |
| Set a discharge direction | On empty ground, choose an arrow or accept the suggested direction with the centre button. |
| Inspect an output | Hover its bar or endpoint. Click to pin it. Shift-click to group outputs. |
| Place or change a branch block | **Ctrl+click** a belt or an existing splitter. Choose a filter if prompted. |
| Add a branch | **Ctrl+drag** from a belt. Starting on an existing splitter reuses its device and filter. |
| Move a splitter | Drag it along its conveyor. Check the connecting belts in the preview before releasing. |
| Remove an added branch | Right-click the last belt of that branch. |
| Cancel or revisit an edit | **Esc** cancels a preview. **Ctrl+Z** and **Ctrl+Y** undo and redo draft edits. |

A red preview means Coach couldn't find a legal connection for that gesture. Check for queued buildings, an occupied bridge endpoint or an incompatible receiver. A splitter needs room on its sides. Try a clear section of the same line.

### Example – feed a Scatter

1. Select a lead vein and generate a route to the core.
2. Hold **Ctrl** and drag from a clear belt to the Scatter. Choose a router to share the incoming lead.
3. Check both destinations. To prioritise the straight route, try an overflow gate on a straight section with the core ahead.
4. Drag the splitter along the same conveyor to change where the branch leaves it.

You can also leave the branch pointing at empty ground and build the turret in front of it later. The final belt must remain outside the turret footprint. Coach checks ammunition compatibility, so copper cannot supply a Scatter.

## Read flow and capacity

Rates are in items per second.

- **Drill potential** is the production available from the covered ore with unrestricted outlets.
- **Simulated** measures delivery through the planned network while receivers accept items. **Est.** or a **~** marks an estimate. Detailed simulation targets Mindustry 160.9 and supported blocks.
- **Destinations** groups final belts by receiver. A bar showing **4.70 / 5.00** carries 4.70 items per second on a belt rated for 5.00. A drill feeding a belt after a collection point can raise its final rate.
- **No destination** means the outlet delivers zero. A dead end can back up to a shared splitter.
- **Undelivered** is the gap between production potential and delivery. Check disconnected outputs and congested merges.

The simulator counts whole items over a finite interval. A difference of 0.01/s can be sampling noise. Existing traffic, power shortages and actual demand can change live results.

A storage warning describes inventory space. A full core can still show the capacity of the route. Turret demand depends on combat. The displayed rate tells you how quickly ammo could arrive while the turret accepts it.

## Build in stages

**Drills only** queues the producers. **Drills + collection** adds the local transport. **Queue plan** submits the full proposal. Hover over the buttons to check what each includes. Coach respects existing construction orders. Undoing a draft does not cancel orders already in Mindustry’s queue.

## Local files and case exports

Coach writes map snapshots (`TileData.npy` and `TileData_debug.json`) to `mods/MindustryCoach/` in Mindustry’s data directory. Exported cases live under `cases/` there.

To report a routing issue, open the wrench and choose **Export**. For a failed recommendation, the wrench can export the failed case directly. If you have a better layout, use **Save solution** and **Finish case** when available.

An export can include map tiles, buildings, queued blocks, rules, plan candidates, simulation results and up to 192 recent planner interactions such as cursor positions, modifier keys and camera state. Inspect the ZIP before attaching it to a public issue. A screenshot with the intended route drawn on it is useful even without the ZIP.
