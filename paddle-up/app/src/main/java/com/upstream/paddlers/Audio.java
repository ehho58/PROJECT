package com.upstream.paddlers;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;

/** Sound effects (SoundPool) and background music (MediaPlayer). Files live in assets/audio. */
final class Audio {
    private final Context ctx;
    private final SoundPool pool;
    private final int[] paddle = new int[3];
    private final int[] bump = new int[2];
    private final int lava, checkpoint, clear, respawn, click;
    private int river = -1;
    private int riverStream;
    private MediaPlayer bgm;
    private String bgmName;
    private boolean paused;
    private float bgmVolume = 0.55f;
    private int paddleIndex;

    Audio(Context ctx) {
        this.ctx = ctx;
        pool = new SoundPool.Builder()
                .setMaxStreams(10)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        pool.setOnLoadCompleteListener((p, id, status) -> {
            if (id == river && status == 0 && riverStream == 0) riverStream = p.play(id, 0.25f, 0.25f, 0, -1, 1f);
        });
        paddle[0] = load("sfx_paddle1.ogg");
        paddle[1] = load("sfx_paddle2.ogg");
        paddle[2] = load("sfx_paddle3.ogg");
        bump[0] = load("sfx_bump1.ogg");
        bump[1] = load("sfx_bump2.ogg");
        lava = load("sfx_lava.ogg");
        checkpoint = load("sfx_checkpoint.ogg");
        clear = load("sfx_clear.ogg");
        respawn = load("sfx_respawn.ogg");
        click = load("sfx_click.ogg");
        river = load("sfx_river_loop.ogg");
    }

    private int load(String name) {
        try (AssetFileDescriptor fd = ctx.getAssets().openFd("audio/" + name)) {
            return pool.load(fd, 1);
        } catch (Exception e) {
            return 0;
        }
    }

    private void play(int id, float vol, float rate) {
        if (id != 0 && !paused) pool.play(id, vol, vol, 1, 0, rate);
    }

    void paddle(int side) {
        paddleIndex = (paddleIndex + 1) % paddle.length;
        float pan = side == 0 ? 1f : 0.75f;
        if (paused) return;
        int id = paddle[paddleIndex];
        if (id != 0) pool.play(id, 0.75f * pan, 0.75f * (side == 0 ? 0.75f : 1f), 1, 0, 0.92f + (float) Math.random() * 0.16f);
    }

    void bump(float strength) { play(bump[(int) (Math.random() * 2)], 0.4f + 0.6f * strength, 0.9f + (float) Math.random() * 0.2f); }
    void lava() { play(lava, 1f, 0.9f); }
    void checkpoint() { play(checkpoint, 0.9f, 1f); }
    void clear() { play(clear, 1f, 1f); }
    void respawn() { play(respawn, 0.8f, 1f); }
    void click() { play(click, 0.6f, 1f); }

    /** Louder river in rapids. */
    void riverLevel(float level) {
        if (riverStream != 0) {
            float v = paused ? 0 : 0.12f + 0.5f * level;
            pool.setVolume(riverStream, v, v);
        }
    }

    void music(String name) {
        if (name.equals(bgmName) && bgm != null) return;
        stopMusic();
        bgmName = name;
        try (AssetFileDescriptor fd = ctx.getAssets().openFd("audio/" + name)) {
            bgm = new MediaPlayer();
            bgm.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            bgm.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            bgm.setLooping(true);
            bgm.setVolume(bgmVolume, bgmVolume);
            bgm.prepare();
            if (!paused) bgm.start();
        } catch (Exception e) {
            bgm = null;
        }
    }

    void duckMusic(boolean duck) {
        if (bgm != null) {
            float v = duck ? bgmVolume * 0.35f : bgmVolume;
            bgm.setVolume(v, v);
        }
    }

    private void stopMusic() {
        if (bgm != null) {
            try { bgm.stop(); } catch (Exception ignored) { }
            bgm.release();
            bgm = null;
        }
    }

    void onPause() {
        paused = true;
        if (bgm != null && bgm.isPlaying()) bgm.pause();
        pool.autoPause();
    }

    void onResume() {
        paused = false;
        if (bgm != null) bgm.start();
        pool.autoResume();
    }

    void release() {
        stopMusic();
        pool.release();
    }
}
