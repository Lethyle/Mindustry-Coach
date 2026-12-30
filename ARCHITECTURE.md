# Mindustry Coach architecture

Planning starts with a world snapshot and ends when the player queues a layout. Background searches and simulations work on captured state. The game thread validates the result against the current world.

## From world to recommendation

1. [TileDetection](src/mod/TileDetection.java) connects the game lifecycle to scanning and the HUD. [WorldScanner](src/mod/world/WorldScanner.java) and [TileClassifier](src/mod/world/TileClassifier.java) use the channel definitions in [TileChannels](src/mod/world/TileChannels.java). A [WorldSnapshot](src/mod/world/WorldSnapshot.java) provides the map data for planning.
2. [HeatmapGenerator](src/mod/HeatmapGenerator.java) owns session coordination and edit history. [PlanCatalog](src/mod/planning/PlanCatalog.java) tracks selection. [PlanningQueue](src/mod/planning/PlanningQueue.java) keeps one active search and one replaceable follow-up. [PlanPreparation](src/mod/planning/PlanPreparation.java) handles speculative work.
3. [MiningPlanner](src/mod/mining/MiningPlanner.java) assembles the request. [MiningSite](src/mod/mining/MiningSite.java) bounds the search. [LayoutGrid](src/mod/planning/layout/LayoutGrid.java) uses local indices with a closed border. Convert back to world coordinates before comparing with live buildings.
4. [LayoutSearch](src/mod/planning/layout/LayoutSearch.java) coordinates [DrillCoverageSearch](src/mod/planning/layout/DrillCoverageSearch.java) and transport evaluation. [CollectorNetworkSearch](src/mod/planning/layout/CollectorNetworkSearch.java) varies collector trees for a packing. [RouteCompaction](src/mod/planning/layout/RouteCompaction.java) aligns lanes and checks proposed shortcuts against capacity. [MiningReplan](src/mod/mining/MiningReplan.java) keeps the drill footprint fixed during transport changes. [ProductionGraph](src/mod/planning/layout/ProductionGraph.java) records collection, handoffs and downstream delivery.
5. [CandidateRanking](src/mod/mining/CandidateRanking.java) removes equivalent placements and captures live inputs on the game thread. [FlowCapture](src/mod/mining/FlowCapture.java) converts construction steps to nodes in queue order. [FlowMeasurement](src/mod/mining/FlowMeasurement.java) samples stable windows and caches rates by ordered network signature. Isolated [FlowNetwork](src/mod/mining/FlowNetwork.java) instances can advance on workers. Results are applied in candidate order. Only compare measured rates when the whole set has measurements. Preserve node ordering when changing the simulation cache because merge priority depends on it.

[RefinementPool](src/mod/planning/layout/RefinementPool.java) keeps one route per anchor set. The strongest competitive alternative goes first. Additional trials maximize the minimum number of changed anchors within a deterministic work budget. Compare refined routes before coordinating neighbours. [RouteNeighbors](src/mod/mining/RouteNeighbors.java) marks upstream collection separately from downstream delivery. A conflict is a routing preference, never a physical wall.

[SearchAudit](src/mod/planning/layout/SearchAudit.java) collects optional thread-local counts inside a replay scope. These include independent neighbour searches on that thread. Search branches, complete packings, route attempts and final options have different denominators. A memoized packing need not visit the enumeration tree again.

## From gesture to construction

[GameGUI](src/mod/ui/GameGUI.java) coordinates input and screen widgets. [MiningPanel](src/mod/ui/MiningPanel.java) and [PlanToolbar](src/mod/ui/PlanToolbar.java) build the views. [HudPlacement](src/mod/ui/HudPlacement.java) tracks their anchors and [DestinationPicker](src/mod/ui/DestinationPicker.java) resolves pointer targets. [EditGesture](src/mod/ui/EditGesture.java) keeps the original press when a modifier changes. [BranchControls](src/mod/ui/BranchControls.java) presents direction and filter choices. [PlannerCursor](src/mod/ui/PlannerCursor.java) restores native cursors when hover ends.

[ConveyorEdit](src/mod/mining/ConveyorEdit.java) owns a draft gesture. [SegmentEdit](src/mod/mining/SegmentEdit.java) reconnects a moved run. [CollectionEdit](src/mod/mining/CollectionEdit.java) moves handoffs and reverses feeders. [BranchEdit](src/mod/mining/BranchEdit.java) keeps generated connector links separate from user edits. A move can retract an unchanged connector up to its first protected contact. Device changes invalidate the flow evaluation even when the graph geometry stays the same. [EditCommit](src/mod/mining/EditCommit.java) applies the validated draft to a copy. [SegmentSlide](src/mod/mining/SegmentSlide.java) advances across the swept rectangle. At each obstruction, a press inside the pinned interval moves both adjacent runs. A press on a turning tile selects only its own run. [EditRoutingWindow](src/mod/mining/EditRoutingWindow.java) supplies bounded pathfinding and asks the editor for crossing legality.

[PlacementRenderer](src/mod/ui/PlacementRenderer.java) draws world geometry. [FlowLabels](src/mod/ui/FlowLabels.java) places rates. [PlanDetails](src/mod/ui/PlanDetails.java) computes the summary shown beside the preview. Keep the last displayed geometry stable until the next preview is ready.

[MiningPlanAdapter](src/mod/mining/MiningPlanAdapter.java) translates a layout into construction steps. [PlanProgress](src/mod/planning/PlanProgress.java) checks live placement. [NativeQueue](src/mod/planning/NativeQueue.java) submits the approved work once. The player retains control of the queue.

## Destination forecasts

[FlowForecast](src/mod/mining/FlowForecast.java) evaluates the selected layout separately from candidate ranking. [Industry](src/mod/mining/Industry.java) models connected buildings and inventories. A full receiver can back up a branch and change delivery elsewhere on the same line. Existing receivers affect the forecast without becoming construction steps.

## Verification

Build with JDK 17 and `./gradlew jar`. Import the desktop JAR into an isolated game profile. Select a deposit, compare proposals and exercise normal, Shift and Alt drags. Check that release matches the preview, undo restores the original and redo restores the edit. Queue a partial plan followed by delivery and inspect rotations, crossings and actual output.

For discrepancies, [PlanDebug](src/mod/ui/PlanDebug.java) collects interaction evidence and [PlanningCase](src/mod/debug/PlanningCase.java) captures the inputs. Compare plan geometry first, then queue acceptance and finally constructed state. The development replay harness and campaign fixtures are local and excluded from Git.
