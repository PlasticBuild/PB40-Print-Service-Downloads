package com.plasticbuild.pb40print;

import android.graphics.RectF;
import android.print.PrintJobInfo;

final class JobOptions {
    static final String CROP = "pb40.crop";
    static final String ROTATION = "pb40.rotation";
    static final String REVIEW = "pb40.review";
    static final String PREVIEW = "pb40.preview";
    static final String BOUNDS = "pb40.bounds";
    static final String LABEL_SIZE = "pb40.labelSize";
    static final String EDIT_HASH = "pb40.editHash";
    static final String EDIT_AFTER_QUEUE = "pb40.editAfterQueue";
    static final int SMART = 0;
    static final int MANUAL = 1;
    static final int FULL_PAGE = 2;
    static final String[] CROPS = {"Smart crop", "Manual crop", "Full page"};
    static final int AUTO_ROTATE = 4;
    static final String[] ROTATIONS = {"0°", "90° clockwise", "180°", "270° clockwise", "Smart Auto Rotation"};

    final int crop;
    final int rotation;
    final boolean review;
    final String preview;
    final RectF manualBounds;
    final String preparedSize;
    final String editHash;
    final boolean editAfterQueue;

    JobOptions(PrintJobInfo job) {
        crop = read(job, CROP, CROPS.length);
        rotation = read(job, ROTATION, ROTATIONS.length);
        preview = job.getAdvancedStringOption(PREVIEW);
        preparedSize = job.getAdvancedStringOption(LABEL_SIZE);
        editHash = job.getAdvancedStringOption(EDIT_HASH);
        editAfterQueue = read(job, EDIT_AFTER_QUEUE, 2) == 1;
        manualBounds = decode(job.getAdvancedStringOption(BOUNDS));
        review = preview == null && (crop == MANUAL || read(job, REVIEW, 2) == 1);
    }

    private static int read(PrintJobInfo job, String key, int count) {
        int value = job != null && job.hasAdvancedOption(key) ? job.getAdvancedIntOption(key) : 0;
        return value >= 0 && value < count ? value : 0;
    }

    static String sizeKey(int[] size) {
        return size[0] + "x" + size[1];
    }

    private static RectF decode(String value) {
        if (value == null) return LabelRaster.full();
        String[] edges = value.split(",", -1);
        if (edges.length != 4) return LabelRaster.full();
        try {
            RectF rect = new RectF(Float.parseFloat(edges[0]), Float.parseFloat(edges[1]),
                    Float.parseFloat(edges[2]), Float.parseFloat(edges[3]));
            if (rect.left >= 0 && rect.top >= 0 && rect.right <= 1 && rect.bottom <= 1
                    && rect.width() > .02f && rect.height() > .02f) return rect;
        } catch (NumberFormatException ignored) {}
        return LabelRaster.full();
    }
}
