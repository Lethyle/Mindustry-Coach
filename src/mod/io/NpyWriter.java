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
        // build numpy header (v1.0)
        String dict = "{'descr': '<u1', 'fortran_order': False, 'shape': (" + height + ", " + width + ", "
                + map.channels + ") }";
        byte[] dictBytes = dict.getBytes(StandardCharsets.US_ASCII);
        int initial = dictBytes.length;
        int pad = (16 - ((10 + initial + 1) % 16)) % 16; // ensure (10 + header_len) % 16 == 0, header_len includes
                                                         // newline
        StringBuilder headerBuilder = new StringBuilder();
        headerBuilder.append(dict);
        for (int i = 0; i < pad; i++)
            headerBuilder.append(' ');
        headerBuilder.append('\n');
        byte[] headerBytes = headerBuilder.toString().getBytes(StandardCharsets.US_ASCII);
        int headerLen = headerBytes.length;

        try (FileOutputStream fos = new FileOutputStream(tdTmp.toFile())) {
            // magic string
            fos.write(new byte[] { (byte) 0x93, 'N', 'U', 'M', 'P', 'Y' });
            // version 1.0
            fos.write((byte) 1);
            fos.write((byte) 0);
            // header length little-endian uint16
            fos.write((byte) (headerLen & 0xFF));
            fos.write((byte) ((headerLen >> 8) & 0xFF));
            // header
            fos.write(headerBytes);
            // data
            fos.write(map.bytes, map.offset, width * height * map.channels);
        }
        AtomicFileWriter.publish(tdTmp, target);
    }
}
