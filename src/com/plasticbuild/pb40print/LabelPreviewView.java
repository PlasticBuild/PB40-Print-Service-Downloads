package com.plasticbuild.pb40print;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.View;

final class LabelPreviewView extends View {
    private final int[] size;
    private final RectF bounds = new RectF();
    private Bitmap image;
    private int turns;

    LabelPreviewView(Context context, int[] size) {
        super(context);
        this.size = size;
        setContentDescription("Live preview of the edited thermal label");
    }

    void update(Bitmap bitmap, RectF crop, int rotation) {
        image = bitmap;
        bounds.set(crop);
        turns = rotation;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xffe4efe9);
        if (image == null) return;
        float inset = Ui.dp(this, 8);
        float scale = Math.min((getWidth() - 2 * inset) / size[0], (getHeight() - 2 * inset) / size[1]);
        if (scale <= 0) return;
        float width = size[0] * scale;
        float height = size[1] * scale;
        RectF target = new RectF((getWidth() - width) / 2, (getHeight() - height) / 2,
                (getWidth() + width) / 2, (getHeight() + height) / 2);
        LabelRaster.paintPreview(canvas, image, bounds, turns, target, LabelRaster.INSET * scale);
    }
}
