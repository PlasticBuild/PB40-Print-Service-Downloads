package com.plasticbuild.pb40print;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class Pb40Bluetooth implements Closeable {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private static final ScheduledExecutorService TIMEOUTS = Executors.newSingleThreadScheduledExecutor();
    private final BluetoothSocket socket;

    static boolean permitted(Context context) {
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    static BluetoothAdapter adapter(Context context) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    static List<BluetoothDevice> paired(Context context) {
        List<BluetoothDevice> devices = new ArrayList<>();
        if (!permitted(context)) return devices;
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !adapter.isEnabled()) return devices;
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            String name = device.getName();
            if (name == null) continue;
            String normalized = name.toUpperCase(Locale.ROOT);
            if (normalized.startsWith("PPG_PB40_") && !normalized.endsWith("-LE")) {
                devices.add(device);
            }
        }
        devices.sort(Comparator.comparing(BluetoothDevice::getName, String.CASE_INSENSITIVE_ORDER));
        return devices;
    }

    static BluetoothDevice find(Context context, String address) throws IOException {
        if (!permitted(context)) throw new IOException("Open PB40 Print Service and allow Nearby devices.");
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !adapter.isEnabled()) throw new IOException("Turn on Bluetooth and try again.");
        for (BluetoothDevice device : paired(context)) {
            if (device.getAddress().equals(address)) return device;
        }
        throw new IOException("Pair your PB40 in Bluetooth settings and select it again.");
    }

    Pb40Bluetooth(BluetoothDevice device) throws IOException {
        socket = device.createRfcommSocketToServiceRecord(SPP);
    }

    void connect() throws IOException {
        ScheduledFuture<?> timeout = TIMEOUTS.schedule(this::closeQuietly, 12, TimeUnit.SECONDS);
        try {
            socket.connect();
        } catch (IOException error) {
            throw new IOException("Couldn’t connect. Turn on the PB40 and disconnect it in PeriPage.", error);
        } finally {
            timeout.cancel(false);
        }
    }

    void print(Bitmap bitmap) throws IOException, InterruptedException {
        int rowBytes = (bitmap.getWidth() + 7) / 8;
        byte[] frame = Pb40Protocol.rasterFrame(LabelRaster.packDots(bitmap), rowBytes, bitmap.getHeight());
        ScheduledFuture<?> timeout = TIMEOUTS.schedule(this::closeQuietly, 35, TimeUnit.SECONDS);
        try {
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();
            discardAvailable(input);
            output.write(Pb40Protocol.ENABLE);
            output.write(Pb40Protocol.WAKE);
            for (int offset = 0; offset < frame.length; offset += 1024) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                output.write(frame, offset, Math.min(1024, frame.length - offset));
                Thread.sleep(2);
            }
            output.write(Pb40Protocol.FINISH);
            output.flush();
            awaitPrintResponse(input);
        } finally {
            timeout.cancel(false);
        }
    }

    private static void discardAvailable(InputStream input) throws IOException {
        while (input.available() > 0 && input.read() >= 0) {
            // Remove any earlier reply before sending the next label.
        }
    }

    private static void awaitPrintResponse(InputStream input) throws IOException, InterruptedException {
        StringBuilder response = new StringBuilder();
        long deadline = android.os.SystemClock.elapsedRealtime() + 25000;
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (input.available() == 0) {
                Thread.sleep(35);
                continue;
            }
            int value = input.read();
            if (value < 0) break;
            if (response.length() >= 64) response.delete(0, 32);
            response.append((char) value);
            String reply = response.toString().toUpperCase(Locale.ROOT);
            if (reply.contains("ERROR") || reply.contains("ERR")) {
                throw new IOException("The PB40 reported an error. Check its paper and cover.");
            }
            if (reply.contains("OK") || reply.contains("READY") || reply.contains("END")) return;
        }
        throw new IOException("The PB40 didn’t confirm printing. Check the label before retrying.");
    }

    @Override public void close() throws IOException {
        socket.close();
    }

    void closeQuietly() {
        try {
            close();
        } catch (IOException ignored) {}
    }
}
