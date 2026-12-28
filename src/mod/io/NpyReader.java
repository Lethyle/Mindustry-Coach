/*
 * Read scanner byte arrays in NumPy v1 C order for offline analysis.
 *
 * Referenced by HeatmapGenerator.
 * Uses WorldSnapshot.
 */
package mod.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import mod.world.WorldSnapshot;

/** Reads the uint8, C-order NumPy v1 files produced by the scanner. */
public final class NpyReader {
    private static final Pattern SHAPE = Pattern
            .compile("'shape'\\s*:\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\)");

    public static WorldSnapshot read(Path path) throws IOException {
        byte[] all = Files.readAllBytes(path);
        if (all.length < 10 || (all[0] & 255) != 0x93
                || !"NUMPY".equals(new String(all, 1, 5, StandardCharsets.US_ASCII)) || all[6] != 1)
            throw new IOException("Invalid NumPy v1 file");
        int length = (all[8] & 255) | ((all[9] & 255) << 8);
        int offset = length + 10;
        if (offset > all.length)
            throw new IOException("Truncated header");
        Matcher match = SHAPE.matcher(new String(all, 10, length, StandardCharsets.US_ASCII));
        if (!match.find())
            throw new IOException("Missing tensor dimensions");
        int height = Integer.parseInt(match.group(1));
        int width = Integer.parseInt(match.group(2));
        int channels = Integer.parseInt(match.group(3));
        if (width <= 0 || height <= 0 || channels < 6 || (long) width * height > (all.length - offset) / channels)
            throw new IOException("Invalid or truncated map");
        return new WorldSnapshot(width, height, channels, all, offset);
    }
}
