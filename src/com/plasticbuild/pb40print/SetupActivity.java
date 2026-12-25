package com.plasticbuild.pb40print;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Switch;

import java.io.IOException;
import java.util.List;

public final class SetupActivity extends Activity {
    private Updates updates;
    private LinearLayout panel;
    private TextView connection;
    private LinearLayout queue;
    private final Runnable refreshQueue = this::showQueue;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("PB40 Print Service");
        updates = new Updates(this);
    }

    @Override protected void onResume() {
        super.onResume();
        LabelPrintService.queueListener = refreshQueue;
        show();
        updates.onResume();
    }

    @Override protected void onDestroy() {
        updates.close();
        super.onDestroy();
    }

    @Override protected void onPause() {
        updates.onPause();
        if (LabelPrintService.queueListener == refreshQueue) LabelPrintService.queueListener = null;
        super.onPause();
    }

    private void show() {
        panel = Ui.screen(this, true);
        Ui.text(panel, "PB40 Print Service", 28, true);
        Ui.space(panel, 8);
        Ui.text(panel, "Print PDFs to your PeriPage PB40 from Android’s printer list.", 16, false);
        Ui.space(panel, 20);
        Ui.text(panel, "Bluetooth printer", 17, true);
        if (Pb40Bluetooth.permitted(this)) {
            List<BluetoothDevice> paired = Pb40Bluetooth.paired(this);
            if (paired.isEmpty()) {
                Ui.text(panel, "Turn on Bluetooth and pair your PB40, then return here.", 14, false);
                Ui.button(panel, "Bluetooth settings", false,
                        () -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
            } else {
                for (BluetoothDevice device : paired) Ui.text(panel, device.getName(), 16, false);
                connection = Ui.text(panel, "", 14, false);
                Ui.button(panel, "Check Bluetooth connection", false, () -> check(paired.get(0)));
            }
        } else {
            Ui.button(panel, "Allow Nearby devices", true,
                    () -> requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, 1));
        }
        Ui.space(panel, 16);
        Ui.text(panel, "Android printing", 17, true);
        Ui.text(panel, "Enable PB40 Print Service, then open a PDF and choose Print.", 14, false);
        Ui.button(panel, "Open printing settings", true,
                () -> startActivity(new Intent(Settings.ACTION_PRINT_SETTINGS)));
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            Ui.text(panel, "Notifications let you jump straight to the queued label preview.", 14, false);
            Ui.button(panel, "Allow review notifications", false,
                    () -> requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 2));
        }
        queue = new LinearLayout(this);
        queue.setOrientation(LinearLayout.VERTICAL);
        panel.addView(queue);
        showQueue();
        Ui.space(panel, 20);
        Ui.text(panel, "Updates", 17, true);
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {}
        Ui.text(panel, "Installed version  " + version, 14, false);
        Switch automatic = new Switch(this);
        automatic.setText("Daily GitHub checks");
        automatic.setTextSize(16);
        automatic.setTextColor(Ui.TEXT);
        automatic.setMinHeight(Ui.dp(panel, 48));
        automatic.setChecked(updates.automatic());
        automatic.setOnCheckedChangeListener((button, enabled) -> updates.setAutomatic(enabled));
        panel.addView(automatic, -1, -2);
        Ui.text(panel, "Check for new versions when you open this screen. You choose whether to download and install.", 14, false);
        Ui.button(panel, "Check for updates", false, updates::check);
    }

    private void showQueue() {
        if (queue == null) return;
        queue.removeAllViews();
        Ui.space(queue, 20);
        Ui.text(queue, "Label review", 17, true);
        List<LabelPrintService.Task> tasks = LabelPrintService.pendingReview();
        if (tasks.isEmpty()) {
            Ui.text(queue, "Queued labels appear here when you choose Manual crop or Review before sending.", 14, false);
        }
        for (LabelPrintService.Task task : tasks) {
            Ui.button(queue, "Review " + task.title, true, () -> startActivity(CropActivity.intent(this, task)));
        }
    }

    private void check(BluetoothDevice device) {
        TextView message = connection;
        message.setText("Connecting to " + device.getName() + "…");
        new Thread(() -> {
            String result;
            try (Pb40Bluetooth link = new Pb40Bluetooth(device)) {
                link.connect();
                result = "Connected to " + device.getName() + ".";
            } catch (IOException | SecurityException e) {
                result = "Connection failed. Turn on the PB40 and disconnect it in PeriPage.";
            }
            String display = result;
            runOnUiThread(() -> message.setText(display));
        }, "PB40 connection check").start();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        show();
    }
}
