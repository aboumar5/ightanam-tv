package com.aboumarai.ightanam;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * The group games' big-screen view: a room code and a QR code the phones scan. The TV only shows
 * the game; everything is controlled from the phones, so the remote just needs Back to leave.
 */
public class GamesActivity extends Activity {
    private static final String URL = "https://aboumarai.com/g/?tv";

    /** The remote can't scroll the page, so shrink it to fit the screen's height. */
    private static final String FIT_JS =
            "document.documentElement.style.zoom=Math.min(1,window.innerHeight/900);";

    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(FIT_JS, null);
            }
        });
        web.loadUrl(URL);
        setContentView(web);
    }

    /** Leaving closes the room screen, so game sounds don't keep playing unseen. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) finish();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
