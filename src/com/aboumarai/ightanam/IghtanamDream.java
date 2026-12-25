package com.aboumarai.ightanam;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.view.Gravity;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Screensaver: shows the adhan clock in big mode; any remote key wakes the TV. */
public class IghtanamDream extends DreamService {
    /** True while the screensaver is on screen; it plays the adhan itself, so the alarm leaves it alone. */
    static volatile boolean active;

    private WebView web;
    private FrameLayout root;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String phase = "";

    /** Follows the sky through the day while the screensaver stays up. */
    private final Runnable sky = new Runnable() {
        @Override public void run() {
            String now = Sky.phase(IghtanamDream.this);
            if (!now.equals(phase)) {
                phase = now;
                root.setBackground(Sky.wallpaper(IghtanamDream.this, now));
            }
            // Also covers the page finishing its load after the first pass.
            if (web != null) web.evaluateJavascript(
                    "document.body&&document.body.classList.toggle('igday'," + now.equals("day") + ")", null);
            handler.postDelayed(this, 30_000);
        }
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(true);
        float dp = getResources().getDisplayMetrics().density;
        root = new FrameLayout(this);
        web = Web.create(this, true);
        web.setBackgroundColor(Color.TRANSPARENT);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        // The app's own banner, small, in the top left corner.
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(getResources().getDrawable(
                getResources().getIdentifier("banner", "drawable", getPackageName()), null));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (104 * dp), (int) (58.5f * dp), Gravity.TOP | Gravity.LEFT);
        lp.setMargins((int) (40 * dp), (int) (35 * dp), 0, 0);
        root.addView(logo, lp);
        setContentView(root);
        sky.run();
        AdhanScheduler.schedule(this);
    }

    @Override
    public void onDreamingStarted() { super.onDreamingStarted(); active = true; }

    @Override
    public void onDreamingStopped() {
        active = false;
        FridayScheduler.schedule(this, 5_000);   // show a Friday reminder that was waiting for the screensaver to end
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        active = false;
        handler.removeCallbacks(sky);
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDetachedFromWindow();
    }
}
