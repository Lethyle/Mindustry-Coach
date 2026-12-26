# Mindustry Coach roadmap

Maintain this file when we agree on a new behavior or change priorities. Record the decision, the observable success condition and the remaining uncertainty. A passing solver replay establishes what the solver produced. Only a game test can establish what actually operated. Keep an unproven report open until reproduced.

## Product decisions

- Help the player choose how much of a problem to delegate. Keep the highest ranked suggestion visible by default. Allow inspection of other plans, hiding the overlay, and dismissing a suggestion separately.
- A hypothetical operation never owns a corridor. Each independent option must work by itself. Queued work is a commitment. The player retains control of the native queue. Submit accepted steps together in production, protection, connection and transport order without imposing build barriers or cancelling work.
- Separate game rules, calculated trade-offs and learned preferences. Quality and deterministic results matter more than small timing wins. Benchmark on copies of real cases, never add deposit-specific decisions to production code.
- Permit player-directed assistance where server rules allow it. Keep competitive autonomy out of scope. An autonomous sandbox player is a possible separate experiment.

### Unfinished conveyors as player guidance

For the first suggestion, treat a coherent run of empty guiding belts as evidence of intent. Generate other transport choices that ignore that hint or reuse only a useful segment, even a single tile. Preserve physical constraints in every option. Scattered belts without a clear direction imply no preference. Record which options the player actually inspected before learning from a choice.

## Editable plans milestone

### Phase A - Stabilize and benchmark

Run identical selections on isolated campaign and custom map copies. Compare placement coordinates, directed links, build legality, coverage, capacity, and time. Include ordinary and modular sites, mixed floor resources, diagonal contact, walls, water, multiple cores, automatic building entrances and pinned entrances. Preserve the existing queue and verify both mining build orders. Keep reproducible failures separate from aesthetic preferences. Record planning latency separately from measured item delivery.

SandTester baseline on Mindustry 160.9, 25 December 2026. All 19 default selections passed individual placement checks and reproduced identical drills and directed links on repeat. The 208-tile fallback reached 156 tiles with estimated excess of 0.117 items/s. The 21-tile copper selection still took 6.36 to 6.94 seconds under concurrent testing. Whole-core selection at (23, 68) supported two entries for the 71- and 496-tile sites. A pinned single entrance rejected both. Keep these cases for the destination editor. Run SandBenchmark with arguments `13 4 irregular` for the synthetic 161-tile coverage search. Ground Zero order tests use saved fixtures. Actual sustained delivery remains unmeasured.

### Phase B - Production, collection and delivery

Expose producers, the local collection network, and delivery routes as separately editable parts of one graph. Output ports carry resource, position, direction, estimated supply, capacity and upstream dependencies. A port does not require placing an extra block. Keep alternative collection layouts so delivery distance can influence port placement. Use one mechanics evaluator across all three parts. Verify that changing a destination preserves fixed producers and that a collection-only build exposes usable outputs.

The first implementation exposes an immutable ProductionGraph from each mining option on demand. RouteQuality supplies producer contacts, capped flow and dependencies. A delivery replacement reuses fixed collection geometry. BuildPlan can retain producers and collection steps with their original bridge configuration. Direction and export count apply to the collection as a whole. Moving individual exits belongs to the destination editor.

SandTester copper 7441 beside sand 6935, three runs per policy on 160.9. All returned seven drills, 20/21 coverage, zero junctions, no estimated overload and 1.846 copper/s. Median elapsed times include graph and partial plan construction. Startup and concurrent workload affect timings.

| Speculative neighbor policy | Median ms | Collection links | Delivery links | Bridge blocks | Open 2×2 sand squares |
|---|---:|---:|---:|---:|---:|
| Full independent plan | 5947 | 30 | 17 | 2 | 27 |
| Ignore sand | 184 | 14 | 17 | 3 | 19 |
| Resource only | 191 | 30 | 14 | 2 | 27 |
| Local collection to open perimeter | 335 | 30 | 17 | 2 | 27 |

Squares can overlap. They measure remaining placement opportunities, not simultaneous throughput. Keep full planning as the control until the floor policy is chosen. Resource protection is promising here. Test whether a separate, scarce floor patch or a player-selected operation warrants stronger protection. The experiment selects neighbors by resource ID and makes no inference about hidden floor types.

Ground Zero A/C follow-up. Full coordination remains the default for ordinary deposits. On explicit ore selection only, skip speculative sand patches touching the selected overlay on the same mineable sand floor. Preserve separate sand and real infrastructure. Live snapshots carry floor drops separately from the tensor. Legacy snapshots without floor data retain full protection.

On the isolated Ground Zero fork, 24 independent requests reproduced the same geometry per configuration. With bridges, the resource-only lead approach conflicted with copper on three tiles. Building lead first then planning copper required two junctions. Full coordination and the revised default preserved both routes in either order. The revised SandTester selection matched the ignore-sand control at 31 links and 20/21 coverage in 226 and 275 ms, versus 47 links in 4534 and 4678 ms with full protection.

#### Phase B implementation checklist

- [x] **B1. Independent collection.** Generate local collection candidates with the existing placement, routing and flow evaluator. Expose usable handoffs before choosing delivery. Keep bridge chains intact through their receiver. Distinguish direct delivery from an editable belt exit. Test diagonal necks, obstructed deposits, ordinary layouts and paired rows. Connected ore does not imply connected transport.
- [x] **B2. Collection direction.** Automatic search compares four faces. The manual picker was retired in B9.
- [x] **B3. Output count.** Show x/n on the toolbar. For belt exports n is the theoretical minimum from supply requiring export and selected belt capacity, rounded up. Recompute after changing producers or belt tier. Keep fixed drills when reducing x. Maximize delivered flow, then target x-1 full belts and one remainder, or x full belts when intentionally limiting export. Report measured or estimated shortfalls honestly. Test zero, exact capacity, just over capacity, uneven groups and occupied downstream lines. Keep modular requested production distinct from export count.
- [x] **B4. Fixed plans.** Validate drills only, production with collection, and full construction. Change delivery while preserving locked geometry and untouched exits. Reject disconnected bridges, illegal placements and overload on existing lines. Verify repeatability, cancellation and unchanged native orders. Replay Ground Zero in both orders and SandTester. Compare geometry, per-port flow, cost and timing with the existing baseline before rollout.

The destination control uses Icon.effect. Cost stays on the toolbar and panel. The panel reports estimated delivery, potential, excess and belt loads. Collection orientation is automatic. Outputs changes the number of exported belts independently of the number of modular rows. Drills + collection preserves bridge configurations and leaves the same preview open at Queue delivery. The grid button restores the world toolbar at its saved anchor. Changed tiles refresh automatically and failed placement checks invalidate the cached world.

#### Phase B checks on desktop 160.9

Each result below covers eight direction edits on fixed drills, two passes through east, north, west and south. Timings include planning and game thread validation. They exclude initial selection and game startup. The two passes matched on link hashes, counts and estimated overload. These are small samples.

| Map and deposit | Median ms | Range ms | Links E / N / W / S |
|---|---:|---:|---|
| Ground Zero copper 11391 | 121 | 110�136 | 93 / 63 / 71 / 131 |
| Ground Zero lead 10096 | 110.5 | 75�284 | 54 / 54 / 56 / 56 |
| SandTester copper 7441 | 176.5 | 158�247 | 33 / 34 / 31 / 31 |
| SandTester paired sand 7408 | 27 | 26�27 | 99 / 119 / 62 / 58 |

On an isolated Ground Zero copy cleared of non-core player buildings, both build orders retained copper coverage 78 and 70 links, lead coverage 45 and 54 links, and zero estimated overload. Copper geometry matched. Lead geometry changed with the occupied map. Limiting copper to one export left 2.2/s excess. Sand retained 28 drills with 6.2/s excess on one belt and 1.2/s on two.

The search considers retained collectors, directional local layouts and reversed paired rows. It is bounded and does not guarantee a shortest route or a saturated split. A failed edit restores the last valid preview. Live HUD alignment, actual native queue interaction and measured throughput remain separate validation tasks.

#### Phase B completion

- [x] B5.0 Profile live requests and include timings in case exports.
- [x] B5.1 Validate actual collection faces and group independent exits.
- [x] B5.2 Show collection, delivery, output markers and exact queue hover previews.
- [x] B6 Share the candidate pool and preserve the selected construction subsets.
- [x] B7 Reduce measured repeated work and compare geometry and latency.
- [x] B8 Prepare likely requests and verify cache consistency.

Auto keeps the original candidate and compares all four directions on the leading drill arrangement for explicit vein requests. Output edits share the same search. Project exits from the exposed drill faces, including bends around corners. Compare adjacent independent lanes alongside distributed exits. Prefer lower remaining material cost at equal overload before optimizing spacing and saturation. Southern detours remain a separate quality issue. Resolve a draft's deposit by stable key before neighbor discovery so it cannot reserve itself.

The existing planner worker prepares up to six requests per focus. During inspection it prioritizes output count, bridge and belt alternatives for the active plan. Otherwise it prepares nearby ordinary deposits and prioritizes hover. Large paired rows depend on the exact selected tile. Explicit matching requests inherit running work. Invalidate on world changes and recheck availability and live placements before publishing. There is no timing cutoff in ranking. Debug archives include inclusive microsecond counters in timing.txt. Nested times overlap.

**December 26 isolated desktop checks.** Ground Zero and SandTester copies cleared of non-core friendly structures. Original automatic baseline has three timed passes after warmup. Updated automatic requests have twelve timed passes per site over four runs. East edits have four paired samples per site. The warm measurement is lookup and live validation only. It excludes speculative work, capture and frame presentation.

| Site | Baseline ms | Auto ms | Links before / after | East fresh / prepared ms |
|---|---:|---:|---:|---:|
| Ground Zero copper | 147.3 | 137.6 | 70 / 62 | 31.7 / 6.6 |
| Ground Zero lead | 157.0 | 169.7 | 54 / 54 | 92.9 / 6.6 |
| SandTester copper | 199.8 | 200.3 | 31 / 31 | 38.0 / 7.3 |
| SandTester paired sand | 55.9 | 82.6 | 57 / 57 | 27.6 / 6.1 |

These medians vary with game load. All sixteen direction combinations produced plans. Identical directed-link hashes on all measured automatic repeats. The original PreparationTest compared every retained east option with fresh geometry, overload and coverage, checks cancellation and mismatched requests, and verifies that partial costs sum to full cost. Both saved build-order pairs passed. Desktop hover previews were inspected using synthetic enter and exit events. Live server latency and sustained production remain unmeasured.

### Phase B corrective pass

- [x] B9 Remove the compass. Keep four internal directions. Manual orientation deferred indefinitely.
- [x] B10 Retain the current preview while an edit is pending and guard queue actions.
- [x] B11 Reuse the snapshot for unchanged world revisions.
- [x] B12 Prepare output count, bridge and belt choices on the planner worker. Retain up to 12 complete results and validate placements on reuse.
- [x] B13 Reconsider unlocked collection on destination edits. Keep committed collection fixed.
- [x] B14 Allow parallel approaches beside cores. Keep factory output protection and reject multiple belts pinned to one tile.
- [x] B15 Compare prepared and fresh layouts and check stale and cancelled work. Exercise three one-output variants on Ground Zero with and without lead built.
- [x] B16 Measure HUD events and retained heap in an isolated desktop game.
- [x] B17 Run smoke and build-order checks and verify desktop deployment.

RouteProbe runs only in the disposable caseLab profile. It clears friendly non-core buildings there. The 24 positive cases cover the core center, two southern tiles and one eastern tile, with two additional negative pinned-entry checks. Destination cases use planner calls. The HUD test fires alternating minus and plus button events after preparation and observes uiDrawEnd. Across 20 events per build, median time fell from 104.7 to 7.8 ms and p95 from 112.1 to 14.5 ms. Empty frames fell from 277 to zero. This excludes physical input, cold selection and server latency.

A separate run measured 56,292 KiB of live game heap after 20 edits and 51,053 KiB after clearing 11 ready entries while retaining the snapshot. Approximate difference 5.1 MiB. This is a GC comparison, not a byte attribution or process memory limit. Recheck on larger maps before increasing cache capacity.

Deferred work includes south-facing collection geometry and direct output dragging.

### Phase C - Flow visualization

Show estimated per-stream rates on proposed belts, with horizontal or rotated labels on long runs and external labels on short segments where space permits. Prioritize merges, branches, exits and warnings as the camera zooms out. Cache flow results between edits. Keep existing infrastructure clear outside debug mode. Distinguish extraction potential, supplied flow and estimated delivery.

First benchmark isolated engine updates against analytical flow, including warm-up, steady-state rates, runtime, update order and repeatability. Investigate reuse of real block behavior before committing to a separate deterministic simulator. Defer automatic simulation-driven topology edits. Start with fixed screen-size text and variable label density. Group contributing and resulting rates close to merges. Show existing network values only in debug mode.

#### Phase C desktop implementation and evidence

C1-C3 reuse RouteQuality and ProductionGraph. Each segment retains incoming demand alongside clipped supply. Assumptions include mean sharing across eligible contacts, nominal drill conditions and a receiving destination. Engine updates remain an offline reference because item timing and update order affect short samples.

C4-C7 use cached graph values and fixed screen-size labels. Show new steps only, prioritize limits, exports, arrivals and merges, and reduce density at distance. Hover over the first four panel bars to identify delivery paths. Debug hover estimates existing belt load. Unused potential is inferred from output count and may include local restrictions. No changes to candidate ranking.

C8 Ground Zero isolated desktop probe (tools/smoke/FlowProbe.java via RouteProbe). Real block updates at fixed delta for 1800 warm-up and 3600 measurement ticks, twice forward and once reversed per layout. Copper 7.17-7.18 vs 7.20 predicted, three reduced variants 4.98-5.00 vs 5.00 and lead 4.13 vs 4.15 items/s. Update loop 9-45 ms excluding placement. Gate priority, fallback and blocked checks passed. Twenty prepared HUD output edits took 7.56 ms median and 14.35 ms p95 to UI draw. Keep the harness restricted to disposable caseLab worlds.

Further qualification includes individual transfer counts, factories under intermittent demand, modded belts, mobile layouts and live multiplayer. Aggregate arrival tests cannot establish exact per-lane sharing.

#### C9-C19 desktop follow-up

- Show analytical values immediately. Refine the inspected layout in a cancellable background task using fixed ticks, drill contacts, conveyor spacing and different side and rear acceptance thresholds. Keep the approximation marker. Do not change routing or ranking when estimates arrive.
- Highlight a delivery path and its bar on hover. Click to pin. Resolve label density against the plan before viewport clipping so panning keeps the same anchors. Allow distant labels where space permits.
- Settings > Mindustry Coach offers Legacy, Outlined, Tinted (default) and Minimal with a fixed placeholder terrain sample. Tinted uses 18% dark backing and 10% channel color in the preview and world. Flow values default to Junctions. Hidden, Outputs only, Important values and Detailed are also available.
- Wrap long status messages and defer panel rebuilding during a press. The isolated desktop test held Select vein through a world revision. Twenty output changes had no blank frames and a median of 7.71 ms to draw.
- Ground Zero accelerated reference, 1,041 belt observations across five layouts and three passes. Mean absolute errors in items/s for the three reduced copper layouts fell from 0.686, 0.379 and 0.535 to 0.064, 0.026 and 0.038. Two-output copper went from 0.062 to 0.055 and lead from 0.027 to 0.018. Model time was 3.55 to 10.19 ms per layout in this run.
- Keep qualification open. A separate normal-loop sample after 900 warm-up ticks showed 4.95/s total but mean belt error rose from 0.374 to 0.447 over the next 1,200 ticks. With 1,800 warm-up ticks and 3,600 measured ticks the normal game loop delivered 4.983/s and mean absolute error across 63 conveyors went from 0.678 to 0.058 items/s. Interpret predictions as steady-state estimates. Bridges and junctions are simplified. Factory demand, modded belts, mobile layouts and live multiplayer remain unverified.

#### C20-C22 engine reuse investigation

- [Desktop measurements, source audit and reproduction](tools/engine/REPORT.md) cover 14 layouts, an equal-tick control and a separate normal game loop. Private execution of selected v160.9 methods matched all 780 primary belt counts under controlled ordering. On one normal-loop copper layout mean belt error was 0.01958 items/s.
- Keep low-cost congestion scoring during search. Evaluate complete candidates using isolated game mechanics and retain the results alongside prepared plans. Account for startup and late starvation before ranking. Avoid shared world and clock state.
- Research prototype only. Production integration, existing networks, additional devices and multiplayer qualification remain open.

#### C23 - Coverage and planner responsiveness

- Cache up to 16 ordered footprint indices across bridge settings. Update candidate conflicts and remaining choices locally during backtracking. Replay costly bridge-free search slices only for matching geometric inputs. Re-evaluate transport and validate the results. Retain the same coverage loss order and node budgets.
- Capture drill availability, conveyor eligibility and installed drill footprints together. Batch adjacent site rule reads. Keep custom delivery checks and final live validation.
- Offer up to five recommendations, filtering similar routes after sorting. Keep the existing strategy descriptions. The UI cap still stops some variant generation early. A separate wider shortlist for simulated ranking remains open.
- Ground Zero desktop lab, median ms of three requests per cap after warm-up. Old three / optimized three / optimized five with geometric caches cleared were copper 123/116/116, one output 48/40/35, bridge-free copper 562/438/563 and lead 166/158/159. Bridge-free with populated caches took 70/83 ms for three/five. Current five includes four distinct options on the one-output fixture. All 48 measured requests matched the baseline geometry signatures at the same cap.
- The primary bridge-free search found its first routable placement at node 142157 of 142173. Two three-option alternate searches reached the node budget. Optimality remains unproven. No bridge-derived seed changes search order. A temporary comparison against the previous enumerator passed 17200 slices across 400 generated grids including prefix extension and changed masks.

#### C24 - Isolated flow replay for selected plans

- Adapt Mindustry v160.9 item movement into a private fixed-tick network. Resolve bridge links, adjacency, belt orientation and construction order once. Keep acceptance, priority, inventories and backpressure dynamic. Snapshot on the game thread and run on Coach-Flow. Partial queue previews share the evaluation for the same graph.
- Use this for supported single-resource core routes with standard drills, conveyors or titanium conveyors, item bridges and junctions. Assume full power, no boost, accepting cores and plan order. Use the existing lightweight predictor for unsupported versions, other sinks, installed path dependencies or unsupported blocks. Search and ranking still use the cheap scoring model.
- Warm up for at least 120 simulated seconds and at least one nominal network traversal. Continue for two to six 60-second windows until adjacent counts differ by at most two items per node with no change in zero status. Display the last two windows combined. No wall-clock cutoff.
- Ground Zero desktop lab, 12 layouts, 96 paired 5400-tick runs alternating order. Median replay fell from 6.78 to 5.06 ms compared with the research prototype. Median complete preview across 36 requests was 34.29 ms, p95 60.23 ms. A repeat with concurrent game load returned the same 780 belt rates.
- All 72 matched windows through 485 seconds agreed with real block updates on belt counts and core totals. Compared with the final 240 seconds, the adaptive preview averaged 0.00625 items/s absolute error across 780 belts, maximum 0.02917, and identified all 19 stalled belts. These comparisons assume identical ordering.
- Separate game-loop control on one copper plan measured 7200 actual updates after 7200 warm-up updates. Count afterGameUpdate because frame callbacks also fire while paused. Across 63 belts mean absolute error was 0.02381 items/s versus 0.06124 for the lightweight preview. Both stalled belts matched. Other build orders, shared traffic, mobile and multiplayer need separate qualification before using these results to rerank plans.

### Phase D - Drafts and destinations

Shift-click toggles individual outputs in a group from the map or panel. Move destination handles together or individually, including between buildings. Display assigned supply before routing and delivery afterward. Support automatic building entrances, anchored entries and oriented tile groups. Ctrl+wheel rotates while ordinary wheel zooms. Right-click removes an output and reduces requested lines while preserving agreed drills. Permit intentional saturation and show unused potential. Allow drills only, production with collection, or the full plan. Ctrl+Z and Ctrl+Y undo and redo completed draft edits, never committed orders. Esc cancels the gesture.

### Phase E - Branches

Drag directly from a proposed conveyor in normal plan view. Reuse destination picking and incremental legal routing. On release anchor the block selector at the source. Offer mechanically compatible routers, gates and configurable sorters. Revalidate affected collection and delivery, update rates, and allow undo before commitment.

### Phase F - Verify mechanics and learn preferences

Compare measured and projected throughput under synchronized and staggered production, blocked outputs and varying factory demand. Preserve original suggestions, inspected choices, edits and accepted outcomes in opt-in diagnostics. Validate manual arrangements before automatically generating distribution strategies. Keep legality independent of preference learning.

## Current issue register

| Classification | Evidence and progress | Acceptance or remaining work |
|---|---|---|
| Bug | Four helper belts caused a second branch and 228 links. Refinement now compares construction and connections before breaking ties on crossings. | Case 5919628 must retain one outlet at 31/31. Recompute live masks to verify use of the westbound stub. |
| Bug | Core-adjacent tiles could look open inside a sealed corridor. Refinement now checks ordinary access to the planning boundary before and after placement. | Test long pockets. A local boundary is a proxy for the wider world. Extend assessment to all routing stages. |
| Bug | Existing junctions could be scored like replacements. Recognized installed channels now get reuse credit. | Check empty and adjacent junctions, mixed channel occupancy and build/delete stability in game. |
| Bug | Single-partner matching missed nearby mines. Store additional local peers, replay them and check earlier compatible corridors after reroutes. | Verify both build orders. Sequential checks do not guarantee global compatibility. |
| Unconfirmed | Suspected unconnected bridge in image 13. Published destinations existed. | Compare intended, queued and built link configurations before changing native queue behavior. |
| Missing option | A shortened bridge terminal blocks side insertion. Explore an adjacent linked relay as well as a sender inside an existing span. | Cases 6828997 and 6635401. Verify complete alternatives, not only block counts. A generated option need not win. |
| Preference | Compact collection, grouped approaches, full belts and few crossings are useful when they buy something. | Never eliminate a useful topology just because a shorter or prettier option exists. Preserve genuine economic and spatial choices. |
| Interface | Hide completed transport in normal view, distinguish reuse in diagnostics and draw plans below units. | Visually verify zoom, tooltips, tile-sized junction outlines and preview interaction. |

## I. Engineering correctness

0. Preserve replay inputs and expected observations. Local copies of Ground Zero exports are under runtime/regression/groundzero. Keep raw player captures private. Use tools/smoke/CoachCases.java with that directory, ReplayCases for repeatability, PairTest for independent order, and WorldBench for Veins. Retain Frozen Forest, core footprints, inaccessible terrain, capacity and build/delete fixtures. Compare delivery, coverage, construction, transport topology and timings.
1. Model existing directional components, unfinished transport, separate junction channels, bridge direction and configuration, and existing routers and distributors. Consult native block placement and replacement methods. Defer automatic distributor placement.
2. Count new core inputs separately from transport handoffs. Verify remaining capacity through shared suffixes and actual insertion geometry. Reuse compatible partial capacity and split only when useful. Never introduce unintended resource mixing. Do not infer demand from core fullness.
3. Validate published steps against the native queue and actual constructed world. Check rotations, bridge links, drill inventories and delivered items under staggered and simultaneous construction. Record which measurements are estimates.

## II. Planning intelligence

4. Reuse scanner data and shared world analysis. Separate production, collection, transport, destination, input and power components so mining and later factories share the architecture. Respect explicit reservations separately from queued work.
5. Preserve diverse competent alternatives. Compare ordinary collection, crossings, installed capacity, shared corridors, independent streams, alternate destinations and low-cost layouts. Remove exact duplicates and provably wasteful options. Test each strategy independently.
6. Vary bridge topology, collector positions, merges, perimeter routes and internal trunks with drills held fixed. Check side inputs and final discharge for every proposed configuration. Evaluate coverage separately from route quality.
7. Compute actual resource requirements from native block costs and game rules. Exclude unchanged buildings and account for queued commitments. Show affordability and estimated delivery. A cheaper lower-output option can be desirable when the trade-off is explicit.
8. Preserve usable free space and reachability for differently sized and adjacent friendly cores. Compare against original access. Do not force core spacing on dense factories. Consider multiple distant destinations without nearest-centre shortcuts.
9. Discover interactions from candidate footprints, channels, capacity and approaches. Compare combinations within connected groups, including changes to both layouts. Keep each proposal independently selectable. Verify Ground Zero copper and lead with either built first.

## III. Player interaction

The left HUD opens with the planning button or Ctrl+P. Pick a vein to compare up to three distinct proposals. Native ping retains plain P. Choose an eligible drill and allow or disable new bridges before queuing the plan or only its drills. Both actions use native construction order. No transport-first action. Bridge-free search can seed rows separated by conveyor lanes when dense layouts fail. Report full-plan material costs and ore coverage. Future work includes explicit production locks, comparing transport on fixed drills and recording inspected choices.

10. Show new work in normal view and recorded flow, capacity, existing paths and decisions in debug. Add multi-operation exports with one initial world, individual proposals, comparison decisions and preferred constructions. Give manual refresh visible feedback.
11. Explore mode selects a vein. Offer three or more materially distinct solutions when available, show costs and delivery, lock production, queue drills alone and compare remaining transport. Support planning separately, together or for later. Allow the same interactions for future factories.
12. Add native settings per assistance domain and simplify the controls when only one domain is active. Separate hints, on-request help and proactive suggestions. Record only with player controls. Keep the displayed ordering, actually inspected alternatives, chosen components and later edits. Unseen alternatives are unknown. Deliberate comparisons carry more information than accepting a default.

## IV. Learned intelligence

13. Compare personalized spatial candidate ranking against deterministic defaults on held-out maps. Separate missing candidates from bad predictions. Keep exploration available and retain hard validation.
14. Predict useful objectives from economic context, player behavior and enabled assistance categories. Respect explicit goals and avoid inferring that dismissal means bad engineering.
15. Guide search toward promising regions, corridors and combinations while retaining deterministic fallback and coverage of unfamiliar strategies. Evaluate quality, runtime and player control independently of acceptance rate.

## Verification record for the routing changes

- Run `mod.planning.layout.CoachCases runtime/regression/groundzero runtime/caseLab` with the desktop jar, game classes and compiled smoke tools. The second directory is optional. These local captures are excluded from Git. Keep a copy of the four order grids when replacing the probe data.
- In isolated Mindustry 160.9, the helper row used one stream and zero junctions. Its west end turned south. The installed junction stayed at (149,115) after rescan. The synthetic 40-row access test distinguished a sealed pocket from an open one.
- Count streams when comparing direct delivery with a handoff. A speculative peer should not force both a worse route score and more replacements of actual belts. Revisit this preference for explicit joint plans. In the upper pair, both orders yielded 31/31 copper and 27/27 lead with zero junctions. Copper used 156 links. Lead used 154 first or 156 second.
- Queue requests were submitted to the native builder. For simulation, the test placed buildings and configured links directly, then advanced 43,200 ticks per trial. Native construction timing and the reported disconnected bridge remain open.
- All 14 saved grids replayed consistently five times. The turning chain won on the saved grid, while the refreshed game snapshot selected another arrangement. The inline relay won in both. All three PvP fixtures matched their saved routes, including the zero-coverage fixture. Investigate candidate generation separately from ranking when a preferred layout is absent.

### Ground Zero copper coverage

Run `mod.planning.layout.ExactMine` against the original ZIP for case 1798099336681. The offline search relaxes terrain and enumerates by increasing uncovered tiles. Each mechanical drill needs a free adjacent outlet. Without bridges the outlet also needs an open path to the cluster exterior or a sink. A routed witness on the real grid matches each upper bound. With bridges the maximum is 78/81. Without bridges it is 75/81. The live solver retains its deterministic limits. Recheck both the bounds and the witnesses if block mechanics change.

Mindustry 160.9 isolated updates with staggered starts delivered 4,318 and 4,152 copper respectively over 36,000 measured ticks after 7,200 warmup ticks. These measurements cover the two recommended layouts. They do not establish minimal construction cost.

### Vein controls

Keep repeated interior drill templates deferred. The planning shortcut opens vein selection independently of the left panel. Anchor drill selection, bridge permission, variant navigation, full-plan cost and queue actions at the selected world point. Drag anywhere on the floating controls to move their world anchor. Keep them separate from the left panel. The left panel moves vertically by its title or collapsed hammer icon and opens with the header aligned to that icon where space allows. Preserve camera zoom over the map. Ctrl+P expands the panel in selection mode. Use a single white pickaxe cursor on eligible veins. Clip floating controls at the viewport boundary and preserve their world position. Show estimated additional unboosted output per second, excluding already supplied drills. Drills only keeps the selected drill footprints fixed and immediately previews transport. Include an independent lane alongside existing belts among transport trials. Compare up to three distinct routes, display transport costs, and append only transport on confirmation.

Use native framed Mindustry buttons for actions and native toggle states for selected tools. Keep read-only labels quieter than buttons and use a subtle shared tint.


### Mining compatibility

The live scanner records floor drops for copper, lead, coal, sand, scrap, titanium, thorium, beryllium and tungsten. Preserve the first seven channel values for existing captures. Discover veins independently of the currently preferred drill. Prefer that drill where legal, otherwise choose an available compatible drill by lowest tier, footprint and content ID. Apply the same exclusions to the palette, restored plans and neighboring deposits. The game checks actual tile drops and placement. Wall bores, power distribution and liquid supply remain separate planning work.

During vein selection, the normal arrow and native drill cursor temporarily share the pickaxe. Restore both when the pointer leaves a vein or selection ends.

### Repeated planning and bridge selection

After a full queue submission or transport confirmation, keep the panel open for the next vein. Put the floating actions behind the native HUD. The detached drill palette follows the selector. The toolbar owns cost, coverage and estimated output while the panel identifies the resource, drill type, strategy and transport counts. Use the native environment and player availability checks for custom games too. Enable bridge exploration without inserting decorative spans. Disabling bridges rules out new bridges.

### Modular mining and destinations

Click a continuous field to size paired rows for one full conveyor by default. Keep each output independent and round up to a complete pair. Excess potential production is intentional. Display the nominal belt limit separately from the extraction estimate. The current bounded search considers four orientations and one through four lanes, with regular or titanium conveyors. Same-resource tiles sharing an edge or corner form one deposit. Above 160 connected tiles, try modular planning first. For up to 320 tiles, fall back to ordinary coverage if a single module fails. Preserve explicit multi-lane requests and queued modules.

A destination can be the default friendly cores, a chosen building, a specific perimeter input or an open tile with a chosen output direction. Hover previews geometry. Confirming triggers routing. Retain the selection through the drills-only handoff.

Next compare player examples on a custom map, including incomplete rows and constrained exits. Extend destination support beyond storage and compatible crafters, model actual factory demand, and allow drawing production areas with explicit inputs and outputs. Preserve click selection alongside optional drag selection.

### Discovery along proposed transport routes

For ordinary and modular mining with automatic or custom destinations, index nearby production opportunities along the proposed path after routing. Evaluate encountered deposits on the actual map independently of hypothetical belts. Prefer rerouting transport around the resulting drill footprints, collection contacts and links, keeping parallel belts adjacent where feasible. Discovery distance is derived from drill reach and does not reserve a fixed ore margin. Check changed paths again and record encountered plans and their independent coverage in the trace. Compare both build orders against independent plans with RouteOrderTest.

RouteIndex handles spatial discovery. RouteCoordination shares iterative rerouting and terminal path search. Each producer supplies its own independent layout and contact rules. A custom destination belongs only to the selected operation. Nearby ordinary deposits keep their normal core destinations. Extensive deposits need a chosen module location and lane count before they can serve as independent neighbors. Future factory planners should supply their footprints and ports through this same interface.

Transport search distinguishes fixed obstructions from independent production and hypothetical belts. Minimize production conflicts first, then compare route length and the cost of using ore or projected conveyor tiles. A hypothetical belt can be crossed without reserving it or merging into it. During discovery, producer footprints and collection contacts take precedence over hypothetical belts. Real occupied tiles still follow game placement rules.

Use Mindustry's effective tile drop for mining. Transport can cross extensive sand fields at normal cost. Preserve ordinary sand deposits, selected mining targets and ore overlays. Both sand floor variants use the same rule.
