package com.example.youtubelauncher;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.SystemClock;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Real, locally observable state of this device and its Telegram channel.
 * Peers report their own state as signed Telegram heartbeats; nothing about
 * them is guessed on this phone.
 */
final class FleetState {

    static final int STATE_ONLINE = 0;
    static final int STATE_WARNING = 1;
    static final int STATE_ERROR = 2;
    static final int STATE_OFFLINE = 3;
    static final int STATE_UNOBSERVED = 4;

    static final class Node {
        String deviceId;
        String model;
        String manufacturer;
        String android;
        int sdk;
        String appVersion;
        long appVersionCode;
        int battery = -1;
        boolean charging;
        String network = "UNKNOWN";
        long uptimeSeconds;
        boolean serviceRunning;
        boolean backgroundLaunchAllowed;
        boolean telegramConfigured;
        boolean canInstall;
        String botUsername;
        int allowedUsers;
        int pollInterval;
        long lastPollAt;
        long lastCommandAt;
        String lastPollError;
        String lastCommand;
        String lastVideoId;
        boolean screenLocked;
        boolean youtubeInstalled;
        boolean installAllowed;
    }

    private static final String PEER_PREFS = "yt_peers";
    private static final String PEER_KEY = "device_ids";
    private static final String PEER_BOT_KEY = "bot_ids";

    private FleetState() {
    }

    static Node local(Context context) {
        Node n = new Node();
        n.deviceId = TelegramConfig.deviceId(context);
        n.model = Build.MODEL;
        n.manufacturer = Build.MANUFACTURER;
        n.android = Build.VERSION.RELEASE == null ? "?" : Build.VERSION.RELEASE;
        n.sdk = Build.VERSION.SDK_INT;
        n.uptimeSeconds = SystemClock.elapsedRealtime() / 1000L;
        n.serviceRunning = ControlService.getInstance() != null;
        n.backgroundLaunchAllowed = ControlService.canLaunchInBackground(context);
        n.telegramConfigured = TelegramConfig.configured(context);
        n.botUsername = TelegramConfig.botUsername(context);
        n.allowedUsers = TelegramConfig.allowedUsers(context).size();
        n.pollInterval = TelegramConfig.pollIntervalSeconds(context);
        n.lastPollAt = ControlService.getLastPollAt();
        n.lastCommandAt = ControlService.getLastCommandAt();
        n.lastPollError = ControlService.getLastPollError();
        n.lastCommand = ControlService.getLastCommand();
        n.lastVideoId = ControlService.getLastVideoId();
        n.canInstall = UpdateInstaller.canInstall(context);
        n.installAllowed = n.canInstall;
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        n.screenLocked = keyguard != null && keyguard.isKeyguardLocked();
        try {
            context.getPackageManager().getPackageInfo("com.google.android.youtube", 0);
            n.youtubeInstalled = true;
        } catch (Exception e) {
            n.youtubeInstalled = false;
        }

        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            n.appVersion = info.versionName == null ? "?" : info.versionName;
            n.appVersionCode = info.getLongVersionCode();
        } catch (Exception e) {
            n.appVersion = "?";
        }

        Intent battery = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) {
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                n.battery = Math.round(level * 100f / scale);
            }
            int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            n.charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
        }
        n.network = networkLabel(context);
        return n;
    }

    /** Health of this device's control channel, using only real signals. */
    static int health(Context context, Node n) {
        if (!n.serviceRunning) {
            return STATE_OFFLINE;
        }
        if (n.lastPollError != null) {
            return STATE_ERROR;
        }
        if (!n.telegramConfigured || n.lastPollAt == 0 || !n.backgroundLaunchAllowed) {
            return STATE_WARNING;
        }
        long staleAfterMs = Math.max(60_000L, (n.pollInterval + 30L) * 1000L);
        if (System.currentTimeMillis() - n.lastPollAt > staleAfterMs) {
            return STATE_WARNING;
        }
        return STATE_ONLINE;
    }

    static String healthLabel(int state) {
        switch (state) {
            case STATE_ONLINE:
                return "ONLINE";
            case STATE_WARNING:
                return "STANDBY";
            case STATE_ERROR:
                return "ERROR";
            case STATE_UNOBSERVED:
                return "UNOBSERVED";
            default:
                return "OFFLINE";
        }
    }

    static int healthColor(int state) {
        switch (state) {
            case STATE_ONLINE:
                return R.color.accent;
            case STATE_WARNING:
                return R.color.warning;
            case STATE_ERROR:
                return R.color.error;
            default:
                return R.color.text_secondary;
        }
    }

    static int healthDot(int state) {
        switch (state) {
            case STATE_ONLINE:
                return R.drawable.status_dot_green;
            case STATE_WARNING:
                return R.drawable.status_dot_amber;
            case STATE_ERROR:
                return R.drawable.status_dot_red;
            default:
                return R.drawable.status_dot_muted;
        }
    }

    static List<String> peers(Context context) {
        Set<String> values = new HashSet<>();
        for (String part : context.getSharedPreferences(PEER_PREFS, Context.MODE_PRIVATE)
                .getString(PEER_KEY, "").split("[,;\\s]+")) {
            String clean = part.trim();
            if (!clean.isEmpty()) {
                values.add(clean);
            }
        }
        List<String> sorted = new ArrayList<>(values);
        Collections.sort(sorted, String.CASE_INSENSITIVE_ORDER);
        return sorted;
    }

    static void addPeer(Context context, String id) {
        Set<String> values = new HashSet<>(peers(context));
        values.add(id.trim());
        savePeers(context, values);
    }

    static void removePeer(Context context, String id) {
        Set<String> values = new HashSet<>(peers(context));
        values.remove(id);
        savePeers(context, values);
        Map<String, Long> bots = peerBotIds(context);
        if (bots.remove(id) != null) {
            savePeerBotIds(context, bots);
        }
        PeerTelemetryStore.remove(context, id);
    }

    /** Numeric Telegram bot id bound to each registered peer device id. */
    static Map<String, Long> peerBotIds(Context context) {
        Map<String, Long> result = new HashMap<>();
        String raw = context.getSharedPreferences(PEER_PREFS, Context.MODE_PRIVATE)
                .getString(PEER_BOT_KEY, "{}");
        try {
            JSONObject map = new JSONObject(raw == null ? "{}" : raw);
            java.util.Iterator<String> keys = map.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                long botId = map.optLong(key, 0L);
                if (botId > 0L) {
                    result.put(key, botId);
                }
            }
        } catch (Exception ignored) {
            // Ignore corrupt local registry data.
        }
        return result;
    }

    static long peerBotId(Context context, String deviceId) {
        Long id = peerBotIds(context).get(deviceId);
        return id == null ? 0L : id;
    }

    static void setPeerBotId(Context context, String deviceId, long botId) {
        Map<String, Long> bots = peerBotIds(context);
        if (botId > 0L) {
            bots.put(deviceId.trim(), botId);
        } else {
            bots.remove(deviceId.trim());
        }
        savePeerBotIds(context, bots);
    }

    private static void savePeerBotIds(Context context, Map<String, Long> bots) {
        JSONObject map = new JSONObject();
        try {
            for (Map.Entry<String, Long> e : bots.entrySet()) {
                map.put(e.getKey(), e.getValue().longValue());
            }
        } catch (Exception ignored) {
            // Ignore malformed keys.
        }
        context.getSharedPreferences(PEER_PREFS, Context.MODE_PRIVATE)
                .edit().putString(PEER_BOT_KEY, map.toString()).apply();
    }

    private static void savePeers(Context context, Set<String> values) {
        List<String> sorted = new ArrayList<>(values);
        Collections.sort(sorted, String.CASE_INSENSITIVE_ORDER);
        StringBuilder out = new StringBuilder();
        for (String value : sorted) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append(value);
        }
        context.getSharedPreferences(PEER_PREFS, Context.MODE_PRIVATE)
                .edit().putString(PEER_KEY, out.toString()).apply();
    }

    static String age(long then, long now) {
        if (then <= 0) {
            return "never";
        }
        long seconds = Math.max(0, (now - then) / 1000L);
        if (seconds < 60) {
            return seconds + "s ago";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + "m ago";
        }
        long hours = minutes / 60;
        return hours < 24 ? hours + "h ago" : (hours / 24) + "d ago";
    }

    static String timestamp(long at) {
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(at));
    }

    static String uptime(long seconds) {
        long hours = seconds / 3600;
        long mins = (seconds % 3600) / 60;
        if (hours >= 24) {
            return (hours / 24) + "d " + (hours % 24) + "h";
        }
        return hours > 0 ? hours + "h " + mins + "m" : mins + "m " + (seconds % 60) + "s";
    }

    private static String networkLabel(Context context) {
        try {
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm == null) {
                return "UNAVAILABLE";
            }
            Network network = cm.getActiveNetwork();
            if (network == null) {
                return "OFFLINE";
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps == null) {
                return "UNKNOWN";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return "WIFI";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                return "MOBILE";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                return "ETHERNET";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return "VPN";
            }
            return "OTHER";
        } catch (SecurityException e) {
            return "UNKNOWN";
        }
    }

}
