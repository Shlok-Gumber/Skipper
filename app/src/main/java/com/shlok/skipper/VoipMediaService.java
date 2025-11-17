package com.shlok.skipper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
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

public class VoipMediaService extends Service {

    private static final String TAG = "VoipMediaService";
    private static final String CHANNEL_ID = "voip_media_channel";

    public static final String ACTION_REQUEST_FOCUS = "REQUEST_AUDIO_FOCUS";
    public static final String ACTION_RELEASE_FOCUS = "RELEASE_AUDIO_FOCUS";

    private MediaPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasFocus = false;

    private int previousVolume = -1;

    private File[] playlist = null;
    private static int currentSongIndex = 0;


    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "Service created");

        startForegroundWithNotification();

        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager != null) {
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            audioManager.setSpeakerphoneOn(true);
            Log.i(TAG, "AudioManager set to VOIP mode");
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent != null && intent.hasExtra("PREVIOUS_VOLUME")) {
            previousVolume = intent.getIntExtra("PREVIOUS_VOLUME", -1);
            Log.i(TAG, "🔊 Received previous volume = " + previousVolume);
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

        muteMusicStream();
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

    private void muteMusicStream() {
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            Log.i(TAG, "Muted music stream");
        } catch (Exception ignored) {}
    }

    // ⭐⭐ RESTORE ORIGINAL VOLUME
    private void restoreVolume() {
        try {
            if (previousVolume != -1) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previousVolume, 0);
                Log.i(TAG, "🔊 Restored volume to " + previousVolume);
                previousVolume = -1;
            }
        } catch (Exception ignored) {}
    }

    private void setupAndPlayAudio() {
        try {
            // First load playlist if not loaded yet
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

            File[] files = songsFolder.listFiles((dir, name) ->
                    name.toLowerCase().endsWith(".mp3")
            );

            if (files == null || files.length == 0) {
                Log.e(TAG, "❌ No mp3 files found inside /files/songs/");
                playlist = new File[0];
                return;
            }

            // ⭐ Read ranks from SharedPreferences
            android.content.SharedPreferences prefs =
                    getSharedPreferences("song_ranks", MODE_PRIVATE);

            // ⭐ Sort files by rank ascending
            java.util.Arrays.sort(files, (f1, f2) -> {
                int r1 = prefs.getInt(f1.getName(), Integer.MAX_VALUE);
                int r2 = prefs.getInt(f2.getName(), Integer.MAX_VALUE);
                return Integer.compare(r1, r2);
            });

            playlist = files;
        } catch (Exception e) {
            Log.e(TAG, "❌ Failed to load playlist: " + e.getMessage());
            playlist = new File[0];
        }
    }

}
