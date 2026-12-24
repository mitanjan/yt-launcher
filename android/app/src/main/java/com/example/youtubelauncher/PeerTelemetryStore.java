package com.example.youtubelauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Local admin-side cache of peer heartbeats received through Telegram.
 *
 * Only heartbeats from a numeric bot id explicitly bound to a registered
 * device id are accepted. Stale entries are marked OFFLINE; devices with no
 * heartbeat ever remain UNOBSERVED. Nothing is guessed or invented here.
 */
final class PeerTelemetryStore {

    static final long STALE_AFTER_MS = 180_000L;
    private static final long MIN_GAP_MS = 10_000L;
    private static final String PREFS = "yt_peer_telemetry";

    static final class Entry {
        Telemetry.Payload data;
        long serverAtMs;
        long receivedAtMs;
        int lastState = FleetState.STATE_UNOBSERVED;
    }

    private PeerTelemetryStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Validates and stores one bot message as a peer heartbeat.
     * Returns true only when a new, trustworthy heartbeat was accepted.
     */
    private static final String TAG = "YTL-Telemetry";

    static boolean ingest(Context context, TelegramClient.Update update) {
        if (update == null || !update.fromBot) {
            return false;
        }
        if (update.text == null || !update.text.startsWith(Telemetry.PREFIX)) {
            return false;
        }
        if (!"group".equals(update.chatType) && !"supergroup".equals(update.chatType)) {
            return false;
        }
        long groupId = TelegramConfig.groupChatId(context);
        if (groupId == 0L || update.chatId != groupId) {
            return false;
        }
        Telemetry.Payload payload = Telemetry.parse(update.text, update.fromId);
        if (payload == null) {
            return false;
        }
        List<String> registered = FleetState.peers(context);
        if (!registered.contains(payload.deviceId)) {
            Log.w(TAG, "Ignored heartbeat for unregistered device " + payload.deviceId);
            return false;
        }
        Map<String, Long> bindings = FleetState.peerBotIds(context);
        Long expectedBotId = bindings.get(payload.deviceId);
        if (expectedBotId == null || expectedBotId.longValue() != update.fromId) {
            Log.w(TAG, "Ignored heartbeat with mismatched bot id for " + payload.deviceId);
            return false;
        }

        long now = System.currentTimeMillis();
        Entry old = get(context, payload.deviceId);
        if (old != null) {
            if (update.dateMs > 0L && update.dateMs <= old.serverAtMs) {
                return false; // duplicate / reordered update
            }
            if (now - old.receivedAtMs < MIN_GAP_MS) {
                return false; // loop/rate-limit safeguard
            }
        }
        Entry entry = new Entry();
        entry.data = payload;
        entry.serverAtMs = update.dateMs;
        entry.receivedAtMs = now;
        // Keep the previous reported state so updateFreshness() records real
        // transitions (UNOBSERVED -> ONLINE, OFFLINE -> ONLINE, etc.) once.
        entry.lastState = old == null ? FleetState.STATE_UNOBSERVED : old.lastState;
        save(context, payload.deviceId, entry);
        prune(context);
        Log.d(TAG, "ACCEPTED " + payload.deviceId + " bot=" + payload.botId
                + " state=" + health(context, payload.deviceId, now)
                + " dateMs=" + update.dateMs);
        return true;
    }

    static Entry get(Context context, String deviceId) {
        String raw = prefs(context).getString(safeKey(deviceId), "");
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            JSONObject o = new JSONObject(raw);
            Telemetry.Payload p = new Telemetry.Payload();
            p.deviceId = o.optString("deviceId", deviceId);
            p.botId = o.optLong("botId", 0L);
            p.versionName = o.optString("versionName", "");
            p.versionCode = o.optLong("versionCode", 0L);
            p.model = o.optString("model", "");
            p.android = o.optString("android", "");
            p.battery = o.optInt("battery", -1);
            p.charging = o.optBoolean("charging", false);
            p.network = o.optString("network", "UNKNOWN");
            p.uptimeSeconds = o.optLong("uptimeSeconds", 0L);
            p.serviceRunning = o.optBoolean("serviceRunning", false);
            p.backgroundLaunchAllowed = o.optBoolean("backgroundLaunchAllowed", false);
            p.telegramConfigured = o.optBoolean("telegramConfigured", false);
            p.allowedUsers = o.optInt("allowedUsers", 0);
            p.pollInterval = o.optInt("pollInterval", 15);
            p.lastPollAgeS = o.optLong("lastPollAgeS", -1);
            p.lastPollError = o.optString("lastPollError", "");
            p.lastCommand = o.optString("lastCommand", "");
            p.lastCommandAgeS = o.optLong("lastCommandAgeS", -1);
            p.lastVideoId = o.optString("lastVideoId", "");
            p.screenLocked = o.optBoolean("screenLocked", false);
            p.youtubeInstalled = o.optBoolean("youtubeInstalled", false);

            Entry e = new Entry();
            e.data = p;
            e.serverAtMs = o.optLong("serverAtMs", 0L);
            e.receivedAtMs = o.optLong("receivedAtMs", 0L);
            e.lastState = o.optInt("lastState", FleetState.STATE_UNOBSERVED);
            return e;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Derives a conservative health state from real heartbeat freshness. */
    static int health(Context context, String deviceId, long now) {
        Entry e = get(context, deviceId);
        if (e == null || e.receivedAtMs <= 0L) {
            return FleetState.STATE_UNOBSERVED;
        }
        if (now - e.receivedAtMs > STALE_AFTER_MS) {
            return FleetState.STATE_OFFLINE;
        }
        Telemetry.Payload p = e.data;
        if (!p.lastPollError.isEmpty()) {
            return FleetState.STATE_ERROR;
        }
        if (!p.serviceRunning || !p.telegramConfigured || !p.backgroundLaunchAllowed) {
            return FleetState.STATE_WARNING;
        }
        return FleetState.STATE_ONLINE;
    }

    /** Counts {online, standby, error, offline, unobserved, observed}. */
    static int[] counts(Context context, long now) {
        int[] result = new int[6];
        for (String id : FleetState.peers(context)) {
            int state = health(context, id, now);
            switch (state) {
                case FleetState.STATE_ONLINE:
                    result[0]++;
                    break;
                case FleetState.STATE_WARNING:
                    result[1]++;
                    break;
                case FleetState.STATE_ERROR:
                    result[2]++;
                    break;
                case FleetState.STATE_OFFLINE:
                    result[3]++;
                    break;
                case FleetState.STATE_UNOBSERVED:
                    result[4]++;
                    break;
                default:
                    break;
            }
            if (state != FleetState.STATE_UNOBSERVED) {
                result[5]++;
            }
        }
        return result;
    }

    /** Current derived state for every registered peer, keyed by device id. */
    static Map<String, Integer> states(Context context, long now) {
        Map<String, Integer> result = new HashMap<>();
        for (String id : FleetState.peers(context)) {
            result.put(id, health(context, id, now));
        }
        return result;
    }

    /**
     * Checks heartbeat freshness and records real state transitions in the
     * local event feed. Returns true when a peer changed state.
     */
    static boolean updateFreshness(Context context) {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (String id : FleetState.peers(context)) {
            Entry e = get(context, id);
            int state = health(context, id, now);
            int previous = e == null ? FleetState.STATE_UNOBSERVED : e.lastState;
            if (state == previous) {
                continue;
            }
            changed = true;
            if (e == null || previous == FleetState.STATE_UNOBSERVED) {
                EventStore.record(context, EventStore.SUCCESS, "Peer heartbeat received",
                        id + " · " + FleetState.healthLabel(state) + " via Telegram");
            } else if (state == FleetState.STATE_OFFLINE) {
                EventStore.record(context, EventStore.WARN, "Peer heartbeat stale",
                        id + " · no heartbeat for " + FleetState.uptime(STALE_AFTER_MS / 1000L));
            } else {
                EventStore.record(context, state == FleetState.STATE_ERROR
                                ? EventStore.ERROR : EventStore.INFO,
                        "Peer state changed",
                        id + " → " + FleetState.healthLabel(state));
            }
            if (e != null) {
                e.lastState = state;
                save(context, id, e);
            }
        }
        prune(context);
        return changed;
    }

    static void remove(Context context, String deviceId) {
        prefs(context).edit().remove(safeKey(deviceId)).apply();
    }

    private static void prune(Context context) {
        Set<String> allowed = new HashSet<>();
        for (String id : FleetState.peers(context)) {
            allowed.add(safeKey(id));
        }
        SharedPreferences p = prefs(context);
        Set<String> keys = new HashSet<>(p.getAll().keySet());
        SharedPreferences.Editor editor = p.edit();
        boolean dirty = false;
        for (String key : keys) {
            if (!allowed.contains(key)) {
                editor.remove(key);
                dirty = true;
            }
        }
        if (dirty) {
            editor.apply();
        }
    }

    private static void save(Context context, String deviceId, Entry e) {
        Telemetry.Payload p = e.data;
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
            o.put("serverAtMs", e.serverAtMs);
            o.put("receivedAtMs", e.receivedAtMs);
            o.put("lastState", e.lastState);
        } catch (Exception ignored) {
            // Best-effort local cache.
        }
        prefs(context).edit().putString(safeKey(deviceId), o.toString()).apply();
    }

    private static String safeKey(String deviceId) {
        return "hb:" + deviceId;
    }
}
