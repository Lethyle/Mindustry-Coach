# How Mindustry Coach works

[Player guide](docs/playing.md) · [Running the tests](tests/README.md) · [Build instructions](README.md#building-from-source)

A [MiningLayout](src/mod/mining/MiningLayout.java) stores the drill positions, conveyor connections and destinations of a mining plan. Coach uses this information to draw the plan, simulate item delivery and queue construction.

## Map data and vein selection

[TileDetection](src/mod/TileDetection.java) is the mod's entry point. It listens for game events, starts map scans and connects the planner to the in-game controls. [TileClassifier](src/mod/world/TileClassifier.java) records which resource, if any, a drill can extract from each tile and which block occupies it. [OreVeinDetector](src/mod/mining/OreVeinDetector.java) groups connected ore tiles into veins.

[WorldScanner](src/mod/world/WorldScanner.java) reads the tiles on the map. [PlanCatalog](src/mod/planning/PlanCatalog.java) tracks which vein the player selected and which suggestions they dismissed. For the selected vein, Coach looks for places to put drills and routes for the conveyors.

### Background searches

The game thread copies tile data into a [WorldSnapshot](src/mod/world/WorldSnapshot.java) so the planner can search in the background while the game continues. [PlanningQueue](src/mod/planning/PlanningQueue.java) runs one search at a time.

Before showing a plan on the map and in the left panel, [HeatmapGenerator](src/mod/HeatmapGenerator.java) checks whether the player has changed the selection or the map has changed since the search began. If the player switched from copper to lead, for example, the copper plan is discarded even if it finishes first.

When the queue is idle, [PlanPreparation](src/mod/planning/PlanPreparation.java) calculates one alternative plan in advance. Coach can show it without repeating the search if the map and the player's choices still match.

## Drill placement and conveyor routing

[MiningSearch](src/mod/mining/MiningSearch.java) checks where drills and conveyors can fit around the selected vein. [MiningPlanner](src/mod/mining/MiningPlanner.java) combines the drill positions, belt routes and destinations into the plans the player can browse in the toolbar.

1. **Search area.** [MiningSite](src/mod/mining/MiningSite.java) limits the area to search. [LayoutGrid](src/mod/planning/layout/LayoutGrid.java) numbers tiles inside that area. The planner treats tiles along the edge of the grid as blocked. Convert grid positions to world coordinates before comparing them with buildings on the map.
2. **Drills.** [DrillCoverageSearch](src/mod/planning/layout/DrillCoverageSearch.java) tries groups of drill positions. [LayoutSearch](src/mod/planning/layout/LayoutSearch.java) checks whether drills can still be reached by conveyors.
3. **Collection.** [CollectorNetworkSearch](src/mod/planning/layout/CollectorNetworkSearch.java) tries different ways to connect the drills to shared belts. [RouteCompaction](src/mod/planning/layout/RouteCompaction.java) looks for shorter runs while checking how much the belts can carry.
4. **Destination.** [ProductionGraph](src/mod/planning/layout/ProductionGraph.java) records which drills feed each output. The green diamond on the map divides the collection belts from the delivery route. This lets [MiningReplan](src/mod/mining/MiningReplan.java) change the route while keeping the drills in place.

![The copper mining plan with the planner panels hidden](docs/mining-plan-no-ui.png)

### How Coach chooses which plans to suggest

[CandidateRanking](src/mod/mining/CandidateRanking.java) compares block positions, types, rotations, configurations and filters to remove duplicate plans. It also limits the number of similar suggestions. When two routes perform equally well, Coach can drop the longer or more expensive one.

[RouteNeighbors](src/mod/mining/RouteNeighbors.java) checks where drills and belts could fit on nearby veins. Coach favors routes that leave room for those drills and belts without reserving any tiles.

## Delivery rates

[FlowCapture](src/mod/mining/FlowCapture.java) copies the relevant game state and adds the planned blocks to the simulation in the same order Coach would queue them. [FlowNetwork](src/mod/mining/FlowNetwork.java) moves items between those blocks. [FlowMeasurement](src/mod/mining/FlowMeasurement.java) counts deliveries once the flow settles.

When a new belt joins an existing line, [SharedRoute](src/mod/mining/SharedRoute.java) follows the line to its destination. Each belt along the way limits how much additional traffic can reach that destination. [QueueTiles](src/mod/planning/QueueTiles.java) tracks pending construction so the planner can also consider unfinished connections.

The order in which belts move items can affect delivery rates. If two belts feed into another belt with room for one more item, the belt that updates first can fill that space. Coach includes block order when checking whether it can reuse an earlier measurement.

Coach can simulate several plans at once. It records each delivery rate in the original order of the plans and compares rates only after every simulation has finished.

### Connected buildings

[FlowForecast](src/mod/mining/FlowForecast.java) calculates the delivery rate for the selected plan using the buildings at its destinations.

[IndustryDiscovery](src/mod/mining/IndustryDiscovery.java) follows the connected buildings. [Industry](src/mod/mining/Industry.java) and [IndustryProcess](src/mod/mining/IndustryProcess.java) track what those buildings store and consume.
See [simulation limits](docs/playing.md#simulation-limits) for what the forecast assumes about power, liquids and ammo.

## Conveyor editing

[PlannerInput](src/mod/ui/PlannerInput.java) handles mouse clicks and drags. [EditGesture](src/mod/ui/EditGesture.java) remembers where the drag began, even if the player presses Shift or Alt during the drag.

[ConveyorEdit](src/mod/mining/ConveyorEdit.java) previews the route as the player drags a belt. [SegmentSlide](src/mod/mining/SegmentSlide.java) checks the tiles the belt sweeps across. For example, dragging the middle of a belt past a wall can move both sides while leaving the section against the wall in place. Grabbing a turn beside the wall moves just that side.

| Editing behavior | Relevant code |
| --- | --- |
| Reconnecting a moved belt | [SegmentEdit](src/mod/mining/SegmentEdit.java) and [EditRoutingWindow](src/mod/mining/EditRoutingWindow.java) |
| The green diamond or yellow destination square | [CollectionEdit](src/mod/mining/CollectionEdit.java), [DeliveryEdit](src/mod/mining/DeliveryEdit.java) and [DestinationPicker](src/mod/ui/DestinationPicker.java) |
| Replacing a junction | [JunctionEdit](src/mod/mining/JunctionEdit.java) distinguishes a protected crossing from a belt kept separate from a nearby drill. |
| Removing branch connections | [BranchEdit](src/mod/mining/BranchEdit.java) tracks which connections Coach added and which the player edited. |
| Flow label placement | [PlacementRenderer](src/mod/ui/PlacementRenderer.java) draws the plan. [FlowLabels](src/mod/ui/FlowLabels.java) chooses rates and [FlowLabelLayout](src/mod/ui/FlowLabelLayout.java) finds room for them. |

When the player releases the left mouse button to finish a drag, [EditCommit](src/mod/mining/EditCommit.java) applies the edit to a copy of the plan.

### Undo and automatic updates

[PlanHistory](src/mod/PlanHistory.java) stores up to 50 manual edits and keeps the original recommendation. When a manual edit matches that recommendation again, the toolbar shows the other suggestions again.

Removing or placing blocks while the plan is actice can trigger successive route changes as the system reconsiders the optimal route. Coach groups consecutive automatic changes into one undo step. Ctrl+Z restores the previous plan if it still fits the map.

## Construction

[MiningPlanAdapter](src/mod/mining/MiningPlanAdapter.java) splits the mining plan into [PlanStep](src/mod/planning/PlanStep.java) entries. Each specifies a block, position, rotation, configuration and construction stage.

[PlanProgress](src/mod/planning/PlanProgress.java) identifies completed and blocked steps. [NativeQueue](src/mod/planning/NativeQueue.java) skips matching orders already in the player's queue and checks the remaining placements before submitting them. A conflicting order stops the whole batch and reports the tile coordinates.

The queued blocks go into Mindustry's native queue.

## Settings preview

Copper Cove starts as a [Mindustry map](preview/copper-cove.msav). During the build, [CompilePreview](preview/CompilePreview.java) finds the rectangle of colored walls and writes the area inside it to `preview/cove.bin` in the mod JAR. To change the scene, edit the map inside that border and rebuild.

[CovePreview](src/mod/ui/preview/CovePreview.java) draws the [Plan and Built views](README.md#read-the-overlay). [CovePlan](src/mod/ui/preview/CovePlan.java) measures the example network and passes its rates to the same label code used during play. [CoveSimulation](src/mod/ui/preview/CoveSimulation.java) and [PreviewFlow](src/mod/mining/PreviewFlow.java) simulate item movement in the preview without affecting the player's world. The game can prepare the scene and measure rates ahead of time. The animation runs while the preview is open.

## Desktop map viewer

[LiveMap](src/mod/world/LiveMap.java) checks for a local viewer. While the viewer is active, the mod writes map tiles, camera bounds and planning overlays to a shared file.

[The Python reader](tools/visualizer/live.py) checks the revision number before and after copying data. If the game updates the map during the copy, the viewer discards that copy. If it misses a revision, it reads the full map again because the latest list of changed tiles covers only one update.

Saved cases work without a running game. [maps.py](tools/visualizer/maps.py) reads exported maps and plans, and [render.py](tools/visualizer/render.py) draws them. [Viewer setup and controls](tools/visualizer/README.md).

## Debugging and tests

**Bug reports.** [PlanDebug](src/mod/ui/PlanDebug.java) records up to 256 recent actions in the planner, including where the player clicked and which modifier keys were held. When a player [exports a case](docs/playing.md#local-files-and-case-exports), [PlanningCase](src/mod/debug/PlanningCase.java) saves that history in a ZIP file alongside the map data and mining plans.

[CandidateHistory](src/mod/mining/CandidateHistory.java) records the plans the planner considered, their construction costs, estimated delivery rates and reasons for rejection. [CompactionLog](src/mod/planning/layout/CompactionLog.java) records individual attempts to shorten conveyor routes, including which changes were accepted or rejected and how they affected construction cost.

**Conveyor routing.** [ReplayTest](tests/unit/mod/planning/layout/ReplayTest.java) uses small sections of a map to test how Coach places drills and routes conveyors.

**Overlay appearance.** Run `./gradlew visualTest` to take screenshots of Copper Cove in Mindustry. Open `build/visual/` to check whether the flow values are readable and whether any arrows or labels obscure the buildings underneath.

See [Running the tests](tests/README.md) for the full list of commands.
