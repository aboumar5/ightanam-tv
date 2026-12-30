package com.aboumarai.ightanam;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.nio.file.Files;

/**
 * The «إزالة الموسيقى» icon among the TV's apps: each opening turns the on-TV filter on or off and closes.
 * Writes the same file as the headphone button on the home screen; the filter started over adb watches it.
 */
public class NaqiToggle extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        File flag = new File(getExternalFilesDir(null), "naqi.on");
        String said;
        try {
            if (flag.exists()) {
                Files.delete(flag.toPath());
                said = "إزالة الموسيقى: متوقفة";
            } else {
                Files.write(flag.toPath(), "local".getBytes());
                said = "إزالة الموسيقى: مفعّلة";
                NaqiRunner.ensure(this, true, false, 1, null);
            }
        } catch (java.io.IOException e) {
            said = "إزالة الموسيقى: ما قدرت أحفظ الخيار";
        }
        Toast.makeText(this, said, Toast.LENGTH_LONG).show();
        finish();
    }
}
