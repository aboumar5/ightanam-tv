package com.aboumarai.naqi;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private TextView status;
    private Button button;
    private CheckBox auto;
    private File flag, model;
    private boolean working;

    private final Shizuku.OnRequestPermissionResultListener asked = (code, result) -> {
        if (result == PackageManager.PERMISSION_GRANTED) start();
        else say("ما أعطيت التطبيق الإذن في Shizuku");
    };

    private final ServiceConnection link = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            new Thread(() -> {
                String error;
                Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                try {
                    data.writeString(getApplicationInfo().sourceDir);
                    data.writeString(getApplicationInfo().nativeLibraryDir);
                    data.writeString(model.getPath());
                    binder.transact(Starter.START, data, reply, 0);
                    error = reply.readString();
                } catch (Exception e) {
                    error = e.toString();
                } finally {
                    data.recycle();
                    reply.recycle();
                }
                String said = error;
                runOnUiThread(() -> started(said));
            }).start();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        flag = new File(getExternalFilesDir(null), "naqi.on");
        model = new File(getExternalFilesDir(null), "model.onnx");

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setPadding(64, 64, 64, 64);
        status = new TextView(this);
        status.setTextSize(20);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, 0, 0, 48);
        button = new Button(this);
        button.setTextSize(22);
        button.setMinimumHeight(180);
        button.setMinimumWidth(520);
        button.setTextColor(Color.WHITE);
        button.setOnClickListener(v -> press());
        auto = new CheckBox(this);
        auto.setTextSize(18);
        auto.setText("تلقائي: يشتغل مع يوتيوب وتيك توك وإنستقرام فقط");
        auto.setPadding(0, 32, 0, 0);
        auto.setChecked(!flag.exists() || "auto".equals(mode()));
        auto.setOnCheckedChangeListener((v, checked) -> {
            if (flag.exists()) save();
            show();
        });
        TextView help = new TextView(this);
        help.setTextSize(15);
        help.setGravity(Gravity.CENTER);
        help.setPadding(0, 48, 0, 0);
        help.setText("وهو شغّال، علِّ الصوت ووطّه من «صوت المنبّه».\nبعد إعادة تشغيل الجهاز: شغّل Shizuku ثم اضغط الزر.");
        page.addView(status);
        page.addView(button, new LinearLayout.LayoutParams(-2, -2));
        page.addView(auto, new LinearLayout.LayoutParams(-2, -2));
        page.addView(help);
        setContentView(page);

        Shizuku.addRequestPermissionResultListener(asked);
        show();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(asked);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!working) show();
    }

    private String mode() {
        try {
            return new String(Files.readAllBytes(flag.toPath())).trim();
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private boolean save() {
        try {
            Files.write(flag.toPath(), (auto.isChecked() ? "auto" : "local").getBytes());
            return true;
        } catch (java.io.IOException e) {
            say("ما قدرت أحفظ الخيار");
            return false;
        }
    }

    private void show() {
        boolean on = flag.exists();
        status.setText(on ? ("auto".equals(mode()) ? "جاهزة، تشتغل لما تفتح التطبيقات" : "إزالة الموسيقى مفعّلة") : "إزالة الموسيقى متوقفة");
        button.setText(on ? "إيقاف" : "تشغيل");
        button.setBackgroundColor(on ? Color.rgb(176, 32, 32) : Color.rgb(8, 37, 185));
        button.setEnabled(true);
    }

    private void say(String text) {
        working = false;
        show();
        status.setText(text);
    }

    private void press() {
        if (flag.exists()) {
            flag.delete();
            show();
            return;
        }
        if (!Shizuku.pingBinder()) {
            say("افتح تطبيق Shizuku وشغّله أول، ثم ارجع واضغط تشغيل");
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
        } else {
            start();
        }
    }

    private void start() {
        working = true;
        button.setEnabled(false);
        status.setText("أشغّل الفلتر…");
        try (InputStream in = getAssets().open("naqi-tv.onnx"); OutputStream out = new FileOutputStream(model)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            Shizuku.bindUserService(new Shizuku.UserServiceArgs(new ComponentName(this, Starter.class))
                    .daemon(false).processNameSuffix("starter").version(3), link);
        } catch (Exception e) {
            say("ما قدرت أشغّل الفلتر: " + e.getMessage());
        }
    }

    private void started(String error) {
        if (error != null && !error.isEmpty()) {
            say(error);
            return;
        }
        if (!save()) return;
        working = false;
        show();
    }
}
