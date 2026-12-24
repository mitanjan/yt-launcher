package com.example.youtubelauncher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Chronological record of real local operations: commands, Telegram link
 * state, service transitions, settings changes and update results. Stored on
 * this device only — peer state is recorded only from real Telegram heartbeats.
 */
final class EventStore {

    static final int INFO = 0;
    static final int SUCCESS = 1;
    static final int WARN = 2;
    static final int ERROR = 3;
    static final int COMMAND = 4;

    static final class Event {
        final long at;
        final int type;
        final String title;
        final String detail;

        Event(long at, int type, String title, String detail) {
            this.at = at;
            this.type = type;
            this.title = title;
            this.detail = detail == null ? "" : detail;
        }
    }

    private static final String PREFS = "yt_events";
    private static final String KEY_ITEMS = "items";
    private static final int LIMIT = 120;
    private static final Object LOCK = new Object();

    private EventStore() {
    }

    static void record(Context context, int type, String title, String detail) {
        if (context == null || title == null) {
            return;
        }
        synchronized (LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray items = readArray(prefs.getString(KEY_ITEMS, "[]"));
            JSONObject entry = new JSONObject();
            try {
                entry.put("at", System.currentTimeMillis());
                entry.put("type", type);
                entry.put("title", title);
                entry.put("detail", detail == null ? "" : detail);
                items.put(entry);
                while (items.length() > LIMIT) {
                    items.remove(0);
                }
                prefs.edit().putString(KEY_ITEMS, items.toString()).apply();
            } catch (Exception ignored) {
                // Event log is best-effort; never affect bot operation.
            }
        }
    }

    static List<Event> all(Context context) {
        List<Event> result = new ArrayList<>();
        if (context == null) {
            return result;
        }
        synchronized (LOCK) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray items = readArray(prefs.getString(KEY_ITEMS, "[]"));
            for (int i = items.length() - 1; i >= 0; i--) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                result.add(new Event(
                        o.optLong("at"),
                        o.optInt("type", INFO),
                        o.optString("title", ""),
                        o.optString("detail", "")));
            }
        }
        return result;
    }

    static void clear(Context context) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY_ITEMS).apply();
        }
    }

    static int colorFor(int type) {
        switch (type) {
            case SUCCESS:
                return R.color.accent;
            case WARN:
                return R.color.warning;
            case ERROR:
                return R.color.error;
            case COMMAND:
                return R.color.accent_dim;
            default:
                return R.color.text_secondary;
        }
    }

    static String labelFor(int type) {
        switch (type) {
            case SUCCESS:
                return "OK";
            case WARN:
                return "WARN";
            case ERROR:
                return "ERR";
            case COMMAND:
                return "CMD";
            default:
                return "INFO";
        }
    }

    private static JSONArray readArray(String raw) {
        try {
            return new JSONArray(raw == null ? "[]" : raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }
}
