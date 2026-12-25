package com.plasticbuild.pb40print;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.print.PrintJobInfo;
import android.printservice.PrintService;
import android.widget.LinearLayout;
import android.widget.Spinner;

public final class OptionsActivity extends Activity {
    private Spinner crop;
    private Spinner rotation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        PrintJobInfo job = getIntent().getParcelableExtra(PrintService.EXTRA_PRINT_JOB_INFO);
        if (job == null) {
            finish();
            return;
        }
        JobOptions previous = new JobOptions(job);
        LinearLayout panel = Ui.screen(this, true);
        Ui.text(panel, "Crop and rotation", 26, true);
        Ui.space(panel, 8);
        Ui.text(panel, "Tap Print to review the edited label before it is sent to the PB40.", 14, false);
        Ui.space(panel, 12);
        Ui.text(panel, "Crop", 16, true);
        crop = Ui.choices(panel, JobOptions.CROPS,
                state == null ? previous.crop : state.getInt("crop"), "Crop mode");
        Ui.text(panel, "Rotation", 16, true);
        int defaultRotation = job.hasAdvancedOption(JobOptions.ROTATION)
                ? previous.rotation : JobOptions.AUTO_ROTATE;
        rotation = Ui.choices(panel, JobOptions.ROTATIONS,
                state == null ? defaultRotation : state.getInt("rotation"), "Rotation");
        Ui.button(panel, "Apply", true, () -> {
            PrintJobInfo.Builder result = new PrintJobInfo.Builder(job);
            result.putAdvancedOption(JobOptions.CROP, crop.getSelectedItemPosition());
            result.putAdvancedOption(JobOptions.ROTATION, rotation.getSelectedItemPosition());
            result.putAdvancedOption(JobOptions.REVIEW, 1);
            result.putAdvancedOption(JobOptions.EDIT_AFTER_QUEUE, 1);
            result.putAdvancedOption(JobOptions.PREVIEW, (String) null);
            setResult(RESULT_OK, new Intent().putExtra(PrintService.EXTRA_PRINT_JOB_INFO, result.build()));
            finish();
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (crop != null) {
            state.putInt("crop", crop.getSelectedItemPosition());
            state.putInt("rotation", rotation.getSelectedItemPosition());
        }
        super.onSaveInstanceState(state);
    }
}
