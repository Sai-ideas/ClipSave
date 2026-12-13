package dev.local.clipvault;

import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class LocalMediaCards {
    private static final ExecutorService OPEN = Executors.newSingleThreadExecutor();
    private static final AudioAttributes AUDIO = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private final MainActivity activity;
    private final AudioManager audio;
    private Session active;

    LocalMediaCards(MainActivity activity) {
        this.activity = activity;
        audio = activity.getSystemService(AudioManager.class);
    }

    LinearLayout card(Vault.Entry entry, ImageView thumbnail, Runnable authorize, Runnable select) {
        return card(entry.audio(), entry.sensitive(), thumbnail, 144, slot -> authorize.run(), select);
    }

    LinearLayout card(boolean audioOnly, boolean masked, ImageView thumbnail, int coverHeight,
                      java.util.function.Consumer<LinearLayout> play, Runnable select) {
        LinearLayout slot = activity.column();
        Runnable authorize = () -> play.accept(slot);
        int accent = activity.getColor(R.color.vault_accent);
        Button launch;
        if (thumbnail == null) {
            launch = activity.toolbarControl(masked ? "內容已隱藏" : audioOnly ? "播放音訊" : "播放影片",
                    masked ? "私密剪輯，查看需要驗證" : audioOnly ? "播放本機音訊" : "播放本機影片", authorize);
            launch.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            if (!masked) launch.setTextColor(accent);
            slot.addView(launch, new LinearLayout.LayoutParams(-1, -2));
        } else {
            FrameLayout cover = new FrameLayout(activity);
            cover.setBackgroundColor(activity.getColor(R.color.vault_surface_soft));
            cover.addView(thumbnail, new FrameLayout.LayoutParams(-1, -1));
            launch = activity.button("▶  播放影片", accent, activity.getColor(R.color.vault_on_accent), authorize);
            launch.setContentDescription("播放本機影片");
            cover.addView(launch, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            cover.setOnClickListener(view -> { if (activity.canAct()) authorize.run(); });
            cover.setOnLongClickListener(view -> {
                select.run();
                return true;
            });
            slot.addView(cover, new LinearLayout.LayoutParams(-1, activity.dp(coverHeight)));
        }
        launch.setOnLongClickListener(view -> {
            select.run();
            return true;
        });
        slot.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}

            @Override public void onViewDetachedFromWindow(View view) {
                if (active != null && active.slot == view) stop();
            }
        });
        return slot;
    }

    void play(LinearLayout slot, Vault.Entry entry, Vault vault) {
        play(slot, entry.id(), entry.audio(), () -> vault.mediaReader(entry.id()));
    }

    void play(LinearLayout slot, String id, boolean audioOnly, Callable<EncryptedMedia.Reader> open) {
        if (!activity.canAct() || !slot.isAttachedToWindow()) return;
        if (!slot.getGlobalVisibleRect(new Rect())) return;
        stop();
        activity.linkPreviews.stopPlaying();
        Session session = new Session(slot, id, audioOnly);
        active = session;
        session.show();
        OPEN.execute(() -> {
            if (session.stopped) return;
            EncryptedMedia.Reader source = null;
            MediaPlayer prepared = null;
            try {
                source = open.call();
                if (!session.stopped) {
                    prepared = new MediaPlayer();
                    prepared.setDataSource(source);
                    prepared.setAudioAttributes(AUDIO);
                }
            } catch (Exception error) {
                release(prepared, source);
                activity.runOnUiThread(() -> fail(session));
                return;
            }
            MediaPlayer player = prepared;
            EncryptedMedia.Reader reader = source;
            activity.runOnUiThread(() -> {
                if (active != session || !activity.canAct() || !slot.isAttachedToWindow()) {
                    release(player, reader);
                    if (active == session) stop();
                    return;
                }
                session.prepare(player, reader);
            });
        });
    }

    void checkVisibility() {
        if (active != null && !active.slot.getGlobalVisibleRect(new Rect())) stop();
    }

    boolean hasControls(String clipId) {
        return active != null && active.id.equals(clipId);
    }

    void stop(String clipId) {
        if (hasControls(clipId)) stop();
    }

    boolean stop() {
        Session session = active;
        if (session == null) return false;
        active = null;
        session.close();
        return true;
    }

    private void fail(Session session) {
        if (active != session) return;
        stop();
        activity.toast("無法播放這個檔案。請確認裝置支援此影音格式。");
    }

    private static void release(MediaPlayer player, EncryptedMedia.Reader reader) {
        if (player != null) player.release();
        if (reader != null) {
            try {
                reader.close();
            } catch (IOException ignored) {
                // A released file cannot be reused.
            }
        }
    }

    private static String time(int millis) {
        int seconds = Math.max(0, millis / 1000);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private final class Session implements TextureView.SurfaceTextureListener {
        final LinearLayout slot;
        final String id;
        final LinearLayout controls;
        final Button toggle;
        final SeekBar seek;
        final TextView position;
        final AudioFocusRequest focus;
        final TextureView video;
        final Runnable ticker = this::updateProgress;
        volatile boolean stopped;
        MediaPlayer player;
        EncryptedMedia.Reader source;
        Surface surface;
        boolean ready;
        boolean playing;
        boolean focused;
        boolean dragging;
        int duration;
        int videoWidth;
        int videoHeight;

        Session(LinearLayout slot, String id, boolean audioOnly) {
            this.slot = slot;
            this.id = id;
            controls = activity.column();
            toggle = activity.toolbarControl("播放", "播放附件", this::toggle);
            toggle.setEnabled(false);
            seek = new SeekBar(activity);
            seek.setContentDescription("播放進度");
            seek.setEnabled(false);
            position = activity.text("準備播放…", 13, activity.getColor(R.color.vault_secondary_text), false);
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(AUDIO)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change < 0 && active == this) stop();
                    }).build();
            video = audioOnly ? null : new TextureView(activity);
        }

        void show() {
            slot.getChildAt(0).setVisibility(View.GONE);
            if (video != null) {
                android.widget.FrameLayout frame = new android.widget.FrameLayout(activity);
                frame.setBackgroundColor(Color.BLACK);
                frame.addView(video, new android.widget.FrameLayout.LayoutParams(-1, -1));
                video.setSurfaceTextureListener(this);
                controls.addView(frame, new LinearLayout.LayoutParams(-1, activity.dp(176)));
            }
            LinearLayout actions = activity.row();
            actions.addView(toggle);
            actions.addView(position, new LinearLayout.LayoutParams(0, -2, 1));
            actions.addView(activity.toolbarControl("停止", "停止播放", LocalMediaCards.this::stop));
            controls.addView(actions);
            controls.addView(seek, new LinearLayout.LayoutParams(-1, activity.dp(48)));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                    if (!user) return;
                    position.setText(time(value) + " / " + time(duration));
                    if (!dragging) seekTo(value);
                }

                @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }

                @Override public void onStopTrackingTouch(SeekBar bar) {
                    dragging = false;
                    seekTo(bar.getProgress());
                }
            });
            slot.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        }

        private void seekTo(int millis) {
            if (active != this || !ready) return;
            try {
                player.seekTo(millis, MediaPlayer.SEEK_CLOSEST);
            } catch (RuntimeException error) {
                fail(this);
            }
        }

        void prepare(MediaPlayer next, EncryptedMedia.Reader reader) {
            player = next;
            source = reader;
            try {
                if (surface != null) player.setSurface(surface);
                player.setOnPreparedListener(value -> {
                    if (active != this) return;
                    ready = true;
                    try {
                        duration = value.getDuration();
                        seek.setEnabled(duration > 0);
                        seek.setMax(Math.max(0, duration));
                        startWhenReady();
                    } catch (RuntimeException error) {
                        fail(this);
                    }
                });
                player.setOnVideoSizeChangedListener((value, width, height) -> {
                    videoWidth = width;
                    videoHeight = height;
                    fitVideo();
                });
                player.setOnSeekCompleteListener(value -> updateProgress());
                player.setOnCompletionListener(value -> { if (active == this) stop(); });
                player.setOnErrorListener((value, what, extra) -> {
                    fail(this);
                    return true;
                });
                player.prepareAsync();
            } catch (RuntimeException error) {
                fail(this);
            }
        }

        private void startWhenReady() {
            if (!ready || (video != null && surface == null) || playing) return;
            try {
                if (audio == null || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    stop();
                    activity.toast("目前無法取得音訊播放權。");
                    return;
                }
                focused = true;
                player.start();
                playing = true;
                toggle.setEnabled(true);
                toggle.setText("暫停");
                toggle.setContentDescription("暫停播放");
                updateProgress();
            } catch (RuntimeException error) {
                fail(this);
            }
        }

        private void toggle() {
            if (!ready) return;
            if (!playing) {
                startWhenReady();
                return;
            }
            try {
                player.pause();
                playing = false;
                audio.abandonAudioFocusRequest(focus);
                focused = false;
                toggle.setText("播放");
                toggle.setContentDescription("繼續播放");
                updateProgress();
            } catch (RuntimeException error) {
                fail(this);
            }
        }

        private void updateProgress() {
            if (active != this || !ready) return;
            controls.removeCallbacks(ticker);
            try {
                if (!dragging) {
                    int current = player.getCurrentPosition();
                    position.setText(time(current) + " / " + time(duration));
                    seek.setProgress(current);
                }
                if (playing) controls.postDelayed(ticker, 350);
            } catch (RuntimeException error) {
                fail(this);
            }
        }

        private void fitVideo() {
            if (video == null || videoWidth <= 0 || videoHeight <= 0 || video.getWidth() == 0 || video.getHeight() == 0) {
                return;
            }
            float aspect = (float) videoWidth / videoHeight;
            float viewAspect = (float) video.getWidth() / video.getHeight();
            Matrix matrix = new Matrix();
            matrix.setScale(Math.min(1, aspect / viewAspect), Math.min(1, viewAspect / aspect),
                    video.getWidth() / 2f, video.getHeight() / 2f);
            video.setTransform(matrix);
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
            if (active != this) return;
            surface = new Surface(texture);
            try {
                if (player != null) player.setSurface(surface);
                fitVideo();
                startWhenReady();
            } catch (RuntimeException error) {
                fail(this);
            }
        }

        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
            fitVideo();
        }

        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
            if (active == this) stop();
            return true;
        }

        @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

        void close() {
            stopped = true;
            controls.removeCallbacks(ticker);
            if (focused) audio.abandonAudioFocusRequest(focus);
            release(player, source);
            if (surface != null) surface.release();
            slot.removeView(controls);
            slot.getChildAt(0).setVisibility(View.VISIBLE);
            slot.post(activity::reloadVisiblePreviews);
        }
    }
}
