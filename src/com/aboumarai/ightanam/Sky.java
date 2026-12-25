package com.aboumarai.ightanam;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;

import java.util.Calendar;

/** The glass theme's shared pieces: which sky to show now, its wallpaper, and the rotating adhkar. */
final class Sky {
    private static final long MIN = 60_000;

    /** "sunrise", "day", "sunset" or "night", from today's prayer times at the saved city. */
    static String phase(Context c) {
        String fixed = Theme.get(c, Theme.SKY);
        if (!"auto".equals(fixed)) return fixed;
        float lat = AdhanScheduler.prefs(c).getFloat("lat", 24.7136f);
        float lng = AdhanScheduler.prefs(c).getFloat("lng", 46.6753f);
        Calendar d = Calendar.getInstance();
        int y = d.get(Calendar.YEAR), m = d.get(Calendar.MONTH) + 1, day = d.get(Calendar.DAY_OF_MONTH);
        long[] t = PrayerTimes.forDay(lat, lng, y, m, day);   // fajr, dhuhr, asr, maghrib, isha
        long sunrise = PrayerTimes.sunrise(lat, lng, y, m, day), maghrib = t[3], now = System.currentTimeMillis();
        if (now < t[0] || now >= maghrib + 30 * MIN) return "night";
        if (now < sunrise + 60 * MIN) return "sunrise";
        if (now < maghrib - 60 * MIN) return "day";
        return "sunset";
    }

    static Drawable wallpaper(Context c, String phase) {
        int id = c.getResources().getIdentifier("sky_" + phase, "drawable", c.getPackageName());
        return c.getResources().getDrawable(id, null);
    }

    /** The wallpaper darkened, behind the full-screen menus. */
    static Drawable backdrop(Context c, String phase) {
        return new LayerDrawable(new Drawable[]{wallpaper(c, phase), new ColorDrawable(0xB80A0F22)});
    }

    /** Fill of a glass card: darker under a bright day sky so white text stays readable. */
    static int glass(Context c, String phase) {
        boolean day = "day".equals(phase);
        switch (Theme.get(c, Theme.GLASS)) {
            case "light": return day ? 0x8010172E : 0x5010172E;
            case "dark": return day ? 0xD910172E : 0xBF10172E;
            default: return day ? 0xA610172E : 0x8010172E;
        }
    }

    /** {first part, highlighted part, source}; a new one every ten minutes. */
    static String[] dhikr() {
        return ADHKAR[(int) (System.currentTimeMillis() / (10 * MIN) % ADHKAR.length)];
    }

    private static final String[][] ADHKAR = {
            {"سبحان الله وبحمده، ", "سبحان الله العظيم", "متفق عليه"},
            {"لا حول ولا قوة ", "إلا بالله", "متفق عليه"},
            {"سبحان الله، والحمد لله، ", "ولا إله إلا الله، والله أكبر", "رواه مسلم"},
            {"أستغفر الله ", "وأتوب إليه", "رواه البخاري"},
            {"لا إله إلا الله وحده لا شريك له، ", "له الملك وله الحمد وهو على كل شيء قدير", "متفق عليه"},
            {"سبحان الله ", "وبحمده", "متفق عليه"},
    };

    private Sky() {}
}
