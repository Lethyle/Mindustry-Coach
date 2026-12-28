/*
 * Parse inspection requests for the tile debugging tools.
 *
 * Referenced by TileInspector.
 */
package mod.debug;

import arc.util.Log;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TileRequestReader {
    static List<int[]> read(Path dir) {
        Path reqJson = dir.resolve("TileCheckRequest.json");
        Path reqTxt = dir.resolve("TileCheck.txt");
        if (!Files.exists(reqJson) && !Files.exists(reqTxt))
            return java.util.Collections.emptyList();

        List<int[]> requestedCoordinates = new ArrayList<>();
        try {
            if (Files.exists(reqJson)) {
                String content = new String(Files.readAllBytes(reqJson), StandardCharsets.UTF_8);
                String trimmed = content.trim();
                Pattern obj = Pattern.compile(
                        "\\{[^}]*\\\"x\\\"\\s*:\\s*(-?\\d+)\\s*,[^}]*\\\"y\\\"\\s*:\\s*(-?\\d+)[^}]*\\}",
                        Pattern.CASE_INSENSITIVE);
                Pattern arr = Pattern.compile("\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]");

                if (trimmed.startsWith("[[") || trimmed.contains("],[")) {
                    Matcher m = arr.matcher(content);
                    while (m.find()) {
                        requestedCoordinates
                                .add(new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                } else if (trimmed.startsWith("[{") || trimmed.contains("\"x\"")) {
                    Matcher m = obj.matcher(content);
                    while (m.find()) {
                        requestedCoordinates
                                .add(new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                } else if (trimmed.matches("^\\[\\s*-?\\d+\\s*,\\s*-?\\d+\\s*\\]$")) {
                    Matcher m = arr.matcher(content);
                    if (m.find()) {
                        requestedCoordinates
                                .add(new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                } else {
                    Matcher m = arr.matcher(content);
                    while (m.find()) {
                        requestedCoordinates
                                .add(new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                }
            }

            if (Files.exists(reqTxt)) {
                List<String> lines = Files.readAllLines(reqTxt, StandardCharsets.UTF_8);
                Pattern pairLine = Pattern.compile("^\\s*\\[?\\s*(-?\\d+)\\s*[, ]\\s*(-?\\d+)\\s*\\]?\\s*$");
                for (String line : lines) {
                    if (line == null)
                        continue;
                    String s = line.trim();
                    if (s.isEmpty())
                        continue;
                    Matcher m = pairLine.matcher(s);
                    if (m.matches()) {
                        requestedCoordinates
                                .add(new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                }
            }
        } catch (IOException ioe) {
            Log.err("CheckTiles: failed to read request files: " + ioe);
            return java.util.Collections.emptyList();
        }

        return requestedCoordinates;
    }
}
