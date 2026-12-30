# Mining planner

[Installation](../README.md#installation) · [Changelog](../CHANGELOG.md) · [Report an issue](https://github.com/Lethyle/MindustryCoach/issues)

## Comparing layouts

Press **Ctrl+P** and click on a vein. Use the arrows on the floating toolbar to cycle through layouts. **Tools** brings the toolbar back to your unit.

Compare ore coverage, construction cost and simulated delivery. Covering more ore only increases delivery if the conveyors can carry the extra items.

For example, drills producing 7 copper/s will saturate a single 5 items/s belt. Use **+** next to **Connected** to route a second output and compare the new delivery rate and cost.

## Overlay colours

- **Yellow outlines** mark drill footprints.
- **Green belts** collect ore from the drills. The **green diamond** marks where delivery starts.
- **Blue belts** carry ore to the destination. The **yellow square** marks the last belt and the arrow shows its output direction.
- **Purple chevrons** mark an item bridge.

The colours correspond to construction stages. A blue belt can still collect ore directly from a drill.

## Editing a plan

Clear any block selected in Mindustry before dragging. Hover over a conveyor to highlight the editable section. Release to apply the preview.

| Action | Control |
| --- | --- |
| Move a conveyor | Drag it sideways. To get rid of a detour, drag it back onto the straight line if there's room. |
| Move a corner | Drag left or right to move the vertical part. Drag up or down to move the horizontal part. |
| Keep the corners | Hold **Shift** while dragging. |
| Route through a tile | Hold **Alt** and drag to that tile. |
| Move a bridge | Drag either end. Both ends need a clear tile and the bridge has to reach. |
| Change where collection ends | Drag the green diamond. |
| Change where delivery ends | Drag the yellow square. Aim at the side of the building you want to feed, or near the centre to let Coach pick a side. |
| Leave the belt on empty ground | Pick a direction when you let go. The middle button keeps the suggested direction. |
| Trace an output | Hover over its bar or endpoint. Click to pin it. **Shift+click** to group outputs. |
| Cancel a drag | **Esc** |
| Undo or redo a plan edit | **Ctrl+Z** or **Ctrl+Y** |

A red preview indicates a blocked or invalid route. Check for queued buildings, occupied bridge endpoints and enough room to turn into the destination.

## Branches

**Ctrl+drag** from a conveyor to add a branch. Starting on an existing branch block keeps its type and sorter filter.

- **Ctrl+click** a conveyor to place a branch block without drawing a route.
- Click or **Ctrl+click** a branch block to change the block or its filter.
- Drag the block along the conveyor to move it.
- Right-click the last belt of an added branch to remove that branch.

### Supplying a Scatter from a core line

On a line carrying lead to the core, **Ctrl+drag** from a straight section to a Scatter. With the core straight ahead and the Scatter to the side, the branch block determines which destination gets priority.

- A **Router** shares lead between both exits while both can accept it.
- An **Overflow Gate** gives the core priority.
- An **Underflow Gate** gives the Scatter priority.

You can also leave the branch on empty ground and build the turret later. Keep the final belt outside the turret footprint and point it towards the turret.

A belt can end at any friendly building. If the building can't accept the item, it still appears under **Destinations** with a rate of **0.00/s** and a warning. A Duo supplied with lead is one example.

## Flow simulation

Rates are in items per second. A reading of **4.70 / 5.00** means the belt carries 4.70 items/s out of a capacity of 5.00.

- **Drill potential** shows how much the drills could produce with unrestricted outputs.
- **Simulated** shows sustained delivery once the belts settle. **Est.** or **~** marks an estimate.
- **Destinations** groups belts by receiving building. The final rate can exceed the rate at the green diamond if more drills feed the delivery belt along the way.
- **No destination** means the belt ends without a receiver. Items can back up to a shared splitter.
- **Undelivered** is the difference between drill potential and delivery. Check for disconnected outputs and congested merges.

The simulation counts whole items over a fixed interval. A small difference such as 4.14/s delivered out of 4.15/s potential can come from the timing of the last item.

A full core still shows the rate the route can deliver. Excess ore is destroyed.

## Experimental simulation

The simulation treats the plan as already built and includes connected buildings on the map. Existing buildings stay out of the construction queue. The forecast updates as conditions change while the preview is open.

### Turrets

An idle Scatter accepts lead until its ammo reserve fills. Once the branch backs up to the router, the remaining lead can go to the core. The turret can show **0.00/s** sustained delivery even if it received enough lead to fill its reserve.

With a plan supplying an existing ammo turret, click the button beside **Production** to cycle through the firing modes.

- **Live** follows the turret's current firing state.
- **Idle** simulates filling the reserve without firing.
- **Peak** simulates continuous firing at the selected ammo's base reload rate, adjusted for the building's time scale.

**First delivery** and **Ammo full** measure time from the start of the simulation, excluding construction. **While filling** measures arrivals between the first and last refill item.

**Peak use** is measured in resource items per second. The reserve uses ammo units. One item can provide multiple units.

The green gain at the core compares sustained delivery against the same plan with open branches. An orange warning appears if shared storage fills within the first two minutes, accounting for deposits and withdrawals.

### Factories and storage

A container can receive items during the simulation and show **0.00/s** once full. An unloader can keep the branch moving while its destination has room.

**Simulated use** counts the selected resource consumed by a building across all supply lines. Each belt bar counts only the items arriving on that planned belt.

Orange messages flag missing ingredients, power shortages and blocked outputs. Adding an output belt while the preview is open updates the forecast.

### Simulation limits

The simulation follows the network connected to each destination. It covers ordinary item recipes, separate and linked storage, unloaders, standard conveyors, routers, gates, sorters, junctions and buffered item bridges.

- Basic pumps and conduits, batteries, combustion generators and steam generators are included. Liquid transfer and unloader priorities are approximate.
- Other generators and unrelated power loads keep their current values. Planned drills assume normal power.
- Turrets use one ammo type. Burst costs are grouped by firing cycle. Optional cooling, targeting delays and future enemy movement are excluded.
- Future construction and logic commands can change the result. A warning identifies unsupported connected buildings.

Flow is measured over two minutes after warm-up. Warm-up can take up to ten simulated minutes while inventories change. Large reserves can outlast the simulation.

## Building in stages

Hover over each button to see which blocks it queues.

- **Drills only** queues the drills.
- **Drills + collection** adds the local collection network.
- **Queue plan** includes delivery as well.

Existing construction orders stay in the queue. **Ctrl+Z** only undoes edits to the preview. Cancel queued blocks through Mindustry's build controls.

## Local files and case exports

Click the **wrench** and select **Export** while the issue is visible. Failed recommendations can be exported from the same menu. To include a corrected layout, use **Save solution** and **Finish case** when available.

Coach saves map snapshots as `TileData.npy` and `TileData_debug.json` under `mods/MindustryCoach/` in Mindustry's data directory. Exported ZIPs go in the `cases/` subfolder.

**Review the ZIP before sharing it publicly.** It can include map tiles, buildings, queued blocks, rules, candidate plans, simulation results and up to 192 recent planner interactions, including cursor positions, modifier keys and camera state.

You can also report an issue with a screenshot showing the intended route.
