package com.aboumarai.naqi;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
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

import rikka.shizuku.Shizuku;

/** One screen in the «Matla» identity: the round button's sun rises while the filter is on. */
public class MainActivity extends Activity {
    private static final int STOPPED = 0, READY = 1, WORKING = 2, NO_SHIZUKU = 3, FAILED = 4, STARTING = 5;
    private static final String[] ACTIONS = {"تشغيل", "إيقاف", "إيقاف", "فتح Shizuku", "إعادة المحاولة", "…"};

    private File flag, model;
    private boolean dark, working;
    private int state;
    private PowerButton button;
    private TextView title, detail;
    private Switch auto;

    private final Shizuku.OnRequestPermissionResultListener asked = (code, result) -> {
        if (result == PackageManager.PERMISSION_GRANTED) start();
        else fail("ما أعطيت التطبيق الإذن في Shizuku");
    };
    private final Shizuku.OnBinderReceivedListener arrived = () -> {
        if (!working) show(current());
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
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(saved);
        flag = new File(getExternalFilesDir(null), "naqi.on");
        model = new File(getExternalFilesDir(null), "model.onnx");

        int background = color(0xFFF7F6FC, 0xFF121126);
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);

        int width = getResources().getConfiguration().screenWidthDp;
        boolean two = width >= 840;

        LinearLayout page = column();
        page.setBackgroundColor(background);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setPadding(dp(24), 0, dp(24), dp(24));
        page.addView(header(), new LinearLayout.LayoutParams(-1, dp(64)));

        LinearLayout play = column();
        play.setGravity(Gravity.CENTER);
        play.setPadding(0, dp(24), 0, dp(24));
        button = new PowerButton(this);
        button.setOnClickListener(v -> press());
        int size = dp(width >= 600 ? 228 : 204);
        play.addView(button, new LinearLayout.LayoutParams(size, size));
        title = label(24, ink(), true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(24), 0, dp(6));
        detail = label(15, muted(), false);
        detail.setGravity(Gravity.CENTER);
        play.addView(title);
        play.addView(detail);

        LinearLayout options = column();
        options.addView(card(), new LinearLayout.LayoutParams(-1, -2));
        TextView help = label(13, muted(), false);
        help.setText("ⓘ  غيّر مستوى الصوت من صوت المنبّه.\nبعد إعادة تشغيل الجهاز، شغّل Shizuku من جديد.");
        help.setTextDirection(View.TEXT_DIRECTION_RTL);
        help.setLineSpacing(dp(4), 1);
        help.setPadding(dp(4), dp(16), dp(4), 0);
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
        show(current());
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(asked);
        Shizuku.removeBinderReceivedListener(arrived);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!working) show(current());
    }

    private View header() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(getApplicationInfo().icon);
        bar.addView(mark, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout names = column();
        names.setPadding(dp(12), 0, dp(12), 0);
        TextView name = label(22, ink(), true);
        name.setText("إزالة الموسيقى");
        TextView family = label(13, muted(), false);
        family.setText("اغتنم");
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
        shape.setColor(color(0xFFFFFFFF, 0xFF201E39));
        shape.setStroke(dp(1), color(0xFFE7E4F2, 0xFF373451));
        shape.setCornerRadius(dp(20));
        card.setBackground(shape);

        LinearLayout words = column();
        TextView head = label(17, ink(), true);
        head.setText("تشغيل تلقائي");
        TextView sub = label(14, muted(), false);
        sub.setText("مع يوتيوب وتيك توك وإنستقرام");
        words.addView(head);
        words.addView(sub);
        card.addView(words, new LinearLayout.LayoutParams(0, -2, 1));

        auto = new Switch(this);
        auto.setChecked(!flag.exists() || "auto".equals(mode()));
        int[][] states = {{android.R.attr.state_checked}, {}};
        int on = color(0xFF3026AE, 0xFFB9B3FF);
        auto.setThumbTintList(new ColorStateList(states, new int[]{on, 0xFF9A97AC}));
        auto.setTrackTintList(new ColorStateList(states, new int[]{on, 0xFF9A97AC}));
        auto.setOnCheckedChangeListener((v, checked) -> {
            if (flag.exists() && save()) show(current());
        });
        card.addView(auto);
        card.setOnClickListener(v -> auto.toggle());
        return card;
    }

    /** What is true now; a saved "on" means nothing while Shizuku is not running. */
    private int current() {
        if (!flag.exists()) return STOPPED;
        if (!Shizuku.pingBinder()) return NO_SHIZUKU;
        return "auto".equals(mode()) ? READY : WORKING;
    }

    private void show(int now) {
        boolean rise = (now == READY || now == WORKING) && state != now;
        state = now;
        String[][] words = {
                {"متوقفة", "اضغط تشغيل لبدء إزالة الموسيقى"},
                {"جاهزة", "تبدأ إزالة الموسيقى عند فتح أحد التطبيقات المحددة"},
                {"تعمل الآن", "إزالة الموسيقى مفعّلة الآن"},
                {"شغّل Shizuku", "يلزم تشغيل Shizuku لبدء إزالة الموسيقى"},
                {"تعذّر التشغيل", "حدث خطأ أثناء التشغيل، حاول مرة أخرى"},
                {"لحظة", "أشغّل الفلتر…"}};
        title.setText(words[now][0]);
        detail.setText(words[now][1]);
        button.setEnabled(now != STARTING);
        button.show(rise);
    }

    private void fail(String why) {
        working = false;
        show(FAILED);
        detail.setText(why);
    }

    private void press() {
        if (state == READY || state == WORKING) {
            flag.delete();
            show(STOPPED);
            return;
        }
        if (!Shizuku.pingBinder()) {
            if (state == NO_SHIZUKU) {
                Intent shizuku = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (shizuku != null) startActivity(shizuku);
                else fail("ثبّت تطبيق Shizuku من قوقل بلاي أول");
            } else {
                show(NO_SHIZUKU);
            }
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
        } else {
            start();
        }
    }

    private void start() {
        working = true;
        show(STARTING);
        try (InputStream in = getAssets().open("naqi-tv.onnx"); OutputStream out = new FileOutputStream(model)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            Shizuku.bindUserService(new Shizuku.UserServiceArgs(new ComponentName(this, Starter.class))
                    .daemon(false).processNameSuffix("starter").version(5), link);
        } catch (Exception e) {
            fail("ما قدرت أشغّل الفلتر: " + e.getMessage());
        }
    }

    private void started(String error) {
        if (error != null && !error.isEmpty()) {
            fail(error);
            return;
        }
        if (!save()) return;
        working = false;
        show(current());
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
        return color(0xFF211C48, 0xFFFFF8EB);
    }

    private int muted() {
        return color(0xFF68647E, 0xFFBBB7D4);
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

    /** The big round button: a halo, the state's symbol and its action. */
    private class PowerButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float rise = 1;

        PowerButton(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
        }

        void show(boolean animate) {
            setContentDescription(ACTIONS[state]);
            rise = 1;
            if (animate) {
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

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            setAlpha(isPressed() ? 0.85f : 1);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float unit = getWidth() / 204f;                     // the drawing is on a 204 grid
            canvas.scale(unit, unit);
            int[] fills = {
                    color(0xFF3026AE, 0xFF4940C8), color(0xFFEAE7FF, 0xFF34305F), color(0xFFFF674C, 0xFFFF806B),
                    color(0xFFFFF0D4, 0xFF493719), color(0xFFFFE6E8, 0xFF502630), color(0xFF3026AE, 0xFF4940C8)};
            int[] inks = {
                    0xFFFFF8EB, color(0xFF5748BC, 0xFFBCB6FF), 0xFF211747,
                    color(0xFF946000, 0xFFFFD080), color(0xFFBC3545, 0xFFFF8995), 0xFFFFF8EB};
            int fill = fills[state], ink = inks[state];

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
            } else if (state == NO_SHIZUKU) {
                bolt(canvas);
            } else if (state == FAILED) {
                canvas.drawArc(new RectF(82, 58, 122, 98), -40, 290, false, paint);
                canvas.drawLine(118, 54, 118, 68, paint);
                canvas.drawLine(118, 68, 104, 68, paint);
            } else {
                canvas.drawArc(new RectF(80, 58, 124, 102), -55, 290, false, paint);
                canvas.drawLine(102, 52, 102, 76, paint);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(18);
            canvas.drawText(ACTIONS[state], 102, 142, paint);
        }

        private void sun(Canvas canvas, int ink) {
            float y = (state == WORKING ? 76 : 86) + (1 - rise) * 14;
            canvas.save();
            canvas.clipRect(0, 0, 204, 90);                     // behind the pages
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(102, y, 15, paint);
            if (state == WORKING) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3);
                paint.setAlpha((int) (255 * rise));
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float c = (float) Math.cos(a), s = (float) Math.sin(a);
                    canvas.drawLine(102 + 20 * c, y + 20 * s, 102 + 27 * c, y + 27 * s, paint);
                }
            }
            canvas.restore();
            paint.setColor(ink);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4);
            path.reset();
            path.moveTo(70, 94);
            path.quadTo(92, 94, 102, 108);
            path.quadTo(112, 94, 134, 94);
            path.moveTo(76, 107);
            path.quadTo(93, 107, 102, 119);
            path.quadTo(111, 107, 128, 107);
            canvas.drawPath(path, paint);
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
