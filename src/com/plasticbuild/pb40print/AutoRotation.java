package com.plasticbuild.pb40print;

import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.content.PdfPageTextContent;
import android.graphics.pdf.models.PageMatchBounds;
import android.os.Build;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AutoRotation {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}-]{2,}");

    static int resolve(int requested, RectF bounds, int width, int height, int[] size, int upright) {
        if (requested != JobOptions.AUTO_ROTATE) return requested;
        float contentWidth = bounds.width() * width;
        float contentHeight = bounds.height() * height;
        float labelWidth = size[0] - 2 * LabelRaster.INSET;
        float labelHeight = size[1] - 2 * LabelRaster.INSET;
        float normal = Math.min(labelWidth / contentWidth, labelHeight / contentHeight);
        float sideways = Math.min(labelWidth / contentHeight, labelHeight / contentWidth);
        if (upright >= 0) {
            float readable = upright % 2 == 0 ? normal : sideways;
            if (readable >= .95f * Math.max(normal, sideways)) return upright;
        }
        return sideways > normal * 1.02f ? 1 : 0;
    }

    static int textCorrection(PdfRenderer.Page page) {
        if (Build.VERSION.SDK_INT < 35) return -1;
        try {
            return PdfText.correction(page);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static final class PdfText {
        static int correction(PdfRenderer.Page page) {
            int[] votes = new int[4];
            int checks = 0;
            for (PdfPageTextContent content : page.getTextContents()) {
                for (String line : content.getText().split("\\R")) {
                    Matcher tokens = WORD.matcher(line);
                    if (!tokens.find()) continue;
                    String first = tokens.group();
                    String last = first;
                    while (tokens.find()) last = tokens.group();
                    if (first.equalsIgnoreCase(last)) continue;
                    RectF start = uniqueBounds(page, first);
                    RectF end = uniqueBounds(page, last);
                    if (start != null && end != null) {
                        float dx = end.centerX() - start.centerX();
                        float dy = end.centerY() - start.centerY();
                        if (Math.abs(dx) > Math.max(8, 2 * Math.abs(dy))) votes[dx > 0 ? 0 : 2]++;
                        if (Math.abs(dy) > Math.max(8, 2 * Math.abs(dx))) votes[dy > 0 ? 3 : 1]++;
                    }
                    if (++checks >= 12) return winner(votes);
                }
            }
            return winner(votes);
        }

        private static RectF uniqueBounds(PdfRenderer.Page page, String word) {
            List<PageMatchBounds> matches = page.searchText(word);
            if (matches.size() != 1) return null;
            List<RectF> boxes = matches.get(0).getBounds();
            return boxes.size() == 1 ? boxes.get(0) : null;
        }

        private static int winner(int[] votes) {
            int best = -1;
            int highest = 0;
            for (int i = 0; i < votes.length; i++) {
                if (votes[i] > highest) {
                    best = i;
                    highest = votes[i];
                } else if (votes[i] == highest) {
                    best = -1;
                }
            }
            return best;
        }
    }

    private AutoRotation() {}
}
