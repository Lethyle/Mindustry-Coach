# What's new in Mindustry Coach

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
- Flow estimates now account for idle belts waking up. Merged deliveries count once, and detailed overlays show zero flow on idle branches.
- Opening a plan clears the selected building so dragging and camera zoom are available. Changes elsewhere on the map recheck a drag before dropping it.
- Improved collection placement, bridge lengths and approaches to the core.

Flow values assume steady demand. Construction order and congestion can change how much each branch carries.
