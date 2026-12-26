package com.example.youtubelauncher;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Background control service for one phone.
 *
 * No accessibility service, no UI automation and no embedded WebView player:
 * every playback is an Android intent into the real YouTube app
 * (vnd.youtube:&lt;id&gt;), so YouTube itself renders the watch page and counts
 * genuine views. Search queries resolve the top video id from YouTube's
 * results page and then launch that exact video in YouTube; if the lookup
 * fails, YouTube's own in-app search screen is opened instead.
 *
 * The only permission needed to launch YouTube from the background on Android
 * 10+ is SYSTEM_ALERT_WINDOW ("Display over other apps") — this service never
 * draws an overlay, it only relies on the platform's documented BAL exemption.
 */
public class ControlService extends Service {

    private static final String TAG = "ControlService";
    private static final String CHANNEL_ID = "ytlauncher_control";
    private static final int NOTIFICATION_ID = 4101;

    private static final String YOUTUBE_PACKAGE = "com.google.android.youtube";
    private static final String APP_SCHEME = "vnd.youtube:";
    private static final String WEB_URL = "https://www.youtube.com/watch?v=";
    private static final String RESULTS_URL =
            "https://www.youtube.com/results?search_query=";

    private static final Pattern VIDEO_ID =
            Pattern.compile("(?:watch\\?v=|youtu\\.be/|shorts/|embed/)([A-Za-z0-9_-]{11})");
    private static final Pattern BARE_VIDEO_ID =
            Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern FIRST_RESULT_ID =
            Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"");
    private static final Pattern ANY_VIDEO_ID =
            Pattern.compile("\"videoId\":\"([A-Za-z0-9_-]{11})\"");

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

    private static volatile ControlService instance;
    private static volatile long lastPollAt;
    private static volatile String lastPollError;
    private static volatile String lastCommand;
    private static volatile long lastCommandAt;
    private static volatile String lastVideoId;
    private static volatile long lastChatId;
    private static volatile long lastHeartbeatAt;
    private static volatile boolean heartbeatDirty = true;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService heartbeatExecutor = Executors.newSingleThreadExecutor();
    private Thread pollThread;
    private volatile boolean pollRunning;
    private volatile int resolveGeneration;
    private PowerManager.WakeLock screenLock;
    private ConnectivityManager.NetworkCallback networkCallback;

    /** Null when the foreground service is not running. */
    public static ControlService getInstance() {
        return instance;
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

    /** Last video id actually handed to the YouTube app, or null. */
    public static String getLastVideoId() {
        return lastVideoId;
    }

    public static long getLastHeartbeatAt() {
        return lastHeartbeatAt;
    }

    /** True when the user granted "Display over other apps" (BAL exemption). */
    public static boolean canLaunchInBackground(Context context) {
        return Settings.canDrawOverlays(context);
    }

    /** Starts (or restarts) the foreground poller. */
    public static void start(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(context.getApplicationContext(), ControlService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.getApplicationContext().startForegroundService(intent);
            } else {
                context.getApplicationContext().startService(intent);
            }
        } catch (Exception e) {
            // Android may block background/boot FGS starts (e.g. dataSync after boot).
            Log.w(TAG, "Could not start control service: " + e.getMessage());
            EventStore.record(context, EventStore.WARN, "Control service not started",
                    String.valueOf(e.getMessage()));
        }
    }

    /**
     * dataSync foreground services cannot start from BOOT_COMPLETED on modern
     * Android; the user must open the app once after reboot.
     */
    static boolean canStartFromBoot() {
        return Build.VERSION.SDK_INT < 31;
    }

    private final BroadcastReceiver userPresentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                releaseScreenLock();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        try {
            startForegroundNotification();
        } catch (Exception e) {
            // Starting a dataSync FGS from BOOT_COMPLETED is blocked on Android 12+.
            // Never crash-loop; the app will start the service when opened.
            Log.w(TAG, "Foreground start not allowed: " + e.getMessage());
            EventStore.record(this, EventStore.WARN, "Control service deferred",
                    "Open the app once to start Telegram control (" + e.getMessage() + ")");
            instance = null;
            stopSelf();
            return;
        }
        IntentFilter userPresent = new IntentFilter(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(userPresentReceiver, userPresent, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(userPresentReceiver, userPresent);
        }
        EventStore.record(this, EventStore.SUCCESS, "Control service started",
                "Telegram poller online");
        watchNetwork();
        startPolling();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startPolling();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        instance = null;
        stopPolling();
        heartbeatExecutor.shutdownNow();
        executor.shutdownNow();
        unwatchNetwork();
        resolveGeneration++;
        releaseScreenLock();
        try {
            unregisterReceiver(userPresentReceiver);
        } catch (IllegalArgumentException ignored) {
            // not registered
        }
        EventStore.record(this, EventStore.WARN, "Control service stopped",
                "Remote commands paused");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "Telegram control", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Keeps this device's Telegram command poller running");
                nm.createNotificationChannel(channel);
            }
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = launch == null ? null
                : PendingIntent.getActivity(this, 0, launch, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_stat_control)
                .setContentTitle("YouTube Launcher control")
                .setContentText("Listening for Telegram commands")
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (pi != null) {
            builder.setContentIntent(pi);
        }
        startForeground(NOTIFICATION_ID, builder.build());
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
        screenLock.acquire(10 * 60 * 1000L);
    }

    // --------------------------------------------------------------- poller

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

    // -------------------------------------------------------------- heartbeat

    /**
     * Publishes this phone's real state into the private Telegram group as a
     * silent message and deletes its previous heartbeat so the chat stays clean.
     * Runs on a single-thread executor, never on the main/UI thread.
     */
    private void scheduleHeartbeat(boolean force) {
        long now = System.currentTimeMillis();
        long minGapMs = 15_000L;
        long intervalMs = heartbeatIntervalMs();
        if (now - lastHeartbeatAt < minGapMs) {
            return;
        }
        if (!force && !heartbeatDirty && now - lastHeartbeatAt < intervalMs) {
            return;
        }
        heartbeatExecutor.execute(this::publishHeartbeat);
    }

    private long heartbeatIntervalMs() {
        // Stay inside Telegram's ~20 messages/minute per-chat group limit.
        int fleetSize = 1 + FleetState.peers(this).size();
        return Math.max(60_000L, fleetSize * 3_500L);
    }

    private void publishHeartbeat() {
        long now = System.currentTimeMillis();
        if (now - lastHeartbeatAt < 15_000L) {
            return;
        }
        String token = TelegramConfig.token(this);
        long chatId = TelegramConfig.groupChatId(this);
        if (token.isEmpty() || chatId == 0L) {
            return;
        }
        try {
            String text = Telemetry.build(this);
            long messageId = TelegramClient.sendMessage(token, chatId, text, true);
            long previous = TelegramConfig.heartbeatMessageId(this);
            if (previous > 0L && previous != messageId) {
                TelegramClient.deleteMessage(token, chatId, previous);
            }
            if (messageId > 0L) {
                TelegramConfig.saveHeartbeatMessageId(this, messageId);
            }
            lastHeartbeatAt = System.currentTimeMillis();
            heartbeatDirty = false;
        } catch (Exception e) {
            Log.w(TAG, "Heartbeat publish failed: " + e.getMessage());
        }
    }

    /** Asks for an out-of-band heartbeat after a real local state change. */
    void requestHeartbeat() {
        heartbeatDirty = true;
        if (TelegramConfig.configured(this) && TelegramConfig.groupChatId(this) != 0L) {
            scheduleHeartbeat(true);
        }
    }

    /** Publishes a fresh heartbeat when the phone's real network changes. */
    private void watchNetwork() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null) {
            return;
        }
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                requestHeartbeat();
            }

            @Override
            public void onLost(Network network) {
                requestHeartbeat();
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                heartbeatDirty = true;
            }
        };
        try {
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception e) {
            networkCallback = null;
        }
    }

    private void unwatchNetwork() {
        if (networkCallback != null) {
            try {
                ConnectivityManager cm = getSystemService(ConnectivityManager.class);
                if (cm != null) {
                    cm.unregisterNetworkCallback(networkCallback);
                }
            } catch (Exception ignored) {
                // Already unregistered.
            }
            networkCallback = null;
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
                    if (pollLock != null) {
                        pollLock.acquire(45_000L);
                    }
                    long offset = TelegramConfig.updateOffset(this);
                    final String token = TelegramConfig.token(this);
                    if (TelegramConfig.botUsername(this).isEmpty()
                            || TelegramConfig.botId(this) == 0L) {
                        try {
                            TelegramClient.BotInfo me = TelegramClient.getMeInfo(token);
                            TelegramConfig.saveBotInfo(this, me.id, me.username);
                            if (!TelegramConfig.settingsApplied(this)) {
                                TelegramClient.enableTelemetrySettings(token);
                                TelegramConfig.saveSettingsApplied(this, true);
                            }
                        } catch (Exception ignored) {
                            // Retried on the next poll.
                        }
                    } else if (!TelegramConfig.settingsApplied(this)) {
                        try {
                            TelegramClient.enableTelemetrySettings(token);
                            TelegramConfig.saveSettingsApplied(this, true);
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
                        if ("group".equals(update.chatType)
                                || "supergroup".equals(update.chatType)) {
                            TelegramConfig.saveGroupChatId(this, update.chatId);
                        }
                        if (update.fromBot) {
                            // Bots can never issue commands. They only publish
                            // signed-by-Telegram-id heartbeats consumed by the
                            // admin's local telemetry store.
                            PeerTelemetryStore.ingest(this, update);
                            continue;
                        }
                        if (!allowed.contains(update.fromId)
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
                                EventStore.record(this, EventStore.COMMAND, "Telegram /play",
                                        parsed.query);
                            }
                        } else if (parsed.kind == COMMAND_STATUS) {
                            EventStore.record(this, EventStore.INFO, "Telegram /status",
                                    "Status reply sent to chat " + update.chatId);
                            sendStatus(update.chatId);
                        } else if (parsed.kind == COMMAND_HELP) {
                            EventStore.record(this, EventStore.INFO, "Telegram /help",
                                    "Command help sent to chat " + update.chatId);
                            sendHelp(update.chatId);
                        }
                    }
                    TelegramConfig.saveUpdateOffset(this, nextOffset);
                    if (newestPlay != null) {
                        final String command = newestPlay;
                        mainHandler.post(() -> playCommand(command));
                    }
                    if (TelegramConfig.groupChatId(this) != 0L) {
                        scheduleHeartbeat(false);
                    }
                } catch (Exception e) {
                    lastPollAt = System.currentTimeMillis();
                    String message = String.valueOf(e.getMessage());
                    boolean changed = !message.equals(lastPollError);
                    lastPollError = message;
                    Log.w(TAG, "Telegram poll failed: " + e.getMessage());
                    if (changed) {
                        EventStore.record(this, EventStore.ERROR, "Telegram poll error", message);
                        heartbeatDirty = true;
                    }
                } finally {
                    if (pollLock != null && pollLock.isHeld()) {
                        pollLock.release();
                    }
                }
            }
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
            return new ParsedCommand(COMMAND_PLAY, "all", text);
        }
        return null;
    }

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
        text.append(" | background launch: ")
                .append(canLaunchInBackground(this) ? "granted" : "not granted");
        try {
            TelegramClient.sendMessage(TelegramConfig.token(this), chatId, text.toString());
        } catch (Exception e) {
            Log.w(TAG, "Could not send status: " + e.getMessage());
        }
    }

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

    /** Manual "Send Status Reply" button: replies in the last command's chat. */
    boolean sendTestStatus() {
        if (lastChatId == 0) {
            return false;
        }
        sendStatus(lastChatId);
        return true;
    }

    // ------------------------------------------------------------- playback

    /**
     * Executes a manual or Telegram play command. Exact links / 11-char ids
     * launch straight into YouTube; any other text resolves the top YouTube
     * search result and launches that video in the real YouTube app.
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
        Log.i(TAG, "Play command: " + value);
        EventStore.record(this, EventStore.COMMAND, "Playback queued", value);

        wakeScreen();
        int generation = ++resolveGeneration;
        String videoId = extractDirectVideoId(value);
        if (videoId != null) {
            launchVideo(videoId);
            return;
        }
        executor.execute(() -> {
            String resolved = resolveFirstVideoId(value);
            if (generation != resolveGeneration) {
                return; // superseded by a newer command
            }
            final String id = resolved;
            mainHandler.post(() -> {
                if (generation != resolveGeneration) {
                    return;
                }
                if (id != null) {
                    launchVideo(id);
                } else {
                    openSearchResults(value);
                }
            });
        });
    }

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

    /** Hands the video to the keyguard-aware bridge, then to the YouTube app. */
    private void launchVideo(String videoId) {
        if (!canLaunchInBackground(this)) {
            EventStore.record(this, EventStore.WARN, "Background launch permission",
                    "Allow \"Display over other apps\" so locked commands can open YouTube");
            releaseScreenLock();
            return;
        }
        wakeScreen();
        Intent bridge = new Intent(this, PlaybackBridgeActivity.class)
                .putExtra(PlaybackBridgeActivity.EXTRA_VIDEO_ID, videoId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(bridge);
        } catch (Exception e) {
            Log.w(TAG, "Could not start playback bridge: " + e.getMessage());
            recordPlaybackFailed(this, videoId);
        }
    }

    /** Fallback: real in-app YouTube search results, no synthetic playback. */
    private void openSearchResults(String query) {
        if (!canLaunchInBackground(this)) {
            EventStore.record(this, EventStore.WARN, "Background launch permission",
                    "Allow \"Display over other apps\" so locked commands can open YouTube");
            releaseScreenLock();
            return;
        }
        wakeScreen();
        Intent bridge = new Intent(this, PlaybackBridgeActivity.class)
                .putExtra(PlaybackBridgeActivity.EXTRA_QUERY, query)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(bridge);
        } catch (Exception e) {
            Log.w(TAG, "Could not start search bridge: " + e.getMessage());
            EventStore.record(this, EventStore.ERROR, "Search failed",
                    "Could not open YouTube search (" + e.getMessage() + ")");
            releaseScreenLock();
        }
    }

    /** Called only after the YouTube app has actually received the video. */
    static void recordPlaybackLaunched(Context context, String videoId, boolean wasLocked) {
        lastVideoId = videoId;
        EventStore.record(context, EventStore.SUCCESS, "Opened YouTube video",
                videoId + (wasLocked ? " (after unlock)" : ""));
        ControlService service = instance;
        if (service != null) {
            service.requestHeartbeat();
        }
    }

    static void recordPlaybackFailed(Context context, String videoId) {
        EventStore.record(context, EventStore.ERROR, "Playback failed",
                "Neither YouTube nor a browser could open " + videoId);
        ControlService service = instance;
        if (service != null) {
            service.releaseScreenLock();
        }
    }

    /** Opens YouTube's own in-app search screen from the foreground bridge. */
    static boolean openSearch(Context context, String query) {
        Intent search = new Intent(Intent.ACTION_SEARCH)
                .putExtra(EXTRA_QUERY, query)
                .setPackage(YOUTUBE_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(search);
            return true;
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "YouTube app not installed for search");
            return false;
        }
    }

    private static final String EXTRA_QUERY = "query";

    /** Fetches YouTube's own search results to find the top video id. */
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
            String json = new String(out.toByteArray(), StandardCharsets.UTF_8)
                    .replace("\\x22", "\"").replace("\\u0022", "\"");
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

    /**
     * Opens a video in the real YouTube app; falls back to a browser watch URL
     * only when YouTube is not installed.
     *
     * @return true if an activity was launched.
     */
    public static boolean launch(Context context, String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return false;
        }
        Intent appIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(APP_SCHEME + videoId))
                .setPackage(YOUTUBE_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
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
