package com.truelockmc.streambert;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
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
    static final String RESULT_POSITION_MS = "positionMs";
    static final String RESULT_DURATION_MS = "durationMs";
    static final String RESULT_ERROR = "error";

    private static final long SEEK_MS = 10_000;

    private ExoPlayer player;
    private PlayerView playerView;
    private String error;
    private boolean startApplied = false;
    private boolean retriedWithoutReferer = false;
    private DefaultHttpDataSource.Factory http;
    private MediaItem mediaItem;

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
                // Hosts that transcode on the fly serve a growing (EVENT)
                // playlist, which ExoPlayer treats as live and joins at the
                // newest segment. A movie should start from the beginning.
                if (state == Player.STATE_READY && !startApplied) {
                    startApplied = true;
                    if (player.isCurrentMediaItemDynamic() && player.getCurrentPosition() > 5_000) {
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
        // Left/Right always seek (the settings menu is its own window and
        // keeps its keys). OK toggles playback while the controls are
        // hidden; once shown, it presses the focused control.
        if (player != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    player.seekBack();
                    playerView.showController();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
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

    @Override
    public void finish() {
        Intent result = new Intent();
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
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
