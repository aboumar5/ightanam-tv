package com.aboumarai.ightanam;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** The time in dot-matrix digits (Arabic or Latin, as given), always drawn left to right. */
final class DotClock extends View {
    /** Seven rows per glyph: ٠ to ٩, the colon, then 0 to 9. */
    private static final String[][] GLYPHS = {
            {"...", "...", ".#.", "###", ".#.", "...", "..."},
            {"#..", ".#.", ".#.", ".#.", ".#.", ".#.", ".#."},
            {"#...#", "#...#", "#####", "#....", "#....", "#....", "#...."},
            {"#.#.#", "#.#.#", "#####", "#....", "#....", "#....", "#...."},
            {"..###", ".#...", "#....", ".###.", "#....", ".#...", "..###"},
            {".....", "..#..", ".#.#.", "#...#", "#...#", "#...#", ".###."},
            {"#####", "....#", "....#", "....#", "....#", "....#", "....#"},
            {"#...#", "#...#", "#...#", ".#.#.", ".#.#.", "..#..", "..#.."},
            {"..#..", "..#..", ".#.#.", ".#.#.", "#...#", "#...#", "#...#"},
            {".###.", "#...#", "#...#", ".####", "....#", "....#", "....#"},
            {"...", "...", ".#.", "...", ".#.", "...", "..."},
            {".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."},
            {"..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."},
            {".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"},
            {"####.", "....#", "....#", ".###.", "....#", "....#", "####."},
            {"...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."},
            {"#####", "#....", "####.", "....#", "....#", "#...#", ".###."},
            {".###.", "#....", "#....", "####.", "#...#", "#...#", ".###."},
            {"#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."},
            {".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."},
            {".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."},
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float cell;
    private String time = "";

    DotClock(Context c, float cellDp) {
        super(c);
        cell = cellDp * c.getResources().getDisplayMetrics().density;
        paint.setColor(0xFFFFF9EF);
        paint.setShadowLayer(cell / 2, 0, cell / 6, 0x66000000);
    }

    /** @param t like "4:55" (Latin or Arabic digits). */
    void set(String t) {
        if (t.equals(time)) return;
        time = t;
        setContentDescription(t);
        requestLayout();
        invalidate();
    }

    private static int glyph(char ch) {
        if (ch >= '0' && ch <= '9') return 11 + ch - '0';
        if (ch >= '٠' && ch <= '٩') return ch - '٠';
        return 10;
    }

    @Override
    protected void onMeasure(int w, int h) {
        float width = 0;
        for (char ch : time.toCharArray()) width += (GLYPHS[glyph(ch)][0].length() + 1) * cell;
        setMeasuredDimension((int) Math.ceil(width), (int) Math.ceil(8 * cell));
    }

    @Override
    protected void onDraw(Canvas c) {
        float x = 0, gap = cell * 0.08f;
        for (char ch : time.toCharArray()) {
            String[] g = GLYPHS[glyph(ch)];
            for (int r = 0; r < g.length; r++)
                for (int k = 0; k < g[r].length(); k++)
                    if (g[r].charAt(k) == '#') c.drawRoundRect(x + k * cell + gap, r * cell + gap,
                            x + (k + 1) * cell - gap, (r + 1) * cell - gap, cell * 0.3f, cell * 0.3f, paint);
            x += (g[0].length() + 1) * cell;
        }
    }
}
