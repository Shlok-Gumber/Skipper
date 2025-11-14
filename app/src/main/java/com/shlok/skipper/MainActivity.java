package com.shlok.skipper;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class MainActivity extends AppCompatActivity {

    Button buttonEnable;

    private static final String CLIENT_ID = "860b979c7b354331ace73a1d5ff388c5";
    private static final String CLIENT_SECRET = "a75b4139f912478c9372eb27c73fd218";
    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";

    private OkHttpClient client = new OkHttpClient();
    private String accessToken = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(this)) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } else {
                startService(new Intent(this, OverlayService.class));
            }
        } else {
            startService(new Intent(this, OverlayService.class));
        }

        buttonEnable = findViewById(R.id.buttonEnable); // ✅ ensure it's initialized

        requestBatteryExemption();
        requestNotificationPermission();
        ensureNotificationAccess();

        Intent serviceIntent = new Intent(this, PersistentSpotifyService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            startForegroundService(serviceIntent);
        else
            startService(serviceIntent);

        EditText editTextSong = findViewById(R.id.editTextSong);
        Button buttonSearch = findViewById(R.id.buttonSearch);

        // Fetch token once when app starts
        fetchAccessToken();

        buttonSearch.setOnClickListener(v -> {
            String query = editTextSong.getText().toString().trim();
            if (!query.isEmpty()) {
                if (accessToken != null) {
                    searchSpotifySong(query);
                } else {
                    Toast.makeText(MainActivity.this, "Fetching token... please wait", Toast.LENGTH_SHORT).show();
                    fetchAccessToken();
                }
            }
        });
    }

    private void requestBatteryExemption() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            }
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
            }
        }
    }

    private void ensureNotificationAccess() {
        buttonEnable.setOnClickListener(v -> {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        });
    }

    private void fetchAccessToken() {
        String credentials = CLIENT_ID + ":" + CLIENT_SECRET;
        String basicAuth = "Basic " + Base64.encodeToString(credentials.getBytes(), Base64.NO_WRAP);

        RequestBody body = new FormBody.Builder()
                .add("grant_type", "client_credentials")
                .build();

        Request request = new Request.Builder()
                .url(TOKEN_URL)
                .header("Authorization", basicAuth)
                .post(body)
                .build();

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e("SpotifyAuth", "Failed to get token: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (response.isSuccessful()) {
                    String res = response.body().string();
                    try {
                        JSONObject jsonObject = new JSONObject(res);
                        accessToken = jsonObject.getString("access_token");
                        Log.d("SpotifyAuth", "Token acquired successfully!");
                    } catch (JSONException e) {
                        Log.e("SpotifyAuth", "Failed to parse token JSON: " + e.getMessage());
                    }
                } else {
                    Log.e("SpotifyAuth", "Token request failed: " + response.code());
                }
            }
        });
    }

    private void searchSpotifySong(String songName) {
        String url = "https://api.spotify.com/v1/search?q=" + Uri.encode(songName) + "&type=track&limit=5";

        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + accessToken)
                .build();

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e("SpotifySearch", "Error: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String result = response.body().string();
                if (response.isSuccessful()) {
                    try {
                        JSONObject jsonObject = new JSONObject(result);
                        if (jsonObject.has("tracks") &&
                                jsonObject.getJSONObject("tracks").getJSONArray("items").length() > 0) {

                            String link = jsonObject
                                    .getJSONObject("tracks")
                                    .getJSONArray("items")
                                    .getJSONObject(0)
                                    .getJSONObject("external_urls")
                                    .getString("spotify");

                            String title = jsonObject
                                    .getJSONObject("tracks")
                                    .getJSONArray("items")
                                    .getJSONObject(0)
                                    .getString("name");


                            Log.d("SpotifyLink", "Song found: " + link);

                            // Now call the Spotify Downloader API
                            callSpotifyDownloader(link, title);

                        } else {
                            Log.d("SpotifyLink", "No song found for query: " + songName);
                        }
                    } catch (JSONException e) {
                        Log.e("SpotifySearch", "JSON Parse error: " + e.getMessage());
                    }
                } else {
                    Log.e("SpotifySearch", "Request failed with code: " + response.code());
                }
            }
        });
    }

    private void callSpotifyDownloader(String songLink, String title) {
        OkHttpClient downloaderClient = new OkHttpClient();

        String encodedUrl = Uri.encode(songLink);

        Request request = new Request.Builder()
                .url("https://spotify-downloader12.p.rapidapi.com/convert?urls=" + encodedUrl)
                .post(RequestBody.create(null, new byte[0]))
                .addHeader("x-rapidapi-key", "374c9baa62msh97c20b999ba2b6ep103f23jsn7bb9fa7dda74")
                .addHeader("x-rapidapi-host", "spotify-downloader12.p.rapidapi.com")
                .addHeader("Content-Type", "application/json")
                .build();

        downloaderClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e("SpotifyDownloader", "Error: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String res = response.body().string();
                if (response.isSuccessful()) {
                    try {
                        JSONObject json = new JSONObject(res);
                        if (!json.getBoolean("error")) {
                            String downloadUrl = json.getString("url");

                            String songTitle = title;

                            downloadFileInternal(downloadUrl, songTitle + ".mp3");
                        } else {
                            Log.e("SpotifyDownloader", "API returned error: " + res);
                        }
                    } catch (Exception e) {
                        Log.e("SpotifyDownloader", "Parse error: " + e.getMessage() + " | Response: " + res);
                    }
                } else {
                    Log.e("SpotifyDownloader", "Request failed: " + response.code() + " | Body: " + res);
                }
            }
        });
    }

    private String extractSongTitle(String songLink) {
        try {
            Uri uri = Uri.parse(songLink);
            String lastSegment = uri.getLastPathSegment();
            if (lastSegment != null && !lastSegment.isEmpty()) {
                return lastSegment;
            }
        } catch (Exception ignored) {}
        return "song";
    }

    private void downloadFileInternal(String fileUrl, String fileName) {
        OkHttpClient client = new OkHttpClient();

        Request request = new Request.Builder()
                .url(fileUrl)
                .build();

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e("SpotifyDownloader", "Download failed: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (!response.isSuccessful()) {
                    Log.e("SpotifyDownloader", "Download failed: " + response.code());
                    return;
                }

                File songsDir = new File(getFilesDir(), "songs");
                if (!songsDir.exists()) {
                    songsDir.mkdirs();
                }

                // Create file
                File songFile = new File(songsDir, fileName);


                try (InputStream in = response.body().byteStream();
                     FileOutputStream out = new FileOutputStream(songFile)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                    }
                    out.flush();

                    runOnUiThread(() ->
                            Toast.makeText(MainActivity.this,
                                    "Saved: " + songFile.getAbsolutePath(),
                                    Toast.LENGTH_LONG).show()
                    );

                    Log.d("SpotifyDownloader", "Downloaded to " + songFile.getAbsolutePath());
                } catch (Exception e) {
                    Log.e("SpotifyDownloader", "File write error: " + e.getMessage());
                }
            }
        });
    }

}

