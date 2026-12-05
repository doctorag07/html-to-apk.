package com.doctorag.agmediaplayer;

// Native compatibility player: Google's ExoPlayer (Media3) with FFmpeg audio decoders.
// Plays what the WebView can't: MKV/AVI/TS/FLV containers, AC3 / E-AC3 / DTS / TrueHD audio,
// embedded subtitle and audio tracks, plus any codec the phone's hardware decoders support.

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.PlayerView;

import java.util.Collections;

public class PlayerActivity extends Activity {
    private ExoPlayer player;
    private PlayerView view;
    private boolean ended = false, done = false;
    private int vw = 16, vh = 9;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        Intent in = getIntent();
        Uri uri = in.getData();
        if (uri == null) { finish(); return; }
        String title = in.getStringExtra("title");
        double pos = in.getDoubleExtra("pos", 0);
        String sub = in.getStringExtra("sub");

        view = new PlayerView(this);
        view.setKeepScreenOn(true);
        view.setShowSubtitleButton(true);
        view.setShowNextButton(false);
        view.setShowPreviousButton(false);
        view.setControllerShowTimeoutMs(3500);
        setContentView(view);

        DefaultRenderersFactory rf = new DefaultRenderersFactory(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)   // FFmpeg audio first
                .setEnableDecoderFallback(true);
        DefaultTrackSelector ts = new DefaultTrackSelector(this);
        ts.setParameters(ts.buildUponParameters().setPreferredTextLanguage("en").setPreferredAudioLanguage("en"));
        player = new ExoPlayer.Builder(this, rf)
                .setTrackSelector(ts)
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .setHandleAudioBecomingNoisy(true)
                .build();

        MediaItem.Builder b = new MediaItem.Builder().setUri(uri)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build());
        if (sub != null) {
            String mt = sub.toLowerCase().endsWith(".vtt") ? MimeTypes.TEXT_VTT : MimeTypes.APPLICATION_SUBRIP;
            b.setSubtitleConfigurations(Collections.singletonList(
                    new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub)).setMimeType(mt)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).setLanguage("en").build()));
        }
        player.setMediaItem(b.build());
        if (pos > 0) player.seekTo((long) (pos * 1000));
        player.addListener(new Player.Listener() {
            @Override public void onVideoSizeChanged(VideoSize s) {
                if (s.width > 0 && s.height > 0) {
                    vw = Math.round(s.width * s.pixelWidthHeightRatio); vh = s.height;
                    setRequestedOrientation(vw >= vh ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
                }
            }
            @Override public void onPlaybackStateChanged(int st) {
                if (st == Player.STATE_ENDED) { ended = true; finishWithResult(); }
            }
            @Override public void onPlayerError(PlaybackException e) {
                Toast.makeText(PlayerActivity.this, "Can't play this file: " + e.getErrorCodeName(), Toast.LENGTH_LONG).show();
                finishWithResult();
            }
        });
        view.setPlayer(player);
        player.prepare();
        player.play();
        Toast.makeText(this, "Compatibility player · AG Media Player", Toast.LENGTH_SHORT).show();
    }

    private void finishWithResult() {
        if (done) return;
        done = true;
        Intent r = new Intent();
        r.putExtra("pos", player != null ? player.getCurrentPosition() / 1000.0 : 0);
        r.putExtra("ended", ended);
        setResult(RESULT_OK, r);
        finish();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() { finishWithResult(); }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (player != null && player.isPlaying() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                double r = (double) vw / vh;
                int w = vw, h = vh;
                if (r > 2.39) { w = 239; h = 100; } else if (r < 0.42) { w = 42; h = 100; }
                enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(w, h)).build());
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean pip) {
        super.onPictureInPictureModeChanged(pip);
        if (view != null) view.setUseController(!pip);
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean pip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
        if (player != null && !pip) player.pause();
    }

    @Override
    protected void onDestroy() {
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
