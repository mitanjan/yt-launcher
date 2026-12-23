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
 */
final class TelegramConfig {

    private static final String PREFS = "yt_fleet";
    static final String KEY_TOKEN = "token";
    static final String KEY_DEVICE = "device";
    static final String KEY_USERS = "allowed_users";
    static final String KEY_INTERVAL = "interval_s";
    static final String KEY_OFFSET = "telegram_offset";
    static final String KEY_USERNAME = "bot_username";
    static final String KEY_UPDATE_URL = "update_url";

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

    /** HTTPS URL of a JSON manifest checked for in-app updates. */
    static String updateUrl(Context context) {
        String value = prefs(context).getString(KEY_UPDATE_URL, "");
        return value == null ? "" : value.trim();
    }

    static void saveUpdateUrl(Context context, String url) {
        prefs(context).edit().putString(KEY_UPDATE_URL, url == null ? "" : url.trim()).apply();
    }

    /** Cached @username of this phone's bot, used to honour @mentions. */
    static String botUsername(Context context) {
        String value = prefs(context).getString(KEY_USERNAME, "");
        return value == null ? "" : value.trim();
    }

    static void saveBotUsername(Context context, String username) {
        String value = username == null ? "" : username.trim();
        while (value.startsWith("@")) {
            value = value.substring(1);
        }
        prefs(context).edit().putString(KEY_USERNAME, value).apply();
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
        // A new token belongs to a different bot: start its update stream over.
        prefs(context).edit()
                .putString(KEY_TOKEN, token.trim())
                .putString(KEY_DEVICE, device.trim())
                .putString(KEY_USERS, allowedUsers.trim())
                .putInt(KEY_INTERVAL, Math.max(5, Math.min(300, seconds)))
                .putLong(KEY_OFFSET, 0L)
                .putString(KEY_USERNAME, "")
                .apply();
    }
}
