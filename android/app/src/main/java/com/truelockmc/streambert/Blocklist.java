package com.truelockmc.streambert;

import android.content.Context;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Ad/tracker host list shared with the desktop app: assets/blocked-hosts.txt is
 * generated from BLOCKED_HOSTS in index.js at build time
 * (tools/android-build/extract-blocklist.mjs). Same matching as Electron's
 * URL patterns: "*.example.com" covers the domain and its subdomains.
 */
final class Blocklist {
    private static final String TAG = "StreambertBlocklist";

    private static final class Rule {
        final String host;
        final boolean wildcard;
        final String pathPrefix;

        Rule(String host, String pathPrefix) {
            this.wildcard = host.startsWith("*.");
            this.host = wildcard ? host.substring(2) : host;
            this.pathPrefix = pathPrefix;
        }

        boolean matches(String h, String path) {
            boolean hostOk = wildcard
                ? h.equals(host) || h.endsWith("." + host)
                : h.equals(host);
            return hostOk && (pathPrefix.equals("/") || path.startsWith(pathPrefix));
        }
    }

    private final List<Rule> rules = new ArrayList<>();

    Blocklist(Context context) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                context.getAssets().open("blocked-hosts.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.trim().split("\t");
                if (parts.length == 0 || parts[0].isEmpty()) continue;
                rules.add(new Rule(parts[0], parts.length > 1 ? parts[1] : "/"));
            }
        } catch (Exception e) {
            Log.w(TAG, "blocked-hosts.txt missing; ad blocking disabled", e);
        }
        Log.i(TAG, rules.size() + " block rules loaded");
    }

    boolean isBlocked(String host, String path) {
        if (host == null) return false;
        String h = host.toLowerCase();
        String p = path == null ? "/" : path;
        for (Rule r : rules) {
            if (r.matches(h, p)) return true;
        }
        return false;
    }
}
