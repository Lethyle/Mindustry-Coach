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

The first implementation exposes an immutable ProductionGraph from each mining option on demand. RouteQuality supplies producer contacts, capped flow and dependencies. A delivery replacement reuses fixed collection geometry. BuildPlan can retain producers and collection steps with their original bridge configuration. Interactive editing and support for changing individual exits are still pending.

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

### Phase C - Flow visualization

Show estimated per-stream rates on proposed belts, with horizontal or rotated labels on long runs and external labels on short segments where space permits. Prioritize merges, branches, exits and warnings as the camera zooms out. Cache flow results between edits. Keep existing infrastructure clear outside debug mode. Distinguish extraction potential, supplied flow and estimated delivery.

### Phase D - Drafts and destinations

Move destination handles together or individually, including between buildings. Display assigned supply before routing and delivery afterward. Support automatic building entrances, anchored entries and oriented tile groups. Ctrl+wheel rotates while ordinary wheel zooms. Right-click removes an output and reduces requested lines while preserving agreed drills. Permit intentional saturation and show unused potential. Allow drills only, production with collection, or the full plan. Ctrl+Z and Ctrl+Y undo and redo completed draft edits, never committed orders. Esc cancels the gesture.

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
