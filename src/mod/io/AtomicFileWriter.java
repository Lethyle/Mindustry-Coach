/*
 * Publish completed diagnostic files so readers never observe a partial export.
 *
 * Referenced by TileInspector, DebugJsonWriter, NpyWriter.
 */
package mod.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class AtomicFileWriter {
    public static void write(Path target, byte[] bytes) throws IOException {
        // Keep both paths on the same filesystem so readers can see a single rename.
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(tmp, bytes);
        publish(tmp, target);
    }

    static void publish(Path tmp, Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
