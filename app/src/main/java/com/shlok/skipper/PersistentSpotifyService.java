package com.shlok.skipper;

import static android.service.notification.NotificationListenerService.requestRebind;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

public class PersistentSpotifyService extends Service {

    private static final String CHANNEL_ID = "SpotifyLoggerChannel";
    private static final String TAG = "PersistentSpotifyLogger";
    private final Handler handler = new Handler();
    private static final long CHECK_INTERVAL_MS = 5000; // 5s

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        Log.i(TAG, "✅ PersistentSpotifyService created");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notification = buildNotification();

        try {
            ServiceCompat.startForeground(
                    this,
                    1,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            );
            Log.i(TAG, "🎧 Foreground service started successfully");
        } catch (Exception e) {
            Log.e(TAG, "❌ Failed to start foreground: " + e.getMessage());
        }

        startService(new Intent(this, OverlayService.class));

        handler.post(checkRunnable);
        return START_NOT_STICKY;
    }

    private final Runnable checkRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isNotificationServiceEnabled()) {
                Log.w(TAG, "⚠️ SpotifyNotificationListener disabled — will try rebind once...");
                handler.postDelayed(() -> {
                    try {
                        requestRebind(new ComponentName(PersistentSpotifyService.this, SpotifyNotificationListener.class));
                        Log.i(TAG, "🔄 Rebind requested successfully");
                    } catch (Exception e) {
                        Log.e(TAG, "❌ Rebind failed: " + e.getMessage());
                    }
                }, 3000);
            }
            else {
                Log.i(TAG, "✅ SpotifyNotificationListener active");
            }
            handler.postDelayed(this, CHECK_INTERVAL_MS);
        }
    };

    private boolean isNotificationServiceEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Spotify Logger Active")
                .setContentText("Monitoring Spotify playback and ads")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Spotify Logger Background Service",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps Spotify ad muting and notification logging active");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(checkRunnable);
        Log.w(TAG, "⚠️ PersistentSpotifyService destroyed — restarting...");
    }

    // Add this method to your PersistentSpotifyService class

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);

        // ✅ Check if app was actually removed from recents
        SharedPreferences prefs = getSharedPreferences("app_state", MODE_PRIVATE);
        boolean isAppRunning = prefs.getBoolean("is_app_running", false);

        if (!isAppRunning) {
            Log.i("PersistentSpotifyService", "🛑 App removed from recents - stopping all services");

            // Stop all services
            stopService(new Intent(this, VoipMediaService.class));
            stopService(new Intent(this, OverlayService.class));

            // Stop self
            stopSelf();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
