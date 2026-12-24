package com.example.youtubelauncher;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Fleet overview built exclusively from real, locally observable signals. */
final class OverviewScreen {

    private OverviewScreen() {
    }

    static View build(MainActivity host) {
        Context c = host;
        FleetState.Node local = FleetState.local(c);
        int health = FleetState.health(c, local);
        int peers = FleetState.peers(c).size();
        long now = System.currentTimeMillis();

        ScrollView scroll = new ScrollView(c);
        scroll.setBackgroundColor(c.getResources().getColor(R.color.bg_base));

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, Ui.dp(c, 18), pad, Ui.dp(c, 24));
        scroll.addView(root);

        // ---- title + overall fleet status
        TextView title = new TextView(c);
        title.setTextAppearance(R.style.CommandTitle);
        title.setText("Fleet Overview");
        root.addView(title);

        LinearLayout banner = new LinearLayout(c);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackgroundResource(health == FleetState.STATE_ONLINE
                ? R.drawable.bg_panel_active : R.drawable.bg_panel);
        LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bannerParams.topMargin = Ui.dp(c, 14);
        root.addView(banner, bannerParams);

        View accentBar = new View(c);
        accentBar.setBackgroundColor(c.getResources().getColor(FleetState.healthColor(health)));
        banner.addView(accentBar, new LinearLayout.LayoutParams(Ui.dp(c, 3), Ui.dp(c, 58)));

        LinearLayout bannerBody = new LinearLayout(c);
        bannerBody.setOrientation(LinearLayout.VERTICAL);
        bannerBody.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10));
        banner.addView(bannerBody, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView bannerLabel = new TextView(c);
        bannerLabel.setTextAppearance(R.style.CommandLabel);
        bannerLabel.setText("OVERALL FLEET STATUS");
        bannerBody.addView(bannerLabel);

        TextView bannerStatus = new TextView(c);
        bannerStatus.setTextAppearance(R.style.CommandMetric);
        bannerStatus.setTextSize(18);
        bannerStatus.setText(FleetState.healthLabel(health));
        bannerStatus.setTextColor(c.getResources().getColor(FleetState.healthColor(health)));
        bannerBody.addView(bannerStatus);

        TextView bannerDetail = new TextView(c);
        bannerDetail.setTextAppearance(R.style.CommandMeta);
        bannerDetail.setText(healthDetail(c, local, health, peers));
        bannerBody.addView(bannerDetail);

        View statusDot = new View(c);
        Ui.setStatusDot(statusDot, health);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(
                Ui.dp(c, 8), Ui.dp(c, 8));
        dotParams.leftMargin = Ui.dp(c, 8);
        dotParams.rightMargin = Ui.dp(c, 14);
        dotParams.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        banner.addView(statusDot, dotParams);

        // ---- numerical indicators (local + real peer heartbeats)
        root.addView(Ui.section(c, "FLEET METRICS"));
        int[] peerCounts = PeerTelemetryStore.counts(c, now);
        int online = (health == FleetState.STATE_ONLINE ? 1 : 0) + peerCounts[0];
        int standby = (health == FleetState.STATE_WARNING ? 1 : 0) + peerCounts[1];
        int errors = (health == FleetState.STATE_ERROR ? 1 : 0) + peerCounts[2];
        int offline = (health == FleetState.STATE_OFFLINE ? 1 : 0) + peerCounts[3];
        int unobserved = peerCounts[4];
        int launches = 0;
        for (EventStore.Event e : EventStore.all(c)) {
            if (e.type == EventStore.COMMAND && "Playback queued".equals(e.title)) {
                launches++;
            }
        }

        root.addView(metricRow(c,
                new String[]{"REGISTERED", String.valueOf(1 + peers)},
                new String[]{"ONLINE", String.valueOf(online)},
                new String[]{"STANDBY", String.valueOf(standby)}));

        LinearLayout row2 = metricRow(c,
                new String[]{"COMMANDS", String.valueOf(launches)},
                new String[]{"ERRORS", String.valueOf(errors)},
                new String[]{"OFFLINE", String.valueOf(offline)});
        LinearLayout.LayoutParams row2Params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        row2Params.topMargin = Ui.dp(c, 8);
        root.addView(row2, row2Params);

        // ---- distribution
        LinearLayout dist = Ui.panel(c, "NODE DISTRIBUTION");
        dist.addView(Ui.distributionBar(c, online, standby, errors, offline, unobserved),
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 6)));

        dist.addView(Ui.distributionLegend(c),
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(dist, panelParams(c, 10));

        // ---- network topology
        LinearLayout net = Ui.panel(c, "NETWORK & FLEET OVERVIEW");
        NetworkTopologyView topology = new NetworkTopologyView(c);
        topology.update(local.deviceId, health, FleetState.peers(c),
                PeerTelemetryStore.states(c, now));
        net.addView(topology, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 210)));

        net.addView(Ui.infoRow(c, "TRANSPORT", local.network));
        net.addView(Ui.infoRow(c, "CHANNEL", local.telegramConfigured
                ? "LINKED" + (local.botUsername.isEmpty() ? "" : " @" + local.botUsername)
                : "NOT CONFIGURED"));
        net.addView(Ui.infoRow(c, "BACKGROUND LAUNCH",
                local.backgroundLaunchAllowed ? "GRANTED" : "NOT GRANTED"));
        net.addView(Ui.infoRow(c, "LAST POLL", FleetState.age(local.lastPollAt, now)));
        net.addView(Ui.infoRow(c, "NODE UPTIME", FleetState.uptime(local.uptimeSeconds)));
        net.addView(Ui.infoRow(c, "PEER TELEMETRY", telemetrySummary(c, peers, peerCounts)));
        root.addView(net, panelParams(c, 10));

        // ---- navigation shortcuts
        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button devices = new Button(c);
        devices.setTextAppearance(R.style.CommandButton);
        devices.setText("Devices");
        devices.setOnClickListener(v -> host.navigate("devices"));
        actions.addView(devices, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button activity = new Button(c);
        activity.setTextAppearance(R.style.CommandButton);
        activity.setText("Activity");
        LinearLayout.LayoutParams actParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        actParams.leftMargin = Ui.dp(c, 8);
        activity.setOnClickListener(v -> host.navigate("activity"));
        actions.addView(activity, actParams);
        root.addView(actions, panelParams(c, 12));

        return scroll;
    }

    private static LinearLayout metricRow(Context c, String[]... cells) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < cells.length; i++) {
            String[] cell = cells[i];
            int state = stateFor(cell[0]);
            int color = state >= 0 ? FleetState.healthColor(state) : 0;
            View view = Ui.metricCell(c, cell[0], cell[1], color, state);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                params.leftMargin = Ui.dp(c, 8);
            }
            row.addView(view, params);
        }
        return row;
    }

    private static int stateFor(String caption) {
        switch (caption) {
            case "ONLINE":
                return FleetState.STATE_ONLINE;
            case "STANDBY":
                return FleetState.STATE_WARNING;
            case "ERRORS":
                return FleetState.STATE_ERROR;
            case "OFFLINE":
                return FleetState.STATE_OFFLINE;
            default:
                return -1;
        }
    }

    private static LinearLayout.LayoutParams panelParams(Context c, int topMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(c, topMargin);
        return p;
    }

    private static String healthDetail(Context c, FleetState.Node local, int health, int peers) {
        if (health == FleetState.STATE_OFFLINE) {
            return "Control service not running — remote commands paused";
        }
        if (health == FleetState.STATE_ERROR) {
            return "Poll error: " + (local.lastPollError == null ? "unknown" : local.lastPollError);
        }
        if (health == FleetState.STATE_WARNING) {
            if (!local.telegramConfigured) {
                return "Telegram bot token / allowed user IDs not configured";
            }
            if (!local.backgroundLaunchAllowed) {
                return "Allow \"Display over other apps\" for background YouTube launches";
            }
            return "Telegram channel recovery / awaiting first poll";
        }
        return "Local node active · " + peers + " external peer ID" + (peers == 1 ? "" : "s")
                + " registered";
    }

    private static String telemetrySummary(Context c, int peers, int[] counts) {
        if (peers == 0) {
            return "NONE REGISTERED";
        }
        if (TelegramConfig.groupChatId(c) == 0L) {
            return "GROUP NOT LEARNED YET";
        }
        int observed = counts[5];
        return "TELEGRAM GROUP · " + observed + "/" + peers + " HEARTBEATS · "
                + counts[4] + " UNOBSERVED";
    }
}
