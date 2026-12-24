package com.example.youtubelauncher;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Built-in updater: no URL to configure. Fetches the project's manifest from
 * GitHub, downloads the APK, and verifies its signing certificate before
 * handing it to UpdateInstaller.
 */
final class UpdateChecker {

    /** manifest.json in this repo; updated whenever a release is published. */
    static final String DEFAULT_MANIFEST_URL =
            "https://raw.githubusercontent.com/mitanjan/yt-launcher/main/update-manifest.json";

    private static final String TAG = "UpdateChecker";
    private static final long MAX_APK_BYTES = 100L * 1024 * 1024;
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

    interface DownloadCallback {
        void onResult(File apk, String error);
    }

    private UpdateChecker() {
    }

    static void checkAsync(Context context, Callback callback) {
        final int currentCode;
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            currentCode = (int) info.getLongVersionCode();
        } catch (Exception e) {
            MAIN.post(() -> callback.onResult(Result.error("Could not read app version")));
            return;
        }
        EXECUTOR.execute(() -> {
            Result result;
            try {
                result = check(DEFAULT_MANIFEST_URL, currentCode, flavorApkKey());
            } catch (Exception e) {
                Log.w(TAG, "Update check failed", e);
                String message = e.getMessage();
                result = Result.error(message == null ? "Update check failed" : message);
            }
            Result finalResult = result;
            MAIN.post(() -> callback.onResult(finalResult));
        });
    }

    /** Fleet phones and the admin command center ship as separate APKs. */
    private static String flavorApkKey() {
        return "fleet".equals(BuildConfig.FLAVOR) ? "fleetApkUrl" : "apkUrl";
    }

    private static Result check(String manifestUrl, int currentCode, String apkKey) throws Exception {
        JSONObject json = new JSONObject(httpGet(manifestUrl));

        String latestName;
        int latestCode;
        String apkUrl;
        String notes;

        if (json.has("tag_name") || json.has("assets")) {
            // GitHub Releases API, if the manifest is ever pointed there.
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
            apkUrl = firstNonEmpty(json, apkKey, "apkUrl", "apk_url", "url",
                    "downloadUrl", "download_url");
            notes = firstNonEmpty(json, "notes", "releaseNotes", "release_notes", "body", "changelog");
        }

        if (latestCode < 0 && !latestName.isEmpty()) {
            latestCode = parseVersionCode(latestName, json);
        }
        if (latestCode < 0) {
            return Result.error("Manifest has no versionCode");
        }
        if (apkUrl.isEmpty() || (!apkUrl.startsWith("https://") && !apkUrl.startsWith("http://"))) {
            return Result.error("Manifest has no valid apkUrl");
        }

        boolean available = latestCode > currentCode;
        return new Result(available, latestName, latestCode, apkUrl, notes, null);
    }

    /** Downloads the APK and refuses anything not signed by our own certificate. */
    static void downloadAndVerifyAsync(Context context, String apkUrl, int minVersionCode,
                                       DownloadCallback callback) {
        File out = new File(context.getCacheDir(), "update.apk");
        EXECUTOR.execute(() -> {
            try {
                download(apkUrl, out);
                verify(context, out, minVersionCode);
                MAIN.post(() -> callback.onResult(out, null));
            } catch (Exception e) {
                Log.w(TAG, "Update download failed", e);
                String message = e.getMessage();
                MAIN.post(() -> callback.onResult(null,
                        message == null ? "Download failed" : message));
            }
        });
    }

    private static void download(String urlString, File out) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "YouTubeLauncher-UpdateChecker");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code + " downloading APK");
            }
            if (conn.getContentLengthLong() > MAX_APK_BYTES) {
                throw new RuntimeException("APK is too large");
            }
            long total = 0;
            try (InputStream in = conn.getInputStream();
                 OutputStream fout = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_APK_BYTES) {
                        throw new RuntimeException("APK is too large");
                    }
                    fout.write(buf, 0, n);
                }
            }
            if (total < 1024) {
                throw new RuntimeException("Downloaded file is not an APK");
            }
        } finally {
            conn.disconnect();
        }
    }

    private static void verify(Context context, File apk, int minVersionCode) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo candidate = pm.getPackageArchiveInfo(apk.getAbsolutePath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (candidate == null) {
            throw new RuntimeException("Downloaded file is not a valid APK");
        }
        if (candidate.getLongVersionCode() < minVersionCode) {
            throw new RuntimeException("APK version is older than expected");
        }
        PackageInfo installed = pm.getPackageInfo(context.getPackageName(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (!certificateHash(candidate).equals(certificateHash(installed))) {
            throw new RuntimeException("APK signature does not match this app");
        }
    }

    private static String certificateHash(PackageInfo info) throws Exception {
        Signature[] sigs = info.signingInfo != null
                ? info.signingInfo.getApkContentsSigners() : info.signatures;
        if (sigs == null || sigs.length == 0) {
            throw new RuntimeException("No signing certificate found");
        }
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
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
            if (download.isEmpty() || !name.endsWith(".apk")) {
                continue;
            }
            if (!name.contains("bootstrap")) {
                return download;
            }
            if (fallback.isEmpty()) {
                fallback = download;
            }
        }
        return fallback;
    }

    private static int parseVersionCode(String versionName, JSONObject json) {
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
            while ((line = reader.readLine()) != null && out.length() < 64000) {
                out.append(line);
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
}
