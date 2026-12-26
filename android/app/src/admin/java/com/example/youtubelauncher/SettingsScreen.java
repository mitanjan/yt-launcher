package com.example.youtubelauncher;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Real configuration, manual playback, one-tap updates and command reference. */
final class SettingsScreen {

    private SettingsScreen() {
    }

    static View build(MainActivity host) {
        Context c = host;
        ScrollView scroll = new ScrollView(c);
        scroll.setBackgroundColor(c.getResources().getColor(R.color.bg_base));
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, Ui.dp(c, 18), pad, Ui.dp(c, 24));
        scroll.addView(root);

        TextView title = new TextView(c);
        title.setTextAppearance(R.style.CommandTitle);
        title.setText("Settings");
        root.addView(title);

        // ---- telegram control
        root.addView(Ui.section(c, "TELEGRAM CONTROL"));
        LinearLayout telegram = Ui.panel(c, "BOT CHANNEL");
        EditText tokenField = field(c, telegram, "BOT TOKEN", TelegramConfig.token(c), 0);
        EditText deviceField = field(c, telegram, "DEVICE ID", TelegramConfig.deviceId(c), 10);
        EditText usersField = field(c, telegram, "ALLOWED USER IDS (COMMA SEPARATED)",
                TelegramConfig.allowedUsersRaw(c), 10);
        EditText intervalField = field(c, telegram, "POLL INTERVAL (SECONDS)",
                String.valueOf(TelegramConfig.pollIntervalSeconds(c)), 10);

        LinearLayout tgActions = new LinearLayout(c);
        tgActions.setOrientation(LinearLayout.HORIZONTAL);
        Button save = new Button(c);
        save.setTextAppearance(R.style.CommandButtonAccent);
        save.setText("Save");
        save.setOnClickListener(v -> host.saveTelegram(
                text(tokenField), text(deviceField), text(usersField), text(intervalField)));
        tgActions.addView(save, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button verify = new Button(c);
        verify.setTextAppearance(R.style.CommandButton);
        verify.setText("Verify Token");
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        vp.leftMargin = Ui.dp(c, 8);
        verify.setOnClickListener(v -> host.testBotToken(text(tokenField)));
        tgActions.addView(verify, vp);
        telegram.addView(tgActions, DevicesScreen.topParams(c, 12));
        root.addView(telegram);

        // ---- peer telemetry transport
        root.addView(Ui.section(c, "PEER TELEMETRY"));
        LinearLayout telemetry = Ui.panel(c, "TELEGRAM GROUP BUS");
        FleetState.Node localNode = FleetState.local(c);
        telemetry.addView(Ui.infoRow(c, "THIS BOT ID",
                TelegramConfig.botId(c) > 0 ? String.valueOf(TelegramConfig.botId(c)) : "NOT VERIFIED"));
        telemetry.addView(Ui.infoRow(c, "GROUP CHAT ID",
                TelegramConfig.groupChatId(c) == 0
                        ? "NOT LEARNED YET" : String.valueOf(TelegramConfig.groupChatId(c))));
        telemetry.addView(Ui.infoRow(c, "SETTINGS",
                TelegramConfig.settingsApplied(c)
                        ? "BOT-TO-BOT + PRIVACY OFF" : "AWAITING TOKEN VERIFY"));
        EditText groupField = field(c, telemetry, "GROUP CHAT ID (OPTIONAL MANUAL OVERRIDE)",
                TelegramConfig.groupChatId(c) == 0 ? "" : String.valueOf(TelegramConfig.groupChatId(c)),
                10);
        Button groupSave = new Button(c);
        groupSave.setTextAppearance(R.style.CommandButton);
        groupSave.setText("Save Group ID");
        groupSave.setOnClickListener(v -> host.saveTelemetryGroup(text(groupField)));
        telemetry.addView(groupSave, DevicesScreen.topParams(c, 10));
        TextView groupHint = new TextView(c);
        groupHint.setTextAppearance(R.style.CommandMeta);
        groupHint.setText("Automatically learned from messages in the private fleet group. "
                + "Make every device bot a group admin so its silent heartbeats reach the "
                + "admin bot with a verified sender ID. No backend or relay.");
        telemetry.addView(groupHint, DevicesScreen.topParams(c, 8));
        root.addView(telemetry);

        // ---- manual playback
        root.addView(Ui.section(c, "MANUAL PLAYBACK"));
        LinearLayout manual = Ui.panel(c, "PLAY ON THIS DEVICE");
        EditText playField = new EditText(c);
        playField.setHint("link, 11-char video id, or search query");
        playField.setTextAppearance(R.style.CommandField);
        playField.setSingleLine(true);
        manual.addView(playField);
        Button play = new Button(c);
        play.setTextAppearance(R.style.CommandButtonAccent);
        play.setText("Play Now");
        play.setOnClickListener(v -> host.playManual(text(playField)));
        manual.addView(play, DevicesScreen.topParams(c, 10));
        root.addView(manual);

        // ---- required checks
        root.addView(Ui.section(c, "REQUIRED CHECKS"));
        FleetState.Node local = FleetState.local(c);
        LinearLayout checks = Ui.panel(c, "KEEP THESE GREEN");
        addCheck(c, checks, "Control service", ControlService.getInstance() != null,
                "Restart app", () -> { ControlService.start(c); host.refresh(); });
        addCheck(c, checks, "Background launch (Display over other apps)", local.backgroundLaunchAllowed,
                "Open setting", host::openOverlaySettings);
        android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        addCheck(c, checks, "Battery unrestricted / not optimized", batteryOk,
                "Open battery setting", () -> {
                    try {
                        c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:" + c.getPackageName())).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception e) {
                        try { c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
                    }
                });
        boolean notifs = androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled();
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        android.net.Network active = cm == null ? null : cm.getActiveNetwork();
        android.net.NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        boolean internet = caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET));
        addCheck(c, checks, "Internet / data connection", internet,
                "Open settings", () -> {
                    try { c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
                });
        addCheck(c, checks, "Notifications enabled", notifs,
                "Open setting", () -> {
                    android.content.Intent i = new android.content.Intent();
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        i.setAction(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                        i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.getPackageName());
                    } else {
                        i.setAction("android.settings.APP_NOTIFICATION_SETTINGS");
                        i.putExtra("app_package", c.getPackageName());
                        i.putExtra("app_uid", c.getApplicationInfo().uid);
                    }
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { c.startActivity(i); } catch (Exception ignored) { }
                });
        addCheck(c, checks, "Telegram configured", local.telegramConfigured,
                "Edit above", () -> tokenField.requestFocus());
        addCheck(c, checks, "Allowed user ID set", !TelegramConfig.allowedUsers(c).isEmpty(),
                "Edit above", () -> usersField.requestFocus());
        addCheck(c, checks, "Bot token verified", TelegramConfig.botId(c) > 0,
                "Verify token", verify::performClick);
        addCheck(c, checks, "Group heartbeat transport", TelegramConfig.groupChatId(c) != 0L,
                "Edit above", () -> groupField.requestFocus());
        addCheck(c, checks, "YouTube installed", local.youtubeInstalled,
                "Install", () -> {
                    try { c.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("market://details?id=com.google.android.youtube")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
                });
        addCheck(c, checks, "Install updates allowed", local.installAllowed,
                "Open setting", host::requestInstallPermission);
        TextView vendorNote = new TextView(c);
        vendorNote.setTextAppearance(R.style.CommandMeta);
        vendorNote.setText("OEM note: on vivo/Xiaomi/Oppo/Samsung enable Auto-start and allow background activity (App Info / battery manager). If force-stopped or OEM-killed, the app cannot report until opened once.");
        checks.addView(vendorNote, DevicesScreen.topParams(c, 10));
        Button appInfo = new Button(c);
        appInfo.setTextAppearance(R.style.CommandButton);
        appInfo.setText("Open App Info (Auto-start)");
        appInfo.setOnClickListener(v -> {
            try { c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + c.getPackageName())).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
        });
        checks.addView(appInfo, DevicesScreen.topParams(c, 8));
        root.addView(checks);

        // ---- app update
        root.addView(Ui.section(c, "APP UPDATE"));
        LinearLayout update = Ui.panel(c, "ONE-TAP UPDATE");
        update.addView(Ui.infoRow(c, "INSTALLED",
                local.appVersion + " (" + local.appVersionCode + ")"));
        update.addView(Ui.infoRow(c, "INSTALL PERMISSION",
                local.installAllowed ? "ALLOWED" : "REQUIRED"));

        TextView status = new TextView(c);
        status.setTextAppearance(R.style.CommandMeta);
        status.setText(host.updateStatusText());
        update.addView(status, DevicesScreen.topParams(c, 10));

        Button updateBtn = new Button(c);
        updateBtn.setTextAppearance(R.style.CommandButtonAccent);
        updateBtn.setText(host.isUpdating() ? "Working..." : "Update");
        updateBtn.setEnabled(!host.isUpdating());
        updateBtn.setOnClickListener(v -> host.startUpdate());
        update.addView(updateBtn, DevicesScreen.topParams(c, 10));

        if (!local.installAllowed) {
            Button permission = new Button(c);
            permission.setTextAppearance(R.style.CommandButton);
            permission.setText("Allow Installs");
            permission.setOnClickListener(v -> host.requestInstallPermission());
            update.addView(permission, DevicesScreen.topParams(c, 8));
        }
        root.addView(update);

        // ---- command reference
        root.addView(Ui.section(c, "TELEGRAM COMMANDS"));
        LinearLayout ref = Ui.panel(c, "SUPPORTED IN PRIVATE GROUP / DM");
        addCommand(c, ref, "/help", "Show available commands");
        addCommand(c, ref, "/play <link or query>", "Play exact video or first search result");
        addCommand(c, ref, "/play -d <id> <text>", "Target one device ID");
        addCommand(c, ref, "/status", "This phone replies with live status");
        addCommand(c, ref, "/status -d <id>", "Only that phone replies");
        root.addView(ref);
        return scroll;
    }

    private static void addCheck(Context c, LinearLayout parent, String label, boolean ok,
                                 String action, Runnable onAction) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(c, 12);
        row.setPadding(pad, Ui.dp(c, 9), pad, Ui.dp(c, 9));

        TextView dot = new TextView(c);
        dot.setText("●");
        dot.setTextColor(c.getResources().getColor(ok ? R.color.accent : R.color.error));
        dot.setTextSize(12);
        row.addView(dot);

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(c);
        name.setTextAppearance(R.style.CommandMeta);
        name.setText(label);
        body.addView(name);
        TextView state = new TextView(c);
        state.setTextAppearance(R.style.CommandLabel);
        state.setTextSize(10);
        state.setAllCaps(true);
        state.setText(ok ? "ON" : "OFF");
        state.setTextColor(c.getResources().getColor(ok ? R.color.accent : R.color.error));
        body.addView(state, DevicesScreen.topParams(c, 2));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = Ui.dp(c, 10);
        row.addView(body, blp);

        TextView btn = new TextView(c);
        btn.setTextAppearance(R.style.CommandLabel);
        btn.setText(action.toUpperCase());
        btn.setTextColor(c.getResources().getColor(R.color.accent_dim));
        btn.setPadding(Ui.dp(c, 6), Ui.dp(c, 4), 0, Ui.dp(c, 4));
        btn.setOnClickListener(v -> onAction.run());
        row.addView(btn);
        parent.addView(row);

        View divider = new View(c);
        divider.setBackgroundResource(R.drawable.divider);
        parent.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private static void addCommand(Context c, LinearLayout parent, String cmd, String desc) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 12);
        row.setPadding(pad, Ui.dp(c, 9), pad, Ui.dp(c, 9));
        TextView a = new TextView(c);
        a.setTextAppearance(R.style.CommandMeta);
        a.setTextColor(c.getResources().getColor(R.color.accent_dim));
        a.setText(cmd);
        row.addView(a);
        TextView b = new TextView(c);
        b.setTextAppearance(R.style.CommandLabel);
        b.setTextSize(10);
        b.setAllCaps(false);
        b.setLetterSpacing(0.01f);
        b.setText(desc);
        row.addView(b, DevicesScreen.topParams(c, 3));
        parent.addView(row);

        View divider = new View(c);
        divider.setBackgroundResource(R.drawable.divider);
        parent.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private static EditText field(Context c, LinearLayout parent, String label,
                                  String value, int topMarginDp) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView caption = new TextView(c);
        caption.setTextAppearance(R.style.CommandLabel);
        caption.setText(label);
        box.addView(caption);
        EditText input = new EditText(c);
        input.setTextAppearance(R.style.CommandField);
        input.setText(value == null ? "" : value);
        input.setSingleLine(true);
        box.addView(input, DevicesScreen.topParams(c, 6));
        parent.addView(box, DevicesScreen.topParams(c, topMarginDp));
        return input;
    }

    private static String text(EditText field) {
        return field.getText().toString().trim();
    }
}
