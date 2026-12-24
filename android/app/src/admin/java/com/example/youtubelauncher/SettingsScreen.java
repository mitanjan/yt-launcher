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

        // ---- permissions
        root.addView(Ui.section(c, "PERMISSIONS"));
        LinearLayout perms = Ui.panel(c, "BACKGROUND LAUNCH");
        FleetState.Node localPerm = FleetState.local(c);
        perms.addView(Ui.infoRow(c, "DISPLAY OVER OTHER APPS",
                localPerm.backgroundLaunchAllowed ? "GRANTED" : "NOT GRANTED"));
        TextView permHint = new TextView(c);
        permHint.setTextAppearance(R.style.CommandMeta);
        permHint.setText("Android's documented exemption for opening YouTube from a "
                + "background command. No overlay window is drawn.");
        perms.addView(permHint, DevicesScreen.topParams(c, 8));
        Button overlayBtn = new Button(c);
        overlayBtn.setTextAppearance(R.style.CommandButton);
        overlayBtn.setText(localPerm.backgroundLaunchAllowed
                ? "Permission Settings" : "Allow Background Launch");
        overlayBtn.setOnClickListener(v -> host.openOverlaySettings());
        perms.addView(overlayBtn, DevicesScreen.topParams(c, 10));
        root.addView(perms);

        // ---- app update
        root.addView(Ui.section(c, "APP UPDATE"));
        LinearLayout update = Ui.panel(c, "ONE-TAP UPDATE");
        FleetState.Node local = FleetState.local(c);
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
