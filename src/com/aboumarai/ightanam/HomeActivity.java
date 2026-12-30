package com.aboumarai.ightanam;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.SimpleDateFormat;
import android.icu.util.ULocale;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

/**
 * A quiet home screen: the time, Hijri date and next prayer on top, and one row of app banners.
 * The row holds the viewer's picks (long-press OK in "all apps" adds or removes one); until they
 * pick, it shows every TV app, {@link #ORDER} first. The grid button lists everything installed.
 */
public class HomeActivity extends Activity {
    /** Apps shown first, in this order (anything else installed follows). */
    private static final List<String> ORDER = Arrays.asList(
            "com.google.android.youtube.tv", "org.jellyfin.androidtv", "com.aboumarai.ightanam");
    /** Launcher entries that are reachable from the gear button instead of a tile. */
    private static final List<String> HIDDEN = Arrays.asList(
            "com.android.tv.settings", "com.android.vending");

    private static final int GOLD = 0xFFFFDB83, INK = 0xFFFFF9EF, MUTED = 0xFFDDE2EF;
    private static final ULocale AR = new ULocale("ar_SA@calendar=gregorian");
    private static final ULocale HIJRI = new ULocale("ar_SA@calendar=islamic-umalqura");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private DotClock clock;
    private TextView textClock;
    /** A look setting changed; rebuild the screen when the settings layer closes. */
    private boolean themeDirty;
    private TextView hijri, greg, next, nextIn, dhikr, dhikrSource;
    private View nextCard;
    /** Which sky is on screen ("sunrise", "day", ...). */
    private String phase;
    private LinearLayout row;
    private float dp;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateTop();
            // Next whole minute.
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;

        phase = Sky.phase(this);
        root = new FrameLayout(this);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackground(Sky.wallpaper(this, phase));

        // Top right: dot-matrix clock, the two dates and a dhikr.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.START);
        clock = new DotClock(this, 10);
        hijri = text(22, GOLD, true);
        greg = text(15, MUTED, false);
        dhikr = text(20, INK, true);
        dhikr.setShadowLayer(px(6), 0, px(1), 0x80000000);
        dhikrSource = text(13, MUTED, false);
        textClock = text(78, INK, true);
        textClock.setTypeface(font("black", true));
        textClock.setTextDirection(View.TEXT_DIRECTION_LTR);
        textClock.setShadowLayer(px(8), 0, px(2), 0x66000000);
        boolean dots = "dots".equals(Theme.get(this, Theme.CLOCK));
        clock.setVisibility(dots ? View.VISIBLE : View.GONE);
        textClock.setVisibility(dots ? View.GONE : View.VISIBLE);
        top.addView(clock);
        top.addView(textClock);
        hijri.setPadding(0, px(14), 0, 0);
        greg.setPadding(0, px(6), 0, 0);
        dhikr.setPadding(0, px(20), 0, 0);
        dhikrSource.setPadding(0, px(6), 0, 0);
        top.addView(hijri);
        top.addView(greg);
        top.addView(dhikr, new LinearLayout.LayoutParams(px(400), -2));
        top.addView(dhikrSource);
        if ("off".equals(Theme.get(this, Theme.DHIKR))) {
            dhikr.setVisibility(View.GONE);
            dhikrSource.setVisibility(View.GONE);
        }

        // Top left, under the buttons: the next prayer.
        LinearLayout prayer = new LinearLayout(this);
        prayer.setOrientation(LinearLayout.HORIZONTAL);
        prayer.setGravity(Gravity.CENTER_VERTICAL);
        prayer.setPadding(px(20), 0, px(20), 0);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView label = text(12, MUTED, false);
        label.setText("الصلاة القادمة");
        next = text(24, INK, true);
        next.setPadding(0, px(4), 0, 0);
        names.addView(label);
        names.addView(next);
        prayer.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        nextIn = text(18, GOLD, true);
        prayer.addView(nextIn);
        nextCard = prayer;
        nextCard.setBackground(tileBg(false, px(18)));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(px(GROUP), px(67), Gravity.TOP | Gravity.END);
        pp.setMargins(0, px(105), px(50), 0);
        pp.setMarginEnd(px(50));
        root.addView(nextCard, pp);
        // Kids mode: time left today.
        kidsPill = text(17, INK, true);
        kidsPill.setBackground(tileBg(false, 999));
        kidsPill.setPadding(px(16), px(6), px(16), px(6));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kp.topMargin = px(14);
        top.addView(kidsPill, kp);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        tp.setMargins(px(55), px(43), px(55), 0);
        tp.setMarginStart(px(55));
        root.addView(top, tp);

        // Opposite corner: system settings, all apps, inputs, kids mode. In kids mode only a lock.
        gearBtn = roundButton(Glyph.GEAR, () -> choices("الإعدادات", new String[]{"مظهر اغتنم", "إعدادات الشاشة"},
                new Runnable[]{this::showTheme, () -> launch(new Intent(android.provider.Settings.ACTION_SETTINGS))}));
        root.addView(gearBtn, corner(0));
        appsBtn = roundButton(Glyph.APPS, this::showAllApps);
        root.addView(appsBtn, corner(1));
        inputsBtn = roundButton(Glyph.INPUT, this::showInputs);
        root.addView(inputsBtn, corner(2));
        // Kids mode and games live inside "all apps" now; these two only keep their handlers.
        kidsBtn = roundButton(Glyph.KIDS, this::showKidsSetup);
        gamesBtn = roundButton(Glyph.GAMES, () -> launch(new Intent(this, GamesActivity.class)));
        // The music filter is one wide status button: a dot, and words that say if it is on.
        naqiDot = text(9, 0xFF06210F, true);
        naqiDot.setGravity(Gravity.CENTER);
        naqiLabel = text(16, INK, true);
        naqiSub = text(13, MUTED, false);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(naqiLabel);
        words.addView(naqiSub);
        LinearLayout statusPill = new LinearLayout(this);
        statusPill.setOrientation(LinearLayout.HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(px(14), 0, px(20), 0);
        statusPill.addView(naqiDot, new LinearLayout.LayoutParams(px(12), px(12)));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, -2);
        wl.setMarginStart(px(10));
        statusPill.addView(words, wl);
        statusPill.setFocusable(true);
        statusPill.setOnClickListener(v -> showNaqi());
        statusPill.setOnFocusChangeListener((v, f) -> {
            v.animate().scaleX(f ? 1.06f : 1).scaleY(f ? 1.06f : 1).setDuration(120);
            paintNaqi(f);
        });
        naqiBtn = statusPill;
        FrameLayout.LayoutParams np2 = new FrameLayout.LayoutParams(px(250), px(48), Gravity.TOP | Gravity.END);
        np2.setMargins(0, px(43), px(50 + 3 * 58), 0);
        np2.setMarginEnd(px(50 + 3 * 58));
        root.addView(naqiBtn, np2);
        paintNaqi(false);
        lockBtn = roundButton(Glyph.LOCK, () -> askPin("وضع الأطفال", "أدخل الرقم السري للخروج", pin -> {
            if (!pin.equals(KidsMode.pin(this))) return false;
            KidsMode.setOn(this, false);
            applyMode();
            loadApps();
            toast("انطفى وضع الأطفال");
            return true;
        }));
        root.addView(lockBtn, corner(0));

        // Bottom: one row of app banners.
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(px(46), px(16), px(46), px(16));
        row.setClipToPadding(false);
        row.setClipChildren(false);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setFillViewport(true);   // centers the row when it fits
        scroll.addView(row, new FrameLayout.LayoutParams(-2, -2));
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        rp.bottomMargin = px(36);
        root.addView(scroll, rp);

        setContentView(root);
        AdhanScheduler.schedule(this);
        FridayScheduler.schedule(this, 5_000);
        readExtras(getIntent());
    }

    /** Set by the kids-mode alarm (show the time's-up screen) or for testing Ramadan mode. */
    private boolean pendingTimeUp;
    private static boolean ramadanTest;

    private void readExtras(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra(KidsMode.EXTRA_TIME_UP, false)) pendingTimeUp = true;
        // Preview Ramadan mode outside Ramadan: am start ... --ez ramadanTest true|false
        if (i.hasExtra("ramadanTest")) ramadanTest = i.getBooleanExtra("ramadanTest", false);
        // Test the time's-up screen without waiting: am start ... --ez kidsTimeUpTest true
        if (i.getBooleanExtra("kidsTimeUpTest", false) && KidsMode.on(this)) {
            KidsMode.useUpToday(this);
            pendingTimeUp = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        KidsMode.endSession(this);   // back from a kids' app: count its time
        if (NaqiRunner.wanted(this)) NaqiRunner.ensure(this, false, false, 1, null);
        applyMode();
        loadApps();
        handler.removeCallbacks(tick);
        tick.run();
        if (pendingTimeUp) {
            pendingTimeUp = false;
            if (KidsMode.timeUp(this)) showTimeUp();
        }
    }

    /** Normal buttons, or only the lock in kids mode. */
    private void applyMode() {
        boolean kids = KidsMode.on(this);
        for (View v : new View[]{gearBtn, appsBtn, inputsBtn}) v.setVisibility(kids ? View.GONE : View.VISIBLE);
        naqiBtn.setVisibility(kids ? View.GONE : View.VISIBLE);
        paintNaqi(naqiBtn.hasFocus());
        lockBtn.setVisibility(kids ? View.VISIBLE : View.GONE);
        if (!kids) closeTimeUp();
        updateTop();   // show or hide the time-left line right away
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    /** Home stays home: Back only closes the app menu or the full-screen layer. */
    @Override
    public void onBackPressed() {
        if (menu != null) closeMenu();
        else if (timeUpLayer == null) hideAllApps();   // the time's-up screen only closes with the PIN
    }

    /** The long-press menu on an app, and the tile it was opened from. */
    private View menu, menuFrom;

    /**
     * Small card over the screen for one app: reopen it fresh, force-stop it (for one that hangs),
     * or add it to / take it off the home row. {@code onToggle} runs after the row changes.
     */
    private void appMenu(ApplicationInfo a, View from, Runnable onToggle) {
        if (menu != null) return;
        PackageManager pm = getPackageManager();
        String label = String.valueOf(pm.getApplicationLabel(a));
        boolean onRow = favorites().contains(a.packageName);

        FrameLayout dim = trap();
        dim.setBackgroundColor(0xB3000000);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(px(28), px(22), px(28), px(22));
        GradientDrawable bg = round(0xF0101828, px(18));
        bg.setStroke(px(1.5f), GOLD);
        card.setBackground(bg);

        TextView title = text(20, GOLD, true);
        title.setText(label);
        title.setGravity(Gravity.CENTER);
        card.addView(title);
        View restart = menuButton("↻  فتح التطبيق من جديد", () -> { closeMenu(); restartApp(a.packageName, label); });
        // Only the system can fully end another app's process: open its App info page,
        // where "Force stop" is one press away.
        View stop = menuButton("■  إيقاف إجباري (من الإعدادات)", () -> {
            closeMenu();
            // A fresh Settings task, or an already-open Settings screen comes back instead.
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", a.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            } catch (Exception ignored) {}
            android.widget.Toast.makeText(this, "اضغط Force stop (إيقاف إجباري) ثم OK، وبعدها افتح التطبيق", android.widget.Toast.LENGTH_LONG).show();
        });
        View toggle = menuButton(onRow ? "✕  إزالة من الشريط" : "★  إضافة للشريط", () -> {
            closeMenu();
            toggleFavorite(a.packageName);
            onToggle.run();
        });
        boolean firstButton = true;
        for (View b : new View[]{restart, stop, toggle}) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(px(300), px(46));
            bp.topMargin = px(firstButton ? 16 : 10);
            card.addView(b, bp);
            firstButton = false;
        }

        dim.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        menu = dim;
        menuFrom = from;
        restart.requestFocus();
    }

    /** A full-screen layer the arrow keys can't leave, so focus never lands on what's underneath. */
    private FrameLayout trap() {
        FrameLayout f = new FrameLayout(this) {
            @Override
            public View focusSearch(View focused, int direction) {
                View next = android.view.FocusFinder.getInstance().findNextFocus(this, focused, direction);
                return next != null ? next : focused;
            }
        };
        f.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        f.setClipChildren(false);
        return f;
    }

    private View menuButton(String label, Runnable onClick) {
        TextView b = text(17, INK, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setBackground(tileBg(false, 999));
        b.setOnFocusChangeListener((v, f) -> {
            v.setBackground(tileBg(f, 999));
            ((TextView) v).setTextColor(f ? GOLD : INK);
            v.animate().scaleX(f ? 1.05f : 1).scaleY(f ? 1.05f : 1).setDuration(120);
        });
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private void closeMenu() {
        if (menu == null) return;
        root.removeView(menu);
        menu = null;
        if (menuFrom != null && menuFrom.isAttachedToWindow()) menuFrom.requestFocus();
    }

    /**
     * Opens the app fresh: its old screens are cleared (dropping a stuck one), and its process is
     * ended too when the system allows it (only for apps not running a service).
     */
    private void restartApp(String pkg, String label) {
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        am.killBackgroundProcesses(pkg);
        android.widget.Toast.makeText(this, "يُعاد تشغيل " + label + "…", android.widget.Toast.LENGTH_SHORT).show();
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return;
        Intent start = i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        // A moment for the old process to go before the new one starts.
        handler.postDelayed(() -> {
            try { startActivity(start); } catch (Exception ignored) {}
        }, 700);
    }

    /** Home pressed while already home: back to the main view. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        closeMenu();
        hideAllApps();
        readExtras(i);
    }

    /**
     * TV apps (with {@code all}, phone-style launcher apps too, plus Settings and Play Store),
     * one entry per package, in {@link #ORDER} then by name.
     */
    private List<ApplicationInfo> queryApps(boolean all) {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> found = new ArrayList<>(pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        int tvCount = found.size();
        if (all) found.addAll(pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        List<ApplicationInfo> apps = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            ApplicationInfo a = found.get(i).activityInfo.applicationInfo;
            if (!all && HIDDEN.contains(a.packageName)) continue;
            // Phone-style entries from the system image are factory demos and setup tools.
            if (i >= tvCount && (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            boolean dup = false;
            for (ApplicationInfo x : apps) if (x.packageName.equals(a.packageName)) dup = true;
            if (!dup) apps.add(a);
        }
        apps.sort((x, y) -> {
            int ix = all ? 0 : ORDER.indexOf(x.packageName), iy = all ? 0 : ORDER.indexOf(y.packageName);
            if (ix < 0) ix = 999;
            if (iy < 0) iy = 999;
            if (ix != iy) return ix - iy;
            return pm.getApplicationLabel(x).toString().compareTo(pm.getApplicationLabel(y).toString());
        });
        return apps;
    }

    /** The apps on the home row, in order: the viewer's picks, or every TV app until they pick. */
    private List<String> favorites() {
        String saved = AdhanScheduler.prefs(this).getString("home_apps", null);
        List<String> out = new ArrayList<>();
        if (saved != null) {
            for (String p : saved.split(",")) if (!p.isEmpty()) out.add(p);
        } else {
            for (ApplicationInfo a : queryApps(false)) out.add(a.packageName);
        }
        return out;
    }

    /** Adds the app to the end of the row, or removes it. Returns true if it's now on the row. */
    private boolean toggleFavorite(String pkg) {
        List<String> fav = favorites();
        boolean add = !fav.remove(pkg);
        if (add) fav.add(pkg);
        AdhanScheduler.prefs(this).edit().putString("home_apps", String.join(",", fav)).apply();
        android.widget.Toast.makeText(this, add ? "أُضيف للشريط" : "انشال من الشريط", android.widget.Toast.LENGTH_SHORT).show();
        return add;
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        View focused = getCurrentFocus();
        Object keep = focused != null ? focused.getTag() : null;
        row.removeAllViews();
        View toFocus = null;
        List<ApplicationInfo> installed = queryApps(true);
        boolean kids = KidsMode.on(this);
        for (String pkg : kids ? KidsMode.apps(this) : favorites()) {
            for (ApplicationInfo a : installed) {
                if (!a.packageName.equals(pkg)) continue;
                View tile = tile(pm, a);
                // Long-press OK: restart the app, or take it off the row (not for kids).
                if (!kids) tile.setOnLongClickListener(v -> { appMenu(a, tile, this::loadApps); return true; });
                // Up from anywhere on the row reaches the corner buttons, however far away they are.
                tile.setNextFocusUpId((kids ? lockBtn : appsBtn).getId());
                row.addView(tile, rowParams());
                if (toFocus == null || pkg.equals(keep)) toFocus = tile;
            }
        }
        if (toFocus != null && allApps == null && timeUpLayer == null && !appsBtn.isFocused()) toFocus.requestFocus();
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(160), px(92));
        lp.setMarginStart(px(10));
        lp.setMarginEnd(px(10));
        return lp;
    }

    private FrameLayout root;
    /** The full-screen layer (all apps or inputs) on top, and the button that opened it. */
    private View allApps, opener;
    private TextView naqiDot, naqiLabel, naqiSub;
    private static final int ON_GREEN = 0xFF46E39A;
    /** Width of the top-left group: three round buttons, their gaps and the music-filter button. */
    private static final int GROUP = 3 * 48 + 2 * 10 + 10 + 250;
    private View gearBtn, appsBtn, inputsBtn, kidsBtn, gamesBtn, naqiBtn, lockBtn;
    private TextView kidsPill;

    /**
     * The TV's physical inputs (HDMI and the like, not the tuner), as tiles that switch to them.
     * A device the TV recognizes over HDMI-CEC (e.g. a game console) shows under its port.
     */
    private void showInputs() {
        if (allApps != null) return;
        android.media.tv.TvInputManager tim = (android.media.tv.TvInputManager) getSystemService(TV_INPUT_SERVICE);
        List<android.media.tv.TvInputInfo> all = tim != null ? tim.getTvInputList() : new ArrayList<>();
        FrameLayout layer = layer("مصادر الإدخال", "اختر الجهاز اللي تبي تحوّل له. المنافذ الموصولة بالذهبي.");

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.HORIZONTAL);
        list.setGravity(Gravity.CENTER);
        list.setClipChildren(false);   // room for the focused tile to grow
        list.setClipToPadding(false);
        list.setPadding(0, px(16), 0, px(16));
        layer.setClipChildren(false);
        View first = null, firstConnected = null;
        for (android.media.tv.TvInputInfo in : all) {
            if (in.getParentId() != null || in.getType() == android.media.tv.TvInputInfo.TYPE_TUNER
                    || in.isPassthroughInput() == false) continue;
            // Only an active signal counts: empty HDMI ports report "standby" on some TVs.
            boolean connected = tim.getInputState(in.getId()) == android.media.tv.TvInputManager.INPUT_STATE_CONNECTED;
            String device = null;
            for (android.media.tv.TvInputInfo child : all) {
                if (in.getId().equals(child.getParentId())) device = String.valueOf(child.loadLabel(this));
            }
            CharSequence custom = in.loadCustomLabel(this);
            String name = String.valueOf(custom != null && custom.length() > 0 ? custom : in.loadLabel(this));
            View t = inputTile(name, device != null ? device : (connected ? "موصول" : "غير موصول"), connected, in.getId());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(168), px(100));
            lp.setMargins(px(10), 0, px(10), 0);
            list.addView(t, lp);
            if (first == null) first = t;
            if (connected && device != null && firstConnected == null) firstConnected = t;
        }
        if (first == null) {
            TextView none = text(16, MUTED, false);
            none.setText("ما لقيت مداخل في هذي الشاشة.");
            list.addView(none);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        layer.addView(list, lp);
        show(layer, inputsBtn, firstConnected != null ? firstConnected : first);
    }

    private View inputTile(String name, String sub, boolean connected, String inputId) {
        int r = px(12);
        FrameLayout box = frame(inputId, r);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setBackground(round(connected ? 0x661C2350 : 0x3311152F, r - px(5)));
        TextView n = text(20, connected ? GOLD : MUTED, true);
        n.setText(name);
        n.setGravity(Gravity.CENTER);
        TextView s = text(15, connected ? INK : MUTED, false);
        s.setText(sub);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, px(6), 0, 0);
        col.addView(n);
        col.addView(s);
        box.addView(col, new FrameLayout.LayoutParams(-1, -1));
        box.setOnClickListener(v -> {
            hideAllApps();
            launch(new Intent(Intent.ACTION_VIEW, android.media.tv.TvContract.buildChannelUriForPassthroughInput(inputId)));
        });
        return box;
    }

    /** Full-screen layer with a title and a hint line. */
    private FrameLayout layer(String titleText, String hintText) {
        FrameLayout layer = trap();
        layer.setBackground(Sky.backdrop(this, phase));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(26, INK, true);
        title.setText(titleText);
        TextView hint = text(16, MUTED, false);
        hint.setText(hintText);
        hint.setPadding(0, px(8), 0, 0);
        head.addView(title);
        head.addView(hint);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tp.setMargins(px(56), px(30), px(56), 0);
        layer.addView(head, tp);
        return layer;
    }

    private void show(FrameLayout layer, View from, View focus) {
        root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        allApps = layer;
        opener = from;
        if (focus != null) focus.requestFocus();
    }

    /** Round icon button for the top corner. */
    private View roundButton(int kind, Runnable onClick) {
        ImageView b = new ImageView(this);
        b.setId(View.generateViewId());   // so the row can point Up at it
        b.setImageDrawable(new Glyph(kind));
        b.setColorFilter(INK);
        b.setPadding(px(13), px(13), px(13), px(13));
        b.setFocusable(true);
        b.setBackground(tileBg(false, 999));
        b.setOnFocusChangeListener((v, f) -> {
            v.setBackground(tileBg(f, 999));
            ((ImageView) v).setColorFilter(f ? GOLD : INK);
            v.animate().scaleX(f ? 1.15f : 1).scaleY(f ? 1.15f : 1).setDuration(120);
        });
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    /** Icons drawn to match each other: a gear, a 3x3 grid of rounded squares (all apps), or an input. */
    private static final class Glyph extends Drawable {
        static final int GEAR = 0, APPS = 1, INPUT = 2, KIDS = 3, LOCK = 4, GAMES = 5, NAQI = 6;
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(int kind) { this.kind = kind; p.setColor(0xFFFFFFFF); }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            float x0 = b.exactCenterX() - s / 2, y0 = b.exactCenterY() - s / 2;
            if (kind == KIDS) {
                // A smiling face.
                float cx = x0 + s / 2, cy = y0 + s / 2;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * 0.1f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawCircle(cx, cy, s * 0.42f, p);
                c.drawArc(cx - s * 0.22f, cy - s * 0.12f, cx + s * 0.22f, cy + s * 0.24f, 20, 140, false, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(cx - s * 0.15f, cy - s * 0.1f, s * 0.065f, p);
                c.drawCircle(cx + s * 0.15f, cy - s * 0.1f, s * 0.065f, p);
            } else if (kind == LOCK) {
                // A padlock.
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * 0.11f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawArc(x0 + s * 0.28f, y0 + s * 0.06f, x0 + s * 0.72f, y0 + s * 0.56f, 180, 180, false, p);
                c.drawLine(x0 + s * 0.28f, y0 + s * 0.31f, x0 + s * 0.28f, y0 + s * 0.44f, p);
                c.drawLine(x0 + s * 0.72f, y0 + s * 0.31f, x0 + s * 0.72f, y0 + s * 0.44f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(x0 + s * 0.16f, y0 + s * 0.42f, x0 + s * 0.84f, y0 + s * 0.94f, s * 0.1f, s * 0.1f, p);
            } else if (kind == NAQI) {
                // Headphones.
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * 0.11f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawArc(x0 + s * 0.12f, y0 + s * 0.12f, x0 + s * 0.88f, y0 + s * 0.92f, 180, 180, false, p);
                p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(x0 + s * 0.07f, y0 + s * 0.5f, x0 + s * 0.31f, y0 + s * 0.88f, s * 0.08f, s * 0.08f, p);
                c.drawRoundRect(x0 + s * 0.69f, y0 + s * 0.5f, x0 + s * 0.93f, y0 + s * 0.88f, s * 0.08f, s * 0.08f, p);
            } else if (kind == GAMES) {
                // A gamepad: rounded body, a plus on one side and two dots on the other.
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * 0.1f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawRoundRect(x0 + s * 0.05f, y0 + s * 0.24f, x0 + s * 0.95f, y0 + s * 0.76f, s * 0.24f, s * 0.24f, p);
                c.drawLine(x0 + s * 0.22f, y0 + s * 0.5f, x0 + s * 0.42f, y0 + s * 0.5f, p);
                c.drawLine(x0 + s * 0.32f, y0 + s * 0.4f, x0 + s * 0.32f, y0 + s * 0.6f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(x0 + s * 0.74f, y0 + s * 0.43f, s * 0.065f, p);
                c.drawCircle(x0 + s * 0.63f, y0 + s * 0.57f, s * 0.065f, p);
            } else if (kind == INPUT) {
                // A screen outline with an arrow coming in from the side.
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s * 0.11f);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                c.drawRoundRect(x0 + s * 0.22f, y0 + s * 0.14f, x0 + s * 0.94f, y0 + s * 0.72f, s * 0.1f, s * 0.1f, p);
                c.drawLine(x0 + s * 0.46f, y0 + s * 0.88f, x0 + s * 0.7f, y0 + s * 0.88f, p);
                float ay = y0 + s * 0.43f;
                c.drawLine(x0 + s * 0.06f, ay, x0 + s * 0.6f, ay, p);
                c.drawLine(x0 + s * 0.6f, ay, x0 + s * 0.46f, ay - s * 0.14f, p);
                c.drawLine(x0 + s * 0.6f, ay, x0 + s * 0.46f, ay + s * 0.14f, p);
            } else if (kind == GEAR) {
                float cx = x0 + s / 2, cy = y0 + s / 2;
                p.setStyle(Paint.Style.FILL);
                // Eight teeth, then the ring over them, then the hole.
                for (int k = 0; k < 8; k++) {
                    c.save();
                    c.rotate(k * 45, cx, cy);
                    c.drawRoundRect(cx - s * 0.1f, y0 + s * 0.02f, cx + s * 0.1f, cy - s * 0.3f, s * 0.04f, s * 0.04f, p);
                    c.restore();
                }
                Path ring = new Path();
                ring.setFillType(Path.FillType.EVEN_ODD);
                ring.addCircle(cx, cy, s * 0.36f, Path.Direction.CW);
                ring.addCircle(cx, cy, s * 0.15f, Path.Direction.CW);
                c.drawPath(ring, p);
            } else {
                float cell = s / 3, sq = cell * 0.62f, r = cell * 0.16f;
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 3; i++) {
                    for (int j = 0; j < 3; j++) {
                        float cx = x0 + cell * (i + 0.5f), cy = y0 + cell * (j + 0.5f);
                        c.drawRoundRect(cx - sq / 2, cy - sq / 2, cx + sq / 2, cy + sq / 2, r, r, p);
                    }
                }
            }
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Position of the i-th round button, from the screen edge inward. */
    private FrameLayout.LayoutParams corner(int i) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(48), px(48), Gravity.TOP | Gravity.END);
        lp.setMargins(0, px(43), px(50 + i * 58), 0);
        lp.setMarginEnd(px(50 + i * 58));
        return lp;
    }

    /**
     * The on-TV music filter is started over adb (see filter/ in the repository), so this button only says
     * whether it is wanted. The word goes in a file that the filter watches.
     */
    private String naqiState() {
        java.io.File flag = new java.io.File(getExternalFilesDir(null), "naqi.on");
        try {
            return flag.exists() ? new String(java.nio.file.Files.readAllBytes(flag.toPath())).trim() : "";
        } catch (java.io.IOException e) {
            return "";
        }
    }

    /** Green with a tick when the filter is wanted on; a hollow circle and "stopped" when off. */
    private void paintNaqi(boolean focused) {
        if (naqiBtn == null || naqiLabel == null) return;
        String now = naqiState();
        boolean on = now.equals("local");
        naqiLabel.setText(on ? "إزالة الموسيقى — مفعّلة" : "إزالة الموسيقى — متوقفة");
        naqiLabel.setTextColor(on ? 0xFFD6FFE9 : MUTED);
        naqiSub.setText(on ? "المعالجة داخل الشاشة" : "");
        naqiSub.setVisibility(on ? View.VISIBLE : View.GONE);
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        if (on) dot.setColor(ON_GREEN); else dot.setStroke(px(2), MUTED);
        naqiDot.setBackground(dot);
        naqiDot.setText(on ? "✓" : "");
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(px(48));
        bg.setColor(Sky.glass(this, phase));
        bg.setStroke(px(focused ? 3 : 1), focused ? GOLD : on ? ON_GREEN : 0x29FFFFFF);
        naqiBtn.setBackground(bg);
    }

    private void showNaqi() {
        java.io.File flag = new java.io.File(getExternalFilesDir(null), "naqi.on");
        try {
            if (naqiState().equals("local")) {
                flag.delete();
                toast("إزالة الموسيقى: متوقفة");
            } else {
                java.nio.file.Files.write(flag.toPath(), "local".getBytes());
                toast("إزالة الموسيقى: مفعّلة");
                NaqiRunner.ensure(this, true, false, 1, null);
            }
        } catch (java.io.IOException e) {
            toast("إزالة الموسيقى: ما قدرت أحفظ الخيار");
        }
        paintNaqi(true);
    }

    /** Full-screen grid of every app on the TV, over the home screen. */
    private void showAllApps() {
        if (allApps != null) return;
        PackageManager pm = getPackageManager();
        FrameLayout layer = layer("كل التطبيقات",
                "ضغطة مطوّلة على زر الوسط: خيارات التطبيق (فتحه من جديد، إيقافه، الشريط)  ·  ★ = في الشريط");

        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(5);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setPadding(0, px(12), 0, px(24));
        View first = null;
        List<String> fav = favorites();
        for (ApplicationInfo a : queryApps(true)) {
            FrameLayout t = tile(pm, a);
            // Star on apps that are on the home row; long-press OK toggles it.
            TextView star = text(13, 0xFF1A1400, true);
            star.setTypeface(Typeface.DEFAULT_BOLD);
            star.setText("★");
            star.setGravity(Gravity.CENTER);
            star.setBackground(round(GOLD, 999));
            star.setVisibility(fav.contains(a.packageName) ? View.VISIBLE : View.GONE);
            FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(px(22), px(22), Gravity.TOP | Gravity.END);
            sl.setMargins(px(5), px(5), px(5), px(5));
            t.addView(star, sl);
            t.setOnLongClickListener(v -> {
                appMenu(a, t, () -> star.setVisibility(favorites().contains(a.packageName) ? View.VISIBLE : View.GONE));
                return true;
            });
            android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
            lp.width = px(148);
            lp.height = px(83);
            lp.setMargins(px(10), px(10), px(10), px(10));
            grid.addView(t, lp);
            if (first == null) first = t;
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setClipChildren(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(grid, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -1);
        sp.setMargins(0, px(90), 0, 0);
        layer.addView(scroll, sp);
        // Games and kids mode, moved here from the home row.
        LinearLayout extras = new LinearLayout(this);
        extras.setOrientation(LinearLayout.HORIZONTAL);
        TextView games = pill("الألعاب", () -> { hideAllApps(); launch(new Intent(this, GamesActivity.class)); });
        TextView kidsP = pill("وضع الأطفال", () -> { hideAllApps(); showKidsSetup(); });
        LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(-2, px(44));
        xp.setMarginStart(px(12));
        extras.addView(games, xp);
        extras.addView(kidsP, xp);
        FrameLayout.LayoutParams ep = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        ep.setMargins(px(56), px(28), px(56), 0);
        ep.setMarginEnd(px(56));
        layer.addView(extras, ep);
        show(layer, appsBtn, first);
    }

    /** A small labelled button, same look as the status button. */
    private TextView pill(String label, Runnable onClick) {
        TextView t = text(17, INK, true);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(22), 0, px(22), 0);
        t.setFocusable(true);
        t.setBackground(tileBg(false, 999));
        t.setOnFocusChangeListener((v, f) -> {
            v.setBackground(tileBg(f, 999));
            v.animate().scaleX(f ? 1.06f : 1).scaleY(f ? 1.06f : 1).setDuration(120);
        });
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private void hideAllApps() {
        if (allApps == null) return;
        root.removeView(allApps);
        allApps = null;
        if (themeDirty) { themeDirty = false; recreate(); return; }
        loadApps();   // picks may have changed
        if (opener != null) opener.requestFocus();
    }

    // ---- The look ----

    /** «مظهر اغتنم»: one row of choices per setting; the home screen rebuilds on the way out. */
    private void showTheme() {
        if (allApps != null) return;
        FrameLayout layer = layer("مظهر اغتنم", "اختر اللي يعجبك، وزر الرجوع يطبقه. يشمل الشاشة الرئيسية وعرض «اغتنم».");
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(px(56), 0, px(56), px(24));
        View first = choiceRow(body, "الأرقام", Theme.DIGITS, new String[]{"ar", "en"}, new String[]{"عربية  ١٢٣", "إنجليزية  123"});
        choiceRow(body, "كتابة الساعة", Theme.CLOCK, new String[]{"dots", "text"}, new String[]{"منقّطة", "خط عريض"});
        choiceRow(body, "الخلفية", Theme.SKY, new String[]{"auto", "sunrise", "day", "sunset", "night"},
                new String[]{"حسب الوقت", "شروق", "نهار", "غروب", "ليل"});
        choiceRow(body, "الزجاج", Theme.GLASS, new String[]{"light", "mid", "dark"}, new String[]{"شفاف", "متوسط", "غامق"});
        choiceRow(body, "الأذكار", Theme.DHIKR, new String[]{"on", "off"}, new String[]{"ظاهرة", "مخفية"});
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -1);
        sp.setMargins(0, px(86), 0, 0);
        layer.setClipChildren(false);
        layer.addView(body, sp);
        show(layer, gearBtn, first);
    }

    /** A label and its chips; returns the chosen chip. */
    private View choiceRow(LinearLayout body, String title, String key, String[] values, String[] names) {
        TextView label = sectionLabel(title);
        label.setPadding(0, px(12), 0, px(5));
        body.addView(label);
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        List<TextView> chips = new ArrayList<>();
        View chosen = null;
        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            TextView chip = pillButton(names[i]);
            chip.setOnClickListener(v -> {
                Theme.set(this, key, value);
                themeDirty = true;
                for (TextView x : chips) paintChip(x, x == v);
            });
            chips.add(chip);
            boolean on = value.equals(Theme.get(this, key));
            paintChip(chip, on);
            if (on) chosen = chip;
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(px(150), px(42));
            cp.setMarginEnd(px(12));
            row.addView(chip, cp);
        }
        body.addView(row);
        return chosen;
    }

    // ---- Kids mode ----

    /**
     * Parent's setup: pick the allowed apps and the daily time, then turn kids mode on.
     * The first time, it asks for a new PIN (twice) before turning on.
     */
    private void showKidsSetup() {
        if (allApps != null) return;
        PackageManager pm = getPackageManager();
        FrameLayout layer = layer("وضع الأطفال",
                "اختر التطبيقات المسموحة ووقت المشاهدة في اليوم، وبعدها شغّل الوضع. الخروج منه بالرقم السري بس.");
        List<String> sel = new ArrayList<>(KidsMode.apps(this));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(px(56), px(8), px(56), px(32));

        body.addView(sectionLabel("التطبيقات المسموحة"));
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(5);
        grid.setClipChildren(false);
        View first = null;
        for (ApplicationInfo a : queryApps(true)) {
            // Not this app, Settings or the Play Store: those would get a child out of kids mode.
            if (a.packageName.equals(getPackageName()) || HIDDEN.contains(a.packageName)) continue;
            FrameLayout t = tile(pm, a);
            TextView check = badge("✓");
            check.setVisibility(sel.contains(a.packageName) ? View.VISIBLE : View.GONE);
            t.addView(check, badgeParams());
            t.setOnClickListener(v -> {
                if (!sel.remove(a.packageName)) sel.add(a.packageName);
                check.setVisibility(sel.contains(a.packageName) ? View.VISIBLE : View.GONE);
            });
            android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
            lp.width = px(148);
            lp.height = px(83);
            lp.setMargins(px(10), px(10), px(10), px(10));
            grid.addView(t, lp);
            if (first == null) first = t;
        }
        body.addView(grid);

        body.addView(sectionLabel("وقت المشاهدة في اليوم"));
        int[] mins = {30, 60, 120, 180, 0};
        String[] names = {"٣٠ دقيقة", "ساعة", "ساعتين", "٣ ساعات", "بدون حد"};
        int[] limit = {KidsMode.limit(this)};
        LinearLayout chips = new LinearLayout(this);
        chips.setClipChildren(false);
        List<TextView> chipViews = new ArrayList<>();
        for (int i = 0; i < mins.length; i++) {
            int m = mins[i];
            TextView c = pillButton(names[i]);
            c.setTag(m);
            c.setOnClickListener(v -> { limit[0] = m; for (TextView x : chipViews) paintChip(x, (int) x.getTag() == limit[0]); });
            chipViews.add(c);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(px(130), px(46));
            cp.setMargins(px(8), 0, px(8), 0);
            chips.addView(c, cp);
        }
        for (TextView x : chipViews) paintChip(x, (int) x.getTag() == limit[0]);
        body.addView(chips);

        LinearLayout actions = new LinearLayout(this);
        actions.setClipChildren(false);
        actions.setPadding(0, px(26), 0, 0);
        TextView start = pillButton("▶  تشغيل وضع الأطفال");
        paintChip(start, true);
        start.setOnFocusChangeListener((v, f) -> {
            v.setBackground(f ? tileBg(true, 999) : round(GOLD, 999));
            ((TextView) v).setTextColor(f ? GOLD : 0xFF1A1400);
            v.animate().scaleX(f ? 1.06f : 1).scaleY(f ? 1.06f : 1).setDuration(120);
        });
        start.setOnClickListener(v -> {
            if (sel.isEmpty()) { toast("اختر تطبيق واحد على الأقل"); return; }
            KidsMode.setApps(this, sel);
            KidsMode.setLimit(this, limit[0]);
            if (KidsMode.pin(this) == null) newPin(this::turnKidsOn); else turnKidsOn();
        });
        actions.addView(start, new LinearLayout.LayoutParams(px(280), px(50)));
        if (KidsMode.pin(this) != null) {
            TextView change = pillButton("تغيير الرقم السري");
            change.setOnClickListener(v -> askPin("تغيير الرقم السري", "أدخل الرقم السري الحالي", pin -> {
                if (!pin.equals(KidsMode.pin(this))) return false;
                newPin(() -> toast("تغيّر الرقم السري"));
                return true;
            }));
            LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(px(220), px(50));
            chp.setMarginStart(px(16));
            actions.addView(change, chp);
        }
        body.addView(actions);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setClipChildren(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -1);
        sp.setMargins(0, px(100), 0, 0);
        layer.addView(scroll, sp);
        show(layer, kidsBtn, first != null ? first : start);
    }

    private void turnKidsOn() {
        KidsMode.setOn(this, true);
        hideAllApps();
        applyMode();
        loadApps();
        toast("اشتغل وضع الأطفال 👶");
    }

    /** Asks for a new 4-digit PIN twice; runs {@code done} once both match. */
    private void newPin(Runnable done) {
        askPin("رقم سري جديد", "اختر ٤ أرقام تعرفها أنت بس، عشان تطفي وضع الأطفال", p1 -> {
            askPin("تأكيد الرقم السري", "أدخل نفس الرقم مرة ثانية", p2 -> {
                if (!p2.equals(p1)) { toast("الرقمين مختلفين، جرّب من جديد"); return true; }
                KidsMode.setPin(this, p1);
                done.run();
                return true;
            });
            return true;
        });
    }

    private interface PinListener {
        /** @return false if the PIN is wrong (the prompt asks again). */
        boolean onPin(String pin);
    }

    /**
     * 4-digit PIN prompt for the remote: Up/Down change the digit, OK moves to the next one and
     * confirms on the last; number keys work too.
     */
    private void askPin(String titleText, String hintText, PinListener l) {
        closeMenu();
        FrameLayout dim = trap();
        dim.setBackgroundColor(0xD9000000);
        LinearLayout card = card();
        TextView title = text(22, GOLD, true);
        title.setText(titleText);
        TextView hint = text(16, MUTED, false);
        hint.setText(hintText);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, px(8), 0, 0);
        card.addView(title);
        card.addView(hint);

        LinearLayout digits = new LinearLayout(this);
        digits.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);   // digits read left to right
        digits.setClipChildren(false);
        digits.setClipToPadding(false);
        digits.setPadding(0, px(20), 0, px(6));
        int[] val = new int[4];
        TextView[] boxes = new TextView[4];
        for (int i = 0; i < 4; i++) {
            int idx = i;
            TextView d = text(32, INK, true);
            d.setText("٠");
            d.setGravity(Gravity.CENTER);
            d.setFocusable(true);
            d.setBackground(tileBg(false, px(12)));
            d.setOnFocusChangeListener((v, f) -> {
                v.setBackground(tileBg(f, px(12)));
                v.animate().scaleX(f ? 1.12f : 1).scaleY(f ? 1.12f : 1).setDuration(100);
            });
            d.setOnKeyListener((v, code, e) -> {
                int digit = code >= android.view.KeyEvent.KEYCODE_0 && code <= android.view.KeyEvent.KEYCODE_9
                        ? code - android.view.KeyEvent.KEYCODE_0 : -1;
                boolean ok = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER;
                boolean up = code == android.view.KeyEvent.KEYCODE_DPAD_UP, down = code == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
                if (!(ok || up || down || digit >= 0)) return false;
                if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
                if (up) val[idx] = (val[idx] + 1) % 10;
                if (down) val[idx] = (val[idx] + 9) % 10;
                if (digit >= 0) val[idx] = digit;
                boxes[idx].setText(toAr(String.valueOf(val[idx])));
                if (ok || digit >= 0) {
                    if (idx < 3) { boxes[idx + 1].requestFocus(); return true; }
                    String pin = "" + val[0] + val[1] + val[2] + val[3];
                    closeMenu();
                    if (!l.onPin(pin)) {
                        toast("الرقم غلط");
                        askPin(titleText, hintText, l);
                    }
                }
                return true;
            });
            boxes[i] = d;
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(px(60), px(72));
            bp.setMargins(px(8), 0, px(8), 0);
            digits.addView(d, bp);
        }
        card.addView(digits);
        TextView keys = text(14, MUTED, false);
        keys.setText("↑ ↓ لتغيير الرقم  ·  زر الوسط للتالي");
        keys.setPadding(0, px(10), 0, 0);
        card.addView(keys);

        dim.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        menu = dim;
        menuFrom = getCurrentFocus();
        boxes[0].requestFocus();
    }

    private View timeUpLayer;

    /** Over everything once the day's time is used up; only the parent's PIN gets past it. */
    private void showTimeUp() {
        if (timeUpLayer != null) return;
        hideAllApps();
        FrameLayout layer = trap();
        layer.setBackground(Sky.backdrop(this, phase));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setClipChildren(false);
        TextView moon = text(64, GOLD, false);
        moon.setTypeface(Typeface.DEFAULT);
        moon.setText("🌙");
        TextView title = text(34, INK, true);
        title.setText("خلص وقت المشاهدة لليوم");
        title.setPadding(0, px(14), 0, 0);
        TextView sub = text(19, MUTED, false);
        sub.setText("نكمل بكرة إن شاء الله 🌟");
        sub.setPadding(0, px(10), 0, px(30));
        TextView parent = pillButton("للوالدين: الرقم السري");
        parent.setOnClickListener(v -> askPin("للوالدين", "أدخل الرقم السري", pin -> {
            if (!pin.equals(KidsMode.pin(this))) return false;
            choices("وش تبي تسوي؟", new String[]{"＋  ٣٠ دقيقة زيادة", "إيقاف وضع الأطفال"}, new Runnable[]{
                    () -> { KidsMode.addMinutes(this, 30); closeTimeUp(); updateTop(); toast("انضافت ٣٠ دقيقة"); },
                    () -> { KidsMode.setOn(this, false); applyMode(); loadApps(); updateTop(); toast("انطفى وضع الأطفال"); }});
            return true;
        }));
        for (TextView t : new TextView[]{moon, title, sub}) {
            t.setGravity(Gravity.CENTER);
            col.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        col.addView(parent, new LinearLayout.LayoutParams(px(280), px(50)));
        layer.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        timeUpLayer = layer;
        parent.requestFocus();
    }

    private void closeTimeUp() {
        if (timeUpLayer == null) return;
        root.removeView(timeUpLayer);
        timeUpLayer = null;
        if (row.getChildCount() > 0) row.getChildAt(0).requestFocus();
    }

    /** A small card of choices over the screen; Back closes it. */
    private void choices(String titleText, String[] labels, Runnable[] actions) {
        closeMenu();
        FrameLayout dim = trap();
        dim.setBackgroundColor(0xB3000000);
        LinearLayout card = card();
        TextView title = text(20, GOLD, true);
        title.setText(titleText);
        card.addView(title);
        View firstBtn = null;
        for (int i = 0; i < labels.length; i++) {
            Runnable r = actions[i];
            View b = menuButton(labels[i], () -> { closeMenu(); r.run(); });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(px(300), px(46));
            bp.topMargin = px(i == 0 ? 16 : 10);
            card.addView(b, bp);
            if (firstBtn == null) firstBtn = b;
        }
        dim.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        menu = dim;
        menuFrom = getCurrentFocus();
        if (firstBtn != null) firstBtn.requestFocus();
    }

    /** The dark, gold-edged card used by the small menus. */
    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(px(30), px(24), px(30), px(24));
        GradientDrawable bg = round(0xF0101828, px(18));
        bg.setStroke(px(1.5f), GOLD);
        card.setBackground(bg);
        return card;
    }

    private TextView sectionLabel(String s) {
        TextView t = text(18, GOLD, true);
        t.setText(s);
        t.setPadding(0, px(18), 0, px(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView pillButton(String label) {
        TextView b = (TextView) menuButton(label, () -> {});
        b.setOnClickListener(null);
        return b;
    }

    /** Selected chips are filled gold; others outlined (focus still shows the gold ring). */
    private void paintChip(TextView c, boolean selected) {
        c.setTag(R_SELECTED, selected);
        c.setBackground(selected ? round(GOLD, 999) : tileBg(c.isFocused(), 999));
        c.setTextColor(selected ? 0xFF1A1400 : (c.isFocused() ? GOLD : INK));
        c.setOnFocusChangeListener((v, f) -> {
            boolean s = Boolean.TRUE.equals(v.getTag(R_SELECTED));
            v.setBackground(s && !f ? round(GOLD, 999) : tileBg(f, 999));
            ((TextView) v).setTextColor(s && !f ? 0xFF1A1400 : (f ? GOLD : INK));
            v.animate().scaleX(f ? 1.06f : 1).scaleY(f ? 1.06f : 1).setDuration(120);
        });
    }

    /** View tag key for a chip's selected state (any id unique within this app works). */
    private static final int R_SELECTED = 0x7f0f0001;

    private TextView badge(String s) {
        TextView b = text(13, 0xFF1A1400, true);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(GOLD, 999));
        return b;
    }

    private FrameLayout.LayoutParams badgeParams() {
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(px(22), px(22), Gravity.TOP | Gravity.END);
        sl.setMargins(px(5), px(5), px(5), px(5));
        return sl;
    }

    /** Focusable rounded frame that grows and turns gold when focused. */
    private FrameLayout frame(Object tag, int r) {
        FrameLayout box = new FrameLayout(this);
        box.setTag(tag);
        box.setFocusable(true);
        box.setPadding(px(5), px(5), px(5), px(5));
        box.setBackground(tileGlass(false, r));
        box.setClipToOutline(true);
        box.setOnFocusChangeListener((v, f) -> {
            v.setBackground(tileGlass(f, r));
            v.animate().scaleX(f ? 1.1f : 1).scaleY(f ? 1.1f : 1).translationY(f ? -px(8) : 0)
                    .translationZ(f ? px(8) : 0).setDuration(160);
            ViewGroup row = (ViewGroup) v.getParent();
            if (row == null) return;
            for (int i = 0; i < row.getChildCount(); i++) {
                View o = row.getChildAt(i);
                o.setAlpha(!f || o == v ? 1f : 0.85f);
            }
        });
        return box;
    }

    private FrameLayout tile(PackageManager pm, ApplicationInfo a) {
        int r = px(18);
        FrameLayout box = frame(a.packageName, r);

        Drawable banner = pm.getApplicationBanner(a);
        if (banner != null) {
            ImageView img = new ImageView(this);
            img.setImageDrawable(banner);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setClipToOutline(true);
            img.setBackground(round(0xFF1A2050, r - px(5)));
            box.addView(img, new FrameLayout.LayoutParams(-1, -1));
        } else {
            // No banner: icon over the app's name.
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(pm.getApplicationIcon(a));
            col.addView(icon, new LinearLayout.LayoutParams(px(44), px(44)));
            TextView name = text(15, INK, true);
            name.setText(pm.getApplicationLabel(a));
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(px(8), px(4), px(8), 0);
            col.addView(name, new LinearLayout.LayoutParams(-1, -2));
            box.addView(col, new FrameLayout.LayoutParams(-1, -1));
        }

        box.setOnClickListener(v -> openApp(a.packageName));
        return box;
    }

    /** Opens an app from a tile; in kids mode, starts counting its time (or shows time's up). */
    private void openApp(String pkg) {
        if (KidsMode.on(this)) {
            if (KidsMode.timeUp(this)) { showTimeUp(); return; }
            KidsMode.startSession(this);
        }
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        launch(i);
    }

    private void launch(Intent i) {
        if (i == null) return;
        // Same flags as the stock launchers: reuse the app's task but reset it to its start screen if stale.
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)); } catch (Exception ignored) {}
    }

    private void updateTop() {
        Date now = new Date();
        if (!Sky.phase(this).equals(phase)) repaintSky();
        String time = Theme.num(this, new SimpleDateFormat("h:mm", AR).format(now));
        clock.set(time);
        textClock.setText(time);
        String[] d = Sky.dhikr();
        android.text.SpannableString words = new android.text.SpannableString(d[0] + d[1]);
        words.setSpan(new android.text.style.ForegroundColorSpan(0xFFFFC078), d[0].length(), words.length(), 0);
        dhikr.setText(words);
        dhikrSource.setText(d[2]);
        hijri.setText(Theme.num(this, new SimpleDateFormat("EEEE، d MMMM y", HIJRI).format(now) + " هـ"));
        greg.setText(Theme.num(this, new SimpleDateFormat("d MMMM y", AR).format(now) + " م"));

        // Kids mode: time left today.
        if (KidsMode.on(this)) {
            long left = KidsMode.remaining(this);
            kidsPill.setText(left == Long.MAX_VALUE ? "👶  وضع الأطفال"
                    : left <= 0 ? "👶  انتهى وقت المشاهدة لليوم"
                    : "👶  باقي على وقت المشاهدة " + Theme.num(this, duration(left)));
            kidsPill.setVisibility(View.VISIBLE);
        } else {
            kidsPill.setVisibility(View.GONE);
        }

        long[] at = new long[1];
        if (isRamadan()) {
            // Between Fajr and Maghrib: count down to iftar; otherwise to the end of suhoor (Fajr).
            long[] maghrib = new long[1], fajr = new long[1];
            if (nextPrayer(maghrib, "maghrib") != null && nextPrayer(fajr, "fajr") != null) {
                boolean iftar = maghrib[0] < fajr[0];
                next.setText(iftar ? "الإفطار" : "الإمساك");
                nextIn.setText("بعد " + Theme.num(this, duration((iftar ? maghrib[0] : fajr[0]) - now.getTime())));
                nextCard.setVisibility(View.VISIBLE);
                return;
            }
        }
        String key = nextPrayer(at, null);
        if (key == null) { nextCard.setVisibility(View.GONE); return; }
        next.setText(AdhanService.nameOf(key));
        nextIn.setText("بعد " + Theme.num(this, duration(at[0] - now.getTime())));
        nextCard.setVisibility(View.VISIBLE);
    }

    /** The sky moved on (say from day to sunset): new wallpaper and glass. */
    private void repaintSky() {
        phase = Sky.phase(this);
        root.setBackground(Sky.wallpaper(this, phase));
        for (View v : new View[]{gearBtn, appsBtn, inputsBtn, lockBtn}) v.setBackground(tileBg(v.isFocused(), 999));
        nextCard.setBackground(tileBg(false, px(18)));
        kidsPill.setBackground(tileBg(false, 999));
        paintNaqi(naqiBtn.hasFocus());
        if (allApps == null) loadApps();
    }

    /** "٢ س ١٥ د" style, rounded up to the minute. */
    private static String duration(long ms) {
        long mins = Math.max(0, (ms + 59_999) / 60_000);
        return mins >= 60 ? (mins / 60) + " س " + (mins % 60) + " د" : mins + " د";
    }

    /** Ramadan by the Umm al-Qura calendar (or the preview flag). */
    private static boolean isRamadan() {
        if (ramadanTest) return true;
        android.icu.util.Calendar h = android.icu.util.Calendar.getInstance(HIJRI);
        return h.get(android.icu.util.Calendar.MONTH) == 8;   // 0-based: Muharram = 0, Ramadan = 8
    }

    /**
     * Next prayer (or the next one named {@code only}) from the times the page synced, or computed
     * here as a fallback. Returns its key and puts its time in {@code at[0]}.
     */
    private String nextPrayer(long[] at, String only) {
        long now = System.currentTimeMillis();
        String key = null;
        for (String item : AdhanScheduler.prefs(this).getString("times", "").split(",")) {
            int i = item.indexOf(':');
            if (i < 0) continue;
            String k = item.substring(0, i);
            if (only != null && !only.equals(k)) continue;
            long t = Long.parseLong(item.substring(i + 1));
            if (t > now && (key == null || t < at[0])) { at[0] = t; key = k; }
        }
        if (key != null) return key;
        float lat = AdhanScheduler.prefs(this).getFloat("lat", 24.7136f);
        float lng = AdhanScheduler.prefs(this).getFloat("lng", 46.6753f);
        Calendar day = Calendar.getInstance();
        for (int d = 0; d < 2; d++) {
            long[] t = PrayerTimes.forDay(lat, lng,
                    day.get(Calendar.YEAR), day.get(Calendar.MONTH) + 1, day.get(Calendar.DAY_OF_MONTH));
            for (int i = 0; i < t.length; i++) {
                if (t[i] > now && (only == null || only.equals(PrayerTimes.KEYS[i]))) { at[0] = t[i]; return PrayerTimes.KEYS[i]; }
            }
            day.add(Calendar.DAY_OF_MONTH, 1);
        }
        return null;
    }

    private static String toAr(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c >= '0' && c <= '9' ? (char) ('٠' + (c - '0')) : c);
        return b.toString();
    }

    private GradientDrawable tileBg(boolean focused, int radius) {
        GradientDrawable d = round(focused ? 0xC22A2A3C : Sky.glass(this, phase), radius);
        d.setStroke(px(focused ? 3 : 1), focused ? GOLD : 0x29FFFFFF);
        return d;
    }

    /** A tile's glass; focused adds a thick gold edge with a dark line inside, clear on any banner. */
    private Drawable tileGlass(boolean focused, int radius) {
        if (!focused) return tileBg(false, radius);
        GradientDrawable inner = round(0x00000000, radius - px(3));
        inner.setStroke(px(1.5f), 0xFF0A0F22);
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(
                new Drawable[]{tileBg(true, radius), inner});
        l.setLayerInset(1, px(3), px(3), px(3), px(3));
        return l;
    }

    private static GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private TextView text(int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTextDirection(View.TEXT_DIRECTION_RTL);
        t.setTypeface(font(bold ? "bold" : "regular", bold));
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Thmanyah if the build bundled it (assets/font-*.otf, see build.ps1), else the system sans-serif. */
    private Typeface font(String weight, boolean bold) {
        for (String ext : new String[]{".ttf", ".otf"}) {
            try { return Typeface.createFromAsset(getAssets(), "font-" + weight + ext); } catch (RuntimeException ignored) {}
        }
        return Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL);
    }

    private int px(float v) { return (int) (v * dp + 0.5f); }
}
