package com.example.youtubelauncher;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Device registry: one real local node plus locally registered peer IDs. */
final class DevicesScreen {

    private DevicesScreen() {
    }

    static View build(MainActivity host) {
        Context c = host;
        FleetState.Node local = FleetState.local(c);
        int health = FleetState.health(c, local);
        long now = System.currentTimeMillis();
        java.util.List<String> peers = FleetState.peers(c);

        ScrollView scroll = new ScrollView(c);
        scroll.setBackgroundColor(c.getResources().getColor(R.color.bg_base));

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, Ui.dp(c, 18), pad, Ui.dp(c, 24));
        scroll.addView(root);

        TextView title = new TextView(c);
        title.setTextAppearance(R.style.CommandTitle);
        title.setText("Devices");
        root.addView(title);

        int[] counts = PeerTelemetryStore.counts(c, now);
        TextView subtitle = new TextView(c);
        subtitle.setTextAppearance(R.style.CommandMeta);
        subtitle.setText((1 + peers.size()) + " REGISTERED NODE" + (peers.size() == 0 ? "" : "S")
                + " · " + counts[5] + "/" + peers.size() + " PEERS HEARD VIA TELEGRAM");
        root.addView(subtitle, topParams(c, 4));

        Button add = new Button(c);
        add.setTextAppearance(R.style.CommandButtonAccent);
        add.setText("+ Register Device & Bot ID");
        add.setOnClickListener(v -> addPeerDialog(host));
        root.addView(add, topParams(c, 14));

        root.addView(Ui.section(c, "LOCAL NODE"));
        root.addView(localRow(c, local, health, now, v -> host.openDevice("local")),
                topParams(c, 0));

        root.addView(Ui.section(c, "REGISTERED PEERS (" + peers.size() + ")"));
        if (peers.isEmpty()) {
            LinearLayout empty = Ui.panel(c, "NO PEERS REGISTERED");
            TextView msg = new TextView(c);
            msg.setTextAppearance(R.style.CommandBody);
            msg.setText("This app controls its own phone with a dedicated Telegram bot. "
                    + "Register another phone's device ID and numeric bot ID to see its "
                    + "heartbeats in this private Telegram group — no backend or relay.");
            empty.addView(msg);
            root.addView(empty);
        } else {
            for (String id : peers) {
                root.addView(peerRow(c, id, now, v -> host.openDevice("peer:" + id)),
                        topParams(c, 8));
            }
        }
        return scroll;
    }

    static View localRow(Context c, FleetState.Node n, int health, long now,
                         View.OnClickListener click) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(health == FleetState.STATE_ONLINE
                ? R.drawable.bg_panel_active : R.drawable.bg_panel);
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(click);
        int pad = Ui.dp(c, 14);
        card.setPadding(pad, pad, pad, pad);

        card.addView(headRow(c, n.deviceId, health, FleetState.healthLabel(health)));

        TextView meta = new TextView(c);
        meta.setTextAppearance(R.style.CommandMeta);
        meta.setText(n.model + " · Android " + n.android
                + (n.battery >= 0 ? " · " + n.battery + "%" : "")
                + (n.charging ? " ⚡" : ""));
        card.addView(meta, topParams(c, 10));

        TextView detail = new TextView(c);
        detail.setTextAppearance(R.style.CommandLabel);
        detail.setTextSize(10);
        detail.setAllCaps(false);
        detail.setLetterSpacing(0.02f);
        String activity = n.lastVideoId != null ? "LAST VIDEO: " + n.lastVideoId
                : n.lastCommand == null ? "IDLE" : "LAST: " + n.lastCommand;
        detail.setText(n.network + " · POLL " + FleetState.age(n.lastPollAt, now)
                + " · " + truncate(activity, 42));
        card.addView(detail, topParams(c, 6));
        return card;
    }

    static View peerRow(Context c, String id, long now, View.OnClickListener click) {
        PeerTelemetryStore.Entry entry = PeerTelemetryStore.get(c, id);
        int state = PeerTelemetryStore.health(c, id, now);
        long botId = FleetState.peerBotId(c, id);

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(state == FleetState.STATE_ONLINE
                ? R.drawable.bg_panel_active : R.drawable.bg_panel);
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(click);
        int pad = Ui.dp(c, 14);
        card.setPadding(pad, pad, pad, pad);

        card.addView(headRow(c, id, state, FleetState.healthLabel(state)));

        TextView meta = new TextView(c);
        meta.setTextAppearance(R.style.CommandMeta);
        if (entry == null) {
            meta.setText("Bot ID " + (botId > 0 ? botId : "not set")
                    + " · awaiting Telegram heartbeat");
        } else {
            PeerTelemetryStore.Entry e = entry;
            Telemetry.Payload p = e.data;
            meta.setText((p.model.isEmpty() ? "Peer node" : p.model)
                    + " · Android " + (p.android.isEmpty() ? "?" : p.android)
                    + (p.battery >= 0 ? " · " + p.battery + "%" + (p.charging ? " ⚡" : "") : "")
                    + (p.network.isEmpty() ? "" : " · " + p.network));
            TextView detail = new TextView(c);
            detail.setTextAppearance(R.style.CommandLabel);
            detail.setTextSize(10);
            detail.setAllCaps(false);
            detail.setLetterSpacing(0.02f);
            detail.setText("HEARTBEAT " + FleetState.age(e.receivedAtMs, now)
                    + " · BOT ID " + botId + " · /play -d " + truncate(id, 14));
            card.addView(detail, topParams(c, 6));
        }
        card.addView(meta, topParams(c, 8));
        return card;
    }

    private static View headRow(Context c, String id, int state, String status) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(c);
        Ui.setStatusDot(dot, state);
        row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 7), Ui.dp(c, 7)));

        TextView name = new TextView(c);
        name.setTextAppearance(R.style.CommandMeta);
        name.setTextColor(c.getResources().getColor(R.color.text_primary));
        name.setTextSize(13);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setText(truncate(id, 26));
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.leftMargin = Ui.dp(c, 10);
        nameParams.rightMargin = Ui.dp(c, 8);
        row.addView(name, nameParams);

        TextView label = new TextView(c);
        label.setTextAppearance(R.style.CommandLabel);
        label.setText(status);
        label.setTextColor(c.getResources().getColor(FleetState.healthColor(state)));
        row.addView(label);

        ImageView chevron = new ImageView(c);
        chevron.setImageResource(R.drawable.ic_chevron);
        chevron.setColorFilter(c.getResources().getColor(R.color.text_secondary));
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(
                Ui.dp(c, 14), Ui.dp(c, 14));
        chevronParams.leftMargin = Ui.dp(c, 8);
        row.addView(chevron, chevronParams);
        return row;
    }

    private static void addPeerDialog(MainActivity host) {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(host, 16);
        box.setPadding(pad, Ui.dp(host, 8), pad, 0);

        TextView idCaption = new TextView(host);
        idCaption.setTextAppearance(R.style.CommandLabel);
        idCaption.setText("DEVICE ID (AS SET ON THE PEER PHONE)");
        box.addView(idCaption);
        EditText field = new EditText(host);
        field.setHint("device-id");
        field.setTextAppearance(R.style.CommandField);
        field.setSingleLine(true);
        box.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView botCaption = new TextView(host);
        botCaption.setTextAppearance(R.style.CommandLabel);
        botCaption.setText("NUMERIC BOT ID (FROM VERIFY TOKEN)");
        botCaption.setPadding(0, Ui.dp(host, 10), 0, 0);
        box.addView(botCaption);
        EditText botField = new EditText(host);
        botField.setHint("e.g. 812345678");
        botField.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        botField.setTextAppearance(R.style.CommandField);
        botField.setSingleLine(true);
        box.addView(botField, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(host, R.style.DialogMatrix)
                .setTitle("Register peer device")
                .setMessage("Bind this phone's device ID to its numeric Telegram bot ID. "
                        + "Only heartbeats whose Telegram sender ID matches that binding are "
                        + "accepted in the private group.")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Register", (d, w) -> {
                    String id = field.getText().toString().trim();
                    long botId;
                    try {
                        botId = Long.parseLong(botField.getText().toString().trim());
                    } catch (NumberFormatException e) {
                        botId = 0L;
                    }
                    if (id.isEmpty()) {
                        return;
                    }
                    FleetState.addPeer(host, id);
                    if (botId > 0L) {
                        FleetState.setPeerBotId(host, id, botId);
                    }
                    EventStore.record(host, EventStore.SUCCESS, "Device registered",
                            id + (botId > 0L ? " · bot " + botId : " · no bot id"));
                    host.refresh();
                })
                .show();
        field.requestFocus();
    }

    static LinearLayout.LayoutParams topParams(Context c, int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(c, dp);
        return p;
    }

    static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
