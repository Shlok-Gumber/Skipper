package com.shlok.skipper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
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
import android.support.v4.media.session.MediaSessionCompat;
import android.util.Log;
import android.view.KeyEvent;

import androidx.core.app.NotificationCompat;
import androidx.media.session.MediaButtonReceiver;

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
    public static final String ACTION_PLAY = "ACTION_PLAY";
    public static final String ACTION_PAUSE = "ACTION_PAUSE";

    private MediaPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasFocus = false;
    private boolean isPaused = false;

    private int previousMusicVolume = -1;
    private int previousVoiceVolume = -1;
    private boolean isBluetoothConnected = false;

    private File[] playlist = null;
    private static int currentSongIndex = 0;
    private String currentSongName = "";

    private MediaSessionCompat mediaSession; // ✅ For media-style notification

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "Service created");

        createNotificationChannel();
        initializeMediaSession(); // ✅ Initialize media session

        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        if (audioManager != null) {
            isBluetoothConnected = isBluetoothDeviceConnected();
            routeAudioForVoip();
        }
    }

    // ✅ Initialize MediaSession for media-style notification
    private void initializeMediaSession() {
        mediaSession = new MediaSessionCompat(this, "VoipMediaService");
        mediaSession.setActive(true);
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
                restoreVolume();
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

            if (ACTION_PLAY.equals(action)) {
                handlePlay();
                return START_STICKY;
            }

            if (ACTION_PAUSE.equals(action)) {
                handlePause();
                return START_STICKY;
            }
        }

        muteAudioStream();
        setupAndPlayAudio();

        return START_STICKY;
    }

    private void handlePlay() {
        if (player != null && !player.isPlaying() && isPaused) {
            player.start();
            isPaused = false;
            updateNotification(true);
            Log.i(TAG, "▶️ Resumed playback");
        }
    }

    private void handlePause() {
        if (player != null && player.isPlaying()) {
            player.pause();
            isPaused = true;
            updateNotification(false);
            Log.i(TAG, "⏸️ Paused playback");
        }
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

    private void muteAudioStream() {
        try {
            int musicVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (previousMusicVolume == -1) {
                previousMusicVolume = musicVolume;
            }
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            Log.i(TAG, "🔇 Muted MUSIC stream - previous: " + previousMusicVolume);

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

    private void restoreVolume() {
        try {
            audioManager.stopBluetoothSco();
            audioManager.setBluetoothScoOn(false);
            Log.i(TAG, "🔵 Stopped Bluetooth SCO");

            audioManager.setSpeakerphoneOn(false);
            audioManager.setMode(AudioManager.MODE_NORMAL);
            Log.i(TAG, "🔄 Set audio mode to NORMAL, speakerphone OFF");

            boolean hasBluetoothA2dp = audioManager.isBluetoothA2dpOn();
            Log.i(TAG, "🔵 Bluetooth A2DP available: " + hasBluetoothA2dp);

            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {}

            if (previousMusicVolume != -1) {
                audioManager.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        previousMusicVolume,
                        AudioManager.FLAG_SHOW_UI
                );
                Log.i(TAG, "🔊 Restored MUSIC volume to " + previousMusicVolume + " with UI flag");
                previousMusicVolume = -1;
            }

            if (previousVoiceVolume != -1) {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, previousVoiceVolume, 0);
                Log.i(TAG, "🔊 Restored VOICE_CALL volume to " + previousVoiceVolume);
                previousVoiceVolume = -1;
            }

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
            currentSongName = songToPlay.getName().replace(".mp3", "");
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

            player.setOnPreparedListener(mp -> {
                mp.start();
                isPaused = false;
                updateNotification(true);
            });

            player.setOnCompletionListener(mp -> {

                Log.i(TAG, "🎵 Finished: " + songToPlay.getName());

                if (SpotifyNotificationListener.isAdPlaying) {

                    currentSongIndex = (currentSongIndex + 1) % playlist.length;

                    Log.i(TAG, "🔁 Ad STILL playing → moving to NEXT song (#" +
                            currentSongIndex + ")");

                    setupAndPlayAudio();
                    return;
                }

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

    // ✅ Create HIGH importance notification channel
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "VOIP Media Player",
                    NotificationManager.IMPORTANCE_HIGH // ✅ HIGH importance for top placement
            );
            channel.setDescription("Controls for VOIP music playback");
            channel.setSound(null, null); // ✅ No sound
            channel.setShowBadge(false);

            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    // ✅ Media-style notification with visible controls
    private void updateNotification(boolean isPlaying) {
        // Create play/pause intent
        Intent playPauseIntent = new Intent(this, VoipMediaService.class);
        playPauseIntent.setAction(isPlaying ? ACTION_PAUSE : ACTION_PLAY);

        PendingIntent playPausePendingIntent = PendingIntent.getService(
                this,
                0,
                playPauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        // ✅ Build media-style notification
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(currentSongName.isEmpty() ? "VOIP Music" : currentSongName)
                .setContentText(isPlaying ? "Playing ad blocker music" : "Paused")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0)) // ✅ Show play/pause in collapsed view
                .addAction(
                        isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        isPlaying ? "Pause" : "Play",
                        playPausePendingIntent
                )
                .setOngoing(true) // ✅ Can't be swiped away
                .setPriority(NotificationCompat.PRIORITY_HIGH) // ✅ High priority
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // ✅ Show on lock screen
                .setOnlyAlertOnce(true) // ✅ Don't make sound/vibration on updates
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

        restoreVolume();
        releaseAudioFocus();

        if (player != null) {
            if (player.isPlaying()) player.stop();
            player.release();
        }

        // ✅ Release media session
        if (mediaSession != null) {
            mediaSession.release();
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

            SharedPreferences prefs = getSharedPreferences("song_ranks", MODE_PRIVATE);
            Map<String, ?> allRanks = prefs.getAll();

            if (allRanks.isEmpty()) {
                Log.i(TAG, "ℹ️ No ranked songs found");
                playlist = new File[0];
                return;
            }

            List<Map.Entry<File, Integer>> rankedFiles = new ArrayList<>();

            for (Map.Entry<String, ?> entry : allRanks.entrySet()) {
                String songName = entry.getKey();
                int rank = (Integer) entry.getValue();

                File songFile = new File(songsFolder, songName);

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

            rankedFiles.sort(Map.Entry.comparingByValue());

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

        boolean a2dpConnected = audioManager.isBluetoothA2dpOn();

        Log.i(TAG, "🔵 Bluetooth A2DP connected: " + a2dpConnected);

        return a2dpConnected;
    }

    private void routeAudioForVoip() {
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