package com.plasticbuild.pb40print;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes;

import java.io.File;
import java.io.IOException;

final class LabelRaster {
    static final int DPI = 203;
    static final int MAX_WIDTH = 840;
    static final int MAX_HEIGHT = 3200;
    static final float INSET = 8;

    static PdfRenderer open(File file) throws IOException {
        ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            return new PdfRenderer(fd);
        } catch (IOException | RuntimeException e) {
            fd.close();
            throw e;
        }
    }

    static Bitmap overview(PdfRenderer.Page page, int longestEdge) {
        float scale = (float) longestEdge / Math.max(page.getWidth(), page.getHeight());
        int width = Math.max(1, Math.round(page.getWidth() * scale));
        int height = Math.max(1, Math.round(page.getHeight() * scale));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);
        Matrix transform = new Matrix();
        transform.setScale(scale, scale);
        page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
        return bitmap;
    }

    static RectF smartCrop(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] row = new int[width];
        int left = width, right = -1, top = height, bottom = -1;
        for (int y = 0; y < height; y++) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                if (ink(row[x])) {
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                    top = Math.min(top, y);
                    bottom = y;
                }
            }
        }
        if (right < 0) return full();
        int padding = Math.max(3, Math.round(Math.min(width, height) * 0.012f));
        return new RectF(
                Math.max(0, left - padding) / (float) width,
                Math.max(0, top - padding) / (float) height,
                Math.min(width, right + 1 + padding) / (float) width,
                Math.min(height, bottom + 1 + padding) / (float) height);
    }

    static RectF full() {
        return new RectF(0, 0, 1, 1);
    }

    static RectF selectCrop(PdfRenderer.Page page, int mode, RectF manual) {
        if (mode == JobOptions.MANUAL) return manual;
        if (mode != JobOptions.SMART) return full();
        Bitmap overview = overview(page, 1400);
        try {
            return smartCrop(overview);
        } finally {
            overview.recycle();
        }
    }

    static int resolveRotation(PdfRenderer.Page page, int rotation, RectF bounds, int[] size) {
        if (rotation != JobOptions.AUTO_ROTATE) return rotation;
        return AutoRotation.resolve(rotation, bounds, page.getWidth(), page.getHeight(),
                size, AutoRotation.textCorrection(page));
    }

    static boolean ink(int pixel) {
        return Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114 < 190000;
    }

    static byte[] packDots(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int rowBytes = (width + 7) / 8;
        byte[] dots = new byte[rowBytes * height];
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                if (ink(row[x])) dots[y * rowBytes + x / 8] |= (byte) (0x80 >> (x % 8));
            }
        }
        return dots;
    }

    static int[] labelSize(PrintAttributes attrs) {
        PrintAttributes.MediaSize media = attrs == null ? null : attrs.getMediaSize();
        if (media == null || media.getId().startsWith("source")) return new int[] {812, 1218};
        // Android's orientation setting can swap the media dimensions. Keep the stock's
        // physical cross-feed and feed dimensions for labels loaded on the PB40.
        if ("3x2".equals(media.getId())) return new int[] {609, 406};
        if ("2x1".equals(media.getId())) return new int[] {406, 203};
        PrintAttributes.MediaSize portrait = media.asPortrait();
        return new int[] {
                Math.min(MAX_WIDTH, Math.round(portrait.getWidthMils() * DPI / 1000f)),
                Math.min(MAX_HEIGHT, Math.round(portrait.getHeightMils() * DPI / 1000f))
        };
    }

    static Bitmap render(PdfRenderer.Page page, RectF crop, int turns, int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);
        RectF points = new RectF(crop.left * page.getWidth(), crop.top * page.getHeight(),
                crop.right * page.getWidth(), crop.bottom * page.getHeight());
        Matrix transform = placement(points, turns, width, height, INSET);
        RectF clip = new RectF(points);
        transform.mapRect(clip);
        android.graphics.Rect pixels = new android.graphics.Rect();
        clip.roundOut(pixels);
        page.render(bitmap, pixels, transform, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
        return bitmap;
    }

    static void paintPreview(Canvas canvas, Bitmap page, RectF crop, int turns, RectF label, float inset) {
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColor(Color.WHITE);
        canvas.drawRect(label, paint);
        RectF points = new RectF(crop.left * page.getWidth(), crop.top * page.getHeight(),
                crop.right * page.getWidth(), crop.bottom * page.getHeight());
        Matrix transform = placement(points, turns, label.width(), label.height(), inset);
        int save = canvas.save();
        canvas.translate(label.left, label.top);
        canvas.concat(transform);
        canvas.clipRect(points);
        canvas.drawBitmap(page, 0, 0, paint);
        canvas.restoreToCount(save);
    }

    static Bitmap prepared(PdfRenderer.Page page, int[] size) {
        Bitmap bitmap = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);
        Matrix transform = new Matrix();
        transform.setScale(-size[0] / (float) page.getWidth(), -size[1] / (float) page.getHeight());
        transform.postTranslate(size[0], size[1]);
        page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
        return bitmap;
    }

    private static Matrix placement(RectF crop, int turns, float width, float height, float inset) {
        Matrix matrix = new Matrix();
        matrix.setTranslate(-crop.centerX(), -crop.centerY());
        matrix.postRotate(90f * turns);
        boolean sideways = turns % 2 != 0;
        float rotatedWidth = sideways ? crop.height() : crop.width();
        float rotatedHeight = sideways ? crop.width() : crop.height();
        float scale = Math.min((width - 2 * inset) / rotatedWidth, (height - 2 * inset) / rotatedHeight);
        matrix.postScale(scale, scale);
        matrix.postTranslate(width / 2f, height / 2f);
        return matrix;
    }

    private LabelRaster() {}
}
