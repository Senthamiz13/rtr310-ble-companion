package com.rtrlink.android;

import android.content.Context;
import android.media.AudioManager;

/**
 * Shared, reference-counted audio focus for alert sounds, matching TVS Connect's MediaControlUtility:
 * requestAudioFocus(listener, STREAM_MUSIC, AUDIOFOCUS_GAIN_TRANSIENT) pauses the music app, and
 * abandonAudioFocus(listener) lets it resume. Legacy stream focus is deliberate - it pauses music
 * without stealing the media button, so the handlebar play/pause still works.
 */
@SuppressWarnings("deprecation")
final class Focus {
    private final AudioManager am;
    private final AudioManager.OnAudioFocusChangeListener listener = change -> { };
    private Runnable onResume;   // run when the last alert releases and music resumes
    private int holders;

    Focus(Context context) {
        am = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
    }

    /** Set a callback invoked once focus is fully released (music is resuming). */
    void setOnResume(Runnable r) { onResume = r; }

    /** An alert sound is starting (TVS pauseMusic). */
    synchronized void acquire() {
        if (holders++ > 0 || am == null) return;
        try {
            am.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        } catch (RuntimeException ignored) { }
    }

    /** An alert sound has finished; music resumes when the last holder releases (TVS playMusic). */
    void release() {
        boolean resumed = false;
        synchronized (this) {
            if (holders == 0) return;
            if (--holders == 0) { abandon(); resumed = true; }
        }
        if (resumed && onResume != null) onResume.run();
    }

    /** Drop focus unconditionally (service teardown), whatever the count. No resume callback. */
    synchronized void reset() { holders = 0; abandon(); }

    private void abandon() {
        if (am != null) try { am.abandonAudioFocus(listener); } catch (RuntimeException ignored) { }
    }
}
