package com.example.youtubelauncher;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
    private final Handler main = new Handler();
    private final Runnable delayedRefresh = this::refresh;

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

        root.addView(section("PERMISSIONS"));
        Button overlay = button("Allow Background Launch (Display over other apps)", false);
        overlay.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.fromParts("package", getPackageName(), null));
            try {
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "Could not open overlay settings", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(overlay);
        hint(root, "Android requires this permission so a Telegram command can open "
                + "YouTube while this app is in the background. No overlay is drawn.");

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
                + "Telegram channel: " + (n.telegramConfigured ? "LINKED" : "NOT CONFIGURED") + "\n"
                + "YouTube: " + (n.youtubeInstalled ? "INSTALLED" : "NOT INSTALLED") + "\n"
                + "Version: " + n.appVersion + " (" + n.appVersionCode + ")");
        deviceIdValue.setText(n.deviceId);
        botIdValue.setText(TelegramConfig.botId(this) > 0
                ? String.valueOf(TelegramConfig.botId(this)) : "not verified");
        groupIdValue.setText(TelegramConfig.groupChatId(this) == 0
                ? "not learned" : String.valueOf(TelegramConfig.groupChatId(this)));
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
