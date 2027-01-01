package com.truelockmc.streambert;

import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);

        WebView webView = getBridge().getWebView();

        // Embedded players run in cross-site iframes: they need third-party
        // cookies (Cloudflare checks, sessions) and must start without a tap.
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.getSettings().setMediaPlaybackRequiresUserGesture(false);

        // Without touch, the WebView never gets Android input focus on its
        // own, so text fields can't connect to the Fire TV keyboard.
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.requestFocus();

        // The app has no browser history, so the default Back behaviour closes
        // it. Forward Back to the web app instead (src/platform/android.js);
        // the remote's Home button still leaves the app.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                webView.evaluateJavascript(
                    "window.dispatchEvent(new Event('streambert:android-back'))",
                    null
                );
            }
        });
    }
}
