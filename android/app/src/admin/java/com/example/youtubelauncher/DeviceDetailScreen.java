package com.example.youtubelauncher;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Detail and real management controls for one node. */
final class DeviceDetailScreen {

    private DeviceDetailScreen() {
    }

    static View build(MainActivity host, String key) {
        Context c = host;
        boolean local = key == null || !key.startsWith("peer:");
        String id = local ? TelegramConfig.deviceId(c)
                : key.substring("peer:".length());

        ScrollView scroll = new ScrollView(c);
        scroll.setBackgroundColor(c.getResources().getColor(R.color.bg_base));
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, Ui.dp(c, 14), pad, Ui.dp(c, 24));
        scroll.addView(root);

        TextView back = new TextView(c);
        back.setTextAppearance(R.style.CommandLabel);
        back.setText("‹  BACK TO DEVICES");
        back.setPadding(0, 0, 0, Ui.dp(c, 12));
        back.setOnClickListener(v -> host.navigate("devices"));
        root.addView(back);

        TextView title = new TextView(c);
        title.setTextAppearance(R.style.CommandTitle);
        title.setTextSize(18);
        title.setText(local ? "Device Control" : "Peer Node");
        root.addView(title);

        TextView sub = new TextView(c);
        sub.setTextAppearance(R.style.CommandMeta);
        sub.setText(id);
        root.addView(sub, DevicesScreen.topParams(c, 4));

        if (!local) {
            long now = System.currentTimeMillis();
            PeerTelemetryStore.Entry entry = PeerTelemetryStore.get(c, id);
            int state = PeerTelemetryStore.health(c, id, now);
            long botId = FleetState.peerBotId(c, id);

            LinearLayout statusStrip = new LinearLayout(c);
            statusStrip.setOrientation(LinearLayout.HORIZONTAL);
            statusStrip.setGravity(Gravity.CENTER_VERTICAL);
            statusStrip.setBackgroundResource(R.drawable.bg_panel);
            statusStrip.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10));
            View dot = new View(c);
            Ui.setStatusDot(dot, state);
            statusStrip.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)));
            TextView status = new TextView(c);
            status.setTextAppearance(R.style.CommandLabel);
            status.setText(FleetState.healthLabel(state));
            status.setTextColor(c.getResources().getColor(FleetState.healthColor(state)));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            sp.leftMargin = Ui.dp(c, 10);
            statusStrip.addView(status, sp);
            TextView hbAge = new TextView(c);
            hbAge.setTextAppearance(R.style.CommandLabel);
            hbAge.setTextSize(10);
            hbAge.setText(entry == null ? "no heartbeat" : FleetState.age(entry.receivedAtMs, now));
            statusStrip.addView(hbAge);
            root.addView(statusStrip, DevicesScreen.topParams(c, 12));

            root.addView(Ui.section(c, "NODE INFORMATION"));
            LinearLayout info = Ui.panel(c, "REGISTRY ENTRY");
            info.addView(Ui.infoRow(c, "DEVICE ID", id));
            info.addView(Ui.infoRow(c, "BOT ID", botId > 0 ? String.valueOf(botId) : "NOT SET"));
            info.addView(Ui.infoRow(c, "TARGET", "/play -d " + id));
            info.addView(Ui.infoRow(c, "HEARTBEAT", entry == null
                    ? "NEVER RECEIVED" : FleetState.age(entry.receivedAtMs, now)));
            root.addView(info, DevicesScreen.topParams(c, 4));

            if (entry == null) {
                LinearLayout empty = Ui.panel(c, "UNOBSERVED");
                TextView hint = new TextView(c);
                hint.setTextAppearance(R.style.CommandBody);
                hint.setText(botId > 0
                        ? "No signed heartbeat from bot " + botId + " yet. Keep "
                                + "Bot-to-Bot Communication Mode and group admin enabled, "
                                + "then wait for the next ~60s heartbeat."
                        : "Bind this device's numeric Bot ID in Devices to accept its "
                                + "heartbeats. Verify Token on the peer shows its Bot ID.");
                empty.addView(hint);
                root.addView(empty, DevicesScreen.topParams(c, 10));
            } else {
                Telemetry.Payload p = entry.data;
                root.addView(Ui.section(c, "REPORTED BY PEER"));
                LinearLayout hardware = Ui.panel(c, "HARDWARE & SOFTWARE");
                hardware.addView(Ui.infoRow(c, "MODEL", blank(p.model)));
                hardware.addView(Ui.infoRow(c, "ANDROID", blank(p.android)));
                hardware.addView(Ui.infoRow(c, "APP VERSION", p.versionCode > 0
                        ? blank(p.versionName) + " (" + p.versionCode + ")" : "—"));
                hardware.addView(Ui.infoRow(c, "UPTIME", FleetState.uptime(p.uptimeSeconds)));
                hardware.addView(Ui.infoRow(c, "BATTERY", p.battery < 0 ? "—"
                        : p.battery + "%" + (p.charging ? " (charging)" : "")));
                hardware.addView(Ui.infoRow(c, "NETWORK", blank(p.network)));
                root.addView(hardware, DevicesScreen.topParams(c, 4));

                LinearLayout control = Ui.panel(c, "CONTROL CHANNEL");
                control.addView(Ui.infoRow(c, "SERVICE", p.serviceRunning ? "RUNNING" : "STOPPED"));
                control.addView(Ui.infoRow(c, "BACKGROUND LAUNCH",
                        p.backgroundLaunchAllowed ? "GRANTED" : "NOT GRANTED"));
                control.addView(Ui.infoRow(c, "TELEGRAM", p.telegramConfigured
                        ? "LINKED · " + p.allowedUsers + " allowed user(s)" : "NOT CONFIGURED"));
                control.addView(Ui.infoRow(c, "POLL INTERVAL", p.pollInterval + "s"));
                control.addView(Ui.infoRow(c, "LAST POLL", p.lastPollAgeS < 0 ? "never"
                        : FleetState.age(System.currentTimeMillis()
                                - p.lastPollAgeS * 1000L, System.currentTimeMillis())));
                control.addView(Ui.infoRow(c, "POLL ERROR", blank(p.lastPollError)));
                root.addView(control, DevicesScreen.topParams(c, 10));

                LinearLayout playback = Ui.panel(c, "PLAYBACK STATE");
                playback.addView(Ui.infoRow(c, "KEYGUARD", p.screenLocked ? "LOCKED" : "UNLOCKED"));
                playback.addView(Ui.infoRow(c, "YOUTUBE",
                        p.youtubeInstalled ? "INSTALLED" : "NOT INSTALLED"));
                playback.addView(Ui.infoRow(c, "LAST COMMAND", blank(p.lastCommand)));
                playback.addView(Ui.infoRow(c, "LAST VIDEO", blank(p.lastVideoId)));
                root.addView(playback, DevicesScreen.topParams(c, 10));
            }

            root.addView(Ui.section(c, "MANAGEMENT ACTIONS"));
            Button editBot = new Button(c);
            editBot.setTextAppearance(R.style.CommandButton);
            editBot.setText("Update Numeric Bot ID");
            editBot.setOnClickListener(v -> editBotDialog(host, id, botId));
            root.addView(editBot);

            Button remove = new Button(c);
            remove.setTextAppearance(R.style.CommandButtonDanger);
            remove.setText("Remove From Registry");
            remove.setOnClickListener(v -> confirmRemove(host, id));
            root.addView(remove);
            return scroll;
        }

        FleetState.Node n = FleetState.local(c);
        int health = FleetState.health(c, n);
        long now = System.currentTimeMillis();

        LinearLayout statusStrip = new LinearLayout(c);
        statusStrip.setOrientation(LinearLayout.HORIZONTAL);
        statusStrip.setGravity(Gravity.CENTER_VERTICAL);
        statusStrip.setBackgroundResource(R.drawable.bg_panel);
        statusStrip.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10));
        View dot = new View(c);
        Ui.setStatusDot(dot, health);
        statusStrip.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)));
        TextView status = new TextView(c);
        status.setTextAppearance(R.style.CommandLabel);
        status.setText(FleetState.healthLabel(health));
        status.setTextColor(c.getResources().getColor(FleetState.healthColor(health)));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sp.leftMargin = Ui.dp(c, 10);
        statusStrip.addView(status, sp);
        root.addView(statusStrip, DevicesScreen.topParams(c, 12));

        // ---- device information
        root.addView(Ui.section(c, "DEVICE INFORMATION"));
        LinearLayout info = Ui.panel(c, "HARDWARE & SOFTWARE");
        info.addView(Ui.infoRow(c, "DEVICE ID", n.deviceId));
        info.addView(Ui.infoRow(c, "MODEL", n.manufacturer + " " + n.model));
        info.addView(Ui.infoRow(c, "ANDROID", n.android + " (API " + n.sdk + ")"));
        info.addView(Ui.infoRow(c, "APP VERSION", n.appVersion + " (" + n.appVersionCode + ")"));
        info.addView(Ui.infoRow(c, "UPTIME", FleetState.uptime(n.uptimeSeconds)));
        root.addView(info);

        // ---- screen & display
        root.addView(Ui.section(c, "SCREEN & DISPLAY"));
        LinearLayout display = Ui.panel(c, "PLAYBACK STATE");
        display.addView(Ui.infoRow(c, "KEYGUARD", n.screenLocked ? "LOCKED" : "UNLOCKED"));
        display.addView(Ui.infoRow(c, "LAST LAUNCHED VIDEO",
                n.lastVideoId == null ? "—" : n.lastVideoId));
        display.addView(Ui.infoRow(c, "YOUTUBE", n.youtubeInstalled ? "INSTALLED" : "NOT INSTALLED"));
        root.addView(display);

        EditText input = new EditText(c);
        input.setHint("link, video id, or search query");
        input.setTextAppearance(R.style.CommandField);
        input.setSingleLine(true);
        display.addView(input, DevicesScreen.topParams(c, 12));

        Button play = new Button(c);
        play.setTextAppearance(R.style.CommandButtonAccent);
        play.setText("Play On This Device");
        play.setOnClickListener(v -> host.playManual(input.getText().toString().trim()));
        display.addView(play, DevicesScreen.topParams(c, 8));

        // ---- device status
        root.addView(Ui.section(c, "DEVICE STATUS"));
        LinearLayout state = Ui.panel(c, "CONTROL SERVICE");
        state.addView(Ui.infoRow(c, "CONTROL SERVICE",
                n.serviceRunning ? "RUNNING" : "STOPPED"));
        state.addView(Ui.infoRow(c, "BACKGROUND LAUNCH",
                n.backgroundLaunchAllowed ? "GRANTED" : "NOT GRANTED"));
        state.addView(Ui.infoRow(c, "BATTERY", n.battery < 0 ? "—"
                : n.battery + "%" + (n.charging ? " (charging)" : "")));
        state.addView(Ui.infoRow(c, "LAST POLL", FleetState.age(n.lastPollAt, now)));
        state.addView(Ui.infoRow(c, "POLL ERROR", n.lastPollError == null ? "none" : n.lastPollError));
        state.addView(Ui.infoRow(c, "LAST COMMAND", n.lastCommand == null ? "none" : n.lastCommand));
        root.addView(state);

        // ---- network connectivity
        root.addView(Ui.section(c, "NETWORK CONNECTIVITY"));
        LinearLayout network = Ui.panel(c, "TELEGRAM CHANNEL");
        network.addView(Ui.infoRow(c, "TRANSPORT", n.network));
        network.addView(Ui.infoRow(c, "CHANNEL", n.telegramConfigured ? "LINKED" : "NOT CONFIGURED"));
        network.addView(Ui.infoRow(c, "BOT", n.botUsername.isEmpty() ? "—" : "@" + n.botUsername));
        network.addView(Ui.infoRow(c, "ALLOWED USERS", String.valueOf(n.allowedUsers)));
        network.addView(Ui.infoRow(c, "POLL INTERVAL", n.pollInterval + "s"));
        root.addView(network);

        // ---- management actions
        root.addView(Ui.section(c, "AVAILABLE ACTIONS"));
        LinearLayout actions = Ui.panel(c, "DEVICE OPERATIONS");

        Button overlay = new Button(c);
        overlay.setTextAppearance(R.style.CommandButton);
        overlay.setText(n.backgroundLaunchAllowed
                ? "Background Launch Granted" : "Allow Background Launch");
        overlay.setOnClickListener(v -> host.openOverlaySettings());
        actions.addView(overlay);

        if (!n.serviceRunning) {
            Button startService = new Button(c);
            startService.setTextAppearance(R.style.CommandButton);
            startService.setText("Start Control Service");
            startService.setOnClickListener(v -> {
                ControlService.start(host);
                host.refresh();
            });
            actions.addView(startService, DevicesScreen.topParams(c, 8));
        }

        Button statusReply = new Button(c);
        boolean canReply = ControlService.getInstance() != null;
        statusReply.setEnabled(canReply);
        statusReply.setTextAppearance(R.style.CommandButton);
        statusReply.setText(canReply ? "Send Status Reply To Telegram" : "Status Reply (Service Offline)");
        statusReply.setOnClickListener(v -> host.sendStatusReply());
        actions.addView(statusReply, DevicesScreen.topParams(c, 8));

        if (!n.installAllowed) {
            Button permission = new Button(c);
            permission.setTextAppearance(R.style.CommandButton);
            permission.setText("Allow App Installs (For Updates)");
            permission.setOnClickListener(v -> host.requestInstallPermission());
            actions.addView(permission, DevicesScreen.topParams(c, 8));
        }

        Button clearLog = new Button(c);
        clearLog.setTextAppearance(R.style.CommandButtonDanger);
        clearLog.setText("Clear Activity Log");
        clearLog.setOnClickListener(v -> confirmClear(host));
        actions.addView(clearLog, DevicesScreen.topParams(c, 8));

        root.addView(actions);
        return scroll;
    }

    private static void editBotDialog(MainActivity host, String id, long currentBotId) {
        EditText field = new EditText(host);
        field.setHint("numeric bot id");
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        field.setText(currentBotId > 0 ? String.valueOf(currentBotId) : "");
        field.setTextAppearance(R.style.CommandField);
        field.setSingleLine(true);
        int pad = Ui.dp(host, 16);
        LinearLayout box = new LinearLayout(host);
        box.setPadding(pad, Ui.dp(host, 8), pad, 0);
        box.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(host, R.style.DialogMatrix)
                .setTitle("Update bot ID")
                .setMessage("Bind " + id + " to its numeric Telegram bot ID. Only heartbeats "
                        + "whose Telegram sender ID matches this value are accepted.")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    long botId;
                    try {
                        botId = Long.parseLong(field.getText().toString().trim());
                    } catch (NumberFormatException e) {
                        host.toast("Enter a numeric bot ID");
                        return;
                    }
                    if (botId <= 0L) {
                        host.toast("Enter a numeric bot ID");
                        return;
                    }
                    FleetState.setPeerBotId(host, id, botId);
                    EventStore.record(host, EventStore.SUCCESS, "Peer bot ID updated",
                            id + " · bot " + botId);
                    host.refresh();
                })
                .show();
        field.requestFocus();
    }

    private static String blank(String value) {
        return value == null || value.isEmpty() ? "—" : value;
    }

    private static void confirmRemove(MainActivity host, String id) {
        new AlertDialog.Builder(host, R.style.DialogMatrix)
                .setTitle("Remove device ID?")
                .setMessage("Remove " + id + " from the local registry? "
                        + "This does not affect any phone or Telegram bot.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (d, w) -> {
                    FleetState.removePeer(host, id);
                    EventStore.record(host, EventStore.WARN, "Device unregistered", id);
                    host.navigate("devices");
                })
                .show();
    }

    static void confirmClear(MainActivity host) {
        new AlertDialog.Builder(host, R.style.DialogMatrix)
                .setTitle("Clear activity log?")
                .setMessage("Delete all recorded local events and command history on this device?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (d, w) -> {
                    EventStore.clear(host);
                    host.refresh();
                    host.toast("Activity log cleared");
                })
                .show();
    }
}
