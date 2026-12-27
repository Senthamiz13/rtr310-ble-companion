package com.rtrlink.android;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.List;

/** Sends the current song to the cluster. Needs notification access, the same permission navigation uses. */
final class MusicLink {
    private final Context context;
    private final AppSettings settings;
    private final PhoneIntegration.Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaSessionManager sessions;
    private MediaController controller;
    private boolean listening;
    private String sentSong = "";
    private Boolean sentPlaying;

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = this::pick;
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata metadata) { schedule(); }
        @Override public void onPlaybackStateChanged(PlaybackState state) { schedule(); }
        @Override public void onSessionDestroyed() { attach(null); }
    };
    private final Runnable push = this::pushNow;

    MusicLink(Context context, AppSettings settings, PhoneIntegration.Host host) {
        this.context = context;
        this.settings = settings;
        this.host = host;
    }

    /** Safe to call often: it does nothing until notification access is granted. */
    void start() {
        main.post(() -> {
            if (listening) { resend(); return; }
            sessions = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (sessions == null) return;
            ComponentName listener = new ComponentName(context, NavNotificationListener.class);
            try {
                sessions.addOnActiveSessionsChangedListener(sessionsListener, listener);
                listening = true;
                resend();
                java.util.List<MediaController> active = sessions.getActiveSessions(listener);
                Log.i("RTRLinkMusic", "start: active sessions = " + (active == null ? "null" : active.size()));
                pick(active);
            } catch (SecurityException e) { Log.w("RTRLinkMusic", "start: no notification access", e); }
        });
    }

    void stop() {
        main.removeCallbacks(push);
        attach(null);
        if (listening && sessions != null) sessions.removeOnActiveSessionsChangedListener(sessionsListener);
        listening = false;
    }

    private void resend() { sentSong = ""; sentPlaying = null; schedule(); }

    /** Re-send the current song + state to the cluster now. Called when the rider uses a music
     *  control and when an alert finishes and music resumes, so the display reappears. */
    void refresh() { main.post(this::resend); }

    private void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                if (best == null) best = c;
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) { best = c; break; }
            }
        }
        attach(best);
        schedule();
    }

    private void attach(MediaController next) {
        if (controller != null) controller.unregisterCallback(callback);
        controller = next;
        if (controller != null) controller.registerCallback(callback, main);
        Log.i("RTRLinkMusic", "attach: controller = " + (next == null ? "null" : next.getPackageName()));
    }

    /** Players fire several updates per song change, so wait for them to settle. */
    private void schedule() { main.removeCallbacks(push); main.postDelayed(push, 400); }

    private void pushNow() {
        if (controller == null || !settings.on(AppSettings.SHOW_MUSIC) || !host.isBikeConnected()) {
            Log.i("RTRLinkMusic", "pushNow skip: controller=" + (controller != null)
                    + " showMusic=" + settings.on(AppSettings.SHOW_MUSIC) + " connected=" + host.isBikeConnected());
            return;
        }
        PlaybackState state = controller.getPlaybackState();
        boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        MediaMetadata data = controller.getMetadata();
        String title = text(data, MediaMetadata.METADATA_KEY_TITLE), artist = text(data, MediaMetadata.METADATA_KEY_ARTIST);
        String album = text(data, MediaMetadata.METADATA_KEY_ALBUM);
        String song = title + "\n" + artist + "\n" + album;
        Log.i("RTRLinkMusic", "pushNow: title='" + title + "' playing=" + playing);
        if (!title.isEmpty() && !song.equals(sentSong)) {
            sentSong = song;
            // Same order as the capture: title, artist, album, then play state.
            host.sendToBike(BikeProtocol.musicTitleFrame(BikeProtocol.isReadable(title) ? title : "Now playing"), "music_title_0x62");
            host.sendToBike(BikeProtocol.musicArtistFrame(artist), "music_artist_0x63");
            host.sendToBike(BikeProtocol.musicAlbumFrame(album), "music_album_0x61");
            sentPlaying = null;
        }
        if (sentPlaying == null || sentPlaying != playing) {
            sentPlaying = playing;
            long posMs = state == null ? 0 : state.getPosition();
            long durMs = data == null ? 0 : data.getLong(MediaMetadata.METADATA_KEY_DURATION);
            int curSec = (int) Math.max(0, posMs / 1000), totSec = (int) Math.max(0, durMs / 1000);
            host.sendToBike(BikeProtocol.musicStateFrame(playing, curSec / 60, curSec % 60,
                    totSec / 60, totSec % 60, volumePercent()), "music_state_0x60");
        }
    }

    /** TRUE if the tracked session is playing, FALSE if paused/stopped, null if unknown. Used by the
     *  handlebar toggle so it can send an explicit PLAY or PAUSE instead of the flaky play/pause key. */
    Boolean playing() {
        MediaController c = controller;
        if (c == null) return null;
        PlaybackState s = c.getPlaybackState();
        if (s == null) return null;
        int st = s.getState();
        return (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) ? Boolean.TRUE : Boolean.FALSE;
    }

    /** Current media volume as a percentage, like TVS's getMediaVolumePercentage(). */
    private int volumePercent() {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return 0;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return max <= 0 ? 0 : Math.round(100f * am.getStreamVolume(AudioManager.STREAM_MUSIC) / max);
    }

    private static String text(MediaMetadata data, String key) {
        String value = data == null ? null : data.getString(key);
        return value == null ? "" : value.trim();
    }
}
