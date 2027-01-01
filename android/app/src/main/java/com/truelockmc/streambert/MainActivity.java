package com.truelockmc.streambert;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.webkit.CookieManager;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import com.getcapacitor.BridgeActivity;
import java.util.Collections;
import java.util.Map;
import org.json.JSONObject;

public class MainActivity extends BridgeActivity {
    private static final String TAG = "Streambert";

    private WebView webView;
    private ActivityResultLauncher<Intent> playerLauncher;

    // Set by the web app while an embedded player is open (src/platform/android.js).
    private volatile boolean captureArmed = false;
    private volatile String captureEmbedUrl = null;
    private volatile long captureStartMs = 0;
    private volatile String webUserAgent = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);

        webView = getBridge().getWebView();
        webUserAgent = webView.getSettings().getUserAgentString();

        // Embedded players run in cross-site iframes: they need third-party
        // cookies (Cloudflare checks, sessions) and must start without a tap.
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.getSettings().setMediaPlaybackRequiresUserGesture(false);

        // Without touch, the WebView never gets Android input focus on its
        // own, so text fields can't connect to the Fire TV keyboard.
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.requestFocus();

        // Ad/tracker blocking and stream capture for every request, including
        // those made inside the embedded players.
        getBridge().setWebViewClient(new StreambertWebViewClient(
            getBridge(), new Blocklist(this), this::onStreamFound));

        // Messages from the web app, accepted only from the app's own origin.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "StreambertNative",
                Collections.singleton("https://localhost"),
                (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                    if (isMainFrame) onWebMessage(message.getData());
                });
        }

        playerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                JSONObject detail = new JSONObject();
                Intent data = result.getData();
                try {
                    if (data != null) {
                        detail.put("positionMs", data.getLongExtra(PlayerActivity.RESULT_POSITION_MS, 0));
                        detail.put("durationMs", data.getLongExtra(PlayerActivity.RESULT_DURATION_MS, 0));
                        String error = data.getStringExtra(PlayerActivity.RESULT_ERROR);
                        if (error != null) detail.put("error", error);
                        detail.put("changeSource", data.getBooleanExtra(PlayerActivity.RESULT_CHANGE_SOURCE, false));
                    }
                } catch (Exception ignored) {
                }
                PlayerActivity.progressListener = null;
                dispatchToWeb("streambert:native-player-closed", detail);
            });

        // The app has no browser history, so the default Back behaviour closes
        // it. Forward Back to the web app instead; Home still leaves the app.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                dispatchToWeb("streambert:android-back", null);
            }
        });
    }

    // The remote's Menu button opens the source list of an open player.
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            if (event.getAction() == KeyEvent.ACTION_UP) dispatchToWeb("streambert:android-menu", null);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void onWebMessage(String data) {
        try {
            JSONObject msg = new JSONObject(data);
            switch (msg.optString("type")) {
                case "arm-stream-capture":
                    captureEmbedUrl = msg.optString("embedUrl", null);
                    captureStartMs = Math.max(0, msg.optLong("startMs", 0));
                    captureArmed = true;
                    break;
                case "disarm-stream-capture":
                    captureArmed = false;
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            Log.w(TAG, "bad web message", e);
        }
    }

    // Called on a WebView network thread.
    private synchronized boolean onStreamFound(String url, Map<String, String> requestHeaders) {
        if (!captureArmed) return false;
        captureArmed = false;

        String embed = captureEmbedUrl;
        String referer = header(requestHeaders, "Referer");
        if (referer == null) referer = embed;
        String origin = header(requestHeaders, "Origin");
        if (origin == null && referer != null) origin = originOf(referer);
        String userAgent = header(requestHeaders, "User-Agent");
        if (userAgent == null) userAgent = webUserAgent;

        Log.i(TAG, "stream captured: " + url);
        Intent intent = new Intent(this, PlayerActivity.class)
            .putExtra(PlayerActivity.EXTRA_URL, url)
            .putExtra(PlayerActivity.EXTRA_REFERER, referer)
            .putExtra(PlayerActivity.EXTRA_ORIGIN, origin)
            .putExtra(PlayerActivity.EXTRA_USER_AGENT, userAgent)
            .putExtra(PlayerActivity.EXTRA_START_MS, captureStartMs);
        runOnUiThread(() -> {
            // The web app records watch progress from these (resume, watched).
            PlayerActivity.progressListener = (positionMs, durationMs) -> {
                JSONObject detail = new JSONObject();
                try {
                    detail.put("positionMs", positionMs);
                    detail.put("durationMs", durationMs);
                } catch (Exception ignored) {
                }
                dispatchToWeb("streambert:native-player-progress", detail);
            };
            // Silence the embedded player before the native one starts.
            dispatchToWeb("streambert:native-player-open", null);
            playerLauncher.launch(intent);
        });
        return true;
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)
                    && e.getValue() != null && !e.getValue().isEmpty()) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String originOf(String url) {
        try {
            Uri u = Uri.parse(url);
            if (u.getScheme() == null || u.getHost() == null) return null;
            return u.getScheme() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (Exception e) {
            return null;
        }
    }

    private void dispatchToWeb(String event, JSONObject detail) {
        String js = detail == null
            ? "window.dispatchEvent(new Event('" + event + "'))"
            : "window.dispatchEvent(new CustomEvent('" + event + "',{detail:" + detail + "}))";
        webView.evaluateJavascript(js, null);
    }
}
