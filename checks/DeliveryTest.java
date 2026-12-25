package com.plasticbuild.pb40print;

import static android.print.PrintJobInfo.*;
import static org.junit.Assert.*;

import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.print.PrintJobId;
import android.printservice.PrintDocument;
import android.printservice.PrintJob;
import java.time.Duration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE,
        shadows = {DeliveryTest.QueueJob.class, DeliveryTest.EmptyDocument.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class DeliveryTest {
    @Implements(PrintJob.class)
    public static class QueueJob {
        PrintJobId id;
        int state = STATE_QUEUED;
        String tag;
        int completes, reads, starts, failures, rejectCompletions;

        @Implementation protected PrintJobId getId() { return id; }
        @Implementation protected String getTag() { return tag; }
        @Implementation protected boolean setTag(String value) { tag = value; return true; }
        @Implementation protected boolean isStarted() { return state == STATE_STARTED; }
        @Implementation protected boolean isQueued() { return state == STATE_QUEUED; }
        @Implementation protected boolean isBlocked() { return state == STATE_BLOCKED; }
        @Implementation protected boolean isCompleted() { return state == STATE_COMPLETED; }
        @Implementation protected boolean isFailed() { return state == STATE_FAILED; }
        @Implementation protected boolean isCancelled() { return state == STATE_CANCELED; }
        @Implementation protected String getAdvancedStringOption(String key) { return null; }
        @Implementation protected boolean start() {
            starts++;
            if (!isQueued() && !isBlocked()) return false;
            state = STATE_STARTED;
            return true;
        }
        @Implementation protected boolean complete() {
            completes++;
            if (!isStarted() || completes <= rejectCompletions) return false;
            state = STATE_COMPLETED;
            return true;
        }
        @Implementation protected boolean fail(String message) {
            failures++;
            state = STATE_FAILED;
            return true;
        }
        @Implementation protected boolean cancel() {
            state = STATE_CANCELED;
            return true;
        }
        @Implementation protected PrintDocument getDocument() {
            reads++;
            return Shadow.newInstanceOf(PrintDocument.class);
        }
    }

    // Stop a legitimate new job at the document boundary, before any printer I/O.
    @Implements(PrintDocument.class)
    public static class EmptyDocument {
        @Implementation protected ParcelFileDescriptor getData() { return null; }
    }

    private ServiceController<LabelPrintService> controller;
    private LabelPrintService service;

    @Before public void connect() {
        controller = Robolectric.buildService(LabelPrintService.class).create();
        service = controller.get();
        ReflectionHelpers.setStaticField(LabelPrintService.class, "connected", service);
    }

    @After public void disconnect() {
        controller.destroy();
    }

    private static PrintJobId newId() {
        return ReflectionHelpers.callConstructor(PrintJobId.class);
    }

    private static PrintJobId restored(PrintJobId original) {
        Parcel parcel = Parcel.obtain();
        try {
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return PrintJobId.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private static PrintJob job(PrintJobId id) {
        PrintJob job = Shadow.newInstanceOf(PrintJob.class);
        QueueJob queue = Shadow.extract(job);
        queue.id = id;
        return job;
    }

    private static void advance() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10));
    }

    @Test public void confirmedJobAfterServiceRestartSkipsDocumentAndBluetooth() {
        PrintJobId original = newId();
        Delivery.remember(service, original);
        disconnect();
        connect();
        PrintJob again = job(restored(original));
        QueueJob queue = Shadow.extract(again);
        queue.tag = "pb40.sending";
        service.onPrintJobQueued(again);
        advance();
        assertEquals(STATE_COMPLETED, queue.state);
        assertEquals(1, queue.starts);
        assertEquals(1, queue.completes);
        assertEquals(0, queue.reads);
        assertEquals(0, queue.failures);
    }

    @Test public void failedSpoolerCompletionRetriesOnlyCompletion() {
        PrintJob job = job(newId());
        Delivery.remember(service, job.getId());
        QueueJob queue = Shadow.extract(job);
        queue.state = STATE_BLOCKED;
        queue.rejectCompletions = 1;
        service.onPrintJobQueued(job);
        assertEquals(1, queue.completes);
        assertEquals(STATE_STARTED, queue.state);
        advance();
        assertEquals(2, queue.completes);
        assertEquals(1, queue.starts);
        assertEquals(STATE_COMPLETED, queue.state);
        assertEquals(0, queue.reads);
        assertEquals(0, queue.failures);
    }

    @Test public void cancellationStopsCompletionRetries() {
        PrintJob job = job(newId());
        Delivery.remember(service, job.getId());
        QueueJob queue = Shadow.extract(job);
        queue.rejectCompletions = 1;
        service.onPrintJobQueued(job);
        assertEquals(1, queue.completes);
        service.onRequestCancelPrintJob(job);
        advance();
        assertEquals(STATE_CANCELED, queue.state);
        assertEquals(1, queue.completes);
        assertEquals(0, queue.reads);
    }

    @Test public void differentJobStillReadsItsDocument() {
        PrintJobId printed = newId();
        Delivery.remember(service, printed);
        PrintJob next = job(newId());
        QueueJob queue = Shadow.extract(next);
        assertFalse(Delivery.confirmed(service, next.getId()));
        service.onPrintJobQueued(next);
        assertEquals(1, queue.reads);
        assertEquals(0, queue.completes);
    }

    @Test public void confirmedSpoolerTagWorksWithoutLocalReceipt() {
        PrintJob job = job(newId());
        QueueJob queue = Shadow.extract(job);
        queue.tag = "pb40.confirmed";
        queue.state = STATE_STARTED;
        service.onPrintJobQueued(job);
        advance();
        assertEquals(STATE_COMPLETED, queue.state);
        assertEquals(0, queue.starts);
        assertEquals(0, queue.reads);
    }

    @Test public void explicitRestartOfFailedJobCanFetchDocument() {
        PrintJob job = job(newId());
        QueueJob queue = Shadow.extract(job);
        queue.tag = "pb40.retryable";
        service.onPrintJobQueued(job);
        assertEquals(1, queue.reads);
        assertEquals(0, queue.completes);
    }

    @Test public void interruptedUnconfirmedSendIsNeverSilentlyReplayed() {
        PrintJob job = job(newId());
        QueueJob queue = Shadow.extract(job);
        queue.tag = "pb40.sending";
        service.onPrintJobQueued(job);
        advance();
        assertEquals(1, queue.failures);
        assertEquals(0, queue.completes);
        assertEquals(0, queue.reads);
    }
}
