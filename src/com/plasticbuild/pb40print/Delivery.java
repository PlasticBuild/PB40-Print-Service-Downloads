package com.plasticbuild.pb40print;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Parcel;
import android.print.PrintJobId;
import android.util.Base64;

import java.util.Map;

/** Receipts for the last 128 Android jobs. No PDFs, filenames or printer addresses. */
final class Delivery {
    private static final int LIMIT = 128;

    private static SharedPreferences receipts(Context context) {
        return context.getSharedPreferences("pb40-receipts", Context.MODE_PRIVATE);
    }

    // Use the full Parcelable ID. A title, printer address or hash alone could match a new print.
    private static String key(PrintJobId id) {
        Parcel parcel = Parcel.obtain();
        try {
            id.writeToParcel(parcel, 0);
            return Base64.encodeToString(parcel.marshall(), Base64.NO_WRAP);
        } finally {
            parcel.recycle();
        }
    }

    static boolean confirmed(Context context, PrintJobId id) {
        return receipts(context).contains(key(id));
    }

    /** Called off the main thread immediately after the final page of the last copy is acknowledged. */
    static synchronized void remember(Context context, PrintJobId id) {
        SharedPreferences prefs = receipts(context);
        SharedPreferences.Editor editor = prefs.edit();
        Map<String, ?> saved = prefs.getAll();
        String key = key(id);
        if (saved.size() >= LIMIT && !saved.containsKey(key)) {
            String oldest = null;
            for (String candidate : saved.keySet()) {
                if (oldest == null || (Long) saved.get(candidate) < (Long) saved.get(oldest)) {
                    oldest = candidate;
                }
            }
            if (oldest != null) editor.remove(oldest);
        }
        // Keep the in-process receipt even when storage is full. The service also tags the job.
        if (!editor.putLong(key, System.currentTimeMillis()).commit()) {
            android.util.Log.w("PB40", "Could not persist print receipt");
        }
    }

    private Delivery() {}
}
