package com.aboumarai.ightanam;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Starts the on-TV music filter from inside the app: the filter's files ride in the APK, and adb on this
 * same TV copies them out and runs them. The filter itself then watches the on/off file.
 */
final class NaqiRunner {
    private static final String TAG = "naqi";
    private static final String HOME = "/data/local/tmp/naqi-local";
    private static final String[] FILES = {"helper.jar", "naqi-tv.onnx", "libonnxruntime.so", "libonnxruntime4j_jni.so"};
    private static final String NOT_ALLOWED = "إزالة الموسيقى: وافق على «السماح بتصحيح USB» واختر «دائمًا»";
    private static final String RUNNING = "ps -A -o ARGS | grep '[/] Helper '";

    /** True when the filter was built into this APK (see build.ps1). */
    static boolean included(Context c) {
        try {
            c.getAssets().open("filter-helper.jar").close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static boolean wanted(Context c) {
        return new File(c.getExternalFilesDir(null), "naqi.on").exists();
    }

    /**
     * Makes sure the filter is running, on its own thread.
     *
     * @param mayAsk  the viewer just asked for it: the TV may show its "allow debugging" box, and failures show
     * @param restart stop a running filter first (after an app update)
     * @param tries   how many times to try, 5 s apart (adb is not listening yet right after a restart)
     */
    static void ensure(Context context, boolean mayAsk, boolean restart, int tries, Runnable done) {
        Context c = context.getApplicationContext();
        new Thread(() -> {
            String problem = null;
            synchronized (NaqiRunner.class) {
                for (int i = 0; i < tries; i++) {
                    if (i > 0) pause(5000);
                    problem = start(c, mayAsk, restart);
                    if (problem == null || problem == NOT_ALLOWED) break;
                }
            }
            if (problem != null && mayAsk) {
                String said = problem;
                new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, said, Toast.LENGTH_LONG).show());
            }
            if (done != null) done.run();
        }).start();
    }

    /** Null when the filter is running, otherwise what to tell the viewer. */
    private static String start(Context c, boolean mayAsk, boolean restart) {
        if (!included(c)) return null;
        try (Adb adb = Adb.connect(c, mayAsk)) {
            if (restart) adb.shell("pkill -f '/ Helper [0]'");
            else if (adb.shell(RUNNING).contains("Helper")) return null;
            File from = unpack(c);
            StringBuilder copy = new StringBuilder("mkdir -p " + HOME);
            for (String f : FILES) copy.append(" && cp '").append(new File(from, f)).append("' ").append(HOME);
            adb.shell(copy.toString());
            // 32-bit libraries need the 32-bit app_process on TVs that also have a 64-bit one
            adb.shell("p=app_process; [ -x /system/bin/app_process32 ] && p=app_process32; "
                    + "CLASSPATH=" + HOME + "/helper.jar nohup $p -Djava.library.path=" + HOME
                    + " / Helper 0 " + HOME + "/naqi-tv.onnx > " + HOME + "/local.log 2>&1 &");
            pause(4000);
            if (adb.shell(RUNNING).contains("Helper")) return null;
            Log.w(TAG, "filter stopped: " + adb.shell("tail -c 2000 " + HOME + "/local.log"));
            return "إزالة الموسيقى: ما اشتغل الفلتر على هذي الشاشة";
        } catch (Adb.NotAllowed e) {
            Log.w(TAG, "debugging key not allowed");
            return NOT_ALLOWED;
        } catch (Exception e) {
            Log.w(TAG, "could not start: " + e);
            return "إزالة الموسيقى: فعّل «تصحيح USB» من خيارات المطوّر";
        }
    }

    /** Copies the filter out of the APK to where the adb shell can read it, once per installed version. */
    private static File unpack(Context c) throws Exception {
        File dir = new File(c.getExternalFilesDir(null), "filter");
        File stamp = new File(dir, "stamp");
        String now = String.valueOf(c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime);
        if (stamp.exists() && now.equals(new String(Files.readAllBytes(stamp.toPath())))) return dir;
        Files.createDirectories(dir.toPath());
        for (String f : FILES) {
            try (InputStream in = c.getAssets().open("filter-" + f)) {
                Files.copy(in, new File(dir, f).toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.write(stamp.toPath(), now.getBytes());
        return dir;
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) { }
    }
}
