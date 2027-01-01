package com.truelockmc.streambert;

import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeWebViewClient;
import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.Map;

/**
 * Capacitor's client plus what Electron's webRequest hooks do on desktop:
 * block ad/tracker hosts (also inside the embedded players) and report the
 * first HLS playlist an armed player requests, so it can be played natively.
 */
final class StreambertWebViewClient extends BridgeWebViewClient {

    interface StreamListener {
        void onStreamFound(String url, Map<String, String> requestHeaders);
    }

    private static final Map<String, String> CORS =
        Collections.singletonMap("Access-Control-Allow-Origin", "*");

    private final Blocklist blocklist;
    private final StreamListener streamListener;

    StreambertWebViewClient(Bridge bridge, Blocklist blocklist, StreamListener streamListener) {
        super(bridge);
        this.blocklist = blocklist;
        this.streamListener = streamListener;
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        Uri url = request.getUrl();
        String host = url.getHost();
        if (host != null && !host.equals("localhost")) {
            if (blocklist.isBlocked(host, url.getPath())) {
                return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                    CORS, new ByteArrayInputStream(new byte[0]));
            }
            if (!request.isForMainFrame() && url.toString().contains(".m3u8")) {
                streamListener.onStreamFound(url.toString(), request.getRequestHeaders());
            }
        }
        return super.shouldInterceptRequest(view, request);
    }
}
