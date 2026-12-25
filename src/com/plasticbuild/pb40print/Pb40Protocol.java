package com.plasticbuild.pb40print;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

final class Pb40Protocol {
    static final byte[] ENABLE = {0x10, (byte) 0xff, (byte) 0xfe, 0x01};
    static final byte[] WAKE = new byte[12];
    static final byte[] FINISH = {0x10, (byte) 0xff, (byte) 0xfe, 0x45};

    static byte[] rasterFrame(byte[] dots, int rowBytes, int height) throws IOException {
        if (rowBytes < 1 || rowBytes > 105 || height < 1 || height > 3200
                || dots.length != rowBytes * height) {
            throw new IllegalArgumentException("Invalid PB40 raster dimensions");
        }
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try (DeflaterOutputStream output = new DeflaterOutputStream(compressed, deflater)) {
            output.write(dots);
        } finally {
            deflater.end();
        }
        byte[] zlib = compressed.toByteArray();
        ByteArrayOutputStream frame = new ByteArrayOutputStream(zlib.length + 8);
        DataOutputStream bytes = new DataOutputStream(frame);
        bytes.writeByte(0x1f);
        bytes.writeByte(0);
        bytes.writeShort(rowBytes);
        bytes.writeShort(height);
        bytes.writeInt(zlib.length - 2);
        // The PB40 frame omits the zlib header and retains the Adler-32 trailer.
        bytes.write(zlib, 2, zlib.length - 2);
        return frame.toByteArray();
    }

    private Pb40Protocol() {}
}
