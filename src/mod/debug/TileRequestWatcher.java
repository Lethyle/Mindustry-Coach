/*
 * Watch for incoming tile inspection requests.
 *
 * Referenced by TileInspector.
 */
package mod.debug;

import arc.Core;
import arc.util.Log;
import java.io.IOException;
import java.nio.file.Path;
import mod.io.TileFiles;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import mindustry.Vars;

final class TileRequestWatcher {
    static void start(Runnable inspect) {
        // watch for changes to TileCheck files and trigger a check when modified
        try {
            final Path dir = java.nio.file.Files.createDirectories(TileFiles.directory());
            final WatchService watcher = dir.getFileSystem().newWatchService();
            dir.register(watcher, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY,
                    StandardWatchEventKinds.ENTRY_DELETE);
            Thread watcherThread = new Thread(() -> {
                while (true) {
                    WatchKey key;
                    try {
                        key = watcher.take();
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    for (WatchEvent<?> ev : key.pollEvents()) {
                        Object ctx = ev.context();
                        if (!(ctx instanceof Path))
                            continue;
                        Path changed = (Path) ctx;
                        String name = changed.toString();
                        if ("TileCheck.txt".equalsIgnoreCase(name) || "TileCheckRequest.json".equalsIgnoreCase(name)) {
                            Core.app.post(() -> {
                                if (Vars.world != null && Vars.world.width() > 0)
                                    inspect.run();
                            });
                        }
                    }
                    if (!key.reset())
                        break;
                }
            }, "CheckTiles-Watcher");
            watcherThread.setDaemon(true);
            watcherThread.start();
        } catch (IOException ioe) {
            Log.err("CheckTiles: failed to start watcher: " + ioe);
        }
    }
}
