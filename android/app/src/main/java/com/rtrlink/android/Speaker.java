package com.rtrlink.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Spoken alerts and the welcome greeting, through the phone's text-to-speech. Audio is tagged as
 * navigation guidance so it ducks music and plays over a connected Bluetooth helmet or headset,
 * the way a car speaks directions. Everything it says is triggered by the rider's own settings.
 */
final class Speaker {
    private TextToSpeech tts;
    private boolean ready;
    private final List<String> pending = new ArrayList<>();
    private final Focus focus;

    Speaker(Context context, Focus focus) {
        this.focus = focus;
        tts = new TextToSpeech(context.getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS) {
                ready = true;
                try {
                    tts.setLanguage(Locale.getDefault());
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                } catch (Exception ignored) { }
                try {
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) { if (focus != null) focus.acquire(); }
                        @Override public void onDone(String id) { if (focus != null) focus.release(); }
                        @Override public void onError(String id) { if (focus != null) focus.release(); }
                    });
                } catch (Exception ignored) { }
                synchronized (pending) {
                    for (String s : pending) say(s, false);
                    pending.clear();
                }
            }
        });
    }

    /** Speaks now. flush=true cuts off anything already being spoken (used for urgent alerts). */
    void speak(String text, boolean flush) {
        if (text == null || text.trim().isEmpty()) return;
        if (!ready) { synchronized (pending) { if (pending.size() < 4) pending.add(text); } return; }
        say(text, flush);
    }

    private void say(String text, boolean flush) {
        try { tts.speak(text, flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, "rtr-" + text.hashCode()); }
        catch (Exception ignored) { }
    }

    boolean isSpeaking() { try { return tts.isSpeaking(); } catch (Exception e) { return false; } }

    void stop() { try { tts.stop(); } catch (Exception ignored) { } }

    void shutdown() { try { tts.stop(); tts.shutdown(); } catch (Exception ignored) { } }

    /** "Good morning" / "Good afternoon" / "Good evening" for the rider's local time. */
    static String greeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 12) return "Good morning";
        if (hour < 17) return "Good afternoon";
        return "Good evening";
    }
}
