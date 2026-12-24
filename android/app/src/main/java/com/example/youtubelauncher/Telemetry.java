package com.example.youtubelauncher;

import android.content.Context;

import org.json.JSONObject;

/**
 * Compact, honest heartbeat exchanged between device bots in the private
 * Telegram group. Contains only state this phone can directly observe, and
 * relative ages instead of raw timestamps so phone clock skew cannot distort
 * the admin dashboard.
 *
 * Wire format: one line beginning with {@link #PREFIX} followed by JSON.
 * It never starts with '/', so it cannot be mistaken for a command, and bots
 * are still never allowed to issue commands.
 */
final class Telemetry {

    static final String PREFIX = "YTLAUNCHER-TELEMETRY v1 ";
    private static final int MAX_LENGTH = 2000;
    private static final int MAX_ID_LENGTH = 64;

    static final class Payload {
        String deviceId = "";
        long botId;
        String versionName = "";
        long versionCode;
        String model = "";
        String android = "";
        int battery = -1;
        boolean charging;
        String network = "UNKNOWN";
        long uptimeSeconds;
        boolean serviceRunning;
        boolean backgroundLaunchAllowed;
        boolean telegramConfigured;
        int allowedUsers;
        int pollInterval;
        long lastPollAgeS = -1;
        String lastPollError = "";
        String lastCommand = "";
        long lastCommandAgeS = -1;
        String lastVideoId = "";
        boolean screenLocked;
        boolean youtubeInstalled;
    }

    private Telemetry() {
    }

    /** Builds this phone's current heartbeat text from real local state. */
    static String build(Context context) {
        FleetState.Node n = FleetState.local(context);
        long now = System.currentTimeMillis();
        Payload p = new Payload();
        p.deviceId = n.deviceId;
        p.botId = TelegramConfig.botId(context);
        p.versionName = n.appVersion;
        p.versionCode = n.appVersionCode;
        p.model = n.model == null ? "" : n.model;
        p.android = n.android == null ? "" : n.android;
        p.battery = n.battery;
        p.charging = n.charging;
        p.network = n.network == null ? "UNKNOWN" : n.network;
        p.uptimeSeconds = n.uptimeSeconds;
        p.serviceRunning = n.serviceRunning;
        p.backgroundLaunchAllowed = n.backgroundLaunchAllowed;
        p.telegramConfigured = n.telegramConfigured;
        p.allowedUsers = n.allowedUsers;
        p.pollInterval = n.pollInterval;
        p.lastPollAgeS = ageSeconds(n.lastPollAt, now);
        p.lastPollError = n.lastPollError == null ? "" : trim(n.lastPollError, 160);
        p.lastCommand = n.lastCommand == null ? "" : trim(n.lastCommand, 120);
        p.lastCommandAgeS = ageSeconds(n.lastCommandAt, now);
        p.lastVideoId = n.lastVideoId == null ? "" : trim(n.lastVideoId, 32);
        p.screenLocked = n.screenLocked;
        p.youtubeInstalled = n.youtubeInstalled;
        return PREFIX + toJson(p);
    }

    /**
     * Strictly parses a peer heartbeat. The Telegram sender bot id must match
     * the bot id claimed in the payload and the registry binding is checked by
     * the caller, so another bot cannot spoof a registered device.
     */
    static Payload parse(String text, long fromBotId) {
        if (text == null || fromBotId <= 0L) {
            return null;
        }
        String value = text.trim();
        if (!value.startsWith(PREFIX) || value.length() > MAX_LENGTH) {
            return null;
        }
        try {
            JSONObject o = new JSONObject(value.substring(PREFIX.length()));
            Payload p = new Payload();
            p.deviceId = trim(o.optString("deviceId", ""), MAX_ID_LENGTH);
            p.botId = o.optLong("botId", 0L);
            if (p.deviceId.isEmpty() || p.botId != fromBotId) {
                return null;
            }
            p.versionName = trim(o.optString("versionName", ""), 40);
            p.versionCode = o.optLong("versionCode", 0L);
            p.model = trim(o.optString("model", ""), 80);
            p.android = trim(o.optString("android", ""), 40);
            p.battery = o.optInt("battery", -1);
            if (p.battery < -1 || p.battery > 100) {
                p.battery = -1;
            }
            p.charging = o.optBoolean("charging", false);
            p.network = trim(o.optString("network", "UNKNOWN"), 20);
            p.uptimeSeconds = Math.max(0L, o.optLong("uptimeSeconds", 0L));
            p.serviceRunning = o.optBoolean("serviceRunning", false);
            p.backgroundLaunchAllowed = o.optBoolean("backgroundLaunchAllowed", false);
            p.telegramConfigured = o.optBoolean("telegramConfigured", false);
            p.allowedUsers = Math.max(0, o.optInt("allowedUsers", 0));
            p.pollInterval = Math.max(5, Math.min(300, o.optInt("pollInterval", 15)));
            p.lastPollAgeS = o.optLong("lastPollAgeS", -1);
            p.lastPollError = trim(o.optString("lastPollError", ""), 160);
            p.lastCommand = trim(o.optString("lastCommand", ""), 120);
            p.lastCommandAgeS = o.optLong("lastCommandAgeS", -1);
            p.lastVideoId = trim(o.optString("lastVideoId", ""), 32);
            p.screenLocked = o.optBoolean("screenLocked", false);
            p.youtubeInstalled = o.optBoolean("youtubeInstalled", false);
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    private static String toJson(Payload p) {
        JSONObject o = new JSONObject();
        try {
            o.put("deviceId", p.deviceId);
            o.put("botId", p.botId);
            o.put("versionName", p.versionName);
            o.put("versionCode", p.versionCode);
            o.put("model", p.model);
            o.put("android", p.android);
            o.put("battery", p.battery);
            o.put("charging", p.charging);
            o.put("network", p.network);
            o.put("uptimeSeconds", p.uptimeSeconds);
            o.put("serviceRunning", p.serviceRunning);
            o.put("backgroundLaunchAllowed", p.backgroundLaunchAllowed);
            o.put("telegramConfigured", p.telegramConfigured);
            o.put("allowedUsers", p.allowedUsers);
            o.put("pollInterval", p.pollInterval);
            o.put("lastPollAgeS", p.lastPollAgeS);
            o.put("lastPollError", p.lastPollError);
            o.put("lastCommand", p.lastCommand);
            o.put("lastCommandAgeS", p.lastCommandAgeS);
            o.put("lastVideoId", p.lastVideoId);
            o.put("screenLocked", p.screenLocked);
            o.put("youtubeInstalled", p.youtubeInstalled);
        } catch (Exception ignored) {
            // JSONObject.put on strings never fails with org.json's implementation.
        }
        return o.toString();
    }

    private static long ageSeconds(long then, long now) {
        return then <= 0L ? -1L : Math.max(0L, (now - then) / 1000L);
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
