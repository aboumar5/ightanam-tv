package com.aboumarai.ightanam;

import android.content.Context;
import android.graphics.Color;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Shared WebView setup for the app and the screensaver. */
final class Web {
    static final String URL = "https://aboumarai.com/ightanam";

    /**
     * Sends the page's saved city, chosen muezzin and the exact prayer times for the next week
     * (computed with the page's own adhan.js) to the app, so the adhan card matches the clock.
     */
    private static final String SYNC_JS =
            "function igSync(){try{"
            + "var l=JSON.parse(localStorage.getItem('adhan_clock_loc_v1')||'{\"lat\":24.7136,\"lng\":46.6753}');"
            + "var A=window.adhan, out=[];"
            + "if(A){var p=A.CalculationMethod.UmmAlQura(); p.madhab=A.Madhab.Shafi; var c=new A.Coordinates(l.lat,l.lng);"
            + "for(var i=0;i<7;i++){var d=new Date(); d.setDate(d.getDate()+i); var pt=new A.PrayerTimes(c,d,p);"
            + "['fajr','dhuhr','asr','maghrib','isha'].forEach(function(k){out.push(k+':'+pt[k].getTime());});}}"
            + "IghtanamTV.sync(l.lat,l.lng,localStorage.getItem('adhan_muezzin')||'alafasy',out.join(','));"
            + "}catch(e){}}"
            + "igSync(); setInterval(igSync,60000);";

    /**
     * Remote-friendly layout for the app (not the screensaver): everything fits on one screen,
     * buttons the TV can't use are hidden, the rest are bigger with a clear gold focus ring,
     * and the arrows always land on a button.
     */
    private static final String TV_CSS =
            "body.tv .clock{font-size:min(14vw,16vh)!important}"
            + "body.tv .hijri{font-size:min(4vw,5.2vh)} body.tv .greg{font-size:min(2.4vw,3.2vh);margin-top:0}"
            + "body.tv .next{margin-top:.6vh;gap:2px} body.tv .next .nm{font-size:min(5vw,6.5vh)}"
            + "body.tv .next .cd,body.tv .next .since{margin-top:2px;font-size:min(2.2vw,3vh)}"
            + "body.tv .ribbon{margin-top:.6vh} body.tv .ribbon .txt{font-size:min(2.6vw,3.6vh)}"
            + "body.tv .grid{margin-top:1vh}"
            + "body.tv #fsBtn,body.tv #bigBtn,body.tv .exitbig{display:none!important}"
            + "body.tv .bar{gap:12px;margin-top:1.6vh;flex-wrap:nowrap}"
            + "body.tv .btn{font-size:min(1.6vw,3vh);padding:1vh 1.6vw;border-width:2px;white-space:nowrap}"
            + "body.tv .pillbtn{font-size:min(1.7vw,3vh);padding:.9vh 1.6vw}"
            + "body.tv button{transition:transform .12s,box-shadow .12s}"
            + "body.tv button:focus{outline:3px solid var(--gold);outline-offset:3px;transform:scale(1.1);"
            + "box-shadow:0 0 28px var(--gold-soft);background:var(--gold-soft);position:relative;z-index:2}"
            + "body.tv .su:focus{outline:3px solid var(--gold);transform:scale(1.04)}"
            + "body.tv .su .nm{font-size:min(1.8vw,3.2vh)}"
            // The page can't scroll on a TV, so keep the Quran player pinned on screen.
            + "#player.show{position:fixed;left:50%;bottom:24px;transform:translateX(-50%);z-index:60;"
            + "background:rgba(16,24,40,.94);border:1px solid #d4af37;border-radius:18px;padding:10px 18px}";

    private static final String TV_JS =
            "document.body.classList.remove('big');document.body.classList.add('tv');"
            + "var ts=document.createElement('style');ts.textContent=\"" + TV_CSS + "\";document.head.appendChild(ts);"
            + "function igVisible(e){return e&&e.offsetParent!==null&&!e.disabled;}"
            + "function igFirst(){var m=document.querySelector('.modal.show');"
            + "var s=m?m.querySelectorAll('button'):document.querySelectorAll('#player.show button,.bar button');"
            + "for(var i=0;i<s.length;i++)if(igVisible(s[i]))return s[i];return null;}"
            // Arrow keys with nothing (or a hidden button) focused jump to the first useful button.
            + "document.addEventListener('keydown',function(e){if(e.key.indexOf('Arrow')!==0)return;"
            + "var a=document.activeElement;if(a&&a!==document.body&&igVisible(a)&&(!document.querySelector('.modal.show')||a.closest('.modal')))return;"
            + "var f=igFirst();if(f){f.focus();e.preventDefault();}},true);"
            + "document.addEventListener('focusin',function(e){if(e.target.scrollIntoView)e.target.scrollIntoView({block:'nearest'});});"
            + "setTimeout(function(){var q=document.getElementById('quranBtn');if(q&&document.activeElement===document.body)q.focus();},400);";

    /**
     * Draws the page's time in dot-matrix Arabic digits (the same glyphs as {@link DotClock}); the
     * page keeps updating its own text, and the canvas follows it.
     */
    private static final String DOT_JS =
            "var G=['...|...|.#.|###|.#.|...|...','#..|.#.|.#.|.#.|.#.|.#.|.#.','#...#|#...#|#####|#....|#....|#....|#....',"
            + "'#.#.#|#.#.#|#####|#....|#....|#....|#....','..###|.#...|#....|.###.|#....|.#...|..###','.....|..#..|.#.#.|#...#|#...#|#...#|.###.',"
            + "'#####|....#|....#|....#|....#|....#|....#','#...#|#...#|#...#|.#.#.|.#.#.|..#..|..#..','..#..|..#..|.#.#.|.#.#.|#...#|#...#|#...#',"
            + "'.###.|#...#|#...#|.####|....#|....#|....#','...|...|.#.|...|.#.|...|...',"
            + "'.###.|#...#|#...#|#...#|#...#|#...#|.###.','..#..|.##..|..#..|..#..|..#..|..#..|.###.','.###.|#...#|....#|...#.|..#..|.#...|#####',"
            + "'####.|....#|....#|.###.|....#|....#|####.','...#.|..##.|.#.#.|#..#.|#####|...#.|...#.','#####|#....|####.|....#|....#|#...#|.###.',"
            + "'.###.|#....|#....|####.|#...#|#...#|.###.','#####|....#|...#.|..#..|.#...|.#...|.#...','.###.|#...#|#...#|.###.|#...#|#...#|.###.',"
            + "'.###.|#...#|#...#|.####|....#|....#|.###.'].map(function(g){return g.split('|');});"
            + "var clk=document.getElementById('clock'),cv=document.createElement('canvas'),last='';"
            + "function igDots(){var t='';clk.childNodes.forEach(function(n){if(n.nodeType===3)t+=n.textContent;});t=t.trim();"
            + "if(cv.parentNode!==clk)clk.appendChild(cv);if(!t||t===last)return;last=t;"
            + "var ids=[].map.call(t,function(ch){var c=ch.charCodeAt(0);return c>=48&&c<=57?c-37:c>=1632&&c<=1641?c-1632:10;});"
            + "var P=30,w=ids.reduce(function(s,i){return s+(G[i][0].length+1)*P;},-P);cv.width=w;cv.height=7*P;"
            + "var x=0,c=cv.getContext('2d');c.fillStyle='#FFF9EF';ids.forEach(function(i){G[i].forEach(function(row,r){"
            + "for(var k=0;k<row.length;k++)if(row[k]==='#'){c.beginPath();c.arc(x+k*P+P/2,r*P+P/2,P*0.45,0,7);c.fill();}});x+=(G[i][0].length+1)*P;});}"
            + "new MutationObserver(igDots).observe(clk,{childList:true,characterData:true,subtree:true});igDots();";

    /** The screensaver's glass look, over the native wallpaper behind the (transparent) page. */
    private static final String GLASS_CSS =
            "html,body{background:transparent!important}"
            + "body{--gold:#FFDB83;--gold-soft:rgba(255,219,131,.18);--ink:#FFF9EF;--muted:#DDE2EF;--glass:rgba(16,23,46,.5);--edge:rgba(255,255,255,.16)}"
            + "body.igday{--glass:rgba(16,23,46,.65)}"
            + "body.big .app{height:100vh;box-sizing:border-box;padding:2vw 3.6vw 3.75vw}"
            + "body.big .clock{font-size:0!important;line-height:0;text-shadow:none}"
            + "body.big .clock canvas{width:30.7vw;height:auto}"
            + "body.big .dates{margin-top:1.2vh}"
            + "body.big .hijri{font-size:2.9vw}body.big .greg{font-size:1.8vw;color:var(--muted)}"
            + "body.big .next{flex-direction:row;align-items:center;justify-content:center;gap:1.2vw;margin-top:1.5vh}"
            + "body.big .next .lbl{font-size:1.8vw}body.big .next .nm{font-size:2.8vw}"
            + "body.big .next .cd{font-size:1.9vw;margin:0}body.big .next .since{margin:0}"
            + "body.big .ribbon{align-self:center;max-width:76vw;background:var(--glass);border:2px solid var(--edge);border-radius:2.2vw;padding:1.2vw 2.6vw;margin:0 auto 2.2vh}"
            + "body.big .ribbon .txt{font-size:2.6vw}body.big .ribbon .tag{font-size:1.35vw}"
            + "body.big .grid{gap:1.2vw;margin:0}"
            + "body.big .p{background:var(--glass);border:2px solid var(--edge);border-radius:1.6vw;padding:1.1vw .3vw}"
            + "body.big .p.past{opacity:.7}"
            + "body.big .p.active{background:linear-gradient(var(--gold-soft),var(--gold-soft)),var(--glass);border:.21vw solid var(--gold);transform:translateY(-.7vw)}"
            + "body.big .p .pn{font-size:1.67vw;color:var(--muted)}body.big .p.active .pn{color:var(--gold)}"
            + "body.big .p .pt{font-size:2.8vw;color:var(--ink)}body.big .p .pp{font-size:1.35vw}"
            + "body.big .exitbig{display:none!important}";

    // Presses «ابدأ» (enables adhan audio), syncs settings, and applies the big screensaver layout.
    private static String startJs(Context ctx, boolean big, int surah) {
        StringBuilder js = new StringBuilder("(function(){")
                .append("var b=document.getElementById('startBtn'); if(b) b.click();")
                .append(SYNC_JS);
        if (surah >= 0) {
            // Start that surah in the page's own Quran player.
            js.append("setTimeout(function(){var s=document.querySelector('#surahs [data-i=\"")
              .append(surah).append("\"]'); if(s) s.click();")
              // Focus the pause button so OK on the remote pauses / resumes.
              .append("var q=document.getElementById('qPause'); if(q) q.focus();")
              .append("},800);");
        }
        if (!big) js.append(TV_JS);
        if (big) {
            js.append("document.body.classList.add('big');")
              // Nothing to click here: the wallpaper and glass cards replace the page's own look.
              .append("var st=document.createElement('style');st.textContent='")
              .append(GLASS_CSS).append(themeCss(ctx)).append("';document.head.appendChild(st);");
            if ("en".equals(Theme.get(ctx, Theme.DIGITS))) js.append(LATIN_JS);
            if ("dots".equals(Theme.get(ctx, Theme.CLOCK))) js.append(DOT_JS);
        }
        return js.append("})();").toString();
    }

    /** The screensaver's share of «مظهر اغتنم». */
    private static String themeCss(Context c) {
        StringBuilder css = new StringBuilder();
        String glass = Theme.get(c, Theme.GLASS);
        if (!"mid".equals(glass)) {
            boolean light = "light".equals(glass);
            css.append("body{--glass:rgba(16,23,46,").append(light ? ".3" : ".75").append(")}")
               .append("body.igday{--glass:rgba(16,23,46,").append(light ? ".5" : ".85").append(")}");
        }
        if ("off".equals(Theme.get(c, Theme.DHIKR))) css.append("body.big .ribbon{display:none}");
        if ("text".equals(Theme.get(c, Theme.CLOCK))) {
            css.append("body.big .clock{font-size:min(17vw,27vh)!important;line-height:1}body.big .clock .sec{display:none}");
        }
        return css.toString();
    }

    /** Keeps every number on the page in Latin digits as the page rewrites it. */
    private static final String LATIN_JS =
            "function igNum(n){if(n.nodeType===3){var t=n.textContent.replace(/[٠-٩]/g,function(d){return d.charCodeAt(0)-1632;});"
            + "if(t!==n.textContent)n.textContent=t;}else n.childNodes.forEach(igNum);}"
            + "new MutationObserver(function(){igNum(document.body);}).observe(document.body,{childList:true,characterData:true,subtree:true});"
            + "igNum(document.body);";

    static WebView create(Context ctx, boolean big) {
        return create(ctx, big, -1);
    }

    /** @param surah index into the page's surah list to start playing, or -1. */
    static WebView create(Context ctx, final boolean big, final int surah) {
        final Context app = ctx.getApplicationContext();
        WebView w = new WebView(ctx);
        w.setBackgroundColor(Color.BLACK);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        w.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void sync(double lat, double lng, String muezzin, String times) {
                AdhanScheduler.sync(app, lat, lng, muezzin, times);
            }
        }, "IghtanamTV");
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                android.util.Log.i(AdhanScheduler.TAG, "page: " + m.message() + " @" + m.lineNumber());
                return true;
            }
        });
        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // Small delay so the page's own scripts have attached their handlers.
                view.postDelayed(() -> view.evaluateJavascript(startJs(app, big, surah), null), 1500);
            }
        });
        // Always fetch the latest page so updates to the site show up on the TV right away.
        w.clearCache(true);
        w.loadUrl(URL);
        return w;
    }

    private Web() {}
}
