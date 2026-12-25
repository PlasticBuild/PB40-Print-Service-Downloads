package com.plasticbuild.pb40print;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CropActivity extends Activity {
    private final ExecutorService render = Executors.newSingleThreadExecutor();
    private final Map<Integer, RectF> crops = new HashMap<>();
    private LabelPrintService.Task task;
    private CropView source;
    private LabelPreviewView output;
    private TextView pageLabel;
    private TextView fitLabel;
    private TextView manualHint;
    private LinearLayout cropButtons;
    private TextView previous;
    private TextView next;
    private TextView print;
    private int page;
    private int pageCount;
    private int cropMode;
    private int rotation;
    private int pageWidth;
    private int pageHeight;
    private int upright = -1;
    private int request;
    private Bitmap preview;
    private RectF suggested;

    static Intent intent(Context context, LabelPrintService.Task task) {
        return new Intent(context, CropActivity.class)
                .setData(Uri.fromParts("pb40-review", task.token, null));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        task = LabelPrintService.pending(uri == null ? "" : uri.getSchemeSpecificPart());
        if (task == null) {
            Toast.makeText(this, "This job is no longer waiting for review.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        cropMode = task.reviewCrop;
        rotation = task.reviewRotation;
        crops.putAll(task.reviewCrops);
        if (state != null) {
            page = state.getInt("page");
            cropMode = state.getInt("cropMode", cropMode);
            rotation = state.getInt("rotation");
            Bundle saved = state.getBundle("crops");
            if (saved != null) {
                for (String key : saved.keySet()) crops.put(Integer.parseInt(key), saved.getParcelable(key));
            }
        }
        setTitle("Review label");
        LinearLayout panel = Ui.screen(this, true);
        Ui.text(panel, "Review label", 26, true);
        Ui.text(panel, task.title, 15, false);
        Ui.space(panel, 10);
        LinearLayout controls = new LinearLayout(this);
        panel.addView(controls);
        LinearLayout cropControl = new LinearLayout(this);
        cropControl.setOrientation(LinearLayout.VERTICAL);
        controls.addView(cropControl, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.text(cropControl, "Crop", 16, true);
        Spinner mode = Ui.choices(cropControl, JobOptions.CROPS, cropMode, "Crop mode");
        LinearLayout rotationControl = new LinearLayout(this);
        rotationControl.setOrientation(LinearLayout.VERTICAL);
        controls.addView(rotationControl, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.text(rotationControl, "Rotation", 16, true);
        Spinner turns = Ui.choices(rotationControl, JobOptions.ROTATIONS, rotation, "Rotation");
        pageLabel = Ui.text(panel, "", 16, true);
        manualHint = Ui.text(panel, "Drag a new box, or drag a corner to adjust it.", 14, false);
        source = new CropView(this, manual(), rectangle -> {
            crops.put(page, rectangle);
            updateOutput();
            saveDraft();
        });
        source.setOnDrag(this::renderLabel);
        panel.addView(source, new LinearLayout.LayoutParams(-1, Ui.dp(panel, 240)));
        LinearLayout pageButtons = new LinearLayout(this);
        panel.addView(pageButtons);
        previous = Ui.button(pageButtons, "Previous", false, () -> load(page - 1));
        next = Ui.button(pageButtons, "Next", false, () -> load(page + 1));
        cropButtons = new LinearLayout(this);
        panel.addView(cropButtons);
        Ui.button(cropButtons, "Use smart bounds", false, () -> changeCrop(suggested));
        Ui.button(cropButtons, "Reset crop", false, () -> changeCrop(LabelRaster.full()));
        Ui.space(panel, 10);
        fitLabel = Ui.text(panel, "Label preview", 17, true);
        Ui.text(panel, String.format(Locale.US, "%.2f × %.2f in · %d × %d dots at %d dpi",
                task.size[0] / (float) LabelRaster.DPI, task.size[1] / (float) LabelRaster.DPI,
                task.size[0], task.size[1], LabelRaster.DPI), 14, false);
        output = new LabelPreviewView(this, task.size);
        panel.addView(output, new LinearLayout.LayoutParams(-1, Ui.dp(panel, 240)));
        print = Ui.button(panel, "Send to PB40", true, () -> {
            if (!LabelPrintService.approve(task, cropMode, activeCrops(), rotation)) {
                Toast.makeText(this, "This job is no longer in the print queue.", Toast.LENGTH_LONG).show();
            }
            finish();
        });
        Ui.button(panel, "Cancel print job", false, () -> new AlertDialog.Builder(this)
                .setMessage("Cancel this print job?")
                .setNegativeButton("Keep job", null)
                .setPositiveButton("Cancel job", (dialog, which) -> {
                    LabelPrintService.cancel(task);
                    finish();
                }).show());
        AdapterView.OnItemSelectedListener changes = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                int selectedMode = mode.getSelectedItemPosition();
                int selectedTurns = turns.getSelectedItemPosition();
                if (selectedMode < 0 || selectedTurns < 0
                        || (selectedMode == cropMode && selectedTurns == rotation)) return;
                cropMode = selectedMode;
                rotation = selectedTurns;
                updateEditor();
                saveDraft();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        mode.setOnItemSelectedListener(changes);
        turns.setOnItemSelectedListener(changes);
        updateEditor();
        load(page);
    }

    private boolean manual() {
        return cropMode == JobOptions.MANUAL;
    }

    private Map<Integer, RectF> activeCrops() {
        return manual() ? crops : Map.of();
    }

    private void saveDraft() {
        LabelPrintService.updateReview(task, cropMode, activeCrops(), rotation);
    }

    private void updateEditor() {
        int visibility = manual() ? View.VISIBLE : View.GONE;
        source.setVisibility(visibility);
        source.setEditable(manual());
        manualHint.setVisibility(visibility);
        cropButtons.setVisibility(visibility);
        if (preview != null) {
            source.update(preview, crop());
            updateOutput();
        }
    }

    private void load(int index) {
        int current = ++request;
        pageLabel.setText("Loading page…");
        previous.setEnabled(false);
        next.setEnabled(false);
        print.setEnabled(false);
        source.update(null, LabelRaster.full());
        output.update(null, LabelRaster.full(), 0);
        preview = null;
        suggested = null;
        render.execute(() -> {
            try (PdfRenderer pdf = LabelRaster.open(task.pdf);
                 PdfRenderer.Page pdfPage = pdf.openPage(index)) {
                int count = pdf.getPageCount();
                Bitmap image = LabelRaster.overview(pdfPage, 1400);
                RectF smart = LabelRaster.smartCrop(image);
                int correction = AutoRotation.textCorrection(pdfPage);
                int width = pdfPage.getWidth();
                int height = pdfPage.getHeight();
                runOnUiThread(() -> {
                    if (isDestroyed() || current != request) {
                        image.recycle();
                        return;
                    }
                    page = index;
                    pageCount = count;
                    preview = image;
                    suggested = smart;
                    upright = correction;
                    pageWidth = width;
                    pageHeight = height;
                    pageLabel.setText("Page " + (page + 1) + " of " + pageCount);
                    source.update(preview, crop());
                    previous.setEnabled(page > 0);
                    next.setEnabled(page + 1 < pageCount);
                    print.setEnabled(true);
                    updateOutput();
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && current == request) {
                        pageLabel.setText("Couldn’t open the queued PDF.");
                    }
                });
            }
        });
    }

    private RectF crop() {
        if (manual()) return crops.getOrDefault(page, task.options.manualBounds);
        return cropMode == JobOptions.SMART ? suggested : LabelRaster.full();
    }

    private void changeCrop(RectF rectangle) {
        if (rectangle == null || preview == null) return;
        crops.put(page, new RectF(rectangle));
        source.update(preview, rectangle);
        updateOutput();
        saveDraft();
    }

    private void updateOutput() {
        if (preview == null) return;
        renderLabel(crop());
    }

    private void renderLabel(RectF bounds) {
        if (preview == null) return;
        int turns = AutoRotation.resolve(rotation, bounds, pageWidth, pageHeight, task.size, upright);
        fitLabel.setText(rotation == JobOptions.AUTO_ROTATE
                ? "Label preview · Auto · " + JobOptions.ROTATIONS[turns] : "Label preview");
        output.update(preview, bounds, turns);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("page", page);
        state.putInt("cropMode", cropMode);
        state.putInt("rotation", rotation);
        Bundle saved = new Bundle();
        crops.forEach((index, rect) -> saved.putParcelable(index.toString(), rect));
        state.putBundle("crops", saved);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        render.shutdownNow();
        super.onDestroy();
    }

    static final class CropView extends View {
        interface Listener { void changed(RectF crop); }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF image = new RectF();
        private boolean editable;
        private final Listener listener;
        private Listener onDrag;
        private Bitmap bitmap;
        private RectF crop = LabelRaster.full();
        private float anchorX;
        private float anchorY;
        private RectF candidate;

        CropView(Context context, boolean editable, Listener listener) {
            super(context);
            this.editable = editable;
            this.listener = listener;
            setContentDescription(editable ? "PDF page with adjustable crop box" : "Original PDF page");
        }

        void setEditable(boolean value) {
            editable = value;
            setContentDescription(editable ? "PDF page with adjustable crop box" : "Original PDF page");
        }

        void setOnDrag(Listener listener) {
            onDrag = listener;
        }

        void update(Bitmap bitmap, RectF crop) {
            this.bitmap = bitmap;
            this.crop = new RectF(crop);
            candidate = null;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(0xffe4efe9);
            if (bitmap == null) return;
            float padding = Ui.dp(this, 10);
            float scale = Math.min((getWidth() - 2 * padding) / bitmap.getWidth(),
                    (getHeight() - 2 * padding) / bitmap.getHeight());
            float width = bitmap.getWidth() * scale;
            float height = bitmap.getHeight() * scale;
            float left = (getWidth() - width) / 2;
            float top = (getHeight() - height) / 2;
            image.set(left, top, left + width, top + height);
            canvas.drawBitmap(bitmap, null, image, paint);
            RectF current = candidate == null ? crop : candidate;
            RectF box = new RectF(left + width * current.left, top + height * current.top,
                    left + width * current.right, top + height * current.bottom);
            int save = canvas.save();
            canvas.clipRect(image);
            canvas.clipOutRect(box);
            canvas.drawColor(0x77002319);
            canvas.restoreToCount(save);
            paint.setColor(Ui.ACCENT);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(this, 2));
            canvas.drawRect(box, paint);
            paint.setStyle(Paint.Style.FILL);
            if (editable) {
                float radius = Ui.dp(this, 5);
                canvas.drawCircle(box.left, box.top, radius, paint);
                canvas.drawCircle(box.right, box.top, radius, paint);
                canvas.drawCircle(box.left, box.bottom, radius, paint);
                canvas.drawCircle(box.right, box.bottom, radius, paint);
            }
            paint.setColor(Color.WHITE);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!editable || bitmap == null || image.isEmpty()) return false;
            float x = clamp((event.getX() - image.left) / image.width());
            float y = clamp((event.getY() - image.top) / image.height());
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    float handle = Ui.dp(this, 22);
                    float nearX = Math.abs(x - crop.left) < Math.abs(x - crop.right) ? crop.left : crop.right;
                    float nearY = Math.abs(y - crop.top) < Math.abs(y - crop.bottom) ? crop.top : crop.bottom;
                    if (Math.hypot((x - nearX) * image.width(), (y - nearY) * image.height()) < handle) {
                        anchorX = nearX == crop.left ? crop.right : crop.left;
                        anchorY = nearY == crop.top ? crop.bottom : crop.top;
                    } else {
                        anchorX = x;
                        anchorY = y;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    candidate = rectangle(x, y);
                    if (onDrag != null && candidate.width() > .02f && candidate.height() > .02f) {
                        onDrag.changed(candidate);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    RectF selection = rectangle(x, y);
                    if (selection.width() > .02f && selection.height() > .02f) {
                        crop = selection;
                        listener.changed(new RectF(crop));
                    }
                    performClick();
                    // Fall through to clear the drag state.
                case MotionEvent.ACTION_CANCEL:
                    candidate = null;
                    if (onDrag != null) onDrag.changed(crop);
                    getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }

        @Override public boolean performClick() {
            super.performClick();
            return true;
        }

        private RectF rectangle(float x, float y) {
            return new RectF(Math.min(anchorX, x), Math.min(anchorY, y),
                    Math.max(anchorX, x), Math.max(anchorY, y));
        }

        private static float clamp(float fraction) {
            return Math.max(0, Math.min(1, fraction));
        }
    }
}
