package com.example.youtubelauncher;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Minimal provisioning screen for fleet (non-admin) phones.
 * The Matrix-inspired command center is compiled only into the admin flavor.
 */
public class FleetActivity extends Activity implements UpdateAction.Host {

    private TextView statusView;
    private TextView deviceIdValue;
    private TextView botIdValue;
    private TextView groupIdValue;
    private TextView updateStatus;
    private String currentUpdateStatus;
    private final java.util.ArrayList<CheckRow> checks = new java.util.ArrayList<>();
    private final Handler main = new Handler();
    private final Runnable delayedRefresh = this::refresh;

    private interface BoolSupplier { boolean get(); }
    private interface IntSupplier { int get(); } // 1=ON, 0=OFF, -1=MANUAL/UNKNOWN

    private static final class CheckRow {
        final IntSupplier state;
        final TextView value;
        CheckRow(IntSupplier state, TextView value) {
            this.state = state;
            this.value = value;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ControlService.start(this);

        int pad = dp(18);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.bg_base));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            root.setPadding(pad + bars.left, pad + bars.top,
                    pad + bars.right, pad + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(scroll);

        root.addView(title("YT LAUNCHER · FLEET NODE"));
        statusView = new TextView(this);
        statusView.setTextColor(getColor(R.color.text_primary));
        statusView.setTextSize(13);
        statusView.setPadding(0, dp(10), 0, dp(12));
        root.addView(statusView);

        root.addView(section("IDS FOR ADMIN"));
        LinearLayout ids = new LinearLayout(this);
        ids.setOrientation(LinearLayout.VERTICAL);
        ids.setBackgroundResource(R.drawable.bg_panel);
        int idsPad = dp(12);
        ids.setPadding(idsPad, idsPad, idsPad, idsPad);
        deviceIdValue = copyRow(ids, "DEVICE ID", "Device ID");
        botIdValue = copyRow(ids, "BOT ID", "Bot ID");
        groupIdValue = copyRow(ids, "GROUP ID", "Group ID");
        root.addView(ids);

        root.addView(section("TELEGRAM BOT"));
        EditText token = field(root, "BOT TOKEN", TelegramConfig.token(this));
        EditText device = field(root, "DEVICE ID", TelegramConfig.deviceId(this));
        EditText users = field(root, "ALLOWED USER IDS", TelegramConfig.allowedUsersRaw(this));
        EditText interval = field(root, "POLL INTERVAL (S)",
                String.valueOf(TelegramConfig.pollIntervalSeconds(this)));
        EditText group = field(root, "TELEMETRY GROUP ID (OPTIONAL, AUTO-LEARNED)",
                TelegramConfig.groupChatId(this) == 0
                        ? "" : String.valueOf(TelegramConfig.groupChatId(this)));

        LinearLayout row = new LinearLayout(this);
        Button save = button("Save", true);
        save.setOnClickListener(v -> {
            TelegramConfig.save(this, text(token), text(device), text(users), text(interval));
            try {
                long groupId = Long.parseLong(text(group));
                if (groupId != 0L) {
                    TelegramConfig.saveGroupChatId(this, groupId);
                }
            } catch (NumberFormatException ignored) {
                // Auto-learn from the group instead.
            }
            EventStore.record(this, EventStore.SUCCESS, "Configuration saved",
                    "Device " + TelegramConfig.deviceId(this));
            Toast.makeText(this, "Configuration saved", Toast.LENGTH_SHORT).show();
            refresh();
        });
        Button verify = button("Verify Token", false);
        verify.setOnClickListener(v -> {
            String value = text(token);
            if (value.isEmpty()) {
                Toast.makeText(this, "Enter the bot token first", Toast.LENGTH_LONG).show();
                return;
            }
            TelegramClient.testAsync(value, (info, result, settingsApplied) -> {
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
                Toast.makeText(this, result, Toast.LENGTH_LONG).show();
                refresh();
            });
        });
        row.addView(save, weight());
        row.addView(verify, weight());
        root.addView(row);

        root.addView(section("MANUAL PLAY"));
        EditText play = new EditText(this);
        play.setHint("link, video id, or search query");
        play.setTextColor(getColor(R.color.text_primary));
        play.setHintTextColor(getColor(R.color.text_secondary));
        root.addView(play);
        Button playBtn = button("Play On This Phone", true);
        playBtn.setOnClickListener(v -> {
            String value = text(play);
            if (value.isEmpty()) {
                Toast.makeText(this, "Enter a link, video id, or query", Toast.LENGTH_LONG).show();
                return;
            }
            ControlService service = ControlService.getInstance();
            if (service == null) {
                Toast.makeText(this, "Control service is not running", Toast.LENGTH_LONG).show();
                return;
            }
            service.playCommand(value);
            Toast.makeText(this, "Playing: " + value, Toast.LENGTH_SHORT).show();
        });
        root.addView(playBtn);

        root.addView(section("REQUIRED CHECKS"));
        hint(root, "Keep these green. If a fleet phone stops reporting, open this screen and fix any OFF item.");
        LinearLayout checks = panel();
        addCheck(checks, "Control service", () -> ControlService.getInstance() != null,
                "Restart app",
                () -> {
                    ControlService.start(this);
                    Toast.makeText(this, "Control service requested", Toast.LENGTH_SHORT).show();
                    refresh();
                },
                "Runs the Telegram poller/heartbeat in foreground.");
        addCheck(checks, "Background launch (Display over other apps)",
                () -> Settings.canDrawOverlays(this),
                "Open setting",
                () -> openIntent(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.fromParts("package", getPackageName(), null))),
                "Required for commands to open YouTube while app is in background.");
        addCheck(checks, "Internet / data connection",
                this::hasInternet,
                "Open settings",
                () -> openIntent(new Intent(Settings.ACTION_WIRELESS_SETTINGS)),
                "Telegram heartbeats and commands need an active mobile data or Wi-Fi connection.");
        addCheck(checks, "Notifications",
                () -> NotificationManagerCompat.from(this).areNotificationsEnabled(),
                "Open setting",
                () -> openNotificationSettings(),
                "Needed for the foreground control-service notification and Android reliability.");
        addCheck(checks, "Battery optimization (Unrestricted/Not optimized)",
                () -> isIgnoringBatteryOptimizations(),
                "Open setting",
                this::openBatterySettings,
                "Set battery to Unrestricted/Don't optimize so the poller is not killed.");
        addCheck(checks, "Telegram configured",
                () -> TelegramConfig.configured(this),
                "Open bot fields",
                () -> token.requestFocus(),
                "Bot token + allowed user ID must be set.");
        addCheck(checks, "Allowed user ID set",
                () -> !TelegramConfig.allowedUsers(this).isEmpty(),
                "Open bot fields",
                () -> users.requestFocus(),
                "Only these numeric Telegram user IDs can command this phone.");
        addCheck(checks, "Bot token verified",
                () -> TelegramConfig.botId(this) > 0,
                "Verify token",
                () -> verify.performClick(),
                "Verifies token and learns this phone's numeric bot ID.");
        addCheck(checks, "Group heartbeat transport",
                () -> TelegramConfig.groupChatId(this) != 0L,
                "Check group",
                () -> group.requestFocus(),
                "Group ID is auto-learned from the private Telegram group; needed for peer telemetry.");
        addCheck(checks, "YouTube installed",
                () -> FleetState.local(this).youtubeInstalled,
                "Open store",
                () -> openIntent(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=com.google.android.youtube"))),
                "Real playback opens the YouTube app.");
        addCheck(checks, "Install updates allowed",
                () -> FleetState.local(this).installAllowed,
                "Open setting",
                () -> openIntent(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", getPackageName(), null))),
                "Allows one-tap APK updates from the app.");
        addAutoStartCheck(checks);
        root.addView(checks);

        LinearLayout permButtons = new LinearLayout(this);
        permButtons.setOrientation(LinearLayout.HORIZONTAL);
        Button overlay = button("Background launch", false);
        overlay.setOnClickListener(v -> openIntent(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", getPackageName(), null))));
        Button battery = button("Battery settings", false);
        battery.setOnClickListener(v -> openBatterySettings());
        permButtons.addView(overlay, weight());
        permButtons.addView(battery, weight());
        root.addView(permButtons, topGap(8));
        Button appInfo = button("Open App Info (Auto-start / background)", false);
        appInfo.setOnClickListener(v -> openIntent(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null))));
        root.addView(appInfo, topGap(8));

        root.addView(section("ONE-TAP UPDATE"));
        updateStatus = new TextView(this);
        updateStatus.setTextColor(getColor(R.color.text_secondary));
        updateStatus.setTextSize(13);
        root.addView(updateStatus);
        Button update = button("Update", true);
        update.setOnClickListener(v -> UpdateAction.run(this, this));
        root.addView(update);
        Button installPerm = button("Allow Unknown-App Installs", false);
        installPerm.setOnClickListener(v -> UpdateAction.requestInstallPermission(this));
        root.addView(installPerm);

        currentUpdateStatus = UpdateInstaller.lastMessage.isEmpty()
                ? "Installed: " + versionLabel()
                : UpdateInstaller.lastMessage;
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ControlService.start(this);
        refresh();
        main.removeCallbacks(delayedRefresh);
        main.postDelayed(delayedRefresh, 700);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(delayedRefresh);
    }

    private void refresh() {
        FleetState.Node n = FleetState.local(this);
        statusView.setText("Control service: " + (ControlService.getInstance() != null
                        ? "RUNNING" : "STOPPED") + "\n"
                + "Background launch: " + (n.backgroundLaunchAllowed
                        ? "GRANTED" : "NOT GRANTED") + "\n"
                + "Battery unrestricted: " + (isIgnoringBatteryOptimizations() ? "YES" : "NO") + "\n"
                + "Notifications: " + (NotificationManagerCompat.from(this).areNotificationsEnabled() ? "ON" : "OFF") + "\n"
                + "Telegram channel: " + (n.telegramConfigured ? "LINKED" : "NOT CONFIGURED") + "\n"
                + "YouTube: " + (n.youtubeInstalled ? "INSTALLED" : "NOT INSTALLED") + "\n"
                + "Version: " + n.appVersion + " (" + n.appVersionCode + ")");
        deviceIdValue.setText(n.deviceId);
        botIdValue.setText(TelegramConfig.botId(this) > 0
                ? String.valueOf(TelegramConfig.botId(this)) : "not verified");
        groupIdValue.setText(TelegramConfig.groupChatId(this) == 0
                ? "not learned" : String.valueOf(TelegramConfig.groupChatId(this)));
        refreshChecks();
        onUpdateStatus(currentUpdateStatus);
    }

    /** A tappable label/value row that copies the value to the clipboard. */
    private TextView copyRow(LinearLayout parent, String label, String clipboardLabel) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        TextView key = new TextView(this);
        key.setText(label);
        key.setTextAppearance(R.style.CommandLabel);
        key.setAllCaps(false);
        row.addView(key, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(this);
        value.setTextAppearance(R.style.CommandMeta);
        value.setTextColor(getColor(R.color.accent));
        value.setSingleLine(true);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        value.setPadding(0, 0, dp(10), 0);
        row.addView(value, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));

        TextView copy = new TextView(this);
        copy.setText("COPY");
        copy.setTextAppearance(R.style.CommandLabel);
        copy.setTextColor(getColor(R.color.text_secondary));
        copy.setPadding(dp(6), dp(4), dp(6), dp(4));
        row.addView(copy);

        android.view.View.OnClickListener action = v ->
                copyToClipboard(clipboardLabel, value.getText().toString().trim());
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(action);
        copy.setOnClickListener(action);
        if (parent.getChildCount() > 0) {
            android.view.View divider = new android.view.View(this);
            divider.setBackgroundResource(R.drawable.divider);
            parent.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return value;
    }

    private void copyToClipboard(String label, String value) {
        if (value.isEmpty() || "not verified".equals(value) || "not learned".equals(value)) {
            Toast.makeText(this, label + " not available yet", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm == null) {
            Toast.makeText(this, "Clipboard unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        cm.setPrimaryClip(ClipData.newPlainText(label, value));
        Toast.makeText(this, label + " copied", Toast.LENGTH_SHORT).show();
    }

    private TextView title(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(getColor(R.color.accent));
        v.setTextSize(18);
        return v;
    }

    private TextView section(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(getColor(R.color.accent_dim));
        v.setTextSize(12);
        v.setPadding(0, dp(18), 0, dp(8));
        return v;
    }

    private void hint(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(getColor(R.color.text_secondary));
        v.setTextSize(12);
        v.setPadding(0, dp(6), 0, 0);
        parent.addView(v);
    }

    private EditText field(LinearLayout parent, String label, String value) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextColor(getColor(R.color.text_secondary));
        caption.setTextSize(12);
        parent.addView(caption);
        EditText input = new EditText(this);
        input.setText(value == null ? "" : value);
        input.setSingleLine(true);
        input.setTextColor(getColor(R.color.text_primary));
        parent.addView(input);
        return input;
    }

    private Button button(String text, boolean accent) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(getColor(accent ? R.color.bg_base : R.color.text_primary));
        b.setBackgroundColor(getColor(accent ? R.color.accent : R.color.bg_elevated));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private static String text(EditText field) {
        return field.getText().toString().trim();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackgroundResource(R.drawable.bg_panel);
        int pad = dp(12);
        p.setPadding(pad, pad, pad, pad);
        return p;
    }

    private LinearLayout.LayoutParams topGap(int dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(dp);
        return lp;
    }

    private void addCheck(LinearLayout parent, String label, BoolSupplier ok,
                          String actionText, Runnable action, String note) {
        addCheckState(parent, label, () -> ok.get() ? 1 : 0, actionText, action, note);
    }

    private void addAutoStartCheck(LinearLayout parent) {
        Intent intent = autoStartIntent();
        if (intent == null) {
            addCheckState(parent, "Auto-start / background launch (vendor)",
                    () -> -1, "Open App Info",
                    () -> openIntent(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null))),
                    "Android cannot read this state. On vivo/Xiaomi/Oppo etc., open App Info and enable Auto-start / allow background activity.");
            return;
        }
        addCheckState(parent, "Auto-start / background launch (vendor)",
                () -> -1, "Open setting",
                () -> openIntent(intent),
                "Android cannot read this OEM state. Open the setting and make sure Auto-start and background running are ON.");
    }

    private void addCheckState(LinearLayout parent, String label, IntSupplier state,
                               String actionText, Runnable action, String note) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.TOP);
        row.setPadding(0, dp(8), 0, dp(8));

        TextView dot = new TextView(this);
        dot.setText("●");
        dot.setTextSize(12);
        dot.setPadding(0, dp(2), dp(10), 0);
        row.addView(dot);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(getColor(R.color.text_primary));
        name.setTextSize(14);
        body.addView(name);
        TextView detail = new TextView(this);
        detail.setText(note);
        detail.setTextColor(getColor(R.color.text_secondary));
        detail.setTextSize(12);
        body.addView(detail);
        row.addView(body, weight());

        TextView stateText = new TextView(this);
        stateText.setTextSize(11);
        stateText.setPadding(0, 0, dp(8), 0);
        row.addView(stateText);

        TextView btn = new TextView(this);
        btn.setText(actionText.toUpperCase());
        btn.setTextAppearance(R.style.CommandLabel);
        btn.setTextColor(getColor(R.color.accent));
        btn.setPadding(dp(8), dp(4), 0, dp(4));
        btn.setOnClickListener(v -> action.run());
        row.addView(btn);

        checks.add(new CheckRow(state, stateText));
        stateText.setTag(dot);
        if (parent.getChildCount() > 0) {
            android.view.View divider = new android.view.View(this);
            divider.setBackgroundResource(R.drawable.divider);
            parent.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void refreshChecks() {
        for (CheckRow c : checks) {
            int s = c.state.get();
            TextView dot = c.value.getTag() instanceof TextView ? (TextView) c.value.getTag() : null;
            if (s > 0) {
                c.value.setText("ON");
                c.value.setTextColor(getColor(R.color.accent));
                if (dot != null) dot.setTextColor(getColor(R.color.accent));
            } else if (s == 0) {
                c.value.setText("OFF");
                c.value.setTextColor(getColor(R.color.error));
                if (dot != null) dot.setTextColor(getColor(R.color.error));
            } else {
                c.value.setText("MANUAL");
                c.value.setTextColor(getColor(R.color.warning));
                if (dot != null) dot.setTextColor(getColor(R.color.warning));
            }
        }
    }

    private boolean hasInternet() {
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm == null) return false;
        android.net.Network n = cm.getActiveNetwork();
        if (n == null) return false;
        android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
        return caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    private boolean isIgnoringBatteryOptimizations() {
        PowerManager pm = getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void openBatterySettings() {
        Intent direct = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(direct);
            return;
        } catch (Exception ignored) {
        }
        openIntent(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    }

    private void openNotificationSettings() {
        Intent intent = new Intent();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent.setAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        } else {
            intent.setAction("android.settings.APP_NOTIFICATION_SETTINGS");
            intent.putExtra("app_package", getPackageName());
            intent.putExtra("app_uid", getApplicationInfo().uid);
        }
        openIntent(intent);
    }

    private void openIntent(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            } catch (Exception e2) {
                Toast.makeText(this, "Could not open settings on this device", Toast.LENGTH_LONG).show();
            }
        }
    }

    private Intent autoStartIntent() {
        // Common OEM auto-start/background screens. Only returned if resolvable.
        String[][] candidates = new String[][]{
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
                {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.asus.mobilemanager", "com.asus.mobilemanager.MainActivity"},
                {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"}
        };
        for (String[] c : candidates) {
            Intent i = new Intent();
            i.setComponent(new ComponentName(c[0], c[1]));
            if (getPackageManager().resolveActivity(i, 0) != null) return i;
        }
        return null;
    }

    @Override
    public void onUpdateStatus(String status) {
        currentUpdateStatus = status;
        if (updateStatus != null) {
            updateStatus.setText(status);
        }
    }

    @Override
    public void onUpdateToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override
    public String versionLabel() {
        return FleetState.local(this).appVersion;
    }

    @Override
    public void refreshUi() {
        runOnUiThread(this::refresh);
    }
}
