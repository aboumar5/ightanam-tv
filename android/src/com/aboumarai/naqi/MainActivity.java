package com.aboumarai.naqi;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * One screen in the «Shareet» identity: the round button's measuring mark lights up while the filter works.
 * What it says is what the filter itself reported in the last seconds (see {@link Status}), not the saved choice.
 */
public class MainActivity extends Activity {
    private static final int STOPPED = 0, READY = 1, WORKING = 2, NO_SHIZUKU = 3, FAILED = 4, STARTING = 5, NO_SOUND = 6, NO_DEV = 7, NO_ADB = 8;
    private static final String[] ACTIONS = {"تشغيل", "إيقاف", "إيقاف", "فتح Shizuku", "إعادة المحاولة", "لحظة", "إعادة المحاولة",
            "فتح الإعدادات", "خيارات المطوّر"};
    /** A report older than this says nothing about now. */
    private static final long FRESH_MS = 4000;
    /** How long the filter may take to answer, and then to put out its first sound. */
    private static final long ANSWER_MS = 10_000, SOUND_MS = 15_000, CONNECT_MS = 40_000;

    /** One line from the filter: how old it is, what it is doing, and what it did to the alarm volume. */
    private static final class Status {
        final long at = SystemClock.elapsedRealtime(), age, played;
        final String stage;
        final boolean failed;
        final int alarm, alarmWas;

        Status(String line) {
            String[] f = line.split(" ");
            age = Long.parseLong(f[0]);
            stage = f[1];
            failed = "1".equals(f[2]);
            played = Long.parseLong(f[3]);
            alarm = Integer.parseInt(f[4]);
            alarmWas = Integer.parseInt(f[5]);
        }

        boolean fresh() {
            return age >= 0 && age + SystemClock.elapsedRealtime() - at <= FRESH_MS;
        }

        boolean filtering() {
            return "filtering".equals(stage);
        }
    }

    private File flag, model;
    private SharedPreferences saved;
    private boolean dark, working, needShizuku;
    private int state = -1;
    private PowerButton button;
    private TextView title, detail, volume, stop;
    private Switch auto;
    private AlertDialog explain;
    private String problem;                               // a failed start, until the next press

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService asking = Executors.newSingleThreadExecutor();
    private IBinder service;
    private Status last;
    private boolean startPending;
    private int attempt;                                  // a start that was stopped meanwhile must not finish
    private long boundAt, startedAt, answeredAt, silentSince, stoppedAt;

    private final Shizuku.OnRequestPermissionResultListener asked = (code, result) -> {
        if (result == PackageManager.PERMISSION_GRANTED) explainThenStart();
        else fail("لم تُعطِ التطبيق الإذن في Shizuku");
    };
    private final Shizuku.OnBinderReceivedListener arrived = this::refresh;

    private final ServiceConnection link = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = binder;
            if (startPending) launch();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            boundAt = 0;
        }
    };

    /** Asks the filter once a second while the screen is open. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            boolean settling = stoppedAt != 0 && SystemClock.elapsedRealtime() - stoppedAt < ANSWER_MS * 2;
            if ((flag.exists() || settling) && !working) connect();
            IBinder to = service;
            if (to == null) {
                refresh();
                handler.postDelayed(this, 1000);
                return;
            }
            asking.execute(() -> {
                Status now = ask(to);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (now != null) last = now;
                    refresh();
                    handler.removeCallbacks(tick);
                    if (watching) handler.postDelayed(tick, 1000);
                });
            });
        }
    };
    private boolean watching;

    @Override
    protected void onCreate(Bundle saved) {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(saved);
        this.saved = getSharedPreferences("shareet", MODE_PRIVATE);
        flag = new File(getExternalFilesDir(null), "naqi.on");
        model = new File(getExternalFilesDir(null), "model.onnx");

        int background = color(0xFFFBFAF5, 0xFF15130A);
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);

        int width = getResources().getConfiguration().screenWidthDp;
        boolean two = width >= 840;

        LinearLayout page = column();
        page.setBackgroundColor(background);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setPadding(dp(24), 0, dp(24), dp(24));
        page.addView(header(), new LinearLayout.LayoutParams(-1, -2));

        LinearLayout play = column();
        play.setGravity(Gravity.CENTER);
        play.setPadding(0, dp(24), 0, dp(24));
        button = new PowerButton(this);
        button.setOnClickListener(v -> press());
        // larger system text gets a larger button, as far as the screen allows
        float grow = 1 + Math.max(0, getResources().getConfiguration().fontScale - 1) * 0.6f;
        int size = dp(Math.round(Math.min((width >= 600 ? 228 : 204) * grow, width - 48)));
        button.setPadding(size / 7, size * 122 / 204, size / 7, 0);
        play.addView(button, new LinearLayout.LayoutParams(size, size));
        title = label(24, ink(), true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(24), 0, dp(6));
        detail = label(15, muted(), false);
        detail.setGravity(Gravity.CENTER);
        play.addView(title);
        play.addView(detail);
        stop = label(16, ink(), true);
        stop.setText("إيقاف");
        stop.setGravity(Gravity.CENTER);
        stop.setMinHeight(dp(48));
        stop.setPadding(dp(24), 0, dp(24), 0);
        stop.setBackground(new RippleDrawable(ColorStateList.valueOf(color(0x22231F00, 0x33FBF7E4)), null, pill()));
        stop.setAccessibilityDelegate(role("android.widget.Button"));
        stop.setOnClickListener(v -> stop());
        play.addView(stop, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout options = column();
        options.addView(card(), new LinearLayout.LayoutParams(-1, -2));
        volume = label(14, ink(), false);
        volume.setTextDirection(View.TEXT_DIRECTION_RTL);
        volume.setLineSpacing(dp(4), 1);
        volume.setPadding(dp(4), dp(16), dp(4), 0);
        options.addView(volume);
        TextView help = label(13, muted(), false);
        help.setText("تحكّم بمستوى الصوت من صوت المنبّه.\nبعد إعادة تشغيل الجهاز، شغّل Shizuku من جديد.");
        help.setTextDirection(View.TEXT_DIRECTION_RTL);
        help.setLineSpacing(dp(4), 1);
        help.setPadding(dp(4), dp(8), dp(4), 0);
        options.addView(help);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(two ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER);
        if (two) {
            body.addView(play, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, -2, 1);
            side.setMarginStart(dp(40));
            body.addView(options, side);
        } else {
            body.addView(play, new LinearLayout.LayoutParams(-1, 0, 1));
            body.addView(options, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(
                width > 600 ? dp(two ? Math.min(960, width - 48) : 480) : -1, 0, 1);
        middle.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(body, middle);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(background);
        scroll.addView(page);
        setContentView(scroll);
        if (!dark) {
            int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(bars, bars);
        }

        Shizuku.addRequestPermissionResultListener(asked);
        Shizuku.addBinderReceivedListener(arrived);
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(asked);
        Shizuku.removeBinderReceivedListener(arrived);
        if (explain != null) explain.dismiss();
        asking.shutdown();
        if (boundAt != 0 && !isChangingConfigurations()) {
            try {
                Shizuku.unbindUserService(args(), link, false);   // the filter itself keeps running
            } catch (RuntimeException e) {
                // Shizuku is gone already
            }
        }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        answeredAt = silentSince = SystemClock.elapsedRealtime();
        watching = true;
        handler.removeCallbacks(tick);
        tick.run();
    }

    @Override
    protected void onPause() {
        watching = false;
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private View header() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(64));
        ImageView mark = new ImageView(this);
        mark.setImageResource(getApplicationInfo().icon);
        bar.addView(mark, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout names = column();
        names.setPadding(dp(12), 0, dp(12), 0);
        TextView name = label(22, ink(), true);
        name.setText("شريط");
        TextView family = label(13, muted(), false);
        family.setText("إزالة الموسيقى");
        names.addView(name);
        names.addView(family);
        bar.addView(names);
        return bar;
    }

    private View card() {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setMinimumHeight(dp(80));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color(0xFFFFFFFF, 0xFF211F10));
        shape.setStroke(dp(1), color(0xFFBDB79A, 0xFF5B5639));
        shape.setCornerRadius(dp(28));
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(color(0x22231F00, 0x33FBF7E4)), shape, null));

        LinearLayout words = column();
        TextView head = label(17, ink(), true);
        head.setText("تشغيل تلقائي");
        TextView sub = label(14, muted(), false);
        sub.setText("مع يوتيوب وتيك توك وإنستقرام");
        words.addView(head);
        words.addView(sub);
        card.addView(words, new LinearLayout.LayoutParams(0, -2, 1));

        auto = new Switch(this);
        // the choice is kept apart from the on/off file, so stopping does not forget it
        if (!saved.contains("auto")) {
            saved.edit().putBoolean("auto", !flag.exists() || "auto".equals(mode())).apply();
        }
        auto.setChecked(saved.getBoolean("auto", true));
        auto.setClickable(false);
        auto.setFocusable(false);
        auto.setBackground(null);
        auto.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int[][] states = {{android.R.attr.state_checked}, {}};
        auto.setThumbTintList(new ColorStateList(states, new int[]{0xFF231F00, color(0xFF6F6B55, 0xFFB8B39A)}));
        auto.setTrackTintList(new ColorStateList(states, new int[]{0xFFE0B400, color(0xFFD9D5C0, 0xFF4A4630)}));
        auto.setOnCheckedChangeListener((v, checked) -> {
            saved.edit().putBoolean("auto", checked).apply();
            silentSince = SystemClock.elapsedRealtime();
            if (flag.exists() && save()) refresh();
        });
        card.addView(auto);
        // one target and one spoken item: the name, what it covers, and on or off
        card.setOnClickListener(v -> auto.toggle());
        card.setContentDescription(head.getText() + "، " + sub.getText());
        head.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sub.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(auto.isChecked());
            }
        });
        return card;
    }

    private GradientDrawable pill() {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xFFFFFFFF);
        shape.setCornerRadius(dp(24));
        return shape;
    }

    private static View.AccessibilityDelegate role(String name) {
        return new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(name);
            }
        };
    }

    // ---- What is true now ----

    private int current() {
        long now = SystemClock.elapsedRealtime();
        if (working) return STARTING;
        if (problem != null) return FAILED;
        boolean shizuku = Shizuku.pingBinder();
        if (shizuku) needShizuku = false;
        if (needShizuku) return missing();
        if (!flag.exists()) return STOPPED;
        if (!shizuku) return missing();
        if (last == null || !last.fresh()) {
            silentSince = now;
            return now - answeredAt > ANSWER_MS ? FAILED : STARTING;
        }
        answeredAt = now;
        if (last.filtering()) {
            silentSince = now;
            return last.played >= 0 && last.played <= FRESH_MS ? WORKING : NO_SOUND;
        }
        if (last.failed) return NO_SOUND;
        if ("auto".equals(mode()) && "idle".equals(last.stage)) {
            silentSince = now;
            return READY;
        }
        return now - silentSince > SOUND_MS ? NO_SOUND : STARTING;
    }

    /** Shizuku is not running: the first thing on this phone that stands in its way. */
    private int missing() {
        if (!on(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)) return NO_DEV;
        if (!on(Settings.Global.ADB_ENABLED)) return NO_ADB;
        return NO_SHIZUKU;
    }

    private boolean on(String setting) {
        return Settings.Global.getInt(getContentResolver(), setting, 0) == 1;
    }

    private void open(String screen) {
        try {
            startActivity(new Intent(screen));
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));   // this phone has no such screen
        }
    }

    private void refresh() {
        if (working && SystemClock.elapsedRealtime() - startedAt > CONNECT_MS) {
            fail("ما رد Shizuku. افتحه وتأكد أنه شغّال، ثم أعد المحاولة");
            return;
        }
        show(current());
    }

    private void show(int now) {
        boolean first = state == -1, changed = state != now;
        boolean rise = (now == READY || now == WORKING) && changed;
        state = now;
        String[][] words = {
                {"متوقفة", "اضغط تشغيل لبدء إزالة الموسيقى"},
                {"بانتظار تطبيق", "تبدأ المعالجة عند فتح يوتيوب أو تيك توك أو إنستقرام" + lastWorked()},
                {"تتم المعالجة", "وصلت إشارة الفلتر، والموسيقى تنشال من الصوت الآن"},
                {"شغّل Shizuku", "وأنت على الواي فاي، في قسم «التصحيح اللاسلكي» اضغط «البدء بالتشغيل»، وأول مرة «الاقتران» قبلها. تجاهل قسم الروت"},
                {"تعذّر التشغيل", problem != null ? problem : "الفلتر متوقف، ويصير هذا بعد إعادة تشغيل الجهاز"},
                {"جارٍ الاتصال", "أنتظر إشارة من الفلتر"},
                {"تعذّر التقاط الصوت", "ما وصل صوت من الفلتر. أعد المحاولة"},
                {"خيارات المطوّر مقفلة", "في «حول الهاتف» ثم «معلومات البرنامج» اضغط «رقم الإصدار» ٧ مرات، وارجع هنا"},
                {"تصحيح USB مقفل", "في خيارات المطوّر شغّل «تصحيح USB» و«التصحيح اللاسلكي»، وارجع هنا"}};
        put(title, words[now][0]);
        put(detail, words[now][1]);
        put(volume, volumeWords());
        button.setEnabled(now != STARTING);
        stop.setVisibility((flag.exists() || working) && now != READY && now != WORKING ? View.VISIBLE : View.INVISIBLE);
        if (changed) {
            button.show(rise);
            if (!first) button.announceForAccessibility(words[now][0] + ". " + words[now][1]);   // once per change
        }
    }

    private static void put(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    /** With auto start this screen is never open while the filter works, so say when it last did. */
    private String lastWorked() {
        if (last == null || last.played < 0) return "";
        long minutes = last.played / 60_000;
        return "\nآخر معالجة مؤكدة قبل " + (minutes < 1 ? "أقل من دقيقة"
                : minutes < 60 ? digits(minutes) + " د" : digits(minutes / 60) + " س");
    }

    private String volumeWords() {
        String plan = "شريط يضبط صوت المنبّه مؤقتًا ويرجّعه بعد الإيقاف.";
        long since = SystemClock.elapsedRealtime() - stoppedAt;
        if (last == null) return stoppedAt != 0 && since > ANSWER_MS ? unsure() : plan;
        if (state == WORKING && last.alarm == -1) {
            AudioManager am = getSystemService(AudioManager.class);
            return "صوت المنبّه الآن " + digits(am.getStreamVolume(AudioManager.STREAM_ALARM)) + " من "
                    + digits(am.getStreamMaxVolume(AudioManager.STREAM_ALARM)) + "، وكان " + digits(last.alarmWas)
                    + ". يرجع بعد الإيقاف.";
        }
        if (state != STOPPED && state != READY) return plan;
        if (last.alarm == 1) return "رجع صوت المنبّه لمستواه السابق (" + digits(last.alarmWas) + ").";
        if (last.alarm == 0) return unsure();
        if (last.alarm == -1) return since > ANSWER_MS ? unsure() : "أرجّع صوت المنبّه لمستواه السابق…";
        return plan;
    }

    private static String unsure() {
        return "ما تأكدت من رجوع صوت المنبّه. راجعه من إعدادات الصوت.";
    }

    private static String digits(long n) {
        StringBuilder b = new StringBuilder();
        for (char c : String.valueOf(n).toCharArray()) b.append(c >= '0' && c <= '9' ? (char) ('٠' + c - '0') : c);
        return b.toString();
    }

    private void fail(String why) {
        working = startPending = false;
        attempt++;
        problem = why;
        show(FAILED);
    }

    // ---- Start and stop ----

    private void press() {
        if (state == READY || state == WORKING) {
            stop();
            return;
        }
        int was = state;
        problem = null;
        if (!Shizuku.pingBinder()) {
            if (was == NO_DEV) {
                open(Settings.ACTION_DEVICE_INFO_SETTINGS);
            } else if (was == NO_ADB) {
                open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            } else if (was == NO_SHIZUKU) {
                Intent shizuku = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (shizuku != null) startActivity(shizuku);
                else fail("ثبّت تطبيق Shizuku من قوقل بلاي");
            } else {
                needShizuku = true;
                show(missing());
            }
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
        } else {
            explainThenStart();
        }
    }

    private void stop() {
        attempt++;
        working = startPending = needShizuku = false;
        problem = null;
        flag.delete();
        if (flag.exists()) {
            fail("ما قدرت أوقف الفلتر، حاول مرة أخرى");
            return;
        }
        stoppedAt = SystemClock.elapsedRealtime();
        refresh();
    }

    /** The alarm volume is about to change: say so before the first start, and whenever it is silent now. */
    private void explainThenStart() {
        AudioManager am = getSystemService(AudioManager.class);
        int now = am.getStreamVolume(AudioManager.STREAM_ALARM), max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        boolean silent = now <= am.getStreamMinVolume(AudioManager.STREAM_ALARM) || am.isStreamMute(AudioManager.STREAM_ALARM);
        if (flag.exists() || (saved.getBoolean("explained", false) && !silent)) {
            start();
            return;
        }
        String level = silent ? "صوت المنبّه عندك الآن مكتوم أو في أقل مستوى، وبيرتفع وقت إزالة الموسيقى."
                : "مستواه الآن " + digits(now) + " من " + digits(max) + "، وممكن يرتفع وقت إزالة الموسيقى.";
        if (explain != null) explain.dismiss();
        explain = new AlertDialog.Builder(this)
                .setTitle("شريط يضبط صوت المنبّه مؤقتًا")
                .setMessage("الصوت بدون موسيقى يطلع من قناة المنبّه. " + level + "\n\nبعد الإيقاف يرجّعه شريط لمستواه السابق.")
                .setPositiveButton("موافق، شغّل", (d, which) -> {
                    saved.edit().putBoolean("explained", true).apply();
                    start();
                })
                .setNegativeButton("إلغاء", null)
                .show();
        explain.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ink());
        explain.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted());
    }

    private Shizuku.UserServiceArgs args() {
        return new Shizuku.UserServiceArgs(new ComponentName(this, Starter.class))
                .daemon(false).processNameSuffix("starter").version(6);
    }

    /** Opens the way to the filter's reports; asks again if nothing came of it. */
    private void connect() {
        long now = SystemClock.elapsedRealtime();
        if (service != null || (boundAt != 0 && now - boundAt < ANSWER_MS)) return;
        try {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return;
            boundAt = now;
            Shizuku.bindUserService(args(), link);
        } catch (RuntimeException e) {
            if (startPending) fail("ما قدرت أشغّل الفلتر: " + e.getMessage());
        }
    }

    private void start() {
        working = startPending = true;
        attempt++;
        problem = null;
        last = null;
        stoppedAt = boundAt = 0;
        startedAt = SystemClock.elapsedRealtime();
        show(STARTING);
        if (service != null && service.pingBinder()) {
            launch();
        } else {
            service = null;
            connect();
        }
    }

    private void launch() {
        startPending = false;
        IBinder to = service;
        int mine = attempt;
        new Thread(() -> {
            String error;
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                try (InputStream in = getAssets().open("naqi-tv.onnx"); OutputStream out = new FileOutputStream(model)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                }
                data.writeString(getApplicationInfo().sourceDir);
                data.writeString(getApplicationInfo().nativeLibraryDir);
                data.writeString(model.getPath());
                to.transact(Starter.START, data, reply, 0);
                error = reply.readString();
            } catch (Exception e) {
                error = "ما قدرت أشغّل الفلتر: " + e.getMessage();
            } finally {
                data.recycle();
                reply.recycle();
            }
            String said = error;
            runOnUiThread(() -> {
                if (mine == attempt) started(said);
            });
        }).start();
    }

    private void started(String error) {
        if (error != null && !error.isEmpty()) {
            fail(error);
            return;
        }
        if (!save()) return;
        working = false;
        answeredAt = silentSince = SystemClock.elapsedRealtime();
        refresh();
    }

    private static Status ask(IBinder to) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            to.transact(Starter.STATUS, data, reply, 0);
            String line = reply.readString();
            return line == null || line.isEmpty() ? null : new Status(line);
        } catch (Exception e) {
            return null;                                  // no answer: the last one grows old by itself
        } finally {
            data.recycle();
            reply.recycle();
        }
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
            fail("ما قدرت أحفظ الخيار");
            return false;
        }
    }

    private int color(int light, int night) {
        return dark ? night : light;
    }

    private int ink() {
        return color(0xFF231F00, 0xFFFBF7E4);
    }

    private int muted() {
        return color(0xFF6A6550, 0xFFB9B49A);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView label(int sp, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setTextSize(sp);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT_BOLD);
        return text;
    }

    /** The big round button: a halo and the state's symbol, with its action as real text that follows the system's size. */
    private class PowerButton extends TextView {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float rise = 1;

        PowerButton(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
            setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            setTextSize(18);
            setTypeface(Typeface.DEFAULT_BOLD);
            setIncludeFontPadding(false);
            setMaxLines(2);
            setAccessibilityDelegate(role("android.widget.Button"));
        }

        void show(boolean animate) {
            setText(ACTIONS[state]);
            setTextColor(inkNow());
            rise = 1;
            if (animate && ValueAnimator.areAnimatorsEnabled()) {      // reduced motion: colour and symbol are enough
                ValueAnimator sun = ValueAnimator.ofFloat(0, 1).setDuration(420);
                sun.setInterpolator(new PathInterpolator(0.4f, 0, 0.2f, 1));
                sun.addUpdateListener(a -> {
                    rise = (float) a.getAnimatedValue();
                    invalidate();
                });
                sun.start();
            }
            invalidate();
        }

        private int inkNow() {
            int deep = 0xFF231F00, calm = color(0xFF4B4730, 0xFFD9D4B8), bad = color(0xFFAA2033, 0xFFFF9696);
            return new int[]{calm, deep, deep, color(0xFF814600, 0xFFFFCA63), bad, calm, bad,
                    color(0xFF814600, 0xFFFFCA63), color(0xFF814600, 0xFFFFCA63)}[state];
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            setAlpha(isPressed() ? 0.85f : 1);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.save();
            float unit = getWidth() / 204f;                     // the drawing is on a 204 grid
            canvas.scale(unit, unit);
            int yellow = 0xFFFFDA19, calm = color(0xFFECE9D8, 0xFF2B2914), bad = color(0xFFFDE7E4, 0xFF4A2420);
            int wait = color(0xFFFFF0CC, 0xFF3D3414);
            int fill = new int[]{calm, yellow, yellow, wait, bad, calm, bad, wait, wait}[state];
            int ink = inkNow();

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(fill);
            paint.setAlpha(26);
            canvas.drawCircle(102, 102, 102, paint);
            paint.setColor(fill);
            canvas.drawCircle(102, 102, 84, paint);

            paint.setColor(ink);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (state == READY || state == WORKING) {
                sun(canvas, ink);
            } else if (state == NO_SHIZUKU || state == NO_DEV || state == NO_ADB) {
                bolt(canvas);
            } else if (state == FAILED || state == NO_SOUND) {
                canvas.drawArc(new RectF(82, 58, 122, 98), -40, 290, false, paint);
                canvas.drawLine(118, 54, 118, 68, paint);
                canvas.drawLine(118, 68, 104, 68, paint);
            } else {
                canvas.drawArc(new RectF(80, 58, 124, 102), -55, 290, false, paint);
                canvas.drawLine(102, 52, 102, 76, paint);
            }

            canvas.restore();
            super.onDraw(canvas);                               // the action's text
        }

        private void sun(Canvas canvas, int ink) {
            Drawable mark = getResources().getDrawable(getResources().getIdentifier("mark_glyph", "drawable", getPackageName()), null).mutate();
            mark.setTint(ink);
            int size = state == WORKING ? 66 : 58;
            float y = (state == WORKING ? 80 : 84) + (1 - rise) * 10;
            mark.setBounds(102 - size / 2, Math.round(y) - size / 2, 102 + size / 2, Math.round(y) + size / 2);
            mark.setAlpha(state == WORKING ? 255 : 200);
            mark.draw(canvas);
            if (state == WORKING) {                              // ticks run out on both sides while it works
                paint.setColor(ink);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3.5f);
                paint.setAlpha((int) (255 * rise));
                for (int i = 0; i < 3; i++) {
                    float t = 62 + i * 18;
                    float len = i == 1 ? 14 : 9;
                    canvas.drawLine(40, t, 40 + len, t, paint);
                    canvas.drawLine(164, t, 164 - len, t, paint);
                }
                paint.setAlpha(255);
            }
        }

        private void bolt(Canvas canvas) {
            paint.setStyle(Paint.Style.FILL);
            path.reset();
            path.moveTo(110, 50);
            path.lineTo(84, 86);
            path.lineTo(100, 86);
            path.lineTo(94, 112);
            path.lineTo(120, 76);
            path.lineTo(104, 76);
            path.close();
            canvas.drawPath(path, paint);
        }
    }
}
