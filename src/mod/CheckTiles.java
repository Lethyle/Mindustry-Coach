package mod;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.mod.Mod;
import mindustry.world.Block;
import mindustry.world.Tile;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.WatchService;
import java.nio.file.WatchKey;
import java.nio.file.WatchEvent;
import java.nio.file.StandardWatchEventKinds;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One-shot tile inspector ported from checkTiles.js
 * Reads TileCheckRequest.json or TileCheck.txt next to the mod JAR and writes TileChecks.json
 */
public class CheckTiles extends Mod {

    public CheckTiles(){
        Events.on(WorldLoadEvent.class, e -> {
            try{ runCheck(); }catch(Throwable t){ Log.err("CheckTiles failed: " + t); }
        });
        Log.info("CheckTiles: initialized (listening for world loads)");
        // watch for changes to TileCheck files and trigger a check when modified (only runs if a world is loaded)
        try{
            final Path dir = Paths.get(Vars.modDirectory.path());
            final WatchService watcher = dir.getFileSystem().newWatchService();
            dir.register(watcher, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_DELETE);
            Thread t = new Thread(() -> {
                try{
                    while(true){
                        WatchKey key = watcher.take();
                        for (WatchEvent<?> ev : key.pollEvents()){
                            Object ctx = ev.context();
                            if (!(ctx instanceof Path)) continue;
                            Path changed = (Path)ctx;
                            String name = changed.toString();
                            if ("TileCheck.txt".equalsIgnoreCase(name) || "TileCheckRequest.json".equalsIgnoreCase(name)){
                                try{
                                    Core.app.post(() -> {
                                        try{
                                            if (Vars.world != null && Vars.world.width() > 0) runCheck();
                                        }catch(Throwable ex){ Log.err("CheckTiles: runCheck from watcher failed: " + ex); }
                                    });
                                }catch(Throwable ex){ /* ignore */ }
                            }
                        }
                        boolean valid = key.reset();
                        if (!valid) break;
                    }
                }catch(InterruptedException ie){ /* exit thread */ }
                catch(Throwable ex){ Log.err("CheckTiles watcher error: " + ex); }
            }, "CheckTiles-Watcher");
            t.setDaemon(true);
            t.start();
        }catch(Throwable t){ Log.err("CheckTiles: failed to start watcher: " + t); }
    }

    private void runCheck(){
        // do not run if there is no loaded world
        if (Vars.world == null || Vars.world.width() == 0){ Log.info("CheckTiles: world not loaded, skipping"); return; }

        Path dir = Paths.get(Vars.modDirectory.path());
        Path reqJson = dir.resolve("TileCheckRequest.json");
        Path reqTxt = dir.resolve("TileCheck.txt");
        if (!Files.exists(reqJson) && !Files.exists(reqTxt)) return;

        List<int[]> coords = new ArrayList<>();
        try{
            // stricter JSON parsing for reqJson to avoid accidental single-number extraction
            if (Files.exists(reqJson)){
                String content = new String(Files.readAllBytes(reqJson), StandardCharsets.UTF_8);
                String trimmed = content.trim();
                // patterns
                Pattern obj = Pattern.compile("\\{[^}]*\\\"x\\\"\\s*:\\s*(-?\\d+)\\s*,[^}]*\\\"y\\\"\\s*:\\s*(-?\\d+)[^}]*\\}", Pattern.CASE_INSENSITIVE);
                Pattern arr = Pattern.compile("\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]");

                if (trimmed.startsWith("[[") || trimmed.contains("],[")){
                    // array-of-arrays: find all [num,num] entries
                    Matcher m = arr.matcher(content);
                    while(m.find()){
                        try{ coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) }); }catch(Throwable ignored){}
                    }
                }else if (trimmed.startsWith("[{") || trimmed.contains("\"x\"")){
                    // array-of-objects or object-heavy JSON: extract {"x":N,"y":M} entries
                    Matcher m = obj.matcher(content);
                    while(m.find()){
                        try{ coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) }); }catch(Throwable ignored){}
                    }
                }else if (trimmed.matches("^\\[\\s*-?\\d+\\s*,\\s*-?\\d+\\s*\\]$")){
                    // single pair JSON like [12,22]
                    Matcher m = arr.matcher(content);
                    if (m.find()){
                        try{ coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) }); }catch(Throwable ignored){}
                    }
                }else{
                    // fallback: scan for explicit [n,n] pairs only
                    Matcher m = arr.matcher(content);
                    while(m.find()){
                        try{ coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) }); }catch(Throwable ignored){}
                    }
                }
            }

            if (Files.exists(reqTxt)){
                List<String> lines = Files.readAllLines(reqTxt, StandardCharsets.UTF_8);
                Pattern pairLine = Pattern.compile("^\\s*\\[?\\s*(-?\\d+)\\s*[, ]\\s*(-?\\d+)\\s*\\]?\\s*$");
                for (String line : lines){
                    if (line == null) continue;
                    String s = line.trim();
                    if (s.isEmpty()) continue;
                    Matcher m = pairLine.matcher(s);
                    if (m.matches()){
                        try{ coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) }); }catch(Throwable ignored){}
                    }
                }
            }
        }catch(Throwable t){ Log.err("CheckTiles: failed to parse request files: " + t); }

        if (coords.isEmpty()) return;

        List<Map<String,Object>> out = new ArrayList<>();
        for (int[] c : coords){
            int x = c[0], y = c[1];
            Map<String,Object> entry = new LinkedHashMap<>(); entry.put("x", x); entry.put("y", y);
            try{
                if (x < 0 || y < 0 || x >= Vars.world.width() || y >= Vars.world.height()){ entry.put("note","out-of-bounds"); out.add(entry); continue; }

                Tile tile = Vars.world.tile(x,y);
                if (tile == null){ entry.put("note","no tile"); out.add(entry); continue; }

                try{ entry.put("tileString", tile.toString()); }catch(Throwable ignored){}

                try{
                    Block blk = tile.block();
                    if (blk == null) entry.put("block","air");
                    else entry.put("block", getName(blk));
                }catch(Throwable ignored){ entry.put("block", null); }

                try{ Object fl = tile.floor(); entry.put("floor", fl == null ? null : getName(fl)); }catch(Throwable ignored){ entry.put("floor", null); }

                // block itemDrop
                try{
                    Block blk = tile.block(); if (blk != null){ String drop = getItemDrop(blk); if (drop != null) entry.put("blockItemDrop", drop); }
                }catch(Throwable ignored){}

                try{ Object fl = tile.floor(); String drop = getItemDrop(fl); if (drop != null) entry.put("floorItemDrop", drop); }catch(Throwable ignored){}

            }catch(Throwable t){ entry.put("error", String.valueOf(t)); }
            out.add(entry);
        }

        // write TileChecks.json
        try{
            Path outPath = dir.resolve("TileChecks.json");
            Path tmp = dir.resolve("TileChecks.json.tmp");
            try(BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)){
                w.write("[");
                for (int i=0;i<out.size();i++){
                    w.write("\n  " + mapToJson(out.get(i), "  "));
                    if (i < out.size()-1) w.write(",");
                }
                w.write("\n]\n");
            }
            try{ Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }catch(Exception ex){ Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING); }
            Log.info("CheckTiles: wrote TileChecks.json to " + dir.toString());
        }catch(Throwable t){ Log.err("CheckTiles: failed to write TileChecks.json: " + t); }
    }

    private String getName(Object o){
        if (o == null) return null;
        try{
            Class<?> c = o.getClass();
            while (c != null){
                try{ Field nf = c.getDeclaredField("name"); nf.setAccessible(true); Object v = nf.get(o); if (v != null) return v.toString(); }catch(NoSuchFieldException nsf){ c = c.getSuperclass(); continue; }
                break;
            }
        }catch(Throwable ignored){}
        try{ Method m = o.getClass().getMethod("name"); Object r = m.invoke(o); if (r != null) return r.toString(); }catch(Throwable ignored){}
        try{ return o.toString(); }catch(Throwable ignored){ return null; }
    }

    private String getItemDrop(Object obj){
        if (obj == null) return null;
        try{
            Class<?> c = obj.getClass();
            while (c != null){
                try{ Field f = c.getDeclaredField("itemDrop"); f.setAccessible(true); Object v = f.get(obj); if (v != null) return getName(v); }catch(NoSuchFieldException nsf){ c = c.getSuperclass(); continue; }
                break;
            }
        }catch(Throwable ignored){}
        return null;
    }

    private String mapToJson(Map<String,Object> m, String indent){
        StringBuilder sb = new StringBuilder(); sb.append("{");
        boolean first = true;
        for (Map.Entry<String,Object> e : m.entrySet()){
            if (!first) sb.append(", "); first = false;
            sb.append(jsonString(e.getKey())).append(": ").append(valueToJson(e.getValue()));
        }
        sb.append("}"); return sb.toString();
    }

    private String jsonString(String s){ if (s == null) return "null"; String esc = s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n"); return "\"" + esc + "\""; }

    private String valueToJson(Object v){ if (v == null) return "null"; if (v instanceof Number || v instanceof Boolean) return String.valueOf(v); if (v instanceof String) return jsonString((String)v); return jsonString(String.valueOf(v)); }

}
