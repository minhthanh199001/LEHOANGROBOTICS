package com.ainirobot.robotos.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AdMediaManager {
    private static final String TAG = "AdMediaManager";
    private static final String PREF_NAME = "lehoang_prefs";
    private static final String KEY_ADS_ENABLED = "ads_enabled";
    private static final String KEY_ADS_FILES = "ads_file_names";
    private static final String KEY_ADS_INTERVAL = "ads_interval_sec";
    private static final int DEFAULT_INTERVAL_SEC = 5;
    private static final AdMediaManager INSTANCE = new AdMediaManager();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService downloads = Executors.newSingleThreadExecutor();
    private volatile Context appContext;

    private AdMediaManager() { }

    public static AdMediaManager getInstance() {
        return INSTANCE;
    }

    public void init(Context context) {
        if (context != null) appContext = context.getApplicationContext();
    }

    public boolean isAdsEnabled() {
        Context context = appContext;
        return context != null && preferences(context).getBoolean(KEY_ADS_ENABLED, true);
    }

    public int getIntervalSec() {
        Context context = appContext;
        return context == null ? DEFAULT_INTERVAL_SEC
                : Math.max(2, preferences(context).getInt(KEY_ADS_INTERVAL, DEFAULT_INTERVAL_SEC));
    }

    public List<File> getCachedAdFiles() {
        List<File> files = new ArrayList<>();
        Context context = appContext;
        if (context == null) return files;

        File directory = new File(context.getFilesDir(), "ads");
        try {
            JSONArray names = new JSONArray(preferences(context).getString(KEY_ADS_FILES, "[]"));
            for (int index = 0; index < names.length(); index++) {
                String name = names.optString(index, "");
                if (!isFileName(name)) continue;
                File file = new File(directory, name);
                if (file.isFile() && file.length() > 0) files.add(file);
            }
        } catch (JSONException error) {
            Log.w(TAG, "Stored advertisement list is invalid", error);
        }
        return files;
    }

    public void syncFromCloudJson(Context context, String payload, Runnable onComplete) {
        if (context != null) init(context);
        Context app = appContext;
        if (app == null || TextUtils.isEmpty(payload)) return;

        downloads.execute(() -> {
            try {
                sync(app, new JSONObject(payload));
            } catch (IOException | JSONException error) {
                Log.w(TAG, "Could not sync advertisements", error);
            } finally {
                if (onComplete != null) mainHandler.post(onComplete);
            }
        });
    }

    private void sync(Context context, JSONObject settings) throws IOException {
        File directory = new File(context.getFilesDir(), "ads");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Could not create advertisement directory");
        }
        JSONArray names = new JSONArray();
        Set<String> keep = new HashSet<>();
        JSONArray ads = settings.optJSONArray("ads");
        if (ads != null) {
            for (int index = 0; index < ads.length(); index++) {
                JSONObject ad = ads.optJSONObject(index);
                if (ad == null) continue;
                String name = ad.optString("fileName", "");
                String url = ad.optString("url", "");
                if (!isFileName(name) || TextUtils.isEmpty(url)) continue;
                File target = new File(directory, name);
                if (!target.isFile() || target.length() == 0) {
                    try {
                        downloadFile(url, target);
                    } catch (IOException error) {
                        Log.w(TAG, "Could not download advertisement " + name);
                    }
                }
                names.put(name);
                keep.add(name);
            }
        }
        preferences(context).edit()
                .putBoolean(KEY_ADS_ENABLED, settings.optBoolean("enabled", true))
                .putInt(KEY_ADS_INTERVAL, Math.max(2, settings.optInt("intervalSec", DEFAULT_INTERVAL_SEC)))
                .putString(KEY_ADS_FILES, names.toString())
                .apply();
        File[] cachedFiles = directory.listFiles();
        if (cachedFiles != null) {
            for (File cached : cachedFiles) {
                if (cached.isFile() && !keep.contains(cached.getName()) && !cached.delete()) {
                    Log.w(TAG, "Could not remove expired advertisement " + cached.getName());
                }
            }
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    private static boolean isFileName(String name) {
        return !name.isEmpty() && !name.equals(".") && !name.equals("..")
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0;
    }

    private static void downloadFile(String url, File target) throws IOException {
        java.net.URLConnection source = new URL(url).openConnection();
        if (!(source instanceof HttpURLConnection)) throw new IOException("Expected HTTP URL");
        HttpURLConnection connection = (HttpURLConnection) source;
        File temporary = null;
        try {
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(12000);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("Advertisement download failed");
            }
            temporary = File.createTempFile("advertisement-", ".part", target.getParentFile());
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            if (temporary.length() == 0 || !temporary.renameTo(target)) {
                throw new IOException("Could not save advertisement");
            }
        } finally {
            connection.disconnect();
            if (temporary != null && temporary.isFile()) temporary.delete();
        }
    }
}
