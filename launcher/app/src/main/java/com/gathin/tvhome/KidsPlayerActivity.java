package com.gathin.tvhome;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Kids mode's playlist (config.xml kids_playlist): every video in its folder on the TV (KidsVideos), in random
 * order, full screen, with nothing to search or pick. OK pauses, left and right skip to the previous or next video, Back returns to
 * Home; no seeking within a video. It goes on from the video and the moment it was left at, and starts over after the
 * last one. HomeKeyService counts screen time while it is in front.
 */
public class KidsPlayerActivity extends Activity {
    static final String EXTRA_PLAYLIST = "playlist";
    private static final String TAG = "KidsPlayer";
    private static final String PREFS = "kids_player";
    private static final String VIDEO = "video", POSITION = "position";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<KidsVideos.Video> videos = new ArrayList<>();
    private SharedPreferences prefs;
    private ExoPlayer player;
    private SurfaceView surface;
    private View loading;
    private ObjectAnimator loadingPulse;
    private TextView title, message;
    private int index;
    private int failures;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        setContentView(buildViews());
        videos.addAll(KidsVideos.list(this));
        if (videos.isEmpty()) {
            // Not downloaded yet: say so, and fetch them now rather than at the next standby.
            KidsVideos.sync(this, getIntent().getStringExtra(EXTRA_PLAYLIST), true);
            fail(R.string.kids_playlist_loading);
            return;
        }
        player = new ExoPlayer.Builder(this).build();
        player.setVideoSurfaceView(surface);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    failures = 0;
                    showLoading(false);
                } else if (state == Player.STATE_ENDED) {
                    play(index + 1, 0);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean playing) {
                if (playing) hideTitleLater();
                else if (player.getPlaybackState() == Player.STATE_READY) showTitle();
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
                fitSurface(size);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                Log.w(TAG, "playback " + videos.get(index).file, error);
                if (++failures >= Math.min(3, videos.size())) fail(R.string.kids_playlist_failed);
                else play(index + 1, 0);
            }
        });
        // Random order, but first the video it was left at, from that moment.
        String last = prefs.getString(VIDEO, null);
        long at = 0;
        for (int i = 0; i < videos.size(); i++) {
            if (videos.get(i).file.getName().equals(last)) {
                videos.add(0, videos.remove(i));
                at = prefs.getLong(POSITION, 0);
                break;
            }
        }
        play(0, at);
    }

    /** Plays video i (wrapping round at both ends) from at ms. */
    private void play(int i, long at) {
        index = ((i % videos.size()) + videos.size()) % videos.size();
        KidsVideos.Video v = videos.get(index);
        prefs.edit().putString(VIDEO, v.file.getName()).putLong(POSITION, at).apply();
        title.setText(v.title);
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(v.file)), at);
        player.prepare();
        player.play();
        showTitle();
    }

    /** Nothing to play: say why for a moment, then back to Home. */
    private void fail(int text) {
        showLoading(false);
        if (player != null) player.stop();
        title.setVisibility(View.GONE);
        message.setText(text);
        message.setVisibility(View.VISIBLE);
        main.postDelayed(this::finish, 6000);
    }

    // ---- views -------------------------------------------------------------------------------------

    private View buildViews() {
        float dp = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        ImageView unicorn = new ImageView(this);
        unicorn.setImageResource(R.drawable.banner_kids_playlist);
        unicorn.setScaleType(ImageView.ScaleType.CENTER_CROP);
        unicorn.setClipToOutline(true);
        GradientDrawable round = new GradientDrawable();
        round.setCornerRadius(28 * dp);
        unicorn.setBackground(round);
        loading = unicorn;
        root.addView(unicorn, new FrameLayout.LayoutParams(Math.round(480 * dp), Math.round(270 * dp), Gravity.CENTER));
        loadingPulse = ObjectAnimator.ofFloat(unicorn, View.ALPHA, 1f, 0.55f);
        loadingPulse.setDuration(900);
        loadingPulse.setRepeatMode(ValueAnimator.REVERSE);
        loadingPulse.setRepeatCount(ValueAnimator.INFINITE);
        loadingPulse.start();

        title = new TextView(this);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setShadowLayer(8 * dp, 0, 2 * dp, Color.BLACK);
        title.setMaxLines(2);
        int pad = Math.round(48 * dp);
        title.setPadding(pad, pad, pad, Math.round(36 * dp));
        title.setVisibility(View.GONE);
        root.addView(title, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        message = new TextView(this);
        message.setTextColor(0xFFF5EFE6);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        message.setShadowLayer(8 * dp, 0, 2 * dp, Color.BLACK);
        message.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        message.setPadding(pad, pad, pad, Math.round(120 * dp));
        message.setVisibility(View.GONE);
        root.addView(message, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        return root;
    }

    private void showLoading(boolean on) {
        loading.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on && !loadingPulse.isStarted()) loadingPulse.start();
        else if (!on) loadingPulse.cancel();
    }

    private final Runnable hideTitle = () -> title.setVisibility(View.GONE);

    private void showTitle() {
        main.removeCallbacks(hideTitle);
        title.setVisibility(View.VISIBLE);
        if (player != null && player.isPlaying()) hideTitleLater();
    }

    private void hideTitleLater() {
        main.removeCallbacks(hideTitle);
        main.postDelayed(hideTitle, 4000);
    }

    /** Letterboxed to the video's shape: YouTube videos are not all 16:9. */
    private void fitSurface(VideoSize size) {
        if (size.width == 0 || size.height == 0) return;
        View parent = (View) surface.getParent();
        int pw = parent.getWidth(), ph = parent.getHeight();
        if (pw == 0 || ph == 0) return;
        float video = size.width * size.pixelWidthHeightRatio / size.height;
        int w = pw, h = Math.round(pw / video);
        if (h > ph) {
            h = ph;
            w = Math.round(ph * video);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (lp.width == w && lp.height == h) return;
        lp.width = w;
        lp.height = h;
        surface.setLayoutParams(lp);
    }

    // ---- remote ------------------------------------------------------------------------------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (player == null) return super.onKeyDown(keyCode, event);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_SPACE:
                if (player.isPlaying()) player.pause();
                else player.play();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                player.play();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                player.pause();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                if (event.getRepeatCount() == 0) play(index + 1, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                if (event.getRepeatCount() == 0) play(index - 1, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_INFO:
                showTitle();
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------------------

    @Override
    protected void onStop() {
        super.onStop();
        // Home, standby or out of time: remember the moment, and stop rather than play on unseen.
        if (player != null && player.getPlaybackState() != Player.STATE_IDLE) {
            prefs.edit().putLong(POSITION, Math.max(0, player.getCurrentPosition() - 3000)).apply();
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        loadingPulse.cancel();
        if (player != null) player.release();
        super.onDestroy();
    }

    /** A playlist link, a watch link with list=, or the bare list id, as the playlist's own URL; null if none. */
    static String playlistUrl(String configured) {
        if (configured == null || configured.trim().isEmpty()) return null;
        String s = configured.trim();
        String id = s;
        if (s.contains("://")) {
            id = Uri.parse(s).getQueryParameter("list");
            if (id == null) return null;
        }
        return "https://www.youtube.com/playlist?list=" + id;
    }
}
