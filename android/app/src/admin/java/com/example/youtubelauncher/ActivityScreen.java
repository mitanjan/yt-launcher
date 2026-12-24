package com.example.youtubelauncher;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Chronological feed of real local events — not a terminal log. */
final class ActivityScreen {

    private ActivityScreen() {
    }

    static View build(MainActivity host) {
        Context c = host;
        List<EventStore.Event> events = EventStore.all(c);

        ScrollView scroll = new ScrollView(c);
        scroll.setBackgroundColor(c.getResources().getColor(R.color.bg_base));
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, Ui.dp(c, 18), pad, Ui.dp(c, 24));
        scroll.addView(root);

        TextView title = new TextView(c);
        title.setTextAppearance(R.style.CommandTitle);
        title.setText("Activity");
        root.addView(title);

        TextView subtitle = new TextView(c);
        subtitle.setTextAppearance(R.style.CommandMeta);
        subtitle.setText(events.size() + " LOCAL EVENT" + (events.size() == 1 ? "" : "S")
                + " · NEWEST FIRST");
        root.addView(subtitle, DevicesScreen.topParams(c, 4));

        if (!events.isEmpty()) {
            Button clear = new Button(c);
            clear.setTextAppearance(R.style.CommandButtonDanger);
            clear.setText("Clear Feed");
            clear.setOnClickListener(v -> DeviceDetailScreen.confirmClear(host));
            root.addView(clear, DevicesScreen.topParams(c, 12));
        }

        root.addView(Ui.section(c, "EVENT FEED"));
        if (events.isEmpty()) {
            LinearLayout empty = Ui.panel(c, "NO EVENTS RECORDED");
            TextView msg = new TextView(c);
            msg.setTextAppearance(R.style.CommandBody);
            msg.setText("Connections, Telegram commands, operation results, and errors "
                    + "appear here as they happen on this device.");
            empty.addView(msg);
            root.addView(empty);
            return scroll;
        }

        LinearLayout feed = Ui.panel(c, "CHRONOLOGICAL");
        for (int i = 0; i < events.size(); i++) {
            EventStore.Event event = events.get(i);
            feed.addView(row(c, event));
            if (i < events.size() - 1) {
                View divider = new View(c);
                divider.setBackgroundResource(R.drawable.divider);
                feed.addView(divider, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
        }
        root.addView(feed);
        return scroll;
    }

    private static View row(Context c, EventStore.Event event) {
        LinearLayout wrapper = new LinearLayout(c);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 12);
        wrapper.setPadding(pad, Ui.dp(c, 11), pad, Ui.dp(c, 11));

        LinearLayout top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tag = new TextView(c);
        tag.setTextAppearance(R.style.CommandLabel);
        tag.setTextSize(9);
        tag.setText(EventStore.labelFor(event.type));
        tag.setTextColor(c.getResources().getColor(EventStore.colorFor(event.type)));
        tag.setBackgroundResource(backgroundFor(event.type));
        tag.setPadding(Ui.dp(c, 6), Ui.dp(c, 3), Ui.dp(c, 6), Ui.dp(c, 3));
        top.addView(tag);

        TextView title = new TextView(c);
        title.setTextAppearance(R.style.CommandBody);
        title.setTextSize(13);
        title.setText(event.title);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = Ui.dp(c, 10);
        top.addView(title, tp);

        TextView time = new TextView(c);
        time.setTextAppearance(R.style.CommandLabel);
        time.setTextSize(10);
        time.setText(FleetState.timestamp(event.at));
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        timeParams.leftMargin = Ui.dp(c, 8);
        top.addView(time, timeParams);
        wrapper.addView(top);

        if (!event.detail.isEmpty()) {
            TextView detail = new TextView(c);
            detail.setTextAppearance(R.style.CommandMeta);
            detail.setTextSize(11);
            detail.setText(DevicesScreen.truncate(event.detail, 180));
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dp.topMargin = Ui.dp(c, 6);
            wrapper.addView(detail, dp);
        }
        return wrapper;
    }

    private static int backgroundFor(int type) {
        switch (type) {
            case EventStore.SUCCESS:
                return R.drawable.bg_tag;
            case EventStore.WARN:
                return R.drawable.bg_tag_warn;
            case EventStore.ERROR:
                return R.drawable.bg_tag_error;
            default:
                return R.drawable.bg_input;
        }
    }
}
