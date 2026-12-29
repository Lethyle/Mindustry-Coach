/*
 * Export scanner arrays for NumPy inspection.
 *
 * Referenced by PlanningCase, TileDetection.
 * Uses WorldSnapshot, AtomicFileWriter.
 */
package mod.io;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import mod.world.WorldSnapshot;

public final class NpyWriter {
    public static void write(Path target, WorldSnapshot map) throws IOException {
        Path tdTmp = target.resolveSibling(target.getFileName() + ".tmp");
        int width = map.width, height = map.height;
        String dict = "{'descr': '<u1', 'fortran_order': False, 'shape': (" + height + ", " + width + ", "
                + map.channels + ") }";
        byte[] dictBytes = dict.getBytes(StandardCharsets.US_ASCII);
        int initial = dictBytes.length;
        // NumPy v1 aligns the payload after the ten-byte prefix and newline-terminated
        // header.
        int pad = (16 - ((10 + initial + 1) % 16)) % 16;
        StringBuilder headerBuilder = new StringBuilder();
        headerBuilder.append(dict);
        for (int i = 0; i < pad; i++)
            headerBuilder.append(' ');
        headerBuilder.append('\n');
        byte[] headerBytes = headerBuilder.toString().getBytes(StandardCharsets.US_ASCII);
        int headerLen = headerBytes.length;

        try (FileOutputStream fos = new FileOutputStream(tdTmp.toFile())) {
            fos.write(new byte[] { (byte) 0x93, 'N', 'U', 'M', 'P', 'Y' });
            fos.write((byte) 1);
            fos.write((byte) 0);
            // header length little-endian uint16
            fos.write((byte) (headerLen & 0xFF));
            fos.write((byte) ((headerLen >> 8) & 0xFF));
            fos.write(headerBytes);
            fos.write(map.bytes, map.offset, width * height * map.channels);
        }
        AtomicFileWriter.publish(tdTmp, target);
    }
}
