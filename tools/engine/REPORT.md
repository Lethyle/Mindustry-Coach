# Mindustry Coach C20–C22 | Engine reuse decision

## Decision

Use the game's transport algorithms in an isolated, version-pinned Java network for final evaluation. Retire the lightweight flow predictor for supported layouts after integration tests. Retain cheap routing constraints and an overload-aware search score until a replacement preserves the candidates that matter. Do not execute live building updates on a planner thread.

The experiment distinguishes three forms of reuse.

- **Direct binary reuse.** Running inherited conveyor movement works on a controlled fixture. The object lifecycle, time and neighbor access make arbitrary live building instances unsafe as independent worker tasks.
- **Source reuse.** The proof of concept extracts the original movement, insertion, production, dumping, bridge, buffer, junction and gate methods at build time. They run against private state. This is the preferred direction. Coach still owns the bindings, version checks, snapshot, ordering and validation.
- **Reference execution.** The actual installed game runs in a disposable profile for comparisons. This is the reference for correctness. It is never required in the player's session.

The code here is an experiment under tools. No runtime mod source, installed mod or player save was changed.

## C20. Dependency audit

### Why direct reuse is limited

The source tag is [Mindustry v160.9](https://github.com/Anuken/Mindustry/tree/v160.9/core/src/mindustry). I checked compiled methods using javap on the installed desktop jar, including generated Building. Line numbers below are for that source tag or this checkout.

| Code | Finding | Isolation decision |
|---|---|---|
| Conveyor.java 254–304, 353–385 and Edges.java 51–67 | Movement mostly uses local arrays and a next pointer. Both input methods resolve facing edges through the global world even for one-tile blocks. | Keep movement and acceptance, redirect the edge lookup. |
| BuildingComp.java, offload and produced | Producing an item can affect sector statistics and unlocks. Proximity reads the world and building creation takes a global entity ID. | Private nodes, inventory and proximity. Omit production side effects, sleep registration and entity lifecycle. |
| Drill.java, updateTile | Progress, warm-up, dumping and offloading are timing-sensitive. Effects use global random state. | Extract update, remove visual effects and their random draws. Supply ore counts and drill time. |
| ItemBridge.java 318–361 and 437–505 | Looks up links in the live world and updates the receiving bridge's incoming list. Source even preserves an intentional compatibility quirk in checkAccept. | Bind lookups to private tiles. Preserve intermediate versus terminal roles. Limit validity check to same-type legal links, same team. |
| BufferedItemBridge.java and ItemBuffer.java | Buffered transfer uses both a tick timestamp and a timer. | Bind both to the same private clock. |
| Junction.java and DirectionalItemBuffer.java | Each direction has its own queue. Time.time governs release. | Private clock and captured item registry. |
| OverflowGate.java | Depends on neighbor acceptance, instant transfer rules, enabled state, invert and per-direction flip bits. | Private neighbors and local rotation. |

Direct proof in the disposable world used a separate unregistered bridge object pointing at a fixture tile. Changing the real remote tile from empty to a bridge changed its acceptItem answer from false to true with unchanged private link. A normal junction released zero items after 5,400 updateTile calls with time frozen and one after advancing the clock. The real game world and timing were deliberately manipulated only inside this offline fixture.

### Scanner and cache

TileChannels reserves 15 positions. TileClassifier writes six including ore and factory. WorldSnapshot also carries floorDrops. ItemRoutes and BeltGap supplement that information with direct game-thread inspection. A tensor by itself cannot reconstruct live transport. The experiment predicts **new** plans with drill scores, block types, coordinates, rotation, bridge links, order and core footprint. Extending it to installed infrastructure requires snapshots of inventory and item positions, timers, directional buffers, update order, clock phase, enabled state, actual consumption and connections including outside traffic. Capture the connected operation on the game thread. Do not rebuild the whole tensor to transport simulation data.

PlanPreparation has a six-attempt limit and a twelve-result ceiling. It keys by epoch and options, checks rule context and validates placement on retrieval. FlowEstimate belongs to an inspected MiningLayout. Prepared geometry need not contain flow. Cache final evaluations by the ordered network and relevant block parameters, selected scenario, external supply/demand and evaluator version. Cache search results separately, including changes to rejected corridors. A still-buildable path can cease to be optimal. Incomplete searches and errors cannot establish infeasibility.

## Methods and scope

- Ground Zero local fork, non-core friendly buildings cleared. Four requests produce three published alternatives each. P0–2 are ordinary copper, P3–5 reduced to one output, P6–8 bridge-free copper, P9–11 lead. P12 and P13 are additional controls generated by altered scoring. These twelve primary options represent two deposits, not twelve independent maps.
- Desktop Mindustry 160.9, Java 17 on i5-12450HX, 12 logical processors. Used full JDK for ThreadMXBean because the bundled runtime lacks java.management. jar SHA-256 02085CFB71271A745914A641715608E44635EBA6D9EA2397D379DEA579D50712. Coach build FAA43A3885EA9E4F6DB6DB24425F5F3906A81186977080A7A0093400B4C20777. Fork 6829E6DA3B3BDB4A3284B3897E47960947C575399475C8EB79D5DE236AEBEBDD.
- Fixed delta 1, empty inventories, accepting core, default mechanical drill, single resource, no coolant. Count successful conveyor pass calls for 3,600 ticks after 1,800 warm-up ticks. Reference is actual Building.update on installed blocks in plan order with instrumentation on successful transfer. A second check uses Trigger.update and normal engine scheduling on P3. Core totals use item count changes.
- Private runs either reconstruct directly from unbuilt steps and scores, or replay the recorded proximity order after placement. Only the former is a prediction. Reversed updates and reversed construction are separate interventions. Reversed construction restores original update traversal. Tests of normal game scheduling do not assume the same order as manual updates.
- Two warm-ups per layout then eight standard timed repetitions plus two order interventions. Accuracy uses one normal sample per belt, avoiding inflated sample counts from identical repetitions. Timing uses all 96 normal repetitions. Reused analytical assessment averages 200 calls per repetition on existing grid scratch space. Graph construction separately includes analytical evaluation. Timing order is fixed, subject to JIT, desktop load, frame waits and GC. Allocation is per-thread bytes, not retained heap. Results are descriptive, not device-independent limits.

## C21. Which predictions survive an actual transfer count?

### Per-conveyor accuracy

Errors are absolute differences in items/s, averaged over conveyor positions. A zero is zero successful outgoing transfers in the measurement window. A false active is a prediction above 0.05/s on one of those zeros. This definition deliberately avoids declaring that a branch can never move another item.

| Reference and measurement | Analytical graph | Current FlowEstimate | Private source from unbuilt steps |
|---|---:|---:|---:|
| Plan order, 780 belts, mean error | 0.18357 | 0.03306 | 0 |
| Worst belt | 1.95000 | 0.61667 | 0 |
| False active out of 12 | 12 | 4 | 0 |
| Reversed update order, mean error | 0.18465 | 0.03609 | 0.01509 |
| Worst belt | 1.95000 | 0.63333 | 0.16667 |
| False active out of 13 | 13 | 5 | 0 |
| Reversed construction, mean error | 0.18314 | 0.03410 | 0.01203 |
| Worst belt | 1.95000 | 0.61667 | 0.10000 |
| False active out of 13 | 13 | 5 | 0 |
| Normal game loop, P3 only, 63 belts, mean error | 0.68083 | 0.05503 | 0.01958 |
| Worst belt in normal loop | 1.59231 | 0.25000 | 0.06667 |

Repeating the controlled comparisons with the actual neighbor and traversal orders gave identical transfer counts including the order interventions. The prospective prediction uses plan insertion order throughout. The ordinary game loop delivered 4.9833/s while the fixed-order prediction gave 5/s. The private model reduced per-belt error by 64% relative to FlowEstimate on that loop. Scheduling order demonstrably matters. The exact contribution of phase, activation, proximity and ordering in this one game-loop trial remains unresolved. It used a fixed delta in a running local game, with no multiplayer traffic or staggered construction.

| Layout | Belts | Zero belts | Core items in 60 s | Analytical mean error | FlowEstimate mean error | Private tick time median ms |
|---|---:|---:|---:|---:|---:|---:|
| P0 copper | 56 | 0 | 431 | .0646 | .0533 | 6.12 |
| P1 | 64 | 0 | 433 | .0546 | .0526 | 6.15 |
| P2 | 70 | 0 | 429 | .0573 | .0474 | 6.21 |
| P3 one output | 63 | 0 | 300 | .6755 | .0704 | 7.81 |
| P4 | 73 | 4 | 300 | .3786 | .0247 | 8.90 |
| P5 | 101 | 8 | 299 | .5341 | .0373 | 10.41 |
| P6 bridge-free | 62 | 0 | 415 | .0258 | .0212 | 5.63 |
| P7 | 63 | 0 | 415 | .0240 | .0167 | 5.53 |
| P8 | 66 | 0 | 414 | .0234 | .0167 | 5.76 |
| P9 lead | 54 | 0 | 248 | .0254 | .0142 | 4.81 |
| P10 | 54 | 0 | 248 | .0177 | .0182 | 4.93 |
| P11 | 54 | 0 | 248 | .0173 | .0167 | 4.80 |

P5 at (129,52) is a useful regression. Analytical 0.73846/s, FlowEstimate 0.08333/s, private 0, actual 0. This reproduces the failure type. The original screenshot showing 2.64/s beside a stalled conveyor has no verified one-to-one match here. A correct total can coexist with completely wrong internal figures, particularly when excess production is funneled through a single saturated outlet.

### Can we reuse bridges, crossings and gates?

All 12 focused checks agreed on output counts. Junctions used two feeds. Gates chose between a forward and a side exit. Entries are pairs of successful output counts in forward and side order.

| Fixture | Both open | Forward blocked | Side blocked |
|---|---:|---:|---:|
| Junction | 300, 300 | 0, 300 | 300, 0 |
| Overflow gate | 300, 0 | 0, 300 | 300, 0 |
| Underflow gate | 0, 300 | 0, 300 | 300, 0 |

A three-bridge chain with additional injection every 17 ticks at the middle transferred 512 items with free drainage, zero when blocked and 180 when the sink drained once per 60 ticks. The engine and the extracted source agreed. This covers a chain and pressure at the receiver. It does not qualify every combination of competing bridge senders, power loss, mixed items, toggled links or alternating gate sides.

### Startup, congestion and the cost of greater confidence

I continued the same simulation through six windows, resetting only counters. The private network and actual blocks agreed on every belt and core count in **84 windows across 14 layouts**. The mismatch that matters here is between early and late measurements of the same network.

| Simulated seconds | P3 core/s | P3 zero belts | P3 mean belt difference vs final window | P5 core/s | P5 zero belts |
|---|---:|---:|---:|---:|---:|
| 0–15 | 1.800 | 0 | .627 | 0 | 2 |
| 15–35 | 4.950 | 0 | .417 | 3.500 | 0 |
| 35–65 | 5.000 | 0 | .112 | 4.967 | 10 |
| 65–125 | 5.000 | 0 | .017 | 4.983 | 12 |
| 125–245 | 4.992 | 2 | .012 | 4.992 | 13 |
| 245–485 | 5.000 | 2 | 0 by definition | 4.983 | 13 |

In P3 the core looked saturated well before two branches stopped moving. For P5, counting 8 zero belts in the standard 30–90 second window understated the later 13. The full 485 simulated seconds cost 27.3–60.5 ms per primary layout in private tick time, measured once each. The three one-output options together took 161.9 ms serially, excluding planning. The final window is a longer observation, with no proof of permanent equilibrium.

P0, P1 and P2 delivered 7.183, 7.217 and 7.150/s in the standard measurement. They delivered 7.200, 7.188 and 7.204/s in the last 240 seconds. The apparent winner changes. Treat differences within observed variation and count resolution as ties, then compare construction cost and deterministic geometry. For each candidate, warm up for transit and buffer filling, compare successive windows on each output and contested branch, and extend unsettled comparisons together. Define a finite tick budget with an uncertainty indicator. Never use wall time or task completion order for ranking.

### Direct binary experiment

I also tried inheriting the real ConveyorBuild implementation with fixed delta and overridden sleep hooks. This isolated straight-line fixture still runs on the test game thread because it reaches global facing-edge lookup. It omits drills and core bookkeeping. Times include feeding and draining, over 5,400 updates, eight trials per length.

| Belts | Compiled median ms | Extracted median ms | Items after 30 s warm-up | Items after 120 s warm-up |
|---|---:|---:|---:|---:|
| 16 | 2.14 | 2.00 | 300 | 300 |
| 64 | 15.59 | 10.38 | 300 | 300 |
| 128 | 10.91 | 10.38 | 152 | 300 |

Both implementations gave the same counts over 60 seconds. The 64-belt result is noisy and nonmonotonic. Do not extrapolate a per-tile cost. Creating the 128-belt fixture with two additional endpoints and descriptors allocated 88,432 bytes and spanned 129 entity IDs even without adding the buildings to the world. The 128-belt line's apparent 2.53/s was a startup artifact. A longer warm-up restored 5/s without changing a single block.

## C22. Where simulation pays for itself

### Cost of the same layouts

| Work per layout | Median ms | p95 ms | Median thread allocation |
|---|---:|---:|---:|
| RouteQuality.assess, reused scratch | 0.0036 | 0.0049 | 64 B |
| Rebuild production graph including assessment | 0.0493 | — | — |
| FlowEstimate on available graph | 2.7695 | 7.8873 | 18.19 KiB |
| Place game blocks and connect links | 0.3269 | — | 101.64 KiB |
| Actual Building.update, 5,400 ticks | 11.3026 | 24.2414 | 0 B median inside loop |
| Capture placed descriptors | 0.0304 | — | — |
| Predict descriptors from steps | 0.0207 | — | — |
| Construct private network from capture | 0.0188 | — | — |
| Private advance, 5,400 ticks | 6.0611 | 10.2741 | 41.05 KiB including construction |

The two 5,400-tick loops use the same physical placements, observation interval and transfer counters. Private advancement took 54% of the actual block update time. FlowEstimate uses its own approximations and horizon. Comparing its cost answers what replacing it would cost today. The analytical assessment does much less work, about 1,680 times cheaper than private ticks. Treating every analytical call as a simulation would radically change planning cost. The zero allocation figure excludes object setup and says nothing about total memory residency.


### Equal-tick control

The [baseline](measurements.txt) uses the shipped FlowEstimate warm-up, the larger of 1,800 ticks and the integer part of link count divided by speed. In a [second full run](matched.txt) I forced only that warm-up to 1,800 in the test jar. All tick models then used the same 30 simulated seconds of warm-up and 60 seconds of measurement. The analytical estimate is a static calculation. The results below supersede any inference from baseline timing about relative speed at equal duration.

| 5,400-tick test | Median ms | p95 ms | Controlled mean error | Game-loop P3 mean error |
|---|---:|---:|---:|---:|
| FlowEstimate with fixed warm-up | 2.6961 | 5.9894 | .03197 | .04656 |
| Private advance | 5.9418 | 10.1964 | 0 | .01958 |
| Actual building updates | 10.1024 | 25.1219 | reference | .01958 |

The last row measures controlled engine execution against the actual game loop. Its residual error was identical to the private prediction. Using the full compiled blocks alone would not have closed that gap. The private network reduced mean error 58% relative to equal-tick FlowEstimate on the normal loop. Fixed warm-up still missed four of twelve zeros in FlowEstimate. The 5,400-tick private and game timings omit setup as above. FlowEstimate includes model initialization. All time, window, transfer, fixture and pool checks passed again.

### Whole requests and repeated work

Three warm samples per request, median ms. Timings are inclusive and overlap. Three-option simulation is an additional measured serial pass over the default shortlist including step conversion. It is separate from the medians. These calls use the planner with an existing snapshot, without UI rendering.

| Request | Total | Flow | Coverage | Waiting | Extra for 3 options |
|---|---:|---:|---:|---:|---:|
| Copper | 124.35 | 3.82 | 15.92 | 42.25 | 26.03 |
| One output edit | 41.02 | 1.49 | 0.16 | 23.17 | 31.53 |
| Copper without bridges | 552.28 | 2.53 | 462.50 | 37.53 | 18.44 |
| Lead | 169.11 | 4.24 | 22.73 | 48.80 | 15.53 |

Repeated default searches returned consistent primary link hashes. A separate instrumented pass counted ordered placement and link arrays after each assessment.

| Request | Calls | Distinct geometry | Accepted calls | Distinct accepted |
|---|---:|---:|---:|---:|
| Copper | 588 | 509 | 523 | 452 |
| One output edit | 199 | 148 | 190 | 141 |
| Copper without bridges | 284 | 236 | 282 | 234 |
| Lead | 790 | 630 | 681 | 545 |

There were 338 repeated geometries in 1,861 calls within individual requests. Arrays omit surrounding grid state, so this is not a guaranteed hit rate. The largest measured planning delay was bridge-free coverage, consuming about 84% of that request. Profile coverage and avoid redundant game-thread waits before optimizing the few milliseconds spent on analytical evaluation.

### What happens if we remove analytical ranking?

I instrumented an isolated copy of RouteQuality. All variants retain existing validation and graph generation. Only scoring changes for two-tile drills without residual traffic in non-graph assessments. These are interventions on the current search. A completely rewritten planner might behave differently.

1. Default score (mode 0).
2. Remove overload and compression terms (mode 1).
3. Replace overload with max(0, theoretical supply minus stream count times belt rate), remove compression (mode 3).
4. Substitute simulated delivery for eligible physical core routes, remove compression there, tolerate a two-item discrepancy over 60 seconds and memoize ordered networks per request (mode 2). Retain baseline handling for unsupported routes. The experiment assumes vanilla mechanical drills, ordinary belts and the fixture core. Equal drill timings on these resources do not qualify the fixture's rate-based item selection for production use.

One full search per cell in ms. The order follows the experiment. Counts show simulation calls / unique simulated networks / skipped endpoint cases. These last cases include virtual collection destinations lacking a physical sink.

| Request | Default | Remove terms | Capacity bound | Simulate inside search | Calls / unique / skipped |
|---|---:|---:|---:|---:|---:|
| Copper | 117.8 | 120.5 | 114.4 | 2,545.3 | 331 / 294 / 173 |
| One output | 32.3 | 48.8 | 48.7 | 48.0 | 0 / 0 / 173 |
| Bridge-free | 548.1 | 538.6 | 559.5 | 1,379.4 | 131 / 117 / 114 |
| Lead | 154.2 | 157.7 | 158.8 | 3,609.9 | 574 / 479 / 94 |

Simulation inside search preserved the default primary link hashes in all four cases. One output did no simulations at all. Caching helped, yet 890 distinct simulations remained across these requests. A virtual endpoint needs an explicit sink and capacity contract before it can be scored physically.

The decisive case was bridge-free copper. All three winning geometries cover 75 ore tiles. I placed each in the actual game and remeasured it.

| Score | Outputs | Links | Measured items/s, 30–90 s | Measured items/s, 245–485 s |
|---|---:|---:|---:|---:|
| Current P6 | 2 | 62 | 6.917 | 6.917 |
| Terms removed P12 | 1 | 67 | 4.750 | 4.771 |
| Capacity bound P13 | 2 | 61 | 6.550 | 6.588 |

Removing both terms left only one-output options. A better final evaluator could never recover the discarded two-output plan. The capacity bound recovered two outlets. Its third suggestion did reach 415 items in the private 60-second run, at 84 links. The default found the same delivery with 62. The ablation changed two terms together, so it cannot identify which one deserves all the credit. Retain the current cheap score until an alternative passes both candidate-retention and cost comparisons.

### Preparation and multiple workers

I exercised the real PlanPreparation path for the one-output edit eight times with a fresh cache, waiting deliberately for its worker to finish before lookup. All eight hit. Their primary link arrays matched fresh calculations exactly. **Zero of 24 returned options had a prepared evaluation.** Background preparation took 48.22 ms median, validated retrieval 6.84 ms including dispatch, a fresh request 38.91 ms and three subsequent private forecasts 33.68 ms. These are medians of separate operations. Preparation plus subsequent forecasts took 73–156 ms across paired trials. This is potential work to move ahead of a click. Natural hover hit rates and fully integrated click latency remain unmeasured.

During active local gameplay I dispatched 48 independent jobs per batch (12 layouts repeated four times) with fresh pools in order 1, 2, 3, 4, 4, 3, 2, 1. Each job advances its own network from prepared descriptors. All **384** result vectors equaled the serial reference.

| Workers | Median elapsed per batch ms | Relative throughput | Frames per second during batches |
|---|---:|---:|---:|
| 1 | 342.09 | 1.00× | 144.7 |
| 2 | 175.75 | 1.95× | 142.3 |
| 3 | 122.83 | 2.79× | 142.5 |
| 4 | 97.93 | 3.49× | 143.0 |

This tests throughput with abundant independent jobs. Two batches at each level cannot establish frame-time tails, single-click latency, battery cost or thermal impact. Start with one background worker on mobile and benchmark two for desktop. Keep the queue bounded, prioritize explicit requests and their alternatives, discard stale results at publication, and sleep when useful work ends. The private network compiled with javac --release 8. The desktop harness needs Java 17. No Android device or mobile build was tested.

## Integration boundaries

1. Preserve connectivity, legal transfer, resource extraction, capacity bounds and scoring during broad search. Extract a limited, diverse set of physical candidates before final selection. The tested three published layouts are a lower-cost starting point. Verify that better arrangements survive earlier pruning.
2. Use a single private simulation per supported ordered layout for ranking, branch diagnostics and displayed values. Store results beside prepared plans. Finish deterministic measurements before showing an ordered list. Avoid silently rearranging a plan being inspected. Continue from saved state for diagnostic windows if required.
3. Ship a pinned, reviewed subset with explicit bindings. The experiment extracts text using method signatures and braces. This is brittle across game updates. Check all source hashes on upgrades, review changed methods, preserve required GPL-3.0 notices and source availability, and rerun differential tests. Avoid runtime source loading, classloader isolation, spawning a second game on the phone or changing global time. Use the actual game as a development reference.
4. The prototype shares read-only references to game Item and Block definitions and uses a copied item list. Convert mutable parameters into immutable records before production use. Test sector unloads, invalidation, disabled buildings and interrupted work. Restrict exact-mode support to explicitly validated classes. A subclass can override behavior even if instanceof succeeds.
5. The current sink always accepts. Validate real demand and external inputs before enabling factory or mixed-network predictions. Qualify more maps, the exact stalled conveyor save, mobile frame times and memory, staggered builds, different drill technologies, liquids, power and server scheduling. A model setting can wait for those measurements. The experiment leaves production ranking and overlays unchanged.

## Reproduction and data guide

Run from the Coach repository root. The archived comparisons need Python only.

```powershell
python tools/engine/summary.py tools/engine/measurements.txt
python tools/engine/summary.py tools/engine/matched.txt
```

For a new desktop run use a disposable profile only. The test removes buildings, changes clocks, replaces a conveyor factory and exits its own process. The guard requires an offline data directory named caseLab with an AUDIT marker. Never install the lab jars in a normal profile.

- Prerequisites are the local desktop game under $HOME/Mindustry/Mindustry 160.9, JDK 17, Python, the matching Coach desktop build under build/libs, and the fixture fork.msav, settings.bin and mods/probe.jar under runtime/caseLab. These local game and profile files are excluded from the archive.
- Place the ten upstream Java files listed in [sources.sha256](sources.sha256) in runtime/engineAudit by basename. Paths under the linked tag are world/blocks/distribution for Conveyor, BufferedItemBridge, ItemBridge, Junction and OverflowGate, world/blocks/production for Drill, entities/comp for BuildingComp and world for Edges and the two buffers. PrivateNetwork.java is generated by [extract.py](extract.py) using [PrivateNetwork.in](PrivateNetwork.in). Compare each filename and digest with the archive.
- Run `pwsh -NoProfile -File tools/engine/lab.ps1` or add `-Matched` in a fresh process. This creates a timestamped directory, instruments copies of the classes and starts a hidden local game. Wait for LAB DONE and an empty err.txt in the printed directory. Review result.txt. The source checkout and game jar stay unchanged.
- `python tools/engine/archive.py YYYYMMDD-HHMMSS` checks the recorded comparisons and replaces the corresponding benchmark archive. Review before replacing the baseline. The runs here were 20261226-190609 and 20261226-191131. Repeated timings will vary.

[Audit.java](Audit.java) defines the fixture and measurements. [AuditQuality.java](AuditQuality.java) instruments the existing assessment. [FlowProbe.java](../smoke/FlowProbe.java) measures the normal game loop. Records are space separated. Times are ns unless marked.

| Record | Fields after prefix |
|---|---|
| CASE | layout, plan steps, ore, exports, bridge blocks, analytical net rate |
| TIME | layout, pass, assessment, graph, FlowEstimate, placement, capture, game ticks, private setup, private ticks, five byte counts (assessment, FlowEstimate, placement, game ticks, private setup and ticks), game and replay totals, prediction setup time, prediction total |
| EDGE | layout, pass, x, y, analytical rate, FlowEstimate rate, game count, replay count, predicted count. Pass 0 records each belt, 1–7 only replay disagreements, 8 and 9 the order interventions. |
| WINDOW | layout, start seconds, duration seconds, game and private totals, sum of absolute belt count errors, zero belts, private duration ns, game counts in plan order |
| LIVE | x, y, analytical rate, observed rate, FlowEstimate rate. Join to P3 pass 0 by coordinates for the prospective forecast. |
| SEARCH | repetition, request, calls, distinct, accepted, distinct accepted, traced microseconds, inclusive timings and calls, primary link hash. Repetition 3 enables tracing. |
| RANK | score mode, request, option, request duration, simulated calls, unique simulations, skips, ore, outputs, links, bridges, predicted items in 60 s, option evaluation duration, link hash |
| CACHE | preparation, take, forecasting all options, fresh planning, number already evaluated |
| POOL | workers, elapsed, frames advanced |
| RAW / FILLED | length, setup ns, setup bytes, compiled ns, private ns, compiled and private item counts, entity ID span |
| MICRO | block, intervention, game counts, private counts, drain mismatches |
