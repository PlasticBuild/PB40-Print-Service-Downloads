package com.plasticbuild.pb40print;

import android.graphics.Bitmap;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.DeflaterOutputStream;

/** Writes one monochrome image per PDF page without keeping the whole document in memory. */
final class RasterPdfWriter implements Closeable {
    private final BufferedOutputStream stream;
    private final long[] offsets;
    private final int total;
    private final int widthPoints;
    private final int heightPoints;
    private long position;
    private int page;

    RasterPdfWriter(File file, int pages, int[] size) throws IOException {
        if (pages < 1) throw new IOException("The PDF contains no printable pages.");
        total = pages;
        offsets = new long[Math.addExact(3, Math.multiplyExact(3, pages))];
        widthPoints = Math.round(size[0] * 72f / LabelRaster.DPI);
        heightPoints = Math.round(size[1] * 72f / LabelRaster.DPI);
        stream = new BufferedOutputStream(new FileOutputStream(file));
        try {
            ascii("%PDF-1.4\n");
            object(1, "<< /Type /Catalog /Pages 2 0 R >>");
            StringBuilder kids = new StringBuilder();
            for (int index = 0; index < pages; index++) kids.append(5 + 3 * index).append(" 0 R ");
            object(2, "<< /Type /Pages /Count " + pages + " /Kids [" + kids + "] >>");
        } catch (IOException | RuntimeException e) {
            stream.close();
            throw e;
        }
    }

    void addPage(Bitmap bitmap) throws IOException {
        int image = 3 + page * 3;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DeflaterOutputStream compressed = new DeflaterOutputStream(buffer)) {
            compressed.write(LabelRaster.packDots(bitmap));
        }
        writeStream(image, "/Type /XObject /Subtype /Image /Width " + bitmap.getWidth()
                + " /Height " + bitmap.getHeight()
                + " /ColorSpace /DeviceGray /BitsPerComponent 1 /Decode [1 0] /Filter /FlateDecode",
                buffer.toByteArray());
        byte[] content = ("q " + widthPoints + " 0 0 " + heightPoints + " 0 0 cm /Label Do Q\n")
                .getBytes(StandardCharsets.US_ASCII);
        writeStream(image + 1, "", content);
        object(image + 2, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + widthPoints
                + " " + heightPoints + "] /Resources << /XObject << /Label " + image
                + " 0 R >> >> /Contents " + (image + 1) + " 0 R >>");
        page++;
    }

    void finish() throws IOException {
        if (page != total) throw new IOException("Couldn’t write every label page.");
        long xref = position;
        ascii("xref\n0 " + offsets.length + "\n0000000000 65535 f \n");
        for (int id = 1; id < offsets.length; id++) {
            ascii(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[id]));
        }
        ascii("trailer\n<< /Size " + offsets.length + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
    }

    private void object(int id, String value) throws IOException {
        offsets[id] = position;
        ascii(id + " 0 obj\n" + value + "\nendobj\n");
    }

    private void writeStream(int id, String dictionary, byte[] bytes) throws IOException {
        offsets[id] = position;
        ascii(id + " 0 obj\n<< " + dictionary + " /Length " + bytes.length + " >>\nstream\n");
        stream.write(bytes);
        position += bytes.length;
        ascii("\nendstream\nendobj\n");
    }

    private void ascii(String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        stream.write(bytes);
        position += bytes.length;
    }

    @Override public void close() throws IOException {
        stream.close();
    }
}
