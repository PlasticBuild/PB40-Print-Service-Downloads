package com.plasticbuild.pb40print;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes;
import android.print.PrintJobId;
import android.print.PrinterCapabilitiesInfo;
import android.print.PrinterId;
import android.print.PrinterInfo;
import android.printservice.PrintJob;
import android.printservice.PrintService;
import android.printservice.PrinterDiscoverySession;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class LabelPrintService extends PrintService {
    private static final String SENDING = "pb40.sending";
    private static final String CONFIRMED = "pb40.confirmed";
    private static final String RETRYABLE = "pb40.retryable";
    private static final String CHANNEL = "label_review";
    private static LabelPrintService connected;
    static Runnable queueListener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private final ExecutorService previews = Executors.newSingleThreadExecutor();
    private final ExecutorService printer = Executors.newSingleThreadExecutor();
    private final Map<PrintJobId, Task> tasks = new HashMap<>();

    // Only the main thread talks to Android's PrintJob objects.
    private final Map<PrintJobId, PrintJob> completing = new HashMap<>();

    static final class Task {
        final PrintJobId id;
        final PrintJob job;
        final String token = UUID.randomUUID().toString();
        final String title;
        final String address;
        final int copies;
        final int[] size;
        final JobOptions options;
        final File pdf;
        final boolean autoOpen;
        volatile ParcelFileDescriptor source;
        volatile Pb40Bluetooth link;
        volatile boolean abandoned;
        volatile boolean delivered;
        boolean waiting;
        int reviewCrop;
        int reviewRotation;
        Map<Integer, RectF> reviewCrops = Map.of();
        Future<?> previewWrite;
        final File preparedPreview;
        int revision;
        int preparedRevision;

        Task(PrintJob job, File pdf, ParcelFileDescriptor source, boolean autoOpen) {
            this.job = job;
            id = job.getId();
            this.pdf = pdf;
            preparedPreview = new File(pdf.getParentFile(), "preview-" + pdf.getName());
            this.source = source;
            this.autoOpen = autoOpen;
            title = job.getInfo().getLabel();
            address = job.getInfo().getPrinterId().getLocalId();
            copies = job.getInfo().getCopies();
            size = LabelRaster.labelSize(job.getInfo().getAttributes());
            options = new JobOptions(job.getInfo());
            reviewCrop = options.crop;
            reviewRotation = options.rotation;
        }

        void check() throws InterruptedException {
            if (abandoned || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        }

        void abandon() {
            abandoned = true;
            if (link != null) link.closeQuietly();
            ParcelFileDescriptor input = source;
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {}
            }
            pdf.delete();
            if (previewWrite != null) previewWrite.cancel(true);
            preparedPreview.delete();
        }
    }

    @Override protected void onConnected() {
        connected = this;
        files.execute(() -> PreviewFiles.prune(this));
        for (PrintJob job : getActivePrintJobs()) onPrintJobQueued(job);
        changed();
    }

    @Override protected void onDisconnected() {
        if (connected == this) connected = null;
        completing.clear();
        for (Task task : new ArrayList<>(tasks.values())) remove(task);
        changed();
    }

    @Override public void onDestroy() {
        onDisconnected();
        files.shutdownNow();
        previews.shutdownNow();
        printer.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onPrintJobQueued(PrintJob job) {
        PrintJobId id = job.getId();
        if (tasks.containsKey(id) || completing.containsKey(id) || terminal(job)) return;
        String tag = job.getTag();
        if (CONFIRMED.equals(tag) || Delivery.confirmed(this, id)) {
            finishConfirmed(job);
            return;
        }
        if (SENDING.equals(tag)) {
            // A lost connection while printing has an unknown outcome. Never replay it automatically.
            job.setTag(RETRYABLE);
            job.fail("Printing was interrupted. Check the label before retrying.");
            return;
        }
        boolean autoOpen = job.isQueued();
        if (!job.isStarted() && !job.start()) return;
        if (!job.setTag("pb40.staging")) {
            job.fail("The Android print queue could not start this job.");
            return;
        }
        ParcelFileDescriptor source = job.getDocument().getData();
        if (source == null) {
            job.fail("Android couldn’t supply the PDF for this print job.");
            return;
        }
        File pdf;
        try {
            pdf = File.createTempFile("label-", ".pdf", getCacheDir());
        } catch (IOException e) {
            try {
                source.close();
            } catch (IOException ignored) {}
            job.fail("Couldn’t open temporary storage for the PDF.");
            return;
        }
        Task task = new Task(job, pdf, source, autoOpen);
        tasks.put(job.getId(), task);
        files.execute(() -> stage(task));
    }

    private static boolean terminal(PrintJob job) {
        return job.isCompleted() || job.isCancelled() || job.isFailed();
    }

    private void finishConfirmed(PrintJob job) {
        if (completing.putIfAbsent(job.getId(), job) == null) completeOnly(job, 0);
    }

    private void completeOnly(PrintJob job, int attempt) {
        PrintJobId id = job.getId();
        if (completing.get(id) != job) return;
        boolean done = terminal(job);
        if (!done && (job.isStarted() || job.start())) {
            job.setTag(CONFIRMED);
            done = job.complete() || terminal(job);
        }
        if (done || attempt >= 5) {
            // Both the receipt and the spooler tag survive this retry window. Rebinding
            // returns here without opening a PDF or establishing another Bluetooth link.
            completing.remove(id);
        } else {
            main.postDelayed(() -> completeOnly(job, attempt + 1), 250L << attempt);
        }
    }

    private void stage(Task task) {
        try (ParcelFileDescriptor.AutoCloseInputStream input =
                     new ParcelFileDescriptor.AutoCloseInputStream(task.source);
             FileOutputStream output = new FileOutputStream(task.pdf)) {
            byte[] buffer = new byte[64 * 1024];
            for (int count; (count = input.read(buffer)) >= 0; ) {
                task.check();
                output.write(buffer, 0, count);
            }
            task.check();
        } catch (IOException | InterruptedException | RuntimeException error) {
            main.post(() -> failed(task, "Couldn’t read the queued PDF."));
            return;
        } finally {
            task.source = null;
        }
        main.post(() -> {
            if (task.abandoned) return;
            if (task.options.review) {
                if (!task.job.block("Open PB40 Print Service to review your label.")) {
                    failed(task, "Android couldn’t hold the label for review.");
                    return;
                }
                task.waiting = true;
                notifyReview(task);
                if (task.options.editAfterQueue) {
                    prepareReview(task, task.reviewCrop, task.reviewCrops, task.reviewRotation);
                    if (task.autoOpen) {
                        try {
                            startActivity(CropActivity.intent(this, task)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (SecurityException ignored) {
                            // Android can require the user to open the review notification.
                        }
                    }
                }
                changed();
            } else {
                send(task, task.options.crop, Map.of(), task.options.rotation);
            }
        });
    }

    private void prepareReview(Task task, int cropMode, Map<Integer, RectF> crops, int rotation) {
        task.reviewCrop = cropMode;
        task.reviewRotation = rotation;
        Map<Integer, RectF> snapshot = new HashMap<>(crops);
        task.reviewCrops = snapshot;
        int revision = ++task.revision;
        if (task.previewWrite != null) task.previewWrite.cancel(true);
        task.previewWrite = previews.submit(() -> {
            File draft = null;
            try {
                task.check();
                draft = File.createTempFile("preview-label-", ".part", getCacheDir());
                PreviewFiles.writeEdited(task.pdf, draft, cropMode,
                        task.options.manualBounds, rotation, task.size, snapshot);
                task.check();
                File replacement = draft;
                main.post(() -> {
                    try {
                        if (task.abandoned || !task.waiting || revision != task.revision) return;
                        Files.move(replacement.toPath(), task.preparedPreview.toPath(),
                                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        task.preparedRevision = revision;
                    } catch (IOException ignored) {
                        // Sending can still regenerate the current draft from the queued PDF.
                    } finally {
                        replacement.delete();
                    }
                });
                draft = null;
            } catch (IOException | InterruptedException | RuntimeException ignored) {
                // The print worker can prepare the current revision if a preview write failed.
            } finally {
                if (draft != null) draft.delete();
            }
        });
    }

    private void send(Task task, int cropMode, Map<Integer, RectF> crops, int rotation) {
        if (!task.job.isStarted() && !task.job.start()) {
            remove(task);
            return;
        }
        if (!task.job.setTag(SENDING)) {
            failed(task, "The Android print queue could not resume this job.");
            return;
        }
        task.waiting = false;
        if (task.previewWrite != null) task.previewWrite.cancel(true);
        File edited = task.preparedRevision == task.revision ? task.preparedPreview : null;
        getSystemService(NotificationManager.class).cancel(task.token, 1);
        changed();
        printer.execute(() -> transmit(task, cropMode, crops, rotation, edited));
    }

    private void transmit(Task task, int cropMode, Map<Integer, RectF> crops, int rotation, File edited) {
        File temporary = null;
        try {
            task.check();
            File input = task.pdf;
            boolean prepared = task.options.preview != null || task.options.editAfterQueue;
            if (task.options.preview != null) {
                PreviewFiles preview = PreviewFiles.existing(this, task.options.preview);
                if (preview == null) throw new IOException("The edited PDF expired. Open More options and choose the PDF again.");
                if (PreviewFiles.count(task.pdf) == PreviewFiles.count(preview.source)) {
                    if (!preview.edited.isFile() || !JobOptions.sizeKey(task.size).equals(task.options.preparedSize)
                            || !PreviewFiles.hash(preview.edited).equals(task.options.editHash)) {
                        preview.apply(preview.source, cropMode, task.options.manualBounds, rotation, task.size);
                    }
                    input = preview.edited;
                } else {
                    // Android has filtered the queued PDF to the selected pages.
                    temporary = File.createTempFile("edited-label-", ".pdf", getCacheDir());
                    PreviewFiles.writeEdited(task.pdf, temporary, cropMode,
                            task.options.manualBounds, rotation, task.size, crops);
                    input = temporary;
                }
            } else if (prepared) {
                if (edited != null && edited.isFile()) {
                    input = edited;
                } else {
                    temporary = File.createTempFile("edited-label-", ".pdf", getCacheDir());
                    PreviewFiles.writeEdited(task.pdf, temporary, cropMode,
                            task.options.manualBounds, rotation, task.size, crops);
                    input = temporary;
                }
            }
            try (PdfRenderer document = LabelRaster.open(input);
                 Pb40Bluetooth link = new Pb40Bluetooth(Pb40Bluetooth.find(this, task.address))) {
                int pages = document.getPageCount();
                if (pages == 0 || task.copies < 1) throw new IOException("The PDF contains no printable pages.");
                task.link = link;
                task.check();
                link.connect();
                for (int copy = 0; copy < task.copies; copy++) {
                    for (int pageIndex = 0; pageIndex < pages; pageIndex++) {
                        task.check();
                        try (PdfRenderer.Page page = document.openPage(pageIndex)) {
                            Bitmap raster;
                            if (prepared) {
                                raster = LabelRaster.prepared(page, task.size);
                            } else {
                                RectF crop = crops.get(pageIndex);
                                if (crop == null) crop = LabelRaster.selectCrop(
                                        page, cropMode, task.options.manualBounds);
                                int turns = LabelRaster.resolveRotation(page, rotation, crop, task.size);
                                // PB40 raster starts at the opposite end of the physical label.
                                raster = LabelRaster.render(page, crop, (turns + 2) % 4,
                                        task.size[0], task.size[1]);
                            }
                            try {
                                task.check();
                                link.print(raster);
                                if (copy == task.copies - 1 && pageIndex == pages - 1) {
                                    task.delivered = true;
                                    Delivery.remember(this, task.id);
                                }
                            } finally {
                                raster.recycle();
                            }
                        }
                        float progress = (copy * (float) pages + pageIndex + 1) / (task.copies * (float) pages);
                        main.post(() -> {
                            if (!task.abandoned) task.job.setProgress(progress);
                        });
                    }
                }
            }
            main.post(() -> delivered(task));
        } catch (IOException e) {
            String detail = e.getMessage();
            main.post(() -> failed(task, detail == null ? "Couldn’t print the label." : detail));
        } catch (RuntimeException | InterruptedException e) {
            main.post(() -> failed(task, "Couldn’t print the label. Check Bluetooth and try again."));
        } finally {
            task.link = null;
            if (temporary != null) temporary.delete();
        }
    }

    private void delivered(Task task) {
        if (task.abandoned) return;
        finishConfirmed(task.job);
        deletePreview(task.options.preview);
        remove(task);
    }

    @Override protected void onRequestCancelPrintJob(PrintJob job) {
        completing.remove(job.getId());
        Task task = tasks.get(job.getId());
        if (task != null) remove(task);
        deletePreview(job.getAdvancedStringOption(JobOptions.PREVIEW));
        job.cancel();
    }

    private void deletePreview(String token) {
        PreviewFiles preview = PreviewFiles.existing(this, token);
        if (preview != null) preview.delete();
    }

    private void failed(Task task, String reason) {
        if (task.abandoned) return;
        // Errors from closing the socket or PDF cannot undo the final printer reply.
        if (task.delivered) {
            delivered(task);
            return;
        }
        // An actual failure remains visible. Android's explicit Restart can retry it.
        task.job.setTag(RETRYABLE);
        task.job.fail(reason);
        remove(task);
    }

    private void remove(Task task) {
        task.abandon();
        tasks.remove(task.id, task);
        getSystemService(NotificationManager.class).cancel(task.token, 1);
        changed();
    }

    private void notifyReview(Task task) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Label reviews", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(this, 0, CropActivity.intent(this, task),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification note = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Review label")
                .setContentText("Open the queued PDF to crop or rotate it.")
                .setSmallIcon(R.drawable.ic_printer)
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build();
        notifications.notify(task.token, 1, note);
    }

    // Main thread only. A package update would stop the service mid-job.
    static boolean hasActiveJobs() {
        return connected != null && (!connected.tasks.isEmpty() || !connected.completing.isEmpty());
    }

    static List<Task> pendingReview() {
        List<Task> pending = new ArrayList<>();
        if (connected != null) {
            for (Task task : connected.tasks.values()) {
                if (task.waiting) pending.add(task);
            }
        }
        return pending;
    }

    static Task pending(String token) {
        for (Task task : pendingReview()) {
            if (task.token.equals(token)) return task;
        }
        return null;
    }

    static void updateReview(Task task, int cropMode, Map<Integer, RectF> crops, int rotation) {
        if (connected != null && pending(task.token) == task && task.options.editAfterQueue) {
            connected.prepareReview(task, cropMode, crops, rotation);
        }
    }

    static boolean approve(Task task, int cropMode, Map<Integer, RectF> crops, int rotation) {
        if (connected == null || pending(task.token) != task) return false;
        connected.send(task, cropMode, new HashMap<>(crops), rotation);
        return true;
    }

    static void cancel(Task task) {
        if (connected != null && pending(task.token) == task) connected.onRequestCancelPrintJob(task.job);
    }

    private static void changed() {
        if (queueListener != null) queueListener.run();
    }

    @Override protected PrinterDiscoverySession onCreatePrinterDiscoverySession() {
        return new PrinterDiscoverySession() {
            private final BroadcastReceiver changes = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    update();
                }
            };
            private boolean registered;

            private void update() {
                List<PrinterInfo> found = new ArrayList<>();
                List<PrinterId> removed = new ArrayList<>();
                for (PrinterInfo old : getPrinters()) removed.add(old.getId());
                for (BluetoothDevice device : Pb40Bluetooth.paired(LabelPrintService.this)) {
                    PrinterId id = generatePrinterId(device.getAddress());
                    found.add(info(id, device.getName()));
                    removed.remove(id);
                }
                if (!removed.isEmpty()) removePrinters(removed);
                if (!found.isEmpty()) addPrinters(found);
            }

            @Override public void onStartPrinterDiscovery(List<PrinterId> priorityList) {
                if (!registered) {
                    IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
                    filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
                    registerReceiver(changes, filter, Context.RECEIVER_EXPORTED);
                    registered = true;
                }
                update();
            }

            @Override public void onStopPrinterDiscovery() {
                if (registered) {
                    unregisterReceiver(changes);
                    registered = false;
                }
            }

            @Override public void onValidatePrinters(List<PrinterId> ids) { update(); }
            @Override public void onStartPrinterStateTracking(PrinterId id) { update(); }
            @Override public void onStopPrinterStateTracking(PrinterId id) {}
            @Override public void onDestroy() { onStopPrinterDiscovery(); }
        };
    }

    private PrinterInfo info(PrinterId id, String name) {
        PrintAttributes.Resolution resolution = new PrintAttributes.Resolution(
                "pb40_203", "203 dpi", LabelRaster.DPI, LabelRaster.DPI);
        PrinterCapabilitiesInfo capabilities = new PrinterCapabilitiesInfo.Builder(id)
                .addMediaSize(new PrintAttributes.MediaSize("4x6", "4 × 6 in label", 4000, 6000), true)
                .addMediaSize(new PrintAttributes.MediaSize("100x150", "100 × 150 mm label", 3937, 5906), false)
                .addMediaSize(new PrintAttributes.MediaSize("4x4", "4 × 4 in label", 4000, 4000), false)
                .addMediaSize(new PrintAttributes.MediaSize("3x2", "3 × 2 in label", 3000, 2000), false)
                .addMediaSize(new PrintAttributes.MediaSize("2x1", "2 × 1 in label", 2000, 1000), false)
                .addMediaSize(new PrintAttributes.MediaSize("source_letter", "Letter PDF → 4 × 6 in", 8500, 11000), false)
                .addMediaSize(new PrintAttributes.MediaSize("source_a4", "A4 PDF → 4 × 6 in", 8268, 11693), false)
                .addResolution(resolution, true)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
                .setDuplexModes(PrintAttributes.DUPLEX_MODE_NONE, PrintAttributes.DUPLEX_MODE_NONE)
                .build();
        return new PrinterInfo.Builder(id, name, PrinterInfo.STATUS_IDLE)
                .setDescription("PeriPage PB40 · Bluetooth")
                .setCapabilities(capabilities)
                .build();
    }
}
