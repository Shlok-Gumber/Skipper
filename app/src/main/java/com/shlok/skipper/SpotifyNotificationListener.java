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

    public static boolean isAdPlaying = false;
    private AudioManager audioManager;
    private int previousVolume = -1;
    private boolean voipActive = false;
    private boolean adPhase = false; // Track if we're in ad phase or post-ad phase
    private String previousSong = null;
    private String lastHandledSong = null;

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

        String currentSong = title + " - " + artist;

        // Ignore repeated detection of the same song
        if (currentSong.equals(lastHandledSong)) return;

        // Ignore old song notifications
        if (currentSong.equals(previousSong)) return;

        // This is a true new song → handle it
        boolean isAdvertisement = artist.toLowerCase().contains("advertisement");

        Log.i(TAG, "🎵 Detected: " + currentSong + (isAdvertisement ? " (AD)" : ""));

        if (isAdvertisement) {
            handleAdDetected();
        } else {
            handleRealSongAfterAd();
        }

        // Update previous songs after handling
        previousSong = lastHandledSong;
        lastHandledSong = currentSong;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if ("com.spotify.music".equals(sbn.getPackageName())) {
            handleCleanup();
        }
    }

    private void handleAdDetected() {
        if (voipActive && adPhase) return; // Already in ad phase

        try {
            if (previousVolume == -1) {
                previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            }

            // Start VOIP service without audio focus (just mute and play)
            Intent intent = new Intent(this, VoipMediaService.class);
            intent.putExtra("PREVIOUS_VOLUME", previousVolume);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }

            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);

            voipActive = true;
            adPhase = true;
            isAdPlaying = true;
            Log.i(TAG, "🔇 AD PHASE: Spotify muted, VOIP started (no focus request yet)");
        } catch (Exception e) {
            Log.e(TAG, "❌ Error during ad handling: " + e.getMessage());
        }
    }

    private void handleRealSongAfterAd() {
        if (!voipActive || !adPhase) {
            // No active VOIP or not in ad phase - nothing to do
            return;
        }

        try {
            // Real song detected after ad - request audio focus to pause Spotify
            Intent focusIntent = new Intent(this, VoipMediaService.class);
            focusIntent.setAction(VoipMediaService.ACTION_REQUEST_FOCUS);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(focusIntent);
            } else {
                startService(focusIntent);
            }

            adPhase = false; // Exit ad phase, enter post-ad phase
            isAdPlaying = false;
            Log.i(TAG, "🎯 POST-AD PHASE: Real song detected - audio focus requested to pause Spotify");
            Log.i(TAG, "⏳ VOIP will continue until audio completes, then release focus");

        } catch (Exception e) {
            Log.e(TAG, "❌ Error requesting audio focus: " + e.getMessage());
        }
    }

    private void handleCleanup() {
        if (!voipActive && previousVolume == -1) return;

        new Handler(getMainLooper()).postDelayed(() -> {
            try {
                if (previousVolume != -1) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previousVolume, 0);
                    previousVolume = -1;
                }

                // Stop the VOIP service
                Intent stopIntent = new Intent(this, VoipMediaService.class);
                stopIntent.setAction("STOP");
                stopService(stopIntent);

                voipActive = false;
                adPhase = false;
                Log.i(TAG, "🔊 Spotify notification removed - cleanup completed");
            } catch (Exception e) {
                Log.e(TAG, "❌ Error during cleanup: " + e.getMessage());
            }
        }, 150);
    }

    private String extract(Object o) {
        if (o instanceof String) return (String) o;
        if (o instanceof SpannableString) return o.toString();
        return null;
    }
}