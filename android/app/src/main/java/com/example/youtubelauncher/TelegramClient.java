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
 *
 * Peers publish compact heartbeats into the same private group. Telegram's
 * Bot-to-Bot Communication Mode (opt-in in @BotFather) plus disabled group
 * privacy lets the admin bot receive those heartbeats with a trustworthy
 * from.id; telemetry is never treated as a command.
 */
final class TelegramClient {

    static final String TELEMETRY_PREFIX = "YTLAUNCHER-TELEMETRY v1 ";
    private static final String API = "https://api.telegram.org/bot";

    static final class BotInfo {
        final long id;
        final String username;
        final boolean canReadAllGroupMessages;

        BotInfo(long id, String username, boolean canReadAllGroupMessages) {
            this.id = id;
            this.username = username == null ? "" : username.trim();
            this.canReadAllGroupMessages = canReadAllGroupMessages;
        }
    }

    static final class Update {
        final long id;
        final long chatId;
        final long fromId;
        final boolean fromBot;
        final String text;
        /** Telegram server time in milliseconds, or 0 when absent. */
        final long dateMs;
        /** "private", "group", "supergroup" or "channel". */
        final String chatType;
        final long messageId;

        Update(long id, long chatId, long fromId, boolean fromBot, String text,
               long dateMs, String chatType, long messageId) {
            this.id = id;
            this.chatId = chatId;
            this.fromId = fromId;
            this.fromBot = fromBot;
            this.text = text;
            this.dateMs = dateMs;
            this.chatType = chatType == null ? "" : chatType;
            this.messageId = messageId;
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
            JSONObject item = updates.optJSONObject(i);
            if (item == null) {
                continue;
            }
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
                    message.optString("text", ""),
                    message.optLong("date", 0L) * 1000L,
                    chat.optString("type", ""),
                    message.optLong("message_id", 0L)));
        }
        return result;
    }

    /** Returns this bot's numeric id and @username from getMe. */
    static BotInfo getMeInfo(String token) throws Exception {
        JSONObject root = request(API + token.trim() + "/getMe", 10_000);
        JSONObject bot = root.optJSONObject("result");
        if (bot == null) {
            return new BotInfo(0L, "", false);
        }
        // Bot API 10.5 returns BotFullInfo; can_read_all_group_messages may be absent.
        boolean privacyOff = bot.optBoolean("can_read_all_group_messages", false);
        return new BotInfo(bot.optLong("id", 0L), bot.optString("username", ""), privacyOff);
    }

    static String getMe(String token) throws Exception {
        BotInfo info = getMeInfo(token);
        return info.username.isEmpty() ? "connected" : "@" + info.username;
    }

    /**
     * Enables the two Bot API 10.5 settings peer telemetry needs:
     * no group privacy mode and Bot-to-Bot Communication Mode. Called once per
     * bot (from Verify Token and from the poller on startup) so the user never
     * has to configure these manually in @BotFather.
     */
    static void enableTelemetrySettings(String token) throws Exception {
        String body = "can_read_all_group_messages=true&can_communicate_with_bots=true";
        post(API + token.trim() + "/setMySettings", body, 10_000);
    }

    /** Posts a reply into the chat the command came from (usually the group). */
    static void sendMessage(String token, long chatId, String text) throws Exception {
        sendMessage(token, chatId, text, false);
    }

    /**
     * Posts a message and returns its message_id (0 if Telegram did not supply
     * one). Silent messages do not buzz the group.
     */
    static long sendMessage(String token, long chatId, String text, boolean silent)
            throws Exception {
        String body = "chat_id=" + chatId
                + "&text=" + enc(text)
                + "&disable_web_page_preview=true";
        if (silent) {
            body += "&disable_notification=true";
        }
        JSONObject root = post(API + token.trim() + "/sendMessage", body, 10_000);
        JSONObject message = root.optJSONObject("result");
        return message == null ? 0L : message.optLong("message_id", 0L);
    }

    /** Deletes a message previously sent by this bot (best effort). */
    static boolean deleteMessage(String token, long chatId, long messageId) {
        if (messageId <= 0L) {
            return false;
        }
        try {
            String body = "chat_id=" + chatId + "&message_id=" + messageId;
            post(API + token.trim() + "/deleteMessage", body, 8_000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void testAsync(final String token, final Callback callback) {
        new Thread(() -> {
            String result;
            BotInfo info = new BotInfo(0L, "", false);
            boolean settings = false;
            try {
                info = getMeInfo(token);
                // Configure peer telemetry settings in the same tap.
                try {
                    enableTelemetrySettings(token);
                    settings = true;
                } catch (Exception ignored) {
                    // Poller retries this on startup; do not fail token verification.
                }
                result = "Connected as " + (info.username.isEmpty()
                        ? "bot" : "@" + info.username)
                        + (info.id > 0L ? " (ID " + info.id + ")" : "")
                        + (settings ? " · peer telemetry on" : "");
            } catch (Exception e) {
                result = "FAILED: " + e.getMessage();
            }
            final String value = result;
            final BotInfo found = info;
            final boolean applied = settings;
            new Handler(Looper.getMainLooper()).post(
                    () -> callback.onResult(found, value, applied));
        }, "yt-telegram-test").start();
    }

    interface Callback {
        void onResult(BotInfo info, String result, boolean settingsApplied);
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

    private static JSONObject post(String urlString, String body, int readTimeout) throws Exception {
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
