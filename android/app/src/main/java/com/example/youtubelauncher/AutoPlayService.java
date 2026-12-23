package com.example.youtubelauncher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Path;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal accessibility service.
 *
 * Three jobs:
 *  1. Being an enabled, system-bound service exempts the app from the
 *     Android 10+ background-activity-start restrictions.
 *  2. While the YouTube app is in the foreground it reads the screen to
 *     remember the video being watched, so the app can reopen it later.
 *  3. On an explicit manual/remote command it drives the YouTube app
 *     end-to-end: opens it, taps the search button, types the query,
 *     submits the search, and taps the first video result. Over a keyguard
 *     it resolves the first result (or plays a linked video directly) in
 *     the app's own show-when-locked player. There is no idle trigger.
 */
public class AutoPlayService extends AccessibilityService {

    private static final String TAG = "AutoPlayService";

    // Target package, URI schemes and search URLs are plain strings. Hiding
    // these adds no real protection and only looks like evasion to scanners.
    private static final String YOUTUBE_PACKAGE = "com.google.android.youtube";
    private static final String APP_SCHEME = "vnd.youtube:";
    private static final String WEB_URL = "https://www.youtube.com/watch?v=";
    /** "factorio livestream mitanjan" — typed into YouTube's search box. */
    static final String SEARCH_QUERY = "factorio livestream mitanjan";
    /** ":id/search_edit_text" — prefixed with the package name at runtime. */
    private static final String SEARCH_EDIT_SUFFIX = ":id/search_edit_text";
    /** "https://www.youtube.com/results?search_query=" — used when the
     *  keyguard is up and the YouTube app itself cannot be driven. */
    private static final String RESULTS_URL =
            "https://www.youtube.com/results?search_query=";

    // ------------------------------------------------------------------
    // Screen reading. Deliberately narrow so the a11y usage stays benign:
    // only the YouTube app's window is read, only 11-char video ids are
    // extracted, and scans are throttled.
    // ------------------------------------------------------------------
    private static final Pattern VIDEO_ID =
            Pattern.compile("(?:watch\\?v=|youtu\\.be/|shorts/|embed/)([A-Za-z0-9_-]{11})");
    /** First videoRenderer in YouTube's search-results JSON. */
    private static final Pattern FIRST_RESULT_ID =
            Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"");
    /** Looser fallback if YouTube changes the renderer shape. */
    private static final Pattern ANY_VIDEO_ID =
            Pattern.compile("\"videoId\":\"([A-Za-z0-9_-]{11})\"");
    /** A bare 11-char video id, accepted as a direct-play Telegram command. */
    private static final Pattern BARE_VIDEO_ID =
            Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final int MAX_NODES = 500;
    private static final long SCAN_INTERVAL_MS = 1500;

    private static volatile String lastSeenVideoId;
    private volatile long lastScan;

    /** Most recent video id seen on screen while YouTube was in the
     *  foreground, or null. */
    public static String getLastSeenVideoId() {
        return lastSeenVideoId;
    }

    public static long getLastPollAt() {
        return lastPollAt;
    }

    public static String getLastPollError() {
        return lastPollError;
    }

    public static String getLastCommand() {
        return lastCommand;
    }

    public static long getLastCommandAt() {
        return lastCommandAt;
    }

    private static volatile AutoPlayService instance;

    /** Null when the service is not enabled in system settings. */
    public static AutoPlayService getInstance() {
        return instance;
    }

    // ---------------------------------------------------------------
    // Search-session tuning. Playback is only started by the manual
    // button or by a remote command — there is no inactivity trigger.
    // ---------------------------------------------------------------

    /** Overall time budget for the search-and-click session. */
    private static final long SEARCH_TIMEOUT_MS = 45_000L;
    /** Give up if YouTube never comes forward (e.g. a secure keyguard). */
    private static final long NO_WINDOW_TIMEOUT_MS = 12_000L;
    /** Polling interval while a search session is running. */
    private static final long SEARCH_TICK_MS = 700L;
    /** How often the query submit (IME enter) is retried before moving on. */
    private static final int MAX_SUBMIT_ATTEMPTS = 3;
    /** Node-visit cap for the search screen scans. */
    private static final int MAX_SEARCH_NODES = 1500;

    /** Search session phases. */
    private static final int PHASE_NONE = 0;
    private static final int PHASE_CLICK_SEARCH = 1;
    private static final int PHASE_TYPE_QUERY = 2;
    private static final int PHASE_CLICK_RESULT = 3;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private final Runnable searchTick = this::runSearchTick;
    private PowerManager.WakeLock screenLock;

    private volatile int searchPhase = PHASE_NONE;
    private long searchDeadline;
    private long searchStartedAt;
    private int submitAttempts;
    /** Query used by the current search session (manual or remote command). */
    private volatile String activeQuery = SEARCH_QUERY;

    // ---------------------------------------------------------------
    // Remote fleet control. Each phone polls its own Telegram bot, so it
    // owns an independent update queue and cannot steal commands from a
    // different phone. Commands reuse the same playback flows as the
    // manual button.
    // ---------------------------------------------------------------
    private Thread pollThread;
    private volatile boolean pollRunning;
    private static volatile long lastPollAt;
    private static volatile String lastPollError;
    private static volatile String lastCommand;
    private static volatile long lastCommandAt;
    private static volatile long lastChatId;

    private static final int COMMAND_NONE = 0;
    private static final int COMMAND_PLAY = 1;
    private static final int COMMAND_STATUS = 2;
    private static final int COMMAND_HELP = 3;

    private static final class ParsedCommand {
        final int kind;
        final String target;
        final String query;

        ParsedCommand(int kind, String target, String query) {
            this.kind = kind;
            this.target = target;
            this.query = query;
        }
    }

    private static final class TargetQuery {
        final String target;
        final String query;

        TargetQuery(String target, String query) {
            this.target = target;
            this.query = query;
        }
    }

    /** Only releases the playback wake lock when the user comes back. */
    private final BroadcastReceiver userPresentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                releaseScreenLock();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.i(TAG, "Accessibility service connected");
        IntentFilter userPresent = new IntentFilter(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(userPresentReceiver, userPresent, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(userPresentReceiver, userPresent);
        }
        startPolling();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        Log.i(TAG, "Accessibility service unbound");
        stopPolling();
        searchHandler.removeCallbacks(searchTick);
        searchPhase = PHASE_NONE;
        releaseScreenLock();
        try {
            unregisterReceiver(userPresentReceiver);
        } catch (IllegalArgumentException ignored) {
            // not registered
        }
        return super.onUnbind(intent);
    }

    private void releaseScreenLock() {
        if (screenLock != null && screenLock.isHeld()) {
            screenLock.release();
        }
    }

    /** Turns the display on for a manual or remote-triggered playback. */
    private void wakeScreen() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm == null) {
            return;
        }
        if (screenLock == null) {
            screenLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP, "ytlauncher:play");
        }
        // Held until ACTION_USER_PRESENT or the 10-minute cap so the
        // video can play end-to-end.
        screenLock.acquire(10 * 60 * 1000L);
    }

    // ---------------------------------------------------------------
    // Remote commands from Telegram. A command is either a YouTube
    // link/bare video id (that exact video) or a search string (the same
    // UI automation / first-result flow as the manual button).
    // ---------------------------------------------------------------

    /** Starts the background poller. Config may be filled in later. */
    private void startPolling() {
        if (pollThread != null && pollThread.isAlive()) {
            return;
        }
        pollRunning = true;
        pollThread = new Thread(this::pollLoop, "yt-telegram-poll");
        pollThread.setDaemon(true);
        pollThread.start();
        Log.i(TAG, "Telegram poller started");
    }

    private void stopPolling() {
        pollRunning = false;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
    }

    private void pollLoop() {
        PowerManager pm = getSystemService(PowerManager.class);
        PowerManager.WakeLock pollLock = pm == null ? null
                : pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytlauncher:telegram_poll");
        if (pollLock != null) {
            pollLock.setReferenceCounted(false);
        }
        while (pollRunning) {
            if (TelegramConfig.configured(this)) {
                try {
                    // Keep the CPU awake while Telegram long-polls (25s).
                    if (pollLock != null) {
                        pollLock.acquire(45_000L);
                    }
                    long offset = TelegramConfig.updateOffset(this);
                    String token = TelegramConfig.token(this);
                    if (TelegramConfig.botUsername(this).isEmpty()) {
                        // Cache our username so /command@other_bot is ignored.
                        try {
                            TelegramConfig.saveBotUsername(this, TelegramClient.getMe(token));
                        } catch (Exception ignored) {
                            // Retried on the next poll.
                        }
                    }
                    List<TelegramClient.Update> updates = TelegramClient.getUpdates(
                            token, offset, 25);
                    lastPollAt = System.currentTimeMillis();
                    lastPollError = null;

                    long nextOffset = offset;
                    String newestPlay = null;
                    String device = TelegramConfig.deviceId(this);
                    Set<Long> allowed = TelegramConfig.allowedUsers(this);
                    for (TelegramClient.Update update : updates) {
                        if (update.id >= nextOffset) {
                            nextOffset = update.id + 1;
                        }
                        // Bots cannot command each other, and only the owner's
                        // user ids are trusted.
                        if (update.fromBot || !allowed.contains(update.fromId)
                                || update.text == null || update.text.trim().isEmpty()) {
                            continue;
                        }
                        lastChatId = update.chatId;
                        ParsedCommand parsed = parseCommand(update.text.trim());
                        if (parsed == null || !targetMatches(parsed.target, device)) {
                            continue;
                        }
                        if (parsed.kind == COMMAND_PLAY) {
                            if (!parsed.query.isEmpty()) {
                                newestPlay = parsed.query;
                            }
                        } else if (parsed.kind == COMMAND_STATUS) {
                            sendStatus(update.chatId);
                        } else if (parsed.kind == COMMAND_HELP) {
                            sendHelp(update.chatId);
                        }
                    }
                    TelegramConfig.saveUpdateOffset(this, nextOffset);
                    if (newestPlay != null) {
                        // If several commands arrived while offline, play the newest.
                        final String command = newestPlay;
                        mainHandler.post(() -> playCommand(command));
                    }
                } catch (Exception e) {
                    lastPollAt = System.currentTimeMillis();
                    lastPollError = String.valueOf(e.getMessage());
                    Log.w(TAG, "Telegram poll failed: " + e.getMessage());
                } finally {
                    if (pollLock != null && pollLock.isHeld()) {
                        pollLock.release();
                    }
                }
            }
            // Sleep in short slices so a newly saved config applies quickly.
            long deadline = SystemClock.elapsedRealtime()
                    + TelegramConfig.pollIntervalSeconds(this) * 1000L;
            while (pollRunning && SystemClock.elapsedRealtime() < deadline) {
                try {
                    Thread.sleep(Math.min(1000L,
                            Math.max(1L, deadline - SystemClock.elapsedRealtime())));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** Parses a group message into a command, optional target and query. */
    private ParsedCommand parseCommand(String raw) {
        String text = raw.trim();
        String command = "";
        String rest = "";
        if (text.startsWith("/")) {
            int space = text.indexOf(' ');
            if (space < 0) {
                command = text;
            } else {
                command = text.substring(0, space);
                rest = text.substring(space + 1).trim();
            }
            // /command@some_bot is only for that specific device bot.
            int at = command.indexOf('@');
            if (at > 0) {
                String mention = command.substring(at + 1);
                String mine = TelegramConfig.botUsername(this);
                if (mine.isEmpty() || !mine.equalsIgnoreCase(mention)) {
                    return null;
                }
                command = command.substring(0, at);
            }
        }
        String lower = command.toLowerCase(Locale.ROOT);
        if ("/help".equals(lower) || "/start".equals(lower)) {
            return new ParsedCommand(COMMAND_HELP, null, "");
        }
        if ("/status".equals(lower)) {
            TargetQuery parsed = parseTarget(rest);
            return new ParsedCommand(COMMAND_STATUS, parsed.target, parsed.query);
        }
        if ("/play".equals(lower)) {
            TargetQuery parsed = parseTarget(rest);
            return parsed.query.isEmpty()
                    ? null : new ParsedCommand(COMMAND_PLAY, parsed.target, parsed.query);
        }
        if (command.isEmpty() && extractDirectVideoId(text) != null) {
            // Convenience: a bare link or video id is a broadcast play.
            return new ParsedCommand(COMMAND_PLAY, "all", text);
        }
        return null;
    }

    /** Pulls an optional "-d <device-id>" / "--device <device-id>" prefix. */
    private static TargetQuery parseTarget(String rest) {
        String value = rest == null ? "" : rest.trim();
        if (value.startsWith("-d ")) {
            value = value.substring(3).trim();
            int space = value.indexOf(' ');
            if (space < 0) {
                return new TargetQuery(value, "");
            }
            return new TargetQuery(value.substring(0, space).trim(),
                    value.substring(space + 1).trim());
        }
        if (value.startsWith("--device ")) {
            value = value.substring("--device ".length()).trim();
            int space = value.indexOf(' ');
            if (space < 0) {
                return new TargetQuery(value, "");
            }
            return new TargetQuery(value.substring(0, space).trim(),
                    value.substring(space + 1).trim());
        }
        return new TargetQuery(null, value);
    }

    private static boolean targetMatches(String target, String device) {
        return target == null || target.isEmpty()
                || "all".equalsIgnoreCase(target) || device.equalsIgnoreCase(target);
    }

    /** Replies in the command's chat with this phone's current state. */
    private void sendStatus(long chatId) {
        long now = System.currentTimeMillis();
        StringBuilder text = new StringBuilder("STATUS ");
        text.append(TelegramConfig.deviceId(this)).append(" | last cmd: ");
        String command = getLastCommand();
        text.append(command == null ? "none" : command);
        if (getLastCommandAt() > 0) {
            text.append(" (").append(age(getLastCommandAt(), now)).append(" ago)");
        }
        long polled = getLastPollAt();
        text.append(" | last poll: ").append(polled == 0 ? "never" : age(polled, now) + " ago");
        String error = getLastPollError();
        text.append(" | ").append(error == null ? "ok" : "error: " + error);
        String seen = getLastSeenVideoId();
        if (seen != null) {
            text.append(" | on screen: ").append(seen);
        }
        try {
            TelegramClient.sendMessage(TelegramConfig.token(this), chatId, text.toString());
        } catch (Exception e) {
            Log.w(TAG, "Could not send status: " + e.getMessage());
        }
    }

    /** Replies in the command's chat with the supported group commands. */
    private void sendHelp(long chatId) {
        String text = "Commands (post in this group):\n"
                + "/play <link or search text> — play on every phone\n"
                + "/play -d <device-id> <text> — play on one phone\n"
                + "/status — this phone replies with its status\n"
                + "/status -d <device-id> — only that phone replies\n"
                + "/help\n"
                + "A YouTube link or bare 11-char video id also plays that exact video.";
        try {
            TelegramClient.sendMessage(TelegramConfig.token(this), chatId, text);
        } catch (Exception e) {
            Log.w(TAG, "Could not send help: " + e.getMessage());
        }
    }

    private static String age(long then, long now) {
        long seconds = Math.max(0, (now - then) / 1000L);
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        return minutes < 60 ? minutes + "m" : (minutes / 60) + "h";
    }

    /** Manual Test status button: replies in the chat of the last valid command. */
    boolean sendTestStatus() {
        if (lastChatId == 0) {
            return false;
        }
        sendStatus(lastChatId);
        return true;
    }

    /**
     * Executes a command received from Telegram: wakes the screen, supersedes
     * any running search, then launches either the exact linked video or the
     * first result for a search query, using the same flows as the manual button.
     */
    public void playCommand(String input) {
        if (input == null) {
            return;
        }
        String value = input.trim();
        if (value.isEmpty()) {
            return;
        }
        lastCommand = value;
        lastCommandAt = System.currentTimeMillis();
        Log.i(TAG, "Remote command: " + value);

        stopSearchSession();
        wakeScreen();

        String videoId = extractDirectVideoId(value);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        boolean locked = keyguard != null && keyguard.isKeyguardLocked();

        if (videoId != null) {
            // Exact video: open it in YouTube when unlocked, in our own
            // show-when-locked player over a secure keyguard.
            if (locked) {
                playVideoOverLockScreen(videoId);
            } else {
                PlayerActivity.dismiss();
                launch(this, videoId);
            }
        } else {
            activeQuery = value;
            if (locked) {
                playFirstResultOverLockScreen(value);
            } else {
                PlayerActivity.dismiss();
                startSearchSession(value);
            }
        }
    }

    /** Extracts a video id from a YouTube link or a bare 11-char id. */
    private static String extractDirectVideoId(String input) {
        Matcher m = VIDEO_ID.matcher(input);
        if (m.find()) {
            return m.group(1);
        }
        if (BARE_VIDEO_ID.matcher(input).matches()) {
            return input;
        }
        return null;
    }

    // ---------------------------------------------------------------
    // Search session: open the YouTube app, tap its Search button, type
    // the query, submit it, and tap the first video result.
    // ---------------------------------------------------------------

    private void startSearchSession(String query) {
        activeQuery = query == null || query.trim().isEmpty()
                ? SEARCH_QUERY : query.trim();
        if (!openYouTubeApp()) {
            releaseScreenLock();
            return;
        }
        submitAttempts = 0;
        searchStartedAt = SystemClock.elapsedRealtime();
        searchDeadline = searchStartedAt + SEARCH_TIMEOUT_MS;
        searchPhase = PHASE_CLICK_SEARCH;
        searchHandler.removeCallbacks(searchTick);
        searchHandler.postDelayed(searchTick, SEARCH_TICK_MS);
    }

    private void stopSearchSession() {
        searchHandler.removeCallbacks(searchTick);
        searchPhase = PHASE_NONE;
    }

    // ---------------------------------------------------------------
    // Locked-screen fallback: the YouTube app cannot be driven over a
    // keyguard, so resolve the first search result from YouTube's results
    // page and play it in our own show-when-locked player.
    // ---------------------------------------------------------------

    private void playFirstResultOverLockScreen() {
        playFirstResultOverLockScreen(activeQuery);
    }

    private void playFirstResultOverLockScreen(String query) {
        activeQuery = query == null || query.trim().isEmpty()
                ? SEARCH_QUERY : query.trim();
        // Network work on a background thread; the a11y service binding
        // still exempts the startActivity below from background limits.
        new Thread(() -> {
            String id = resolveFirstVideoId(activeQuery);
            if (id == null) {
                Log.w(TAG, "Could not resolve the first search result");
                releaseScreenLock();
                return;
            }
            Log.i(TAG, "Playing first result in over-lock player: " + id);
            playVideoOverLockScreen(id);
        }, "yt-search-resolve").start();
    }

    /** Shows the given video id in our own player over the keyguard. */
    private void playVideoOverLockScreen(String videoId) {
        Intent player = new Intent(this, PlayerActivity.class)
                .putExtra(PlayerActivity.EXTRA_VIDEO_ID, videoId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(player);
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "Player activity unavailable", e);
            releaseScreenLock();
        }
    }

    /** Fetches YouTube's search results and extracts the first video id. */
    private static String resolveFirstVideoId(String query) {
        HttpURLConnection conn = null;
        try {
            String url = RESULTS_URL + URLEncoder.encode(query, "UTF-8")
                    + "&hl=en&gl=US";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 9) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            // Without this, YouTube serves a consent page to many regions.
            conn.setRequestProperty("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+1");
            int status = conn.getResponseCode();
            Log.i(TAG, "Search results HTTP " + status);
            if (status != HttpURLConnection.HTTP_OK) {
                return null;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) != -1 && total < 4_000_000) {
                out.write(buf, 0, n);
                total += n;
            }
            in.close();
            String html = new String(out.toByteArray(), StandardCharsets.UTF_8);
            // YouTube embeds its results JSON as a JS string with escaped
            // quotes (\x22, \u0022). Normalize those before matching.
            String json = html.replace("\\x22", "\"").replace("\\u0022", "\"");
            Log.d(TAG, "Search results HTML: " + total + " bytes");
            Matcher m = FIRST_RESULT_ID.matcher(json);
            if (m.find()) {
                return m.group(1);
            }
            m = ANY_VIDEO_ID.matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            Log.e(TAG, "Failed to resolve first search result", e);
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** Opens the YouTube app's main (launcher) activity. */
    private boolean openYouTubeApp() {
        Intent home = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(YOUTUBE_PACKAGE)
                // Dismiss a swipe keyguard so the playback stays visible.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        try {
            startActivity(home);
            Log.i(TAG, "Opened YouTube app");
            return true;
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "YouTube app not installed — search aborted");
            return false;
        }
    }

    private void runSearchTick() {
        if (searchPhase == PHASE_NONE) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now > searchDeadline) {
            Log.w(TAG, "Search session timed out in phase " + searchPhase);
            stopSearchSession();
            releaseScreenLock(); // nothing started playing
            return;
        }
        if (now - searchStartedAt > NO_WINDOW_TIMEOUT_MS && youtubeRoot() == null) {
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            if (keyguard != null && keyguard.isKeyguardLocked()) {
                // The keyguard is up, so the YouTube app never becomes
                // visible. Fall back to the app's own over-lock-screen
                // player instead.
                Log.w(TAG, "YouTube never came forward — using over-lock player");
                stopSearchSession();
                playFirstResultOverLockScreen();
            } else {
                // Unlocked but YouTube never came forward. Do not open the
                // over-lock player here; just end this attempt.
                Log.w(TAG, "YouTube never came forward while unlocked — aborting");
                stopSearchSession();
                releaseScreenLock();
            }
            return;
        }
        try {
            switch (searchPhase) {
                case PHASE_CLICK_SEARCH:
                    stepClickSearch();
                    break;
                case PHASE_TYPE_QUERY:
                    stepTypeQuery();
                    break;
                case PHASE_CLICK_RESULT:
                    stepClickResult();
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            Log.e(TAG, "Search step failed (phase " + searchPhase + ")", e);
        }
        if (searchPhase != PHASE_NONE) {
            searchHandler.postDelayed(searchTick, SEARCH_TICK_MS);
        }
    }

    /** Phase 1: tap the "Search" button on YouTube's main screen. */
    private void stepClickSearch() {
        AccessibilityNodeInfo root = youtubeRoot();
        if (root == null) {
            return; // app still loading
        }
        if (findSearchField(root) != null) {
            searchPhase = PHASE_TYPE_QUERY; // already on the search screen
            return;
        }
        AccessibilityNodeInfo button = findSearchButton(root);
        if (button != null && clickNode(button)) {
            Log.i(TAG, "Tapped the search button");
            searchPhase = PHASE_TYPE_QUERY;
        }
    }

    /** Phase 2: type the active query into the search field and submit it. */
    private void stepTypeQuery() {
        AccessibilityNodeInfo root = youtubeRoot();
        if (root == null) {
            return;
        }
        AccessibilityNodeInfo field = findSearchField(root);
        if (field == null) {
            // The first tap may not have registered — retry the button.
            AccessibilityNodeInfo button = findSearchButton(root);
            if (button != null) {
                clickNode(button);
            }
            return;
        }
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        CharSequence current = field.getText();
        if (!activeQuery.contentEquals(current == null ? "" : current)) {
            // "Inject the keystrokes": set the field's text through the
            // accessibility layer, as automation apps do.
            Bundle args = new Bundle();
            args.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    activeQuery);
            boolean typed = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            Log.i(TAG, "Typed query into search field: " + typed);
            if (!typed) {
                return; // retry on the next tick
            }
        }
        submitAttempts++;
        if (submitQuery(field)) {
            searchPhase = PHASE_CLICK_RESULT;
        } else if (submitAttempts >= MAX_SUBMIT_ATTEMPTS) {
            Log.w(TAG, "Query submit failed " + submitAttempts
                    + " times — scanning for results anyway");
            searchPhase = PHASE_CLICK_RESULT;
        }
    }

    /** Presses the keyboard's search/enter action for the search field. */
    private boolean submitQuery(AccessibilityNodeInfo field) {
        if (Build.VERSION.SDK_INT >= 30) {
            // AccessibilityAction.ACTION_IME_ENTER only exists from API 30;
            // the version guard keeps this field access off API 29 devices.
            if (field.performAction(AccessibilityNodeInfo.AccessibilityAction
                    .ACTION_IME_ENTER.getId(), null)) {
                Log.i(TAG, "Submitted query via IME enter");
                return true;
            }
        }
        // Fallback: some YouTube screens keep a search control around.
        AccessibilityNodeInfo root = youtubeRoot();
        if (root != null) {
            AccessibilityNodeInfo button = findSearchButton(root);
            if (button != null && clickNode(button)) {
                Log.i(TAG, "Submitted query via the search button");
                return true;
            }
        }
        return false;
    }

    /** Phase 3: tap the first video result on the results screen. */
    private void stepClickResult() {
        AccessibilityNodeInfo root = youtubeRoot();
        if (root == null) {
            return;
        }
        AccessibilityNodeInfo row = findFirstVideoRow(root);
        if (row == null) {
            return; // results still loading
        }
        if (clickNode(row)) {
            Log.i(TAG, "Tapped the first search result");
            stopSearchSession();
        }
    }

    /** Root node of the largest YouTube window, or null. */
    private AccessibilityNodeInfo youtubeRoot() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && YOUTUBE_PACKAGE.contentEquals(root.getPackageName())) {
            return root;
        }
        // With the keyboard open the "active" window can be reported as the
        // IME; fall back to the biggest YouTube window on screen.
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) {
                return null;
            }
            AccessibilityNodeInfo best = null;
            long bestArea = 0;
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo r = window == null ? null : window.getRoot();
                if (r == null || !YOUTUBE_PACKAGE.contentEquals(r.getPackageName())) {
                    continue;
                }
                Rect b = new Rect();
                r.getBoundsInScreen(b);
                long area = (long) b.width() * b.height();
                if (area > bestArea) {
                    bestArea = area;
                    best = r;
                }
            }
            return best;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Finds the search button on YouTube's main screen: the topmost node
     * whose text or content description is "Search".
     */
    private AccessibilityNodeInfo findSearchButton(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo best = null;
        int bestTop = Integer.MAX_VALUE;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_SEARCH_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (matchesLabel(node, "search") || matchesLabel(node, "search youtube")) {
                Rect b = new Rect();
                node.getBoundsInScreen(b);
                if (!b.isEmpty() && b.top < bestTop) {
                    bestTop = b.top;
                    best = node;
                }
            }
            enqueueChildren(node, queue);
        }
        if (best == null) {
            Log.d(TAG, "Search button not found yet");
        }
        return best;
    }

    /** Finds YouTube's search input, by its view id first, then by class. */
    private AccessibilityNodeInfo findSearchField(AccessibilityNodeInfo root) {
        try {
            List<AccessibilityNodeInfo> byId = root.findAccessibilityNodeInfosByViewId(
                    YOUTUBE_PACKAGE + SEARCH_EDIT_SUFFIX);
            if (byId != null && !byId.isEmpty()) {
                return byId.get(0);
            }
        } catch (Exception ignored) {
        }
        // Fallback: the first editable text field on screen.
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_SEARCH_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (node.isEditable()
                    && "android.widget.EditText".contentEquals(node.getClassName())) {
                return node;
            }
            enqueueChildren(node, queue);
        }
        return null;
    }

    /**
     * Finds the first video row in the search results: the topmost node
     * that is tall and wide like a result row and sits below the search
     * bar and the filter chips. Clickable rows win; a size-matching
     * non-clickable row is kept as a fallback (it gets tapped physically).
     */
    private AccessibilityNodeInfo findFirstVideoRow(AccessibilityNodeInfo root) {
        Rect screen = new Rect();
        root.getBoundsInScreen(screen);
        int screenWidth = Math.max(screen.width(), 1);
        int screenHeight = Math.max(screen.height(), 1);
        int minHeight = dp(75);           // result rows are ~90 dp+ tall
        int minTop = screenHeight / 8;    // below the search bar + chips
        int minWidth = screenWidth * 3 / 5;

        AccessibilityNodeInfo bestClickable = null;
        Rect bestClickableBounds = null;
        AccessibilityNodeInfo bestAny = null;
        Rect bestAnyBounds = null;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_SEARCH_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            Rect b = new Rect();
            node.getBoundsInScreen(b);
            if (!b.isEmpty() && b.height() >= minHeight && b.top >= minTop
                    && b.width() >= minWidth && b.height() <= screenHeight / 2) {
                // Not a chip, not the search bar, not a narrow shorts card,
                // not a full-list container — shaped like a result row.
                if (node.isClickable()) {
                    if (bestClickable == null || b.top < bestClickableBounds.top
                            || (b.top == bestClickableBounds.top
                            && b.height() > bestClickableBounds.height())) {
                        bestClickable = node;
                        bestClickableBounds = b;
                    }
                } else if (bestAny == null || b.top < bestAnyBounds.top) {
                    bestAny = node;
                    bestAnyBounds = b;
                }
            }
            enqueueChildren(node, queue);
        }
        if (bestClickable != null) {
            return bestClickable;
        }
        if (bestAny == null) {
            Log.d(TAG, "No result row found yet");
        }
        return bestAny;
    }

    /** Clicks a node: an a11y action first, a physical tap as fallback. */
    private boolean clickNode(AccessibilityNodeInfo target) {
        if (target.isClickable()) {
            if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        } else {
            AccessibilityNodeInfo clickable = clickableFor(target);
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        }
        Rect b = new Rect();
        target.getBoundsInScreen(b);
        if (b.isEmpty()) {
            return false;
        }
        return tap(b.exactCenterX(), b.exactCenterY());
    }

    /** Nearest clickable self-or-ancestor, or null. */
    private static AccessibilityNodeInfo clickableFor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        for (int i = 0; cur != null && i < 8; i++) {
            if (cur.isClickable()) {
                return cur;
            }
            cur = cur.getParent();
        }
        return null;
    }

    /** Physically taps a screen point (fallback for ACTION_CLICK). */
    private boolean tap(float x, float y) {
        try {
            Path path = new Path();
            path.moveTo(x, y);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 50))
                    .build();
            return dispatchGesture(gesture, null, null);
        } catch (Exception e) {
            Log.e(TAG, "Tap gesture failed", e);
            return false;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static void enqueueChildren(AccessibilityNodeInfo node,
                                        ArrayDeque<AccessibilityNodeInfo> queue) {
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                queue.add(child);
            }
        }
    }

    private static boolean matchesLabel(AccessibilityNodeInfo node, String label) {
        return label.contentEquals(lower(node.getText()))
                || label.contentEquals(lower(node.getContentDescription()));
    }

    private static CharSequence lower(CharSequence s) {
        return s == null ? "" : s.toString().toLowerCase();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }
        // Only ever look at the YouTube app's windows.
        CharSequence pkg = event.getPackageName();
        if (pkg == null || !YOUTUBE_PACKAGE.contentEquals(pkg)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastScan < SCAN_INTERVAL_MS) {
            return;
        }
        lastScan = now;
        scanForVideoId();
    }

    /** Walks the active window's node tree looking for a video id in any
     *  text or content description. */
    private void scanForVideoId() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            String id = extractVideoId(node.getText());
            if (id == null) {
                id = extractVideoId(node.getContentDescription());
            }
            if (id != null) {
                lastSeenVideoId = id;
                Log.i(TAG, "Saw video on screen: " + id);
                return;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
    }

    /** Pulls an 11-char video id out of a "watch?v=…", "youtu.be/…" or
     *  "shorts/…" reference, or returns null. */
    private static String extractVideoId(CharSequence text) {
        if (text == null || text.length() < 11) {
            return null;
        }
        Matcher m = VIDEO_ID.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    @Override
    public void onInterrupt() {
        // Nothing to do.
    }

    public void openYouTube(String videoId) {
        launch(this, videoId);
    }

    /**
     * Opens the video in the YouTube app, falling back to the browser when the
     * app is not installed.
     *
     * @return true if an activity was launched.
     */
    public static boolean launch(Context context, String videoId) {
        Intent appIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(APP_SCHEME + videoId))
                .setPackage(YOUTUBE_PACKAGE)
                // Dismiss a swipe keyguard so the playback stays visible.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        try {
            context.startActivity(appIntent);
            Log.i(TAG, "Launched YouTube app for " + videoId);
            return true;
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "YouTube app not installed, falling back to browser");
            Intent webIntent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse(WEB_URL + videoId))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(webIntent);
                return true;
            } catch (ActivityNotFoundException e2) {
                Log.e(TAG, "No app can handle the video URL", e2);
                return false;
            }
        }
    }
}
