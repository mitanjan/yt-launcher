package com.example.youtubelauncher;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small reusable building blocks for the command center UI. */
final class Ui {

    private Ui() {
    }

    static TextView section(Context context, String title) {
        TextView view = new TextView(context);
        view.setText(title);
        view.setTextAppearance(R.style.CommandSection);
        view.setPadding(0, dp(context, 18), 0, dp(context, 8));
        return view;
    }

    static View infoRow(Context context, String label, String value) {
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(context, 12);
        row.setPadding(pad, dp(context, 10), pad, dp(context, 10));

        TextView key = new TextView(context);
        key.setTextAppearance(R.style.CommandLabel);
        key.setText(label);
        key.setAllCaps(false);
        key.setLetterSpacing(0.04f);
        row.addView(key, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(context);
        val.setTextAppearance(R.style.CommandMeta);
        val.setTextColor(context.getResources().getColor(R.color.text_primary));
        val.setText(value == null ? "—" : value);
        val.setGravity(Gravity.END);
        val.setMaxLines(2);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(val, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f));
        wrapper.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View line = new View(context);
        line.setBackgroundResource(R.drawable.divider);
        wrapper.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
        return wrapper;
    }

    static LinearLayout panel(Context context, String title) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_panel);
        int pad = dp(context, 14);
        box.setPadding(pad, pad, pad, pad);
        TextView heading = new TextView(context);
        heading.setTextAppearance(R.style.CommandSection);
        heading.setText(title);
        heading.setPadding(0, 0, 0, dp(context, 10));
        box.addView(heading, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return box;
    }

    static View metricCell(Context context, String label, String value, int valueColor) {
        return metricCell(context, label, value, valueColor, -1);
    }

    /** Metric cell with an optional colored status dot beside its caption. */
    static View metricCell(Context context, String label, String value, int valueColor,
                           int statusState) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setBackgroundResource(R.drawable.bg_panel);
        cell.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        TextView number = new TextView(context);
        number.setTextAppearance(R.style.CommandMetric);
        number.setText(value);
        if (valueColor != 0) {
            number.setTextColor(context.getResources().getColor(valueColor));
        }
        cell.addView(number, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView caption = new TextView(context);
        caption.setTextAppearance(R.style.CommandLabel);
        caption.setText(label);
        if (statusState >= 0) {
            LinearLayout captionRow = new LinearLayout(context);
            captionRow.setOrientation(LinearLayout.HORIZONTAL);
            captionRow.setGravity(Gravity.CENTER_VERTICAL);
            captionRow.setPadding(0, dp(context, 4), 0, 0);
            View dot = new View(context);
            setStatusDot(dot, statusState);
            captionRow.addView(dot, new LinearLayout.LayoutParams(dp(context, 6), dp(context, 6)));
            caption.setPadding(dp(context, 5), 0, 0, 0);
            captionRow.addView(caption, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            cell.addView(captionRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            caption.setPadding(0, dp(context, 4), 0, 0);
            cell.addView(caption, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        return cell;
    }

    static View distributionBar(Context context, int online, int warning, int error,
                                int offline, int unobserved) {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(context.getResources().getColor(R.color.bg_base));
        int total = online + warning + error + offline + unobserved;
        int[][] segments = {
                {online, R.color.accent},
                {warning, R.color.warning},
                {error, R.color.error},
                {offline, R.color.text_secondary},
                {unobserved, R.color.border}
        };
        for (int[] segment : segments) {
            View slice = new View(context);
            slice.setBackgroundColor(context.getResources().getColor(segment[1]));
            bar.addView(slice, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT,
                    total == 0 ? 1f : Math.max(0.01f, segment[0] * 1f / total)));
        }
        return bar;
    }

    /** Colored dot legend matching the segments of distributionBar. */
    static View distributionLegend(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(context, 10), 0, 0);

        int[] states = {
                FleetState.STATE_ONLINE,
                FleetState.STATE_WARNING,
                FleetState.STATE_ERROR,
                FleetState.STATE_OFFLINE,
                FleetState.STATE_UNOBSERVED
        };
        String[] labels = {"ONLINE", "STANDBY", "ERROR", "OFFLINE", "UNOBSERVED"};
        int dotSize = dp(context, 7);
        int gap = dp(context, 4);
        for (int i = 0; i < states.length; i++) {
            LinearLayout chip = new LinearLayout(context);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);

            View dot = new View(context);
            setStatusDot(dot, states[i]);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dotSize, dotSize);
            dotParams.rightMargin = gap;
            chip.addView(dot, dotParams);

            TextView label = new TextView(context);
            label.setTextAppearance(R.style.CommandLabel);
            label.setTextSize(9);
            label.setLetterSpacing(0.04f);
            label.setText(labels[i]);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            row.addView(chip, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    static void styleNavItem(View item, boolean active) {
        if (!(item instanceof android.view.ViewGroup)) {
            return;
        }
        android.view.ViewGroup group = (android.view.ViewGroup) item;
        View bar = group.getChildCount() > 0 ? group.getChildAt(0) : null;
        View icon = group.getChildCount() > 1 ? group.getChildAt(1) : null;
        View label = group.getChildCount() > 2 ? group.getChildAt(2) : null;
        int color = active
                ? item.getResources().getColor(R.color.accent)
                : item.getResources().getColor(R.color.text_secondary);
        if (icon instanceof ImageView) {
            ((ImageView) icon).setColorFilter(color);
        }
        if (label instanceof TextView) {
            ((TextView) label).setTextColor(color);
        }
        if (bar != null) {
            bar.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        }
    }

    static void setStatusDot(View dot, int state) {
        if (dot != null) {
            dot.setBackgroundResource(FleetState.healthDot(state));
            dot.setAlpha(state == FleetState.STATE_UNOBSERVED ? 0.45f : 1f);
        }
    }

    static void setStatusText(TextView view, int state) {
        if (view != null) {
            view.setText(FleetState.healthLabel(state));
            view.setTextColor(view.getResources().getColor(FleetState.healthColor(state)));
        }
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int parseColor(String hex) {
        return Color.parseColor(hex);
    }
}
