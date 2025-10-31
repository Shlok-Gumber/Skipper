package com.shlok.skipper;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.FormBody;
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
                        if (jsonObject.has("tracks") && jsonObject.getJSONObject("tracks").getJSONArray("items").length() > 0) {
                            String link = jsonObject
                                    .getJSONObject("tracks")
                                    .getJSONArray("items")
                                    .getJSONObject(0)
                                    .getJSONObject("external_urls")
                                    .getString("spotify");

                            Log.d("SpotifyLink", "Song found: " + link);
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
}
