package com.example.youtubelauncher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Checks a JSON manifest (or a GitHub Releases "latest" API URL) for a newer
 * APK. No app store, no backend: the URL points at a file you host yourself.
 */
final class UpdateChecker {

    private static final String TAG = "UpdateChecker";
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static final class Result {
        final boolean updateAvailable;
        final String latestVersionName;
        final int latestVersionCode;
        final String apkUrl;
        final String notes;
        final String error;

        Result(boolean updateAvailable, String latestVersionName, int latestVersionCode,
               String apkUrl, String notes, String error) {
            this.updateAvailable = updateAvailable;
            this.latestVersionName = latestVersionName;
            this.latestVersionCode = latestVersionCode;
            this.apkUrl = apkUrl;
            this.notes = notes;
            this.error = error;
        }

        static Result error(String message) {
            return new Result(false, "", 0, "", "", message);
        }
    }

    interface Callback {
        void onResult(Result result);
    }

    private UpdateChecker() {
    }

    static void checkAsync(Context context, String manifestUrl, Callback callback) {
        final int currentCode;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            currentCode = (int) info.getLongVersionCode();
        } catch (Exception e) {
            MAIN.post(() -> callback.onResult(Result.error("Could not read app version")));
            return;
        }
        EXECUTOR.execute(() -> {
            Result result;
            try {
                result = check(manifestUrl, currentCode);
            } catch (Exception e) {
                Log.w(TAG, "Update check failed", e);
                String message = e.getMessage();
                result = Result.error(message == null ? "Update check failed" : message);
            }
            Result finalResult = result;
            MAIN.post(() -> callback.onResult(finalResult));
        });
    }

    private static Result check(String manifestUrl, int currentCode) throws Exception {
        String url = manifestUrl == null ? "" : manifestUrl.trim();
        if (url.isEmpty()) {
            return Result.error("Set an update manifest URL first");
        }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return Result.error("Update URL must start with https://");
        }

        JSONObject json = new JSONObject(httpGet(url));

        String latestName;
        int latestCode;
        String apkUrl;
        String notes;

        if (json.has("tag_name") || json.has("assets")) {
            // GitHub Releases API: https://api.github.com/repos/OWNER/REPO/releases/latest
            latestName = json.optString("tag_name", "").trim();
            if (latestName.startsWith("v") || latestName.startsWith("V")) {
                latestName = latestName.substring(1);
            }
            latestCode = parseVersionCode(json.optString("tag_name", ""), json);
            apkUrl = pickApkUrl(json.optJSONArray("assets"));
            notes = json.optString("body", "").trim();
        } else {
            latestName = firstNonEmpty(json,
                    "versionName", "version_name", "latestVersionName", "name");
            latestCode = json.optInt("versionCode",
                    json.optInt("version_code", json.optInt("latestVersionCode", -1)));
            apkUrl = firstNonEmpty(json, "apkUrl", "apk_url", "url", "downloadUrl", "download_url");
            notes = firstNonEmpty(json, "notes", "releaseNotes", "release_notes", "body", "changelog");
        }

        if (latestCode < 0 && !latestName.isEmpty()) {
            latestCode = parseVersionCode(latestName, json);
        }
        if (latestCode < 0) {
            return Result.error("Manifest has no versionCode");
        }

        boolean available = latestCode > currentCode;
        return new Result(available, latestName, latestCode, apkUrl, notes, null);
    }

    private static String pickApkUrl(JSONArray assets) {
        if (assets == null) {
            return "";
        }
        String fallback = "";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            String name = asset.optString("name", "");
            String download = asset.optString("browser_download_url", "");
            if (download.isEmpty()) {
                continue;
            }
            if (name.endsWith(".apk")) {
                if (name.contains("bootstrap")) {
                    return download;
                }
                if (fallback.isEmpty()) {
                    fallback = download;
                }
            }
        }
        return fallback;
    }

    private static int parseVersionCode(String versionName, JSONObject json) {
        // Allow explicit versionCode alongside tag_name (also inside release body).
        int explicit = json.optInt("versionCode",
                json.optInt("version_code", json.optInt("latestVersionCode", -1)));
        if (explicit >= 0) {
            return explicit;
        }
        String body = json.optString("body", "");
        if (!body.isEmpty()) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "(?:versionCode|version_code|latestVersionCode)\\s*[:=]\\s*(\\d+)")
                    .matcher(body);
            if (m.find()) {
                try {
                    return Integer.parseInt(m.group(1));
                } catch (NumberFormatException ignored) {
                    // Fall through.
                }
            }
        }
        // Fallback: only accept plain integers (e.g. a tag named "14").
        String digits = versionName == null ? "" : versionName.trim();
        if (digits.startsWith("v") || digits.startsWith("V")) {
            digits = digits.substring(1);
        }
        if (digits.matches("\\d+")) {
            try {
                return Integer.parseInt(digits);
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    private static String firstNonEmpty(JSONObject json, String... keys) {
        for (String key : keys) {
            String value = json.optString(key, "").trim();
            if (!value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private static String httpGet(String urlString) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", "application/json, */*");
        conn.setRequestProperty("User-Agent", "YouTubeLauncher-UpdateChecker");
        try {
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = readAll(stream);
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code + ": " + trim(body, 160));
            }
            return body;
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (out.length() < 64000) {
                    out.append(line);
                }
            }
            return out.toString();
        } finally {
            stream.close();
        }
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        String clean = value.replace('\n', ' ').replace('\r', ' ').trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "...";
    }

    static void openDownload(Context context, String apkUrl) {
        String url = apkUrl == null ? "" : apkUrl.trim();
        if (url.isEmpty()) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}
