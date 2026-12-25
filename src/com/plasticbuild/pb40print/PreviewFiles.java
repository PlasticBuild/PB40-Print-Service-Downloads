package com.plasticbuild.pb40print;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class PreviewFiles {
    private static final long EXPIRATION = TimeUnit.HOURS.toMillis(24);
    final String token;
    final File directory;
    final File source;
    final File edited;

    private PreviewFiles(Context context, String token) {
        this.token = token;
        directory = new File(root(context), token);
        source = new File(directory, "source.pdf");
        edited = new File(directory, "edited.pdf");
    }

    static PreviewFiles existing(Context context, String token) {
        if (token == null || !token.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) return null;
        PreviewFiles files = new PreviewFiles(context, token);
        if (!files.source.isFile()) return null;
        files.touch();
        return files;
    }

    static int count(File file) throws IOException {
        try (PdfRenderer pdf = LabelRaster.open(file)) {
            return pdf.getPageCount();
        }
    }

    String apply(File input, int cropMode, RectF manual, int rotation, int[] size)
            throws IOException, InterruptedException {
        touch();
        File next = File.createTempFile("edit-", ".part", directory);
        try {
            writeEdited(input, next, cropMode, manual, rotation, size, Map.of());
            String hash = hash(next);
            Files.move(next.toPath(), edited.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            return hash;
        } finally {
            next.delete();
        }
    }

    static String hash(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream input = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[65536];
            for (int count; (count = input.read(buffer)) != -1; ) digest.update(buffer, 0, count);
        }
        StringBuilder text = new StringBuilder();
        for (byte value : digest.digest()) {
            text.append(Character.forDigit((value & 0xff) >>> 4, 16));
            text.append(Character.forDigit(value & 0xf, 16));
        }
        return text.toString();
    }

    static void writeEdited(File input, File output, int cropMode, RectF manual,
                            int rotation, int[] size, Map<Integer, RectF> pageCrops)
            throws IOException, InterruptedException {
        try (PdfRenderer source = LabelRaster.open(input);
             RasterPdfWriter edited = new RasterPdfWriter(output, source.getPageCount(), size)) {
            for (int index = 0; index < source.getPageCount(); index++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                Bitmap raster;
                try (PdfRenderer.Page page = source.openPage(index)) {
                    RectF bounds = pageCrops.get(index);
                    if (bounds == null) bounds = LabelRaster.selectCrop(page, cropMode, manual);
                    int turns = LabelRaster.resolveRotation(page, rotation, bounds, size);
                    raster = LabelRaster.render(page, bounds, turns, size[0], size[1]);
                }
                try {
                    edited.addPage(raster);
                } finally {
                    raster.recycle();
                }
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            edited.finish();
        }
    }

    void delete() {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) file.delete();
        }
        directory.delete();
    }

    static void prune(Context context) {
        long cutoff = System.currentTimeMillis() - EXPIRATION;
        File[] generated = context.getCacheDir().listFiles((directory, name) ->
                name.matches("(label|preview-label|edited-label)-[0-9]+\\.(pdf|part)"));
        if (generated != null) {
            for (File file : generated) {
                if (file.isFile() && file.lastModified() < cutoff) file.delete();
            }
        }
        File[] sessions = root(context).listFiles();
        if (sessions == null) return;
        for (File session : sessions) {
            if (session.isDirectory() && session.lastModified() < cutoff) {
                new PreviewFiles(context, session.getName()).delete();
            }
        }
    }

    private void touch() {
        directory.setLastModified(System.currentTimeMillis());
    }

    private static File root(Context context) {
        return new File(context.getCacheDir(), "print-previews");
    }
}
