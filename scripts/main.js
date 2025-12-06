// Ore exporter (auto-discovery)
// Scans the world and writes `MapOresData.json` (integer mask) and `MapOresData_debug.json` (summary).
// Auto-discovers ore kinds from the game's `Blocks` content (detects vanilla and modded ores).

// Ensure helper scripts are loaded. `main.js` is the mod entry; require helpers here so
// they register their `Events` handlers (one-shot inspectors, etc.).

try {
    //try { require('checkTiles'); } catch (err) { /* silent */ }
    //try { require('sampleGui'); } catch (err) { /* silent */ }
} catch (err) {
}

// Scheduler/scan guards to avoid duplicate timers and re-entrancy
var __mcoach_schedulerInitialized = false;
var __mcoach_scanRunning = false;
var __mcoach_timerRef = null;
var __mcoach_legendWritten = false;
var __mcoach_updateHandler = null;
var __mcoach_noWorldMisses = 0;
var __mcoach_noWorldThreshold = 2; // after this many consecutive misses, cancel periodic scans

// robust writer available at module scope: try atomic write via temp file when possible
function safeWrite(relPath, content) {
    const tmpName = relPath + '.tmp';
    try {
        // write a temp file first using engine API
        try {
            Vars.modDirectory.child(tmpName).writeString(content, false);
        } catch (e) {
            // engine write failed; continue to java nio fallback later
        }

        // If Java is available, attempt an atomic move from tmp -> target
        try {
            if (typeof Java !== 'undefined' && Java !== null) {
                const Files = Java.type('java.nio.file.Files');
                const Paths = Java.type('java.nio.file.Paths');
                const CopyOption = Java.type('java.nio.file.StandardCopyOption');
                const tmpP = Paths.get(Vars.modDirectory.path(), tmpName);
                const tgtP = Paths.get(Vars.modDirectory.path(), relPath);
                try {
                    Files.move(tmpP, tgtP, CopyOption.REPLACE_EXISTING, CopyOption.ATOMIC_MOVE);
                } catch (mvErr) {
                    try { Files.move(tmpP, tgtP, CopyOption.REPLACE_EXISTING); } catch (mvErr2) { throw mvErr2; }
                }
                return true;
            }
        } catch (jnie) {
            // Java not available or move failed; fall through to non-atomic fallback
        }

        // Fallback: try engine write directly to target (overwrite)
        try {
            Vars.modDirectory.child(relPath).writeString(content, false);
            try { Vars.modDirectory.child(tmpName).delete(); } catch(_) {}
            return true;
        } catch (e3) {
            try { print('safeWrite fallback failed (engine write): ' + e3); } catch(_) {}
        }
    } catch (eOuter) {
        try { print('safeWrite outer error: ' + eOuter); } catch(_) {}
    }

    // Last-resort: try Java NIO write directly
    try {
        const Files = Java.type('java.nio.file.Files');
        const Paths = Java.type('java.nio.file.Paths');
        const StandardOpenOption = Java.type('java.nio.file.StandardOpenOption');
        const p = Paths.get(Vars.modDirectory.path(), relPath);
        const parent = p.getParent();
        if (parent && !Files.exists(parent)) Files.createDirectories(parent);
        Files.write(p, new java.lang.String(content).getBytes('UTF-8'), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        return true;
    } catch (eFinal) {
        try { print('safeWrite failed for ' + relPath + ': ' + eFinal); } catch(_){ }
        return false;
    }
}

// Write `TileLegend.json` once when the game (script) is loaded — only on startup
try {
    if (!__mcoach_legendWritten) {
        try {
            // Discover ores similar to the world-scan logic but at startup
            const ores_start = [];
            try {
                if (typeof Vars !== 'undefined' && Vars.content && typeof Vars.content.blocks === 'function') {
                    const all = Vars.content.blocks();
                    for (let i = 0; i < all.length; i++) {
                        try {
                            const b = all[i]; if (!b) continue;
                            let name = null; try { name = (typeof b.name !== 'undefined' && b.name != null) ? String(b.name) : String(b); } catch(e) { name = String(b); }
                            let item = null; try { item = (typeof b.itemDrop !== 'undefined' && b.itemDrop != null) ? b.itemDrop : null; } catch(e) {}
                            const lname = (name||'').toLowerCase();
                            if (lname.indexOf('ore') !== -1 || item != null) {
                                let key = lname;
                                if (lname.indexOf('ore-') !== -1) key = lname.split('ore-').pop().split(/[^a-z0-9\-]/)[0];
                                key = key.replace(/[^a-z0-9\-]/g, '').replace(/^\-+|\-+$/g, '');
                                if (!key) key = lname.replace(/[^a-z0-9\-]/g, '');
                                if (!ores_start.find(o => o.key === key)) ores_start.push({key: key});
                            }
                        } catch(e) {}
                    }
                }
            } catch(e) {}
            if (ores_start.length === 0) { try { ores_start.push({key:'copper'}); ores_start.push({key:'lead'}); ores_start.push({key:'thorium'}); } catch(_) {} }
            const allowed = ['copper','lead','coal','sand-floor','scrap','titanium','thorium'];
            const normalized = [];
            for (let i=0;i<allowed.length;i++) { const k = allowed[i]; const f = ores_start.find(o=>o.key===k); if (f) normalized.push(f); }
            const finalOres_start = (normalized.length>0) ? normalized : ores_start;

            // Canonical factory list (same as used in world scan)
            const canonicalFactoryList = [
                'graphite-press','multi-press','silicon-smelter','silicon-crucible','kiln',
                'plastanium-compressor','phase-weaver','surge-smelter','cryofluid-mixer','pyratite-mixer',
                'blast-mixer','melter','separator','disassembler','spore-press','pulverizer','coal-centrifuge'
            ];

            // Use canonical ore ordering so legend always contains the full set
            const canonicalOreList = ['copper','lead','coal','sand-floor','scrap','titanium','thorium'];
            const oreIndexKeys_once = ['none'].concat(canonicalOreList);
            const oreIndices_once = oreIndexKeys_once.map((k, i) => (i + ' = ' + (i === 0 ? 'none' : k)));
            const factoryIndexLegend_once = ['none'].concat(canonicalFactoryList.map(n=>n + ' (friendly)')).concat(canonicalFactoryList.map(n=>n + ' (enemy)')).map((k,i)=> (i + ' = ' + k));
            const tileLegend_once = { oreIndices: oreIndices_once, factoryIndices: factoryIndexLegend_once };
            try {
                const legendStr_once = JSON.stringify(tileLegend_once, null, 2);
                const okLegend_once = safeWrite('TileLegend.json', legendStr_once);
                __mcoach_legendWritten = true;
                try { print('MindustryCoach: wrote TileLegend.json (startup)'); } catch(_) {}
            } catch(e) { try { print('Failed to write TileLegend.json (startup): ' + e); } catch(_) {} }
        } catch(e) {}
    }
} catch(e) {}

Events.on(WorldLoadEvent, e => {
    const width = Vars.world.width();
    const height = Vars.world.height();

    // per-scan `total` will be created inside scanAndWrite()

    // discover ores from Blocks content
    const ores = []; // { key, block, item, class }
    try {
        // first try content.blocks() which lists all blocks
        if (typeof Vars !== 'undefined' && Vars.content && typeof Vars.content.blocks === 'function') {
            const all = Vars.content.blocks();
            for (let i = 0; i < all.length; i++) {
                try {
                    const b = all[i];
                    if (!b) continue;
                    let name = null;
                    try { name = (typeof b.name !== 'undefined' && b.name != null) ? String(b.name) : String(b); } catch(e) { name = String(b); }
                    let cls = null; try { cls = (typeof b.getClass === 'function') ? String(b.getClass().getName()) : null; } catch(e) {}
                    let item = null; try { item = (typeof b.itemDrop !== 'undefined' && b.itemDrop != null) ? b.itemDrop : null; } catch(e) {}
                    const lname = (name||'').toLowerCase();
                    const lcls = (cls||'').toLowerCase();
                    // heuristic: block name or class contains 'ore' OR the block drops an item (common for ores)
                    if (lname.indexOf('ore') !== -1 || lcls.indexOf('ore') !== -1 || item != null) {
                        // derive key: if name contains 'ore-' prefer the suffix, else use sanitized name
                        let key = lname;
                        if (lname.indexOf('ore-') !== -1) key = lname.split('ore-').pop().split(/[^a-z0-9\-]/)[0];
                        key = key.replace(/[^a-z0-9\-]/g, '').replace(/^\-+|\-+$/g, '');
                        if (!key) key = lname.replace(/[^a-z0-9\-]/g, '');
                        // avoid duplicates
                        if (!ores.find(o => o.key === key)) ores.push({key: key, block: b, item: item, class: cls});
                    }
                } catch(e) {}
            }
        }
    } catch(e) {}

    // fallback: iterate Blocks object to catch any missed entries
    try {
        for (let k in Blocks) {
            try {
                const b = Blocks[k];
                if (!b) continue;
                let name = null;
                try { name = (typeof b.name !== 'undefined' && b.name != null) ? String(b.name) : String(b); } catch(e) { name = String(b); }
                let cls = null; try { cls = (typeof b.getClass === 'function') ? String(b.getClass().getName()) : null; } catch(e) {}
                let item = null; try { item = (typeof b.itemDrop !== 'undefined' && b.itemDrop != null) ? b.itemDrop : null; } catch(e) {}
                const lname = (name||'').toLowerCase();
                const lcls = (cls||'').toLowerCase();
                if (lname.indexOf('ore') !== -1 || lcls.indexOf('ore') !== -1 || item != null) {
                    let key = lname;
                    if (lname.indexOf('ore-') !== -1) key = lname.split('ore-').pop().split(/[^a-z0-9\-]/)[0];
                    key = key.replace(/[^a-z0-9\-]/g, '').replace(/^\-+|\-+$/g, '');
                    if (!key) key = lname.replace(/[^a-z0-9\-]/g, '');
                    if (!ores.find(o => o.key === key)) ores.push({key: key, block: b, item: item, class: cls});
                }
            } catch(e) {}
        }
    } catch(e) {}

    // If detection failed (unlikely), fall back to common vanilla ores
    if (ores.length === 0) {
        try { ores.push({key: 'copper', block: (typeof Blocks.oreCopper !== 'undefined'?Blocks.oreCopper:null), item: (typeof Items !== 'undefined'?Items.copper:null), class: null}); } catch(e) {}
        try { ores.push({key: 'lead', block: (typeof Blocks.oreLead !== 'undefined'?Blocks.oreLead:null), item: (typeof Items !== 'undefined'?Items.lead:null), class: null}); } catch(e) {}
        try { ores.push({key: 'thorium', block: (typeof Blocks.oreThorium !== 'undefined'?Blocks.oreThorium:null), item: (typeof Items !== 'undefined'?Items.thorium:null), class: null}); } catch(e) {}
    }

    // Restrict to canonical unmodded raw ores (ordered as requested)
    // Desired order: copper, lead, coal, sand, scrap, titanium, thorium
    const allowed = ['copper','lead','coal','sand-floor','scrap','titanium','thorium'];
    // normalize ores list to only allowed keys, preserving allowed order
    const normalized = [];
    for (let i=0;i<allowed.length;i++) {
        const key = allowed[i];
        const found = ores.find(o=>o.key === key);
        if (found) normalized.push(found);
    }
    // if none of the allowed were found, keep original detection (fallback)
    const finalOres = (normalized.length>0) ? normalized : ores;

    // Per-scan counts/samples will be initialized inside scanAndWrite()

    // --- Factory discovery using a hardcoded canonical list --------------------
    // We no longer read `TileChecks.json`. Instead start with a canonical ordering
    // of known factory base names (friendly indices 1..N). During the world scan
    // we'll append any previously unseen factory base names so modded factories
    // are still captured.
    const factoryBaseNames = [];

    // use the explicit canonical factory list requested by the user. This list
    // defines the stable ordering for friendly indices 1..17 and enemy indices
    // 18..34. We'll still append any unknown factories discovered during scan.
    const canonicalFactoryList = [
        'graphite-press','multi-press','silicon-smelter','silicon-crucible','kiln',
        'plastanium-compressor','phase-weaver','surge-smelter','cryofluid-mixer','pyratite-mixer',
        'blast-mixer','melter','separator','disassembler','spore-press','pulverizer','coal-centrifuge'
    ];
    // seed factoryBaseNames with the canonical list (we'll append unknowns later)
    for (let i = 0; i < canonicalFactoryList.length; i++) factoryBaseNames.push(canonicalFactoryList[i]);

    // Explicit list of natural, non-playable terrain walls. Only exact
    // block-name matches from this list will be treated as non-playable.
    // The user requested both normal and `large-` variants be included.
    const terrainWallsBase = [
        'stone-wall','spore-wall','dirt-wall','dacite-wall','ice-wall','snow-wall','dune-wall','regolith-wall','yellow-stone-wall','rhyolite-wall','carbon-wall','ferric-stone-wall','beryllic-stone-wall','arkyic-wall','crystalline-stone-wall','red-ice-wall','red-stone-wall','red-diamond-wall','sand-wall','salt-wall','shrubs','shale-wall','dark-metal','metal-wall-1','metal-wall-2','metal-wall-3','colored-wall','spore-pine','snow-pine','pine','white-tree','white-tree-dead','crystal-cluster','vibrant-crystal-cluster','large-crystal-cluster','crystal-blocks','crystal-orbs'
    ];
    const terrainWalls = [];
    for (let i = 0; i < terrainWallsBase.length; i++) {
        const name = terrainWallsBase[i];
        terrainWalls.push(name);
        const large = 'large-' + name;
        terrainWalls.push(large);
    }

    // numFactories is fixed to the canonical list length; we will NOT append
    // guessed names — the legend must contain only the provided canonical items.
    const numFactories = factoryBaseNames.length;
    const factoryIndexKeys = ['none'].concat(factoryBaseNames.map(n=>n + ' (friendly)')).concat(factoryBaseNames.map(n=>n + ' (enemy)'));

    // build array of block object references that correspond to `factoryBaseNames`.
    // This allows direct object identity comparisons when scanning tiles which is
    // more reliable than comparing display names (which can contain spaces).
    const factoryBlockRefs = [];
    for (let i = 0; i < factoryBaseNames.length; i++) {
        const slug = factoryBaseNames[i];
        let ref = null;
        try {
            if (typeof Blocks !== 'undefined' && Blocks[slug]) ref = Blocks[slug];
            else {
                for (let k in Blocks) {
                    try {
                        const cand = Blocks[k];
                        if (!cand) continue;
                        const cname = (cand.name ? String(cand.name).toLowerCase() : String(cand).toLowerCase());
                        if (String(k).toLowerCase() === slug || cname.indexOf(slug) !== -1 || String(cand).toLowerCase().indexOf(slug) !== -1) { ref = cand; break; }
                    } catch(e) {}
                }
            }
        } catch(e) {}
        factoryBlockRefs.push(ref);
    }

    // (previously wrote separate legend files) - we'll merge all legends into `TileLegend.json` below

    // Per-scan tensor and counters are initialized inside scanAndWrite()

    // safeWrite is defined at module scope; legend is written at startup instead

    // scanAndWrite() performs one full scan and writes TileData.json and debug files.
    // helper: cancel any periodic scheduler and unregister handlers
    function cancelPeriodic(reason) {
        try {
            if (__mcoach_timerRef) {
                try {
                    if (typeof __mcoach_timerRef.cancel === 'function') {
                        __mcoach_timerRef.cancel();
                    }
                } catch(_) {}
                __mcoach_timerRef = null;
            }
        } catch(_) {}
        try {
            if (__mcoach_updateHandler) {
                try { Events.off(UpdateEvent, __mcoach_updateHandler); } catch(_) {}
                __mcoach_updateHandler = null;
            }
        } catch(_) {}
        try { __mcoach_schedulerInitialized = false; } catch(_) {}
        try { print('MindustryCoach: periodic scans cancelled: ' + (reason || 'manual')); } catch(_) {}
    }

    function scanAndWrite() {
        // If no world is currently loaded (or world size is zero), skip scanning
        try {
            if (typeof Vars === 'undefined' || !Vars.world || typeof Vars.world.width !== 'function' || Vars.world.width() === 0) {
                __mcoach_noWorldMisses += 1;
                if (__mcoach_noWorldMisses === 1) {
                    try { print('scanAndWrite: no world loaded, skipping (will auto-cancel after ' + __mcoach_noWorldThreshold + ' misses)'); } catch(_) {}
                }
                if (__mcoach_noWorldMisses >= __mcoach_noWorldThreshold) {
                    try { cancelPeriodic('no world detected repeatedly'); } catch(_) {}
                }
                return;
            }
            // world present, reset miss counter
            __mcoach_noWorldMisses = 0;
        } catch(_) {}

        if (__mcoach_scanRunning) {
            try { print('scanAndWrite: previous scan still running, skipping this invocation'); } catch(_) {}
            return;
        }
        __mcoach_scanRunning = true;
        try {
            const scanStartMs = Date.now();

            // Initialize per-scan mutable state so each run starts fresh
            // and pick up the current world dimensions at scan time so
            // scans adapt if the map size changes while the script is running.
            let total = 0;
            const tensor = [];
            const scanW = (typeof Vars !== 'undefined' && Vars.world && typeof Vars.world.width === 'function') ? Vars.world.width() : width;
            const scanH = (typeof Vars !== 'undefined' && Vars.world && typeof Vars.world.height === 'function') ? Vars.world.height() : height;
            const oreCounts = {};
            const oreSamples = {};
            finalOres.forEach(o => { oreCounts[o.key] = 0; oreSamples[o.key] = []; });
            const factoryCounts = {};
            const factorySamples = {};

            for (let y = 0; y < scanH; y++) {
                const tensorRow = [];
                for (let x = 0; x < scanW; x++) {
                    const tile = Vars.world.tile(x, y);
                    if (!tile) { tensorRow.push([0,0]); continue; }

                    total++;
                    let foundOreIndex = 0; // 0 = none, else index in ores (1-based)

                    try {
                        // 1) Prefer explicit "ore-<key>" overlays present in String(tile).
                        // This ensures ores on top of sand (or other floors) take priority.
                        try {
                            const tstr = String(tile).toLowerCase();
                            for (let i = 0; i < finalOres.length && foundOreIndex === 0; i++) {
                                if (tstr.indexOf('ore-' + finalOres[i].key) !== -1) { foundOreIndex = i+1; break; }
                            }
                        } catch(e) {}

                        // 2) If no overlay found, try block identity or block.itemDrop
                        if (foundOreIndex === 0) {
                            try {
                                const blk = tile.block();
                                for (let i = 0; i < finalOres.length && foundOreIndex === 0; i++) {
                                    const o = finalOres[i];
                                    try { if (o.block && blk === o.block) { foundOreIndex = i+1; break; } } catch(e) {}
                                    try { if (blk && typeof blk.itemDrop !== 'undefined' && o.item && blk.itemDrop === o.item) { foundOreIndex = i+1; break; } } catch(e) {}
                                }
                            } catch(e) {}
                        }

                        // 3) Lastly, try floor.itemDrop as a fallback (e.g., sand-floor)
                        if (foundOreIndex === 0) {
                            try {
                                const fl = tile.floor();
                                for (let i = 0; i < finalOres.length && foundOreIndex === 0; i++) {
                                    const o = finalOres[i];
                                    try { if (fl && typeof fl.itemDrop !== 'undefined' && o.item && fl.itemDrop === o.item) { foundOreIndex = i+1; break; } } catch(e) {}
                                }
                            } catch(e) {}
                        }

                    } catch (ex) {}

                    // store index for this tile: 0 = none, 1..n = ore index
                    let oreValue = 0;
                    if (foundOreIndex > 0) oreValue = foundOreIndex;

                    // detect factory on tile
                    let factoryValue = 0; // 0 = none
                    try {
                        const tstrFull = String(tile).toLowerCase();
                        let idx = -1;
                        try {
                            const parts = tstrFull.split(':');
                            if (parts.length > 1) {
                                const mid = parts[1];
                                if (mid && factoryBaseNames.indexOf(mid) !== -1) idx = factoryBaseNames.indexOf(mid);
                            }
                        } catch(e) {}

                        if (idx === -1) {
                            const b = tile.block();
                            if (b) {
                                idx = factoryBlockRefs.indexOf(b);
                                if (idx === -1) {
                                    const bstr = (b.name ? String(b.name) : String(b)).toLowerCase();
                                    const braw = String(b).toLowerCase();
                                    for (let fi = 0; fi < factoryBaseNames.length; fi++) {
                                        const slug = factoryBaseNames[fi];
                                        if (bstr.indexOf(slug) !== -1 || braw.indexOf(slug) !== -1) { idx = fi; break; }
                                    }
                                }
                            }
                        }

                        if (idx !== -1) {
                            try {
                                const tstr = String(tile).toLowerCase();
                                if (tstr.indexOf(':sharded') !== -1) factoryValue = 1 + idx;
                                else if (tstr.indexOf(':crux') !== -1) factoryValue = 1 + numFactories + idx;
                                else factoryValue = 0;
                            } catch(e) { factoryValue = 0; }
                        }
                    } catch(e) { factoryValue = 0; }

                    // record factory counts/samples
                    try {
                        const fk = (factoryValue >= 0 && factoryIndexKeys && factoryIndexKeys[factoryValue]) ? factoryIndexKeys[factoryValue] : 'none';
                        if (typeof factoryCounts[fk] === 'undefined') { factoryCounts[fk] = 0; factorySamples[fk] = []; }
                        factoryCounts[fk] += (factoryValue > 0) ? 1 : 0;
                        if (factoryValue > 0 && factorySamples[fk].length < 5) factorySamples[fk].push({x:x,y:y});
                    } catch(e) {}

                    // Determine wall flag and clear ore if wall
                    let playable = 0;
                    try {
                        let blkName = null;
                        try { const b = tile.block(); if (b) blkName = (b.name ? String(b.name).toLowerCase() : String(b).toLowerCase()); } catch (e) { blkName = null; }
                        if (blkName && terrainWalls.indexOf(blkName) !== -1) { playable = 1; oreValue = 0; }
                    } catch (e) {}

                    // Only count ores that are not inside environmental walls
                    try {
                        if (oreValue > 0) {
                            const name = finalOres[oreValue-1].key;
                            oreCounts[name] += 1;
                            if (oreSamples[name].length < 200) oreSamples[name].push({x:x,y:y});
                        }
                    } catch (e) {}

                    tensorRow.push([playable, oreValue, factoryValue]);
                }
                tensor.push(tensorRow);
            }

            // Write outputs
            try {
                // TileLegend.json is written once at world join; skip here

                try {
                    const oreSamplesTrimmed = {};
                    Object.keys(oreCounts).forEach(k => { oreSamplesTrimmed[k] = (oreSamples[k] || []).slice(0,5); });
                    const factoryCountsFull = {}; const factorySamplesTrimmed = {};
                    for (let i = 0; i < factoryIndexKeys.length; i++) {
                        const fk = factoryIndexKeys[i]; if (fk === 'none') continue;
                        factoryCountsFull[fk] = factoryCounts[fk] || 0; factorySamplesTrimmed[fk] = (factorySamples[fk] || []).slice(0,5);
                    }
                    const hardcodedFactorySizes = { "graphite-press":2,"multi-press":3,"silicon-smelter":2,"silicon-crucible":3,"kiln":2,"plastanium-compressor":2,"phase-weaver":2,"surge-smelter":3,"cryofluid-mixer":2,"pyratite-mixer":2,"blast-mixer":2,"melter":1,"separator":2,"disassembler":3,"spore-press":2,"pulverizer":1,"coal-centrifuge":2 };
                    const factorySizes = {}; for (let i = 0; i < factoryBaseNames.length; i++) { const base = factoryBaseNames[i]; factorySizes[base] = (typeof hardcodedFactorySizes[base] !== 'undefined') ? hardcodedFactorySizes[base] : 1; }
                    const factoryCountsNormalized = {};
                    for (let i = 0; i < factoryIndexKeys.length; i++) { const fk = factoryIndexKeys[i]; if (fk === 'none') continue; const base = fk.replace(/ \(friendly\)| \(enemy\)/, ''); const size = factorySizes[base] || 1; const area = size > 0 ? (size * size) : 1; factoryCountsNormalized[fk] = Math.round((factoryCountsFull[fk] || 0) / area); }

                    // Use the current world dimensions at write time to ensure mapSize
                    // reflects the actual world size (some engines/state may change
                    // the captured `width/height` variables). Fall back to the
                    // closure values if `Vars.world` isn't available.
                    const currW = (typeof Vars !== 'undefined' && Vars.world && typeof Vars.world.width === 'function') ? Vars.world.width() : width;
                    const currH = (typeof Vars !== 'undefined' && Vars.world && typeof Vars.world.height === 'function') ? Vars.world.height() : height;
                    // totalTiles should reflect the map area; keep `scannedTiles` as
                    // the number of non-null tiles we actually iterated over.
                    const totalTilesArea = (currW && currH) ? (currW * currH) : (width * height);
                    const scannedTiles = total || 0;

                    // Normalize oreCounts so canonical ore keys are always present
                    // (helps avoid missing keys when detection is imperfect).
                    const canonicalOres = ['copper','lead','coal','sand-floor','scrap','titanium','thorium'];
                    const oreCountsNormalized = {};
                    canonicalOres.forEach(k => { oreCountsNormalized[k] = (typeof oreCounts[k] === 'number') ? oreCounts[k] : 0; });
                    // also include any discovered non-canonical ores afterwards
                    Object.keys(oreCounts).forEach(k => { if (canonicalOres.indexOf(k) === -1) oreCountsNormalized[k] = oreCounts[k]; });

                    const debugObj = {
                        mapSize: { width: currW, height: currH },
                        totalTiles: totalTilesArea,
                        scannedTiles: scannedTiles,
                        oreCounts: oreCountsNormalized,
                        factoryCounts: factoryCountsNormalized,
                        oreSamples: oreSamplesTrimmed,
                        factorySamples: factorySamplesTrimmed
                    };
                    try { const debugStr = JSON.stringify(debugObj, null, 2); const okDebug = safeWrite('TileData_debug.json', debugStr); } catch (e) { throw e; }
                } catch (e) { print('Failed to write TileData_debug.json: ' + e); }

                try {
                    function buildCompactTensorJSON(tensorData) { let s = '{\n  "map_data": [\n'; for (let y = 0; y < tensorData.length; y++) { s += '    [\n'; for (let x = 0; x < tensorData[y].length; x++) { let ch = JSON.stringify(tensorData[y][x]); s += '      ' + ch + (x < tensorData[y].length - 1 ? ',' : '') + '\n'; } s += '    ]' + (y < tensorData.length - 1 ? ',\n' : '\n'); } s += '  ]\n}'; return s; }
                    const compact = buildCompactTensorJSON(tensor);
                    try { const okTensor = safeWrite('TileData.json', compact); } catch (e) { throw e; }
                } catch (e) { print('Failed to write MapOresTensor.json compact: ' + e); }

                print('Debug written to: ' + Vars.modDirectory.path());
                try { const scanElapsed = Date.now() - scanStartMs; print('scanAndWrite: completed in ' + scanElapsed + ' ms'); } catch(e) {}
            } catch (err) { print('Failed to write MapOresData files: ' + err); }

        } finally {
            __mcoach_scanRunning = false;
        }
    }

    // Run initial scan immediately
    try { scanAndWrite(); } catch(e) { try { print('initial scan failed: ' + e); } catch(_) {} }

    // Schedule periodic scans every 5 seconds. Try multiple strategies so this
    // works across different JS engines used by Mindustry mods.
    if (!__mcoach_schedulerInitialized) {
        __mcoach_schedulerInitialized = true;
        (function schedulePeriodic() {
            // 1) Preferred: use Java Timer if Java global is exposed (Nashorn)
            try {
                if (typeof Java !== 'undefined' && Java !== null) {
                    const Timer = Java.type('java.util.Timer');
                    const TimerTask = Java.type('java.util.TimerTask');
                    const TaskImpl = Java.extend(TimerTask, {
                        run: function() {
                            try { scanAndWrite(); } catch (err) { try { print('periodic scan error: ' + err); } catch(_) {} }
                        }
                    });
                    try { if (__mcoach_timerRef) { try { __mcoach_timerRef.cancel(); } catch(_) {} } } catch(_) {}
                    __mcoach_timerRef = new Timer('MindustryCoach-ScanTimer');
                    __mcoach_timerRef.schedule(new TaskImpl(), 5000, 5000);
                    try { Events.on(WorldUnloadEvent, ev => { try { if (__mcoach_timerRef) { __mcoach_timerRef.cancel(); try { print('MindustryCoach: cancelled timer on world unload'); } catch(_) {} __mcoach_timerRef = null; } } catch(_) {} }); } catch(_) {}
                    try { print('MindustryCoach: scheduled periodic scans using Java Timer'); } catch(_) {}
                    return;
                }
            } catch (e) { try { print('Timer via Java failed: ' + e); } catch(_) {} }

            // 2) Fallback: try Packages (Rhino-like environment)
            try {
                if (typeof Packages !== 'undefined' && Packages !== null && Packages.java && Packages.java.util && Packages.java.util.Timer) {
                    var Timer = Packages.java.util.Timer;
                    var TimerTaskCls = Packages.java.util.TimerTask;
                    // Create a TimerTask by subclassing via JavaAdapter if available
                    try {
                        // Create a TimerTask instance using the JS engine's Java adapter
                        var task = null;
                        try {
                            if (typeof JavaAdapter !== 'undefined') {
                                // Rhino-style JavaAdapter
                                task = new JavaAdapter(TimerTaskCls, {
                                    run: function() {
                                        try { scanAndWrite(); } catch (err) { try { print('periodic scan error: ' + err); } catch(_) {} }
                                    }
                                });
                            } else if (typeof Java !== 'undefined' && Java !== null && typeof Java.extend === 'function') {
                                // Nashorn-style Java.extend
                                var TaskImplPkg = Java.extend(TimerTaskCls, {
                                    run: function() {
                                        try { scanAndWrite(); } catch (err) { try { print('periodic scan error: ' + err); } catch(_) {} }
                                    }
                                });
                                task = new TaskImplPkg();
                            } else {
                                throw 'No JavaAdapter/Java.extend available in this engine';
                            }
                        } catch (adErr2) {
                            try { print('Packages TimerTask adapter creation failed: ' + adErr2); } catch(_) {}
                            throw adErr2;
                        }

                        try { if (__mcoach_timerRef) { try { __mcoach_timerRef.cancel(); } catch(_) {} } } catch(_) {}
                        __mcoach_timerRef = new Timer('MindustryCoach-ScanTimer');
                        __mcoach_timerRef.schedule(task, 5000, 5000);
                        try { Events.on(WorldUnloadEvent, ev => { try { if (__mcoach_timerRef) { __mcoach_timerRef.cancel(); try { print('MindustryCoach: cancelled timer on world unload'); } catch(_) {} __mcoach_timerRef = null; } } catch(_) {} }); } catch(_) {}
                        try { print('MindustryCoach: scheduled periodic scans using Packages Timer'); } catch(_) {}
                        return;
                    } catch (adErr) {
                        try { print('Packages Timer scheduling failed: ' + adErr); } catch(_) {}
                    }
                }
            } catch (e) { try { print('Timer via Packages failed: ' + e); } catch(_) {} }

            // 3) Final fallback: attach to the game update loop and run every N seconds
            try {
                // We'll use an accumulator object so the hook can be deactivated on world unload
                try {
                    // store accumulator in the timer ref so we can cancel it
                    __mcoach_timerRef = { acc: 0.0 };
                    // register removable update handler so we can unregister it on unload
                    __mcoach_updateHandler = function(ev) {
                        try {
                            if (!__mcoach_timerRef) return; // cancelled
                            var d = (typeof ev.delta !== 'undefined') ? ev.delta : (1.0/60.0);
                            __mcoach_timerRef.acc += d;
                            if (__mcoach_timerRef.acc >= 5.0) {
                                __mcoach_timerRef.acc = 0.0;
                                try { scanAndWrite(); } catch (err2) { try { print('periodic scan error (update loop): ' + err2); } catch(_) {} }
                            }
                        } catch (inner) { try { print('update handler error: ' + inner); } catch(_) {} }
                    };
                    Events.on(UpdateEvent, __mcoach_updateHandler);
                    try { Events.on(WorldUnloadEvent, ev => { try { if (__mcoach_timerRef) { __mcoach_timerRef = null; } if (__mcoach_updateHandler) { try { Events.off(UpdateEvent, __mcoach_updateHandler); } catch(_) {} __mcoach_updateHandler = null; try { print('MindustryCoach: cancelled UpdateEvent periodic scans on world unload'); } catch(_) {} } } catch(_) {} }); } catch(_) {}
                    try { print('MindustryCoach: scheduled periodic scans via UpdateEvent'); } catch(_) {}
                    return;
                } catch (ue) { try { print('UpdateEvent scheduling failed: ' + ue); } catch(_) {} }
            } catch (e) { try { print('fallback scheduling failed: ' + e); } catch(_) {} }

            try { print('MindustryCoach: unable to schedule periodic scans on this JS engine; automatic updates disabled.'); } catch(_) {}
        })();
    }
});