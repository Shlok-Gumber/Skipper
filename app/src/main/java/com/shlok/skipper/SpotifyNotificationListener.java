package com.shlok.skipper;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.SpannableString;
import android.util.Log;

public class SpotifyNotificationListener extends NotificationListenerService {

    private static final String TAG = "SpotifyLogger";

    private AudioManager audioManager;
    private int previousVolume = -1;
    private boolean voipActive = false;

    private String lastTrackIdentifier = "";
    private long lastNotificationTime = 0;
    private static final long DEBOUNCE_DELAY_MS = 500;
    private boolean lastVoipState = false;

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        Log.i(TAG, "🎧 SpotifyNotificationListener created");
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "✅ SpotifyNotificationListener active");
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        new Handler(getMainLooper()).postDelayed(() -> {
            try {
                requestRebind(new ComponentName(this, SpotifyNotificationListener.class));
                Log.i(TAG, "🔄 Rebind requested after disconnect");
            } catch (Exception e) {
                Log.e(TAG, "❌ Rebind failed: " + e.getMessage());
            }
        }, 3000);
    }


    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (!"com.spotify.music".equals(sbn.getPackageName())) return;

        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;

        String title = extract(extras.get("android.title"));
        String artist = extract(extras.get("android.text"));

        if (title == null || artist == null) return;

        String trackIdentifier = title.trim() + " - " + artist.trim();

        boolean isTargetArtist = artist.toLowerCase().contains("eminem");

        long now = System.currentTimeMillis();
        if (now - lastNotificationTime < DEBOUNCE_DELAY_MS) return;

        lastNotificationTime = now;

        // Only process if VOIP state should change
        if (isTargetArtist != lastVoipState || !trackIdentifier.equals(lastTrackIdentifier)) {
            lastTrackIdentifier = trackIdentifier;
            lastVoipState = isTargetArtist;

            Log.i(TAG, "🎵 Detected: " + title + " - " + artist + (isTargetArtist ? " (TARGET)" : ""));

            if (isTargetArtist) {
                handleMuteAndVoipStart();
            } else {
                handleUnmuteAndVoipStop();
            }
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if ("com.spotify.music".equals(sbn.getPackageName())) {
            handleUnmuteAndVoipStop();
        }
    }

    private void handleMuteAndVoipStart() {
        if (voipActive) return; // already active

        try {
            if (previousVolume == -1) {
                previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            }

            Intent intent = new Intent(this, VoipMediaService.class);
            intent.putExtra("PREVIOUS_VOLUME", previousVolume);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }

            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);

            voipActive = true;
            Log.i(TAG, "🔇 Spotify muted (no pause), VOIP started");
        } catch (Exception e) {
            Log.e(TAG, "❌ Error muting/starting VOIP: " + e.getMessage());
        }
    }

    private void handleUnmuteAndVoipStop() {
        if (!voipActive && previousVolume == -1) return;

        new Handler(getMainLooper()).postDelayed(() -> {
            try {
                if (previousVolume != -1) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previousVolume, 0);
                    previousVolume = -1;
                }

                stopService(new Intent(this, VoipMediaService.class).setAction("STOP"));
                voipActive = false;
                Log.i(TAG, "🔊 Spotify unmuted, VOIP stopped");
            } catch (Exception e) {
                Log.e(TAG, "❌ Error restoring volume/stopping VOIP: " + e.getMessage());
            }
        }, 150);
    }

    private String extract(Object o) {
        if (o instanceof String) return (String) o;
        if (o instanceof SpannableString) return o.toString();
        return null;
    }
}
