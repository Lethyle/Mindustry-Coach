# Changelog

Desktop builds are tested on Mindustry 160.9. Download **MindustryCoachDesktop.jar** from [Releases](https://github.com/Lethyle/Mindustry-Coach/releases), import it in Mindustry and restart the game.

## 1.0.0-beta.2

### Planning and construction

- Coach can connect to compatible conveyors already in your build queue. **Connected after construction** shows how many transport blocks are still missing.
- Delivery estimates account for traffic already using a shared belt. The panel warns you if the supporting route breaks or the simulation delivers nothing.
- Queuing a full plan clears its details from the sidebar. They stay cleared when construction finishes.

### Map and toolbar

- Tooltips follow their buttons as the camera moves. The main and branch toolbars now use the same tooltip style.
- Fixed toolbar and left panel fickering caused by flow updates. Short conveyor bends have more room for flow labels.

### Map Visualizer and case exports

- The optional [Map Visualizer](tools/visualizer/README.md) opens saved maps and planning ZIPs. Compare two recommendations side by side or highlight the blocks that changed.
- Follow the in-game camera and watch construction on the same computer. Live viewing is disabled in PvP and games with fog of war.
- Case exports now record candidate plans and the route changes Coach accepted or rejected during the search.

## 1.0.0.beta.1

- Requires Mindustry 160.9 or later on desktop.
- Right-click or press **Esc** to cancel a drag. When moving a belt with **Shift**, the preview leaves neighboring belts unhighlighted even when they line up with the moved section.
- Debug exports now include up to 256 recent planner interactions.

- Preview the four overlay styles on a live mining scene in **Settings**. Switch between **Plan** and **Built** to watch the belts fill, or use the grouped controls reference to look up shortcuts.
- Choose how often flow values appear and enable high contrast for busy terrain. Destination rates stay on the belt as you zoom.
- Press **Backtick** to bring the floating toolbar to the cursor. Moving the camera no longer makes the toolbar shimmer.
- Drag an isolated junction like a straight belt, or click it to restore a conveyor. Crossings stay protected.
- Undo up to 50 manual edits. **Ctrl+Z** can also restore a layout after automatic replanning. Manually restoring the recommended layout brings back its alternatives.

- The simulation now follows connected factories, storage, conveyors and unloaders. It accounts for basic liquid supplies, power grids and belts backing up when a building fills.
- Branches can supply combustion and steam generators.
- Plans supplying ammo turrets now have **Live**, **Idle** and **Peak** firing modes. The panel shows first delivery, refill time, sustained supply and changes in core delivery.
- Building a turret in front of an open branch updates the forecast. Buildings that can't accept the selected item appear under **Destinations** with a warning.
- **Ctrl+click** a conveyor to add a branch block. Moving it along the belt and back no longer leaves extra conveyors behind. Changing the block or its filter updates the simulation.
- Longer detours can be straightened in one drag when the route is clear. Hovering over a merge highlights the connected sections.

## 0.1.6

- Added conveyor dragging. Hold **Shift** to preserve corners or **Alt** to route through the cursor. Hovering over a corner highlights both connected sections.
- Added movable collection points and destinations, **Ctrl+drag** branching, undo and redo.
- Added simulated belt rates and alternative drill layouts.
- Disabled the planner in PvP.

## 0.1.5

- Completed simulations show rates to two decimal places. Estimates keep the **~** prefix.
- The simulation now checks that both total delivery and individual belt rates have settled before stopping early.

## 0.1.4

- Delivery belts run alongside each other sooner when both routes are the same length.
- Collection belts can move closer to drills around wide corners without increasing belt count.
- Fixed the timing of the first transfers from new drills and bridges in established sectors.
- Full drills now wait one update before resuming after inventory space clears.
- Temporary bursts above drill or conveyor capacity no longer improve a plan's ranking.

## 0.1.3

- Bridges now end just past an obstacle when the route can continue on ordinary conveyors.
- A branch can start beside another conveyor if the splitter has room to move one tile sideways. The preview shows the detour before placement.
- Case exports include recent planner inputs and UI state to help reproduce drag, routing and zoom issues. This history stays local unless the export is shared.
- Renamed the mod to **Mindustry Coach** in game. Existing settings carry over.

## 0.1.2

- Added dragging for longer conveyor sections and the point where collection ends and delivery starts.
- Added **Ctrl+drag** branching with routers, overflow and underflow gates, sorters and inverted sorters. Branches can share a block and sorter filter.
- Dropping a destination on empty ground opens a direction selector. The centre button accepts the suggested direction.
- Hover over a destination to trace its route. **Shift+click** to send several outputs to the same destination.
- Delivery belts favour parallel routes of equal length. Collection belts can move closer to drills around wide corners without extra conveyors.
- Flow estimates account for idle belts starting up again. Merged deliveries count once. The detailed overlay shows zero on idle branches.
- Opening a plan clears the selected building to allow dragging and zooming. Map changes during a drag trigger a final route check on release.
- Adjusted collection belt placement, bridge lengths and approaches to the core.

Flow estimates in this version assume steady demand. Construction order and congestion can affect individual branch rates.
