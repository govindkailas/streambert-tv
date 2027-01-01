package com.truelockmc.streambert;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import java.util.HashMap;
import java.util.Map;

/**
 * Fullscreen native player for streams captured from the embedded players.
 * The WebView on Fire OS decodes iframe video but cannot draw it, so playback
 * happens here instead, with the headers the stream host expects.
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends AppCompatActivity {
    static final String EXTRA_URL = "url";
    static final String EXTRA_REFERER = "referer";
    static final String EXTRA_ORIGIN = "origin";
    static final String EXTRA_USER_AGENT = "userAgent";
    static final String EXTRA_START_MS = "startMs";
    static final String RESULT_POSITION_MS = "positionMs";
    static final String RESULT_DURATION_MS = "durationMs";
    static final String RESULT_ERROR = "error";
    static final String RESULT_CHANGE_SOURCE = "changeSource";

    interface ProgressListener {
        void onProgress(long positionMs, long durationMs);
    }

    /** Set by MainActivity while this player is open; called on the main thread. */
    static volatile ProgressListener progressListener;

    private static final long SEEK_MS = 10_000;
    private static final long PROGRESS_INTERVAL_MS = 5_000;

    private ExoPlayer player;
    private PlayerView playerView;
    private String error;
    private boolean startApplied = false;
    private boolean retriedWithoutReferer = false;
    private DefaultHttpDataSource.Factory http;
    private MediaItem mediaItem;
    private long startMs;
    private boolean changeSource = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            reportProgress();
            handler.postDelayed(this, PROGRESS_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat insets =
            WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        insets.hide(WindowInsetsCompat.Type.systemBars());

        Intent intent = getIntent();
        String url = intent.getStringExtra(EXTRA_URL);
        if (url == null) {
            finish();
            return;
        }

        startMs = intent.getLongExtra(EXTRA_START_MS, 0);

        Map<String, String> headers = new HashMap<>();
        putIfPresent(headers, "Referer", intent.getStringExtra(EXTRA_REFERER));
        putIfPresent(headers, "Origin", intent.getStringExtra(EXTRA_ORIGIN));

        http = new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers);
        String userAgent = intent.getStringExtra(EXTRA_USER_AGENT);
        if (userAgent != null && !userAgent.isEmpty()) http.setUserAgent(userAgent);

        player = new ExoPlayer.Builder(this)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .build();
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                // Resume where the user left off, unless that was the end
                // credits. Otherwise start at 0: hosts that transcode on the
                // fly serve a growing (EVENT) playlist, which ExoPlayer treats
                // as live and joins at the newest segment.
                if (state == Player.STATE_READY && !startApplied) {
                    startApplied = true;
                    long duration = player.getDuration();
                    boolean resumable = startMs > 0
                        && (duration == C.TIME_UNSET || startMs < duration - 60_000);
                    if (resumable) {
                        player.seekTo(startMs);
                    } else if (player.isCurrentMediaItemDynamic() && player.getCurrentPosition() > 5_000) {
                        player.seekTo(0);
                    }
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException e) {
                // Hosts disagree on Referer: some need the embed's (403
                // without), others refuse any (429 with). Retry once bare.
                if (!retriedWithoutReferer && isRefusal(e)) {
                    retriedWithoutReferer = true;
                    http.setDefaultRequestProperties(new HashMap<>());
                    player.setMediaItem(mediaItem);
                    player.prepare();
                    player.play();
                    return;
                }
                error = e.getErrorCodeName();
                Toast.makeText(PlayerActivity.this,
                    "Stream failed (" + error + "). Try another source.", Toast.LENGTH_LONG).show();
                finish();
            }
        });

        MediaItem.Builder item = new MediaItem.Builder().setUri(url);
        if (url.contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        mediaItem = item.build();
        player.setMediaItem(mediaItem);
        player.prepare();
        player.setPlayWhenReady(true);

        getWindow().getDecorView().setBackgroundColor(Color.BLACK);
        playerView = new PlayerView(this);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setShutterBackgroundColor(Color.BLACK);
        playerView.setKeepScreenOn(true);
        playerView.setShowNextButton(false);
        playerView.setShowPreviousButton(false);
        playerView.setPlayer(player);
        setContentView(playerView);
        addSourceButton();
        handler.postDelayed(progressTick, PROGRESS_INTERVAL_MS);
    }

    /** "Source" in the controls' bottom row: back to the app's source list. */
    private void addSourceButton() {
        ViewGroup row = playerView.findViewById(androidx.media3.ui.R.id.exo_basic_controls);
        if (row == null) return;
        TextView button = new TextView(this);
        button.setText("Source");
        button.setTextColor(Color.WHITE);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setGravity(Gravity.CENTER);
        int padH = dp(14), padV = dp(6);
        button.setPadding(padH, padV, padH, padV);
        button.setFocusable(true);
        button.setClickable(true);
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(6));
        focused.setColor(0x55FFFFFF);
        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(6));
        normal.setStroke(dp(1), 0x88FFFFFF);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, focused);
        background.addState(new int[] {}, normal);
        button.setBackground(background);
        button.setOnClickListener(v -> {
            changeSource = true;
            finish();
        });
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(8));
        row.addView(button, 0, lp);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void reportProgress() {
        ProgressListener listener = progressListener;
        if (listener == null || player == null) return;
        long duration = player.getDuration();
        if (duration == C.TIME_UNSET || duration <= 0) return;
        listener.onProgress(player.getCurrentPosition(), duration);
    }

    private static boolean isRefusal(PlaybackException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException) {
                int code = ((HttpDataSource.InvalidResponseCodeException) t).responseCode;
                return code == 401 || code == 403 || code == 429;
            }
        }
        return false;
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null && !value.isEmpty()) map.put(key, value);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Left/Right seek, except on the bottom-row buttons, where they move
        // between them. Down (controls shown) goes to that row, Up leaves it.
        // OK toggles playback while the controls are hidden; once shown, it
        // presses the focused control. The settings menu is its own window.
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            // Same as the "Source" button.
            if (event.getAction() == KeyEvent.ACTION_UP) {
                changeSource = true;
                finish();
            }
            return true;
        }
        boolean onButtons = isOnBottomButtons();
        if (player != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (!onButtons && playerView.isControllerFullyVisible()) {
                        View settings = playerView.findViewById(androidx.media3.ui.R.id.exo_settings);
                        if (settings != null && settings.isShown() && settings.requestFocus()) {
                            playerView.showController();
                            return true;
                        }
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (onButtons) {
                        playerView.requestFocus();
                        playerView.showController();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (onButtons) break;
                    // fall through
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    player.seekBack();
                    playerView.showController();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (onButtons) break;
                    // fall through
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    player.seekForward();
                    playerView.showController();
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    if (playerView.isControllerFullyVisible()) break;
                    // fall through
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    if (player.isPlaying()) player.pause(); else player.play();
                    playerView.showController();
                    return true;
                default:
                    break;
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (onButtons) break;
                    return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event) || playerView.dispatchKeyEvent(event);
    }

    /** Focus is on a button in the controls' bottom row (settings, subtitles). */
    private boolean isOnBottomButtons() {
        View focused = getCurrentFocus();
        View bar = playerView == null ? null
            : playerView.findViewById(androidx.media3.ui.R.id.exo_bottom_bar);
        for (View v = focused; v != null && bar != null; ) {
            if (v == bar) return playerView.isControllerFullyVisible();
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    @Override
    public void finish() {
        handler.removeCallbacks(progressTick);
        reportProgress();
        Intent result = new Intent();
        if (changeSource) result.putExtra(RESULT_CHANGE_SOURCE, true);
        if (player != null) {
            result.putExtra(RESULT_POSITION_MS, player.getCurrentPosition());
            result.putExtra(RESULT_DURATION_MS, player.getDuration());
        }
        if (error != null) result.putExtra(RESULT_ERROR, error);
        setResult(RESULT_OK, result);
        super.finish();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(progressTick);
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
