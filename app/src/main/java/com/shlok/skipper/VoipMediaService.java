package com.shlok.skipper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import android.view.KeyEvent;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class VoipMediaService extends Service {

    private static final String TAG = "VoipMediaService";
    private static final String CHANNEL_ID = "voip_media_channel";

    public static final String ACTION_REQUEST_FOCUS = "REQUEST_AUDIO_FOCUS";
    public static final String ACTION_RELEASE_FOCUS = "RELEASE_AUDIO_FOCUS";

    private MediaPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasFocus = false;

    private int previousMusicVolume = -1;      // ⭐ Always save MUSIC volume
    private int previousVoiceVolume = -1;      // ⭐ Save VOICE_CALL volume for Bluetooth
    private boolean isBluetoothConnected = false; // ⭐ Track Bluetooth state

    private File[] playlist = null;
    private static int currentSongIndex = 0;


    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "Service created");

        startForegroundWithNotification();

        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        if (audioManager != null) {
            isBluetoothConnected = isBluetoothDeviceConnected(); // ⭐ Check on startup
            routeAudioForVoip();
        }
    }


    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent != null && intent.hasExtra("PREVIOUS_VOLUME")) {
            previousMusicVolume = intent.getIntExtra("PREVIOUS_VOLUME", -1);
            Log.i(TAG, "🔊 Received previous MUSIC volume = " + previousMusicVolume);
        }

        if (intent != null) {
            String action = intent.getAction();

            if ("STOP".equals(action)) {
                restoreVolume();   //⭐⭐ bring back original volume
                releaseAudioFocus();
                stopSelf();
                return START_NOT_STICKY;
            }

            if (ACTION_REQUEST_FOCUS.equals(action)) {
                requestAudioFocus();
                return START_STICKY;
            }

            if (ACTION_RELEASE_FOCUS.equals(action)) {
                releaseAudioFocus();
                restoreVolume();
                return START_STICKY;
            }
        }

        muteAudioStream(); // ⭐ Updated method name
        setupAndPlayAudio();

        return START_STICKY;
    }

    private void requestAudioFocus() {
        if (audioManager == null || hasFocus) return;

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();

                audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(attributes)
                        .setWillPauseWhenDucked(true)
                        .setOnAudioFocusChangeListener(fc -> {})
                        .build();

                int result = audioManager.requestAudioFocus(audioFocusRequest);
                hasFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            } else {
                int result = audioManager.requestAudioFocus(
                        fc -> {},
                        AudioManager.STREAM_VOICE_CALL,
                        AudioManager.AUDIOFOCUS_GAIN
                );
                hasFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            }

        } catch (Exception ignored) {}
    }

    private void releaseAudioFocus() {
        if (audioManager == null || !hasFocus) return;

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest != null)
                    audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else {
                audioManager.abandonAudioFocus(null);
            }
            hasFocus = false;
        } catch (Exception ignored) {}
    }

    // ⭐⭐ MUTE BOTH STREAMS - Save both volumes
    private void muteAudioStream() {
        try {
            // Always save and mute MUSIC stream (Spotify uses this)
            int musicVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (previousMusicVolume == -1) {
                previousMusicVolume = musicVolume;
            }
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            Log.i(TAG, "🔇 Muted MUSIC stream - previous: " + previousMusicVolume);

            // If Bluetooth, also mute VOICE_CALL stream
            if (isBluetoothConnected) {
                int voiceCallVolume = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL);
                if (previousVoiceVolume == -1) {
                    previousVoiceVolume = voiceCallVolume;
                }
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, 0, 0);
                Log.i(TAG, "🔇 Muted VOICE_CALL stream (Bluetooth) - previous: " + previousVoiceVolume);
            }
        } catch (Exception e) {
            Log.e(TAG, "❌ Error muting stream: " + e.getMessage());
        }
    }

    // ⭐⭐ RESTORE BOTH VOLUMES AND AUDIO ROUTING
    private void restoreVolume() {
        try {
            // ⭐ FIRST: Stop Bluetooth SCO completely
            audioManager.stopBluetoothSco();
            audioManager.setBluetoothScoOn(false);
            Log.i(TAG, "🔵 Stopped Bluetooth SCO");

            // ⭐ SECOND: Reset everything to normal
            audioManager.setSpeakerphoneOn(false);
            audioManager.setMode(AudioManager.MODE_NORMAL);
            Log.i(TAG, "🔄 Set audio mode to NORMAL, speakerphone OFF");

            // ⭐ THIRD: Force re-check if Bluetooth A2DP is available
            boolean hasBluetoothA2dp = audioManager.isBluetoothA2dpOn();
            Log.i(TAG, "🔵 Bluetooth A2DP available: " + hasBluetoothA2dp);

            // ⭐ FOURTH: Wait longer for audio routing to settle
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {}

            // ⭐ FIFTH: Restore MUSIC volume with SHOW_UI flag to force update
            if (previousMusicVolume != -1) {
                audioManager.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        previousMusicVolume,
                        AudioManager.FLAG_SHOW_UI
                );
                Log.i(TAG, "🔊 Restored MUSIC volume to " + previousMusicVolume + " with UI flag");
                previousMusicVolume = -1;
            }

            // Restore VOICE_CALL if needed
            if (previousVoiceVolume != -1) {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, previousVoiceVolume, 0);
                Log.i(TAG, "🔊 Restored VOICE_CALL volume to " + previousVoiceVolume);
                previousVoiceVolume = -1;
            }

            // ⭐ SIXTH: Extra delay before resuming Spotify
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {}

        } catch (Exception e) {
            Log.e(TAG, "❌ Error restoring volume: " + e.getMessage());
        }
    }

    private void setupAndPlayAudio() {
        try {
            routeAudioForVoip();
            if (playlist == null) {
                loadPlaylist();
            }

            if (playlist.length == 0) {
                Log.e(TAG, "❌ No songs available. Cannot play VOIP music.");
                stopSelf();
                return;
            }

            if(currentSongIndex >= playlist.length) currentSongIndex = 0;

            File songToPlay = playlist[currentSongIndex];
            Log.i(TAG, "🎵 Playing song: " + songToPlay.getName());

            if (player != null) {
                player.stop();
                player.release();
            }

            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());

            player.setDataSource(songToPlay.getAbsolutePath());

            player.setOnPreparedListener(MediaPlayer::start);

            player.setOnCompletionListener(mp -> {

                Log.i(TAG, "🎵 Finished: " + songToPlay.getName());

                if (SpotifyNotificationListener.isAdPlaying) {

                    currentSongIndex = (currentSongIndex + 1) % playlist.length;

                    Log.i(TAG, "🔁 Ad STILL playing → moving to NEXT song (#" +
                            currentSongIndex + ")");

                    setupAndPlayAudio();
                    return;
                }

                // Song did not finish → keep same index
                currentSongIndex = (currentSongIndex + 1) % playlist.length;
                Log.i(TAG, "🎵 Ad ended mid-song → KEEPING index: " +
                        currentSongIndex);

                restoreVolume();
                releaseAudioFocus();
                resumeSpotify();
                stopSelf();
            });

            player.prepareAsync();

        } catch (Exception e) {
            Log.e(TAG, "❌ Error in setupAndPlayAudio: " + e.getMessage());
            restoreVolume();
            releaseAudioFocus();
            stopSelf();
        }
    }


    private void startForegroundWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "VOIP Media Service",
                    NotificationManager.IMPORTANCE_LOW
            );

            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("VOIP Session Active")
                .setContentText("Playing custom VOIP stream")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build();

        startForeground(1, notification);
    }

    private void resumeSpotify() {
        try {
            Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON);
            i.setPackage("com.spotify.music");

            i.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY));
            sendOrderedBroadcast(i, null);

            i.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY));
            sendOrderedBroadcast(i, null);

            Log.i(TAG, "▶️ Sent PLAY button to Spotify");

        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        restoreVolume();   //⭐⭐ restore even if killed
        releaseAudioFocus();

        if (player != null) {
            if (player.isPlaying()) player.stop();
            player.release();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void loadPlaylist() {
        try {
            File songsFolder = new File(getFilesDir(), "songs");
            if (!songsFolder.exists()) {
                songsFolder.mkdirs();
            }

            // ⭐ Read ranks from SharedPreferences
            SharedPreferences prefs = getSharedPreferences("song_ranks", MODE_PRIVATE);
            Map<String, ?> allRanks = prefs.getAll();

            if (allRanks.isEmpty()) {
                Log.i(TAG, "ℹ️ No ranked songs found");
                playlist = new File[0];
                return;
            }

            // ⭐ Create list of ranked song files that actually exist
            List<Map.Entry<File, Integer>> rankedFiles = new ArrayList<>();

            for (Map.Entry<String, ?> entry : allRanks.entrySet()) {
                String songName = entry.getKey();
                int rank = (Integer) entry.getValue();

                File songFile = new File(songsFolder, songName);

                // Only include if file exists and is an mp3
                if (songFile.exists() && songName.toLowerCase().endsWith(".mp3")) {
                    rankedFiles.add(new AbstractMap.SimpleEntry<>(songFile, rank));
                } else {
                    Log.w(TAG, "⚠️ Ranked song not found: " + songName);
                }
            }

            if (rankedFiles.isEmpty()) {
                Log.e(TAG, "❌ No valid ranked mp3 files found");
                playlist = new File[0];
                return;
            }

            // ⭐ Sort by rank (ascending: 1, 2, 3, ...)
            rankedFiles.sort(Map.Entry.comparingByValue());

            // ⭐ Convert to File array
            playlist = new File[rankedFiles.size()];
            for (int i = 0; i < rankedFiles.size(); i++) {
                playlist[i] = rankedFiles.get(i).getKey();
            }

            Log.i(TAG, "🎵 Loaded " + playlist.length + " ranked songs in order");

        } catch (Exception e) {
            Log.e(TAG, "❌ Failed to load playlist: " + e.getMessage());
            playlist = new File[0];
        }
    }

    private boolean isBluetoothDeviceConnected() {
        if (audioManager == null) return false;

        // ⭐ Check if any Bluetooth audio device is connected
        // Don't check SCO here - that's only for voice calls
        boolean a2dpConnected = audioManager.isBluetoothA2dpOn();

        Log.i(TAG, "🔵 Bluetooth A2DP connected: " + a2dpConnected);

        return a2dpConnected;
    }

    private void routeAudioForVoip() {
        // ⭐ Re-check Bluetooth state each time we route
        isBluetoothConnected = isBluetoothDeviceConnected();

        if (isBluetoothConnected) {
            Log.i(TAG, "🔵 Bluetooth device detected. Routing audio to Bluetooth.");

            audioManager.setSpeakerphoneOn(false);

            audioManager.startBluetoothSco();
            audioManager.setBluetoothScoOn(true);

            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        } else {
            Log.i(TAG, "📱 No Bluetooth device. Routing audio to speaker/voice.");

            audioManager.setBluetoothScoOn(false);
            audioManager.stopBluetoothSco();

            audioManager.setSpeakerphoneOn(true);
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        }
    }


}