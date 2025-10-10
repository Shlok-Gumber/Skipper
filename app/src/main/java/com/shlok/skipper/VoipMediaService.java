package com.shlok.skipper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;

public class VoipMediaService extends Service {

    private static final String TAG = "VoipMediaService";
    private static final String CHANNEL_ID = "voip_media_channel";

    private MediaPlayer player;
    private AudioManager audioManager;
    private int previousMusicVolume = -1;

    private VolumeButtonReceiver volumeButtonReceiver;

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

        registerVolumeReceiver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "Service started");

        if (intent != null && "STOP".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        previousMusicVolume = intent != null ? intent.getIntExtra("PREVIOUS_VOLUME", -1) : -1;

        muteMusicStream();
        syncVoipVolume();

        setupAndPlayAudio();
        return START_STICKY;
    }

    private void muteMusicStream() {
        if (audioManager != null) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                Log.i(TAG, "Muted music stream");
            } catch (Exception e) {
                Log.e(TAG, "Error muting music stream: " + e.getMessage());
            }
        }
    }

    private void syncVoipVolume() {
        if (audioManager != null && previousMusicVolume >= 0) {
            int maxMusic = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int maxVoip = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);

            int mappedVoip = (int) ((previousMusicVolume / (float) maxMusic) * maxVoip);
            audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, mappedVoip, 0);

            Log.i(TAG, "Synced VOIP volume to passed music volume: " + mappedVoip);
        }
    }

    private void setupAndPlayAudio() {
        try {
            if (player != null) {
                player.stop();
                player.release();
                player = null;
            }

            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());

            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.sample_audio);
            if (afd == null) {
                Log.e(TAG, "Audio resource not found");
                stopSelf();
                return;
            }

            player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            player.setLooping(true);

            player.setOnPreparedListener(MediaPlayer::start);

            player.setOnErrorListener((mp, what, extra) -> {
                Log.e(TAG, "MediaPlayer error: " + what + ", extra: " + extra);
                stopSelf();
                return true;
            });

            player.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "setupAndPlayAudio exception: " + e.getMessage());
            stopSelf();
        }
    }

    private void startForegroundWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "VOIP Media Service",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("VOIP Session Active")
                .setContentText("Playing custom VOIP stream")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build();

        startForeground(1, notification);
    }

    private void registerVolumeReceiver() {
        volumeButtonReceiver = new VolumeButtonReceiver();
        registerReceiver(volumeButtonReceiver, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
    }

    private class VolumeButtonReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!"android.media.VOLUME_CHANGED_ACTION".equals(intent.getAction())) return;

            if (audioManager == null) return;

            // Always re-mute music
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);

            int voipMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
            int voipVol = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL);

            int newVoipVolume = voipVol;
            if (intent.hasExtra("android.media.EXTRA_VOLUME_STREAM_VALUE")) {
                int requestedVolume = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", voipVol);

                // Adjust VOIP volume only if changed
                if (requestedVolume != voipVol) {
                    newVoipVolume = Math.max(0, Math.min(voipMax, requestedVolume));
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, newVoipVolume, 0);
                    Log.i(TAG, "🔊 VOIP volume changed: " + newVoipVolume + "/" + voipMax);
                }
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        if (player != null) {
            try {
                if (player.isPlaying()) player.stop();
                player.reset();
                player.release();
            } catch (Exception ignored) {}
            player = null;
        }

        if (audioManager != null) {
            try {
                audioManager.setMode(AudioManager.MODE_NORMAL);
                audioManager.setSpeakerphoneOn(false);

                if (previousMusicVolume != -1) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previousMusicVolume, 0);
                    Log.i(TAG, "Restored music volume: " + previousMusicVolume);
                }
            } catch (Exception ignored) {}
        }

        if (volumeButtonReceiver != null) {
            unregisterReceiver(volumeButtonReceiver);
            volumeButtonReceiver = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
