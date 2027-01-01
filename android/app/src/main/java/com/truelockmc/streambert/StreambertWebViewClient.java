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
import java.util.regex.Pattern;

/**
 * Capacitor's client plus what Electron's webRequest hooks do on desktop:
 * block ad/tracker hosts (also inside the embedded players) and report the
 * first stream (HLS playlist or video file) an armed player requests, so it can be played natively.
 */
final class StreambertWebViewClient extends BridgeWebViewClient {

    interface StreamListener {
        /** Returns true if the stream was taken for native playback. */
        boolean onStreamFound(String url, Map<String, String> requestHeaders);
    }

    private static final Map<String, String> CORS =
        Collections.singletonMap("Access-Control-Allow-Origin", "*");

    // Ad loaders that embeds inline on rotating domains, e.g. the "confirm
    // you're not a robot" QR overlay: https://<random>/r6b379bda464b3/154554
    private static final Pattern AD_LOADER_PATH = Pattern.compile("^/r[A-Za-z0-9]{10,16}/\\d{5,7}$");

    // HLS playlists, or plain video files some servers send instead.
    private static final Pattern VIDEO_FILE_PATH = Pattern.compile(".*\\.(mp4|m4v|webm|mkv)$", Pattern.CASE_INSENSITIVE);

    private static boolean isStream(String url, String path) {
        return url.contains(".m3u8") || (path != null && VIDEO_FILE_PATH.matcher(path).matches());
    }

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
            String path = url.getPath();
            if (blocklist.isBlocked(host, path)
                    || (path != null && !request.isForMainFrame() && AD_LOADER_PATH.matcher(path).matches())) {
                return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                    CORS, new ByteArrayInputStream(new byte[0]));
            }
            if (!request.isForMainFrame() && isStream(url.toString(), path)
                    && streamListener.onStreamFound(url.toString(), request.getRequestHeaders())) {
                // Keep the web player off the stream: some hosts allow one
                // connection per signed URL (HTTP 429 for the native player).
                return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                    CORS, new ByteArrayInputStream(new byte[0]));
            }
        }
        return super.shouldInterceptRequest(view, request);
    }
}
