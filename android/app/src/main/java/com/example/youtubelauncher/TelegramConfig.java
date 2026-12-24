package com.example.youtubelauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.util.HashSet;
import java.util.Set;

/**
 * Persisted Telegram command settings, shared by MainActivity and the poller.
 *
 * Each phone uses its own BotFather token, so every device has an independent
 * getUpdates queue. All device bots live in one private Telegram group; the
 * owner posts commands there and each bot reads only its own updates.
 *
 * Heartbeats travel over the same group using Telegram's Bot-to-Bot
 * Communication Mode, so no other transport or backend is ever needed.
 */
final class TelegramConfig {

    private static final String PREFS = "yt_fleet";
    static final String KEY_TOKEN = "token";
    static final String KEY_DEVICE = "device";
    static final String KEY_USERS = "allowed_users";
    static final String KEY_INTERVAL = "interval_s";
    static final String KEY_OFFSET = "telegram_offset";
    static final String KEY_USERNAME = "bot_username";
    static final String KEY_BOT_ID = "bot_id";
    static final String KEY_GROUP_CHAT_ID = "group_chat_id";
    static final String KEY_SETTINGS_APPLIED = "settings_applied";
    static final String KEY_HEARTBEAT_MSG_ID = "heartbeat_message_id";

    private TelegramConfig() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String token(Context context) {
        String value = prefs(context).getString(KEY_TOKEN, "");
        return value == null ? "" : value.trim();
    }

    /** Unique per-device id. Users can override it with a friendly name. */
    static String deviceId(Context context) {
        String value = prefs(context).getString(KEY_DEVICE, "");
        if (value != null && !value.trim().isEmpty()) {
            return value.trim();
        }
        String androidId = Settings.Secure.getString(
                context.getContentResolver(), Settings.Secure.ANDROID_ID);
        String suffix = androidId == null ? "unknown"
                : androidId.substring(0, Math.min(8, androidId.length()));
        return "device-" + suffix;
    }

    /** Comma-separated numeric Telegram user ids allowed to send commands. */
    static String allowedUsersRaw(Context context) {
        String value = prefs(context).getString(KEY_USERS, "");
        return value == null ? "" : value.trim();
    }

    static Set<Long> allowedUsers(Context context) {
        Set<Long> result = new HashSet<>();
        for (String part : allowedUsersRaw(context).split("[,;\\s]+")) {
            if (part.isEmpty()) {
                continue;
            }
            try {
                result.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // Ignore malformed entries rather than trusting them.
            }
        }
        return result;
    }

    static int pollIntervalSeconds(Context context) {
        int seconds = prefs(context).getInt(KEY_INTERVAL, 15);
        return Math.max(5, Math.min(300, seconds));
    }

    /** Cached @username of this phone's bot, used to honour @mentions. */
    static String botUsername(Context context) {
        String value = prefs(context).getString(KEY_USERNAME, "");
        return value == null ? "" : value.trim();
    }

    /** Numeric Telegram id of this phone's bot, from getMe. */
    static long botId(Context context) {
        return prefs(context).getLong(KEY_BOT_ID, 0L);
    }

    static void saveBotInfo(Context context, long botId, String username) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (botId > 0L) {
            editor.putLong(KEY_BOT_ID, botId);
        }
        if (username != null && !username.isEmpty()) {
            editor.putString(KEY_USERNAME, cleanUsername(username));
        }
        editor.apply();
    }

    static void saveBotUsername(Context context, String username) {
        String value = username == null ? "" : cleanUsername(username);
        prefs(context).edit().putString(KEY_USERNAME, value).apply();
    }

    private static String cleanUsername(String username) {
        String value = username.trim();
        while (value.startsWith("@")) {
            value = value.substring(1);
        }
        return value;
    }

    /** The private fleet group where heartbeats are published and received. */
    static long groupChatId(Context context) {
        return prefs(context).getLong(KEY_GROUP_CHAT_ID, 0L);
    }

    static void saveGroupChatId(Context context, long chatId) {
        if (chatId == 0L) {
            return;
        }
        SharedPreferences.Editor editor = prefs(context).edit().putLong(KEY_GROUP_CHAT_ID, chatId);
        if (prefs(context).getLong(KEY_GROUP_CHAT_ID, 0L) != chatId) {
            // A different group means our previous heartbeat message id is stale.
            editor.remove(KEY_HEARTBEAT_MSG_ID);
        }
        editor.apply();
    }

    static long heartbeatMessageId(Context context) {
        return prefs(context).getLong(KEY_HEARTBEAT_MSG_ID, 0L);
    }

    static void saveHeartbeatMessageId(Context context, long messageId) {
        prefs(context).edit().putLong(KEY_HEARTBEAT_MSG_ID, Math.max(0L, messageId)).apply();
    }

    static boolean settingsApplied(Context context) {
        return prefs(context).getBoolean(KEY_SETTINGS_APPLIED, false);
    }

    static void saveSettingsApplied(Context context, boolean applied) {
        prefs(context).edit().putBoolean(KEY_SETTINGS_APPLIED, applied).apply();
    }

    static long updateOffset(Context context) {
        return prefs(context).getLong(KEY_OFFSET, 0L);
    }

    static void saveUpdateOffset(Context context, long offset) {
        prefs(context).edit().putLong(KEY_OFFSET, Math.max(0L, offset)).apply();
    }

    static boolean configured(Context context) {
        return !token(context).isEmpty() && !allowedUsers(context).isEmpty();
    }

    static void save(Context context, String token, String device,
                     String allowedUsers, String intervalSeconds) {
        int seconds;
        try {
            seconds = Integer.parseInt(intervalSeconds.trim());
        } catch (Exception e) {
            seconds = 15;
        }
        boolean changedBot = !token.trim().equals(token(context));
        SharedPreferences.Editor editor = prefs(context).edit()
                .putString(KEY_TOKEN, token.trim())
                .putString(KEY_DEVICE, device.trim())
                .putString(KEY_USERS, allowedUsers.trim())
                .putInt(KEY_INTERVAL, Math.max(5, Math.min(300, seconds)));
        // A new token belongs to a different bot: forget its learned identity.
        if (changedBot) {
            editor.putLong(KEY_OFFSET, 0L)
                    .putString(KEY_USERNAME, "")
                    .remove(KEY_BOT_ID)
                    .remove(KEY_SETTINGS_APPLIED)
                    .remove(KEY_HEARTBEAT_MSG_ID)
                    .remove(KEY_GROUP_CHAT_ID);
        }
        editor.apply();
    }
}
