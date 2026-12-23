package com.example.youtubelauncher;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Tiny Telegram Bot API client for the fleet. Uses only platform APIs.
 *
 * Each phone uses its own bot token, so it owns its own getUpdates queue and
 * cannot steal commands from another phone. Telegram updates are confirmed by
 * passing offset = highest_seen_update_id + 1 on the next call.
 */
final class TelegramClient {

    private static final String API = "https://api.telegram.org/bot";

    static final class Update {
        final long id;
        final long chatId;
        final long fromId;
        final boolean fromBot;
        final String text;

        Update(long id, long chatId, long fromId, boolean fromBot, String text) {
            this.id = id;
            this.chatId = chatId;
            this.fromId = fromId;
            this.fromBot = fromBot;
            this.text = text;
        }
    }

    private TelegramClient() {
    }

    /** Long-polls this phone's bot for new messages in the fleet group. */
    static List<Update> getUpdates(String token, long offset, int timeoutSeconds)
            throws Exception {
        String url = API + token.trim() + "/getUpdates?offset=" + offset
                + "&timeout=" + timeoutSeconds
                + "&allowed_updates=" + enc("[\"message\"]");
        JSONObject root = request(url, 30_000);
        JSONArray updates = root.optJSONArray("result");
        List<Update> result = new ArrayList<>();
        if (updates == null) {
            return result;
        }
        for (int i = 0; i < updates.length(); i++) {
            JSONObject item = updates.getJSONObject(i);
            JSONObject message = item.optJSONObject("message");
            if (message == null || message.isNull("text")) {
                continue;
            }
            JSONObject from = message.optJSONObject("from");
            JSONObject chat = message.optJSONObject("chat");
            if (from == null || chat == null) {
                continue;
            }
            result.add(new Update(
                    item.optLong("update_id"),
                    chat.optLong("id"),
                    from.optLong("id"),
                    from.optBoolean("is_bot", false),
                    message.optString("text", "")));
        }
        return result;
    }

    /** Returns the bot's @username, used by the in-app Test connection button. */
    static String getMe(String token) throws Exception {
        JSONObject root = request(API + token.trim() + "/getMe", 10_000);
        JSONObject bot = root.optJSONObject("result");
        String username = bot == null ? "" : bot.optString("username", "");
        return username.isEmpty() ? "connected" : "@" + username;
    }

    /** Posts a reply into the chat the command came from (usually the group). */
    static void sendMessage(String token, long chatId, String text) throws Exception {
        String body = "chat_id=" + chatId
                + "&text=" + enc(text)
                + "&disable_web_page_preview=true";
        post(API + token.trim() + "/sendMessage", body, 10_000);
    }

    static void testAsync(final String token, final Callback callback) {
        new Thread(() -> {
            String result;
            try {
                result = "Connected as " + getMe(token);
            } catch (Exception e) {
                result = "FAILED: " + e.getMessage();
            }
            final String value = result;
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(value));
        }, "yt-telegram-test").start();
    }

    interface Callback {
        void onResult(String result);
    }

    private static JSONObject request(String urlString, int readTimeout) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(readTimeout);
            conn.setRequestProperty("Accept", "application/json");
            return parse(conn);
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject post(String urlString, String body, int readTimeout)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(readTimeout);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.getBytes(StandardCharsets.UTF_8).length);
            conn.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded; charset=utf-8");
            OutputStream out = conn.getOutputStream();
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.close();
            return parse(conn);
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject parse(HttpURLConnection conn) throws Exception {
        int status = conn.getResponseCode();
        InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = read(in);
        JSONObject root;
        try {
            root = new JSONObject(body);
        } catch (Exception e) {
            throw new Exception("HTTP " + status + " " + body);
        }
        if (!root.optBoolean("ok", false)) {
            String description = root.optString("description", "unknown error");
            throw new Exception("Telegram: " + description);
        }
        return root;
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1 && out.size() < 1_000_000) {
            out.write(buffer, 0, n);
        }
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String enc(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8");
    }
}
