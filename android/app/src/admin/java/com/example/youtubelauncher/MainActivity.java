package com.example.youtubelauncher;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayDeque;
import java.util.Deque;

/** Admin-edition host for the Matrix-inspired fleet command center. */
public class MainActivity extends Activity implements UpdateAction.Host {

    private static final String TAB_OVERVIEW = "overview";
    private static final String TAB_DEVICES = "devices";
    private static final String TAB_ACTIVITY = "activity";
    private static final String TAB_SETTINGS = "settings";

    private FrameLayout content;
    private TextView topDevice;
    private TextView topStatus;
    private View topDot;
    private final Deque<String> backStack = new ArrayDeque<>();
    private final Handler main = new Handler();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            PeerTelemetryStore.updateFreshness(MainActivity.this);
            refreshTopBar();
            if (!hasFocusedInput()) {
                render(current, true);
            }
            main.postDelayed(this, 6000);
        }
    };

    private String current = TAB_OVERVIEW;
    private String updateStatus = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ControlService.start(this);
        setContentView(R.layout.activity_main);

        content = findViewById(R.id.content);
        topDevice = findViewById(R.id.top_device);
        topStatus = findViewById(R.id.top_status);
        topDot = findViewById(R.id.top_dot);
        applyWindowInsets();

        wireNav(R.id.nav_overview, TAB_OVERVIEW);
        wireNav(R.id.nav_devices, TAB_DEVICES);
        wireNav(R.id.nav_activity, TAB_ACTIVITY);
        wireNav(R.id.nav_settings, TAB_SETTINGS);

        updateStatus = UpdateInstaller.lastMessage != null && !UpdateInstaller.lastMessage.isEmpty()
                ? UpdateInstaller.lastMessage
                : "Current version: " + versionLabel();
        PeerTelemetryStore.updateFreshness(this);
        render(TAB_OVERVIEW, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ControlService.start(this);
        refresh();
        main.removeCallbacks(tick);
        main.postDelayed(tick, 6000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(tick);
    }

    @Override
    public void onBackPressed() {
        if (!backStack.isEmpty()) {
            render(backStack.pop(), false);
            return;
        }
        if (!TAB_OVERVIEW.equals(current)) {
            navigate(TAB_OVERVIEW);
            return;
        }
        super.onBackPressed();
    }

    // ----------------------------------------------------------- navigation

    private void wireNav(int id, String tab) {
        findViewById(id).setOnClickListener(v -> navigate(tab));
    }

    void navigate(String key) {
        backStack.clear();
        render(key, false);
    }

    void openDevice(String key) {
        backStack.push(current);
        render(key, false);
    }

    private void render(String key, boolean preserveScroll) {
        int scrollY = 0;
        if (preserveScroll && key.equals(current) && content.getChildCount() > 0
                && content.getChildAt(0) instanceof android.widget.ScrollView) {
            scrollY = ((android.widget.ScrollView) content.getChildAt(0)).getScrollY();
        }
        current = key;
        View screen;
        switch (key) {
            case TAB_DEVICES:
                screen = DevicesScreen.build(this);
                break;
            case TAB_ACTIVITY:
                screen = ActivityScreen.build(this);
                break;
            case TAB_SETTINGS:
                screen = SettingsScreen.build(this);
                break;
            case TAB_OVERVIEW:
                screen = OverviewScreen.build(this);
                break;
            default:
                screen = key.startsWith("peer:")
                        ? DeviceDetailScreen.build(this, key)
                        : DeviceDetailScreen.build(this, "local");
                break;
        }
        content.removeAllViews();
        content.addView(screen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        final int restoreY = scrollY;
        if (restoreY > 0 && screen instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) screen).post(() -> ((android.widget.ScrollView) screen).scrollTo(0, restoreY));
        }
        String activeTab = key.startsWith("device") ? TAB_DEVICES : key;
        Ui.styleNavItem(findViewById(R.id.nav_overview), TAB_OVERVIEW.equals(activeTab));
        Ui.styleNavItem(findViewById(R.id.nav_devices), TAB_DEVICES.equals(activeTab));
        Ui.styleNavItem(findViewById(R.id.nav_activity), TAB_ACTIVITY.equals(activeTab));
        Ui.styleNavItem(findViewById(R.id.nav_settings), TAB_SETTINGS.equals(activeTab));
        refreshTopBar();
    }

    void refresh() {
        PeerTelemetryStore.updateFreshness(this);
        refreshTopBar();
        if (!hasFocusedInput()) {
            render(current, false);
        }
    }

    private void refreshTopBar() {
        FleetState.Node n = FleetState.local(this);
        int health = FleetState.health(this, n);
        topDevice.setText(n.deviceId + " · " + n.model);
        Ui.setStatusDot(topDot, health);
        Ui.setStatusText(topStatus, health);
    }

    private void applyWindowInsets() {
        final View root = findViewById(R.id.root_layout);
        final View topBar = findViewById(R.id.top_bar);
        final View bottomNav = findViewById(R.id.bottom_nav);
        final int topPad = topBar.getPaddingTop();
        final int bottomPad = bottomNav.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            topBar.setPadding(topBar.getPaddingLeft(), topPad + bars.top,
                    topBar.getPaddingRight(), topBar.getPaddingBottom());
            bottomNav.setPadding(bottomNav.getPaddingLeft(), bottomNav.getPaddingTop(),
                    bottomNav.getPaddingRight(), bottomPad + bars.bottom);
            ViewGroup.LayoutParams lp = bottomNav.getLayoutParams();
            lp.height = Ui.dp(MainActivity.this, 64) + bars.bottom;
            bottomNav.setLayoutParams(lp);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);
    }

    private boolean hasFocusedInput() {
        View focused = getCurrentFocus();
        return focused != null && focused instanceof android.widget.EditText;
    }

    // --------------------------------------------------------------- actions

    /** Opens "Display over other apps", the documented background-launch grant. */
    void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (Exception e) {
            toast("Could not open overlay settings");
        }
    }

    void requestInstallPermission() {
        UpdateAction.requestInstallPermission(this);
    }

    void saveTelegram(String token, String device, String users, String interval) {
        TelegramConfig.save(this, token, device, users, interval);
        EventStore.record(this, EventStore.SUCCESS, "Configuration saved",
                "Device " + TelegramConfig.deviceId(this) + " · "
                        + TelegramConfig.allowedUsers(this).size() + " allowed user(s)");
        toast("Configuration saved");
        refresh();
    }

    void saveTelemetryGroup(String rawChatId) {
        long chatId;
        try {
            chatId = Long.parseLong(rawChatId.trim());
        } catch (NumberFormatException e) {
            toast("Enter a numeric Telegram group chat ID");
            return;
        }
        if (chatId == 0L) {
            TelegramConfig.saveGroupChatId(this, 0L);
            toast("Group ID cleared — it will be learned from group messages");
        } else {
            TelegramConfig.saveGroupChatId(this, chatId);
            EventStore.record(this, EventStore.SUCCESS, "Telemetry group set",
                    "Group " + chatId + " · peer heartbeats via Telegram");
            toast("Telemetry group saved");
        }
        refresh();
    }

    void testBotToken(String token) {
        if (token.isEmpty()) {
            toast("Enter this phone's bot token first");
            return;
        }
        toast("Verifying token...");
        TelegramClient.testAsync(token, (info, result, settingsApplied) -> {
            if (info.id > 0L) {
                TelegramConfig.saveBotInfo(this, info.id, info.username);
                TelegramConfig.saveSettingsApplied(this, settingsApplied);
                EventStore.record(this, EventStore.SUCCESS, "Bot token verified", result);
                ControlService service = ControlService.getInstance();
                if (service != null) {
                    service.requestHeartbeat();
                }
            } else {
                EventStore.record(this, EventStore.ERROR, "Bot token check failed", result);
            }
            toast(result);
            refresh();
        });
    }

    void playManual(String input) {
        if (input.isEmpty()) {
            toast("Enter a link, video id, or search query");
            return;
        }
        ControlService service = ControlService.getInstance();
        if (service == null) {
            toast("Control service is not running");
            EventStore.record(this, EventStore.WARN, "Manual play blocked",
                    "Control service is not running");
            return;
        }
        service.playCommand(input);
        toast("Playing: " + input);
        refresh();
    }

    void sendStatusReply() {
        ControlService service = ControlService.getInstance();
        if (service == null || !service.sendTestStatus()) {
            toast("No recent command chat to reply to");
            EventStore.record(this, EventStore.WARN, "Status reply unavailable",
                    "No Telegram command received yet");
            return;
        }
        EventStore.record(this, EventStore.SUCCESS, "Status reply sent",
                "Replied in the last command's chat");
        toast("Status reply sent");
    }

    /** One tap: check, download, verify signature, install. */
    void startUpdate() {
        UpdateAction.run(this, this);
    }

    @Override
    public void onUpdateStatus(String status) {
        updateStatus = status;
        if (TAB_SETTINGS.equals(current)) {
            render(TAB_SETTINGS, false);
        }
    }

    @Override
    public void onUpdateToast(String message) {
        toast(message);
    }

    @Override
    public String versionLabel() {
        return FleetState.local(this).appVersion
                + " (" + FleetState.local(this).appVersionCode + ")";
    }

    @Override
    public void refreshUi() {
        runOnUiThread(this::refresh);
    }

    String updateStatusText() {
        return updateStatus.isEmpty() ? "Current version: " + versionLabel() : updateStatus;
    }

    boolean isUpdating() {
        return UpdateAction.isRunning();
    }

    void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
