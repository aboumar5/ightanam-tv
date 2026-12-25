package com.aboumarai.ightanam;

import android.content.Context;

/** The viewer's choices from «مظهر اغتنم», used by the home screen and the screensaver. */
final class Theme {
    static final String DIGITS = "th_digits", CLOCK = "th_clock", SKY = "th_sky", GLASS = "th_glass", DHIKR = "th_dhikr";

    /** The saved choice, or the first (default) one. */
    static String get(Context c, String key) {
        String def = DIGITS.equals(key) ? "ar" : CLOCK.equals(key) ? "dots" : SKY.equals(key) ? "auto"
                : GLASS.equals(key) ? "mid" : "on";
        return AdhanScheduler.prefs(c).getString(key, def);
    }

    static void set(Context c, String key, String value) {
        AdhanScheduler.prefs(c).edit().putString(key, value).apply();
    }

    /** The text with its digits in the chosen script. */
    static String num(Context c, String s) {
        boolean en = "en".equals(get(c, DIGITS));
        StringBuilder b = new StringBuilder(s.length());
        for (char ch : s.toCharArray()) {
            if (en && ch >= '٠' && ch <= '٩') ch = (char) ('0' + ch - '٠');
            else if (!en && ch >= '0' && ch <= '9') ch = (char) ('٠' + ch - '0');
            b.append(ch);
        }
        return b.toString();
    }

    private Theme() {}
}
