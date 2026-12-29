# What's new in Mindustry Coach

## Unreleased

- Forecast factory consumption and storage backpressure through connected transport, unloaders, basic liquid supplies and power grids. Branches can also supply combustion and steam generators.

- Cycle Live, Idle and Peak firing on plans supplying ammo turrets. See first delivery, ammo refill time, sustained belt flow and changes in core delivery.

- Ctrl+click a planned belt to choose a branch block. Drag an existing splitter along its conveyor and back without leaving extra connecting belts.
- Changing a splitter or sorter filter refreshes the flow simulation.
- Connect a branch to a compatible ammo turret. Building a receiver in front of an open branch updates its flow.
- Straighten longer detours by dragging them onto a clear line. Hover a merge to see its connected arms.

## 0.1.6

Tested on Mindustry 160.9 for desktop. Import **MindustryCoachDesktop.jar** and restart the game.

- Drag conveyor runs around obstacles. Hold Shift to preserve corners or Alt to route through the cursor. Hover a corner to see both connected runs.
- Move collection points and destinations, branch with Ctrl-drag and use undo or redo to revisit edits.
- Compare simulated belt flow and alternative drill layouts. Planner tools are disabled in PvP.

## 0.1.5

Tested on Mindustry 160.9 for desktop. Import **MindustryCoachDesktop.jar** and restart the game.

- Completed simulations now show two-decimal belt rates without a tilde. The panel identifies simulated output separately from estimates.
- Estimated readings keep their tilde when a detailed simulation is unavailable.
- Flow measurements now check that total delivery has settled alongside individual belt rates before stopping early.

## 0.1.4

Tested on Mindustry 160.9 for desktop. Import **MindustryCoachDesktop.jar** and restart the game.

- Separate delivery belts now prefer to run together sooner when a route of the same length is available.
- Collection belts can now move closer to drills across wider empty corners without adding belts.
- Flow estimates now account for when new bridges and drills first transfer items in an established sector.
- Full drills wait until the next update to resume mining after freeing inventory space.
- Plan comparisons no longer reward temporary bursts above the sustained production of the drills or the capacity of the connected belts.

## 0.1.3

Tested on Mindustry 160.9 for desktop. Import **MindustryCoachDesktop.jar** and restart the game.

- New plans prefer to land a bridge just past an obstacle and continue with ordinary belts where the route allows it.
- You can now branch from a straight delivery belt beside another conveyor when there is room to move the splitter one tile sideways. The preview shows the detour before you confirm it.
- Debug exports include recent planner interactions and UI state to help explain missed drags, blocked routes and zoom conflicts. The history stays local unless you share the export.
- The in-game name is now **Mindustry Coach**. Your settings carry over.

## 0.1.2

Tested on Mindustry 160.9 for desktop. Import **MindustryCoachDesktop.jar** from the release downloads.

- Drag planned belts to reroute longer stretches and move the handoff between collection and delivery.
- Ctrl-drag to branch with routers, priority gates or either sorter. Choose a sorter filter and add another branch on a free side.
- Drop an open destination to choose its direction. Click the center bullseye to accept the suggestion.
- Hover over a destination to trace its route. Shift-click outputs to send several to the same destination.
- Separate delivery belts now prefer to run together sooner when a route of the same length is available.
- Collection belts can now move closer to drills across wider empty corners without adding belts.
- Flow estimates now account for idle belts waking up. Merged deliveries count once, and detailed overlays show zero flow on idle branches.
- Opening a plan clears the selected building so dragging and camera zoom are available. Changes elsewhere on the map recheck a drag before dropping it.
- Improved collection placement, bridge lengths and approaches to the core.

Flow values assume steady demand. Construction order and congestion can change how much each branch carries.
