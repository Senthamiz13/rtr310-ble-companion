package com.rtrlink.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

/**
 * Seamless looping of the bundled alert recordings — the car blinker while the indicator is on, and
 * the seatbelt-style alarm while the side stand is down. Tagged as navigation guidance so it ducks
 * music and plays over a connected Bluetooth helmet. Each sound starts once and loops until stopped.
 */
final class Sounds {
    private final SoundPool pool;
    private final Focus focus;
    private final int blinker, standAlarm;
    private boolean blinkerReady, standReady;
    private int blinkerStream, standStream;

    Sounds(Context context, Focus focus) {
        this.focus = focus;
        pool = new SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .build();
        blinker = pool.load(context, R.raw.blinker, 1);
        standAlarm = pool.load(context, R.raw.stand_alarm, 1);
        pool.setOnLoadCompleteListener((p, id, status) -> {
            if (status != 0) return;
            if (id == blinker) blinkerReady = true;
            if (id == standAlarm) standReady = true;
        });
    }

    // Like TVS Connect (pauseMusic/playMusic): while an alarm loops, hold transient focus so the
    // music app pauses, and release when it stops so music resumes.
    void loopBlinker(boolean on) { blinkerStream = loop(on, blinker, blinkerReady, blinkerStream, 0.9f); }
    void loopStand(boolean on) { standStream = loop(on, standAlarm, standReady, standStream, 0.9f); }

    private int loop(boolean on, int soundId, boolean ready, int stream, float vol) {
        if (on) {
            if (stream == 0 && ready) {
                try {
                    int s = pool.play(soundId, vol, vol, 1, -1, 1f);
                    if (s != 0 && focus != null) focus.acquire();   // pause the music (TVS pauseMusic)
                    return s;
                } catch (RuntimeException e) { return 0; }
            }
            return stream; // already looping, or not loaded yet (retry next frame)
        }
        if (stream != 0) {
            try { pool.stop(stream); } catch (RuntimeException ignored) { }
            if (focus != null) focus.release();                     // resume the music (TVS playMusic)
        }
        return 0;
    }

    void stopAll() { loopBlinker(false); loopStand(false); }

    void release() { stopAll(); try { pool.release(); } catch (RuntimeException ignored) { } }
}
