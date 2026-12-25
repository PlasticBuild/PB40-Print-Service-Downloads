package com.plasticbuild.pb40print;

import static org.junit.Assert.*;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34, manifest=Config.NONE)
public class SetupUpdatesTest {
    private View find(View view, String title) {
        if (view instanceof TextView && title.contentEquals(((TextView)view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int n=0;n<group.getChildCount();n++) {
                View match = find(group.getChildAt(n),title);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test public void setupExposesManualCheckAndRemembersAutomaticChoice() {
        SharedPreferences prefs = RuntimeEnvironment.getApplication().getSharedPreferences("updates",0);
        long lastCheck = System.currentTimeMillis()-60000;
        prefs.edit().putLong("checked",lastCheck).apply();
        for (int launch=0;launch<2;launch++) {
            try (ActivityController<SetupActivity> ctrl=Robolectric.buildActivity(SetupActivity.class)) {
                SetupActivity setup = ctrl.get();
                setup.setTheme(android.R.style.Theme_Material_Light_NoActionBar);
                ctrl.setup();
                View root = setup.getWindow().getDecorView();
                assertNotNull(find(root,"Check for updates"));
                Switch toggle = (Switch)find(root,"Daily GitHub checks");
                assertEquals(launch==0,toggle.isChecked());
                if (launch==0) toggle.performClick();
                assertFalse(prefs.getBoolean("auto",true));
                assertEquals(lastCheck,prefs.getLong("checked",0));
            }
        }
    }
}
