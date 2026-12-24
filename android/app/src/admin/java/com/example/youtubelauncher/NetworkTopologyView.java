package com.example.youtubelauncher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import java.util.List;
import java.util.Map;

/**
 * Minimal hub-and-spoke connectivity diagram of the private Telegram group.
 * Peer node colors come only from real signed heartbeats received via Telegram;
 * unobserved nodes stay muted. Never fabricates peer state.
 */
final class NetworkTopologyView extends View {

    private static final int COLOR_BG = Color.parseColor("#0A100C");
    private static final int COLOR_BORDER = Color.parseColor("#14251A");
    private static final int COLOR_TEXT = Color.parseColor("#D5E5D8");
    private static final int COLOR_MUTED = Color.parseColor("#718078");
    private static final int COLOR_ACCENT = Color.parseColor("#00FF41");
    private static final int COLOR_DIM = Color.parseColor("#008F11");
    private static final int COLOR_WARN = Color.parseColor("#C9A227");
    private static final int COLOR_ERROR = Color.parseColor("#C44B4B");

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mono = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String deviceId = "";
    private int health = FleetState.STATE_OFFLINE;
    private List<String> peers = java.util.Collections.emptyList();
    private Map<String, Integer> peerStates = java.util.Collections.emptyMap();
    private float pulseAlpha = 1f;
    private ValueAnimator pulse;

    public NetworkTopologyView(Context context) {
        super(context);
        init();
    }

    public NetworkTopologyView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(1));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        fill.setStyle(Paint.Style.FILL);
        label.setTypeface(android.graphics.Typeface.create("sans", android.graphics.Typeface.NORMAL));
        label.setTextSize(dp(11));
        mono.setTypeface(android.graphics.Typeface.MONOSPACE);
        mono.setTextSize(dp(10));
    }

    void update(String id, int state, List<String> peerIds,
                Map<String, Integer> states) {
        this.deviceId = id == null ? "" : id;
        this.health = state;
        this.peers = peerIds == null ? java.util.Collections.emptyList() : peerIds;
        this.peerStates = states == null ? java.util.Collections.emptyMap() : states;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        pulse = ValueAnimator.ofFloat(0.45f, 1f);
        pulse.setDuration(1400);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.addUpdateListener(a -> {
            pulseAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        pulse.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) {
            return;
        }

        int linkColor = linkColor();
        float cx = w / 2f;
        float topY = dp(30);
        float localY = h * 0.48f;
        float peerY = h * 0.80f;

        // Relay -> local node link
        line.setColor(health == FleetState.STATE_ONLINE ? linkColor : COLOR_BORDER);
        canvas.drawLine(cx, topY + dp(18), cx, localY - dp(20), line);

        drawNode(canvas, cx - dp(72), topY - dp(18), cx + dp(72), topY + dp(18),
                "TELEGRAM RELAY", false, COLOR_BORDER, COLOR_MUTED, 0, false);

        String localTitle = deviceId.isEmpty() ? "LOCAL NODE" : truncate(deviceId, 18);
        drawNode(canvas, cx - dp(96), localY - dp(22), cx + dp(96), localY + dp(22),
                localTitle, true, linkColor, COLOR_TEXT, linkColor,
                health == FleetState.STATE_ONLINE);

        // Peer nodes: color comes only from fresh signed Telegram heartbeats.
        int shown = Math.min(peers.size(), 4);
        if (shown > 0) {
            float usable = w - dp(48);
            float step = usable / shown;
            float nodeW = Math.min(dp(88), step - dp(10));
            for (int i = 0; i < shown; i++) {
                String peer = peers.get(i);
                int state = peerStates.containsKey(peer)
                        ? peerStates.get(peer) : FleetState.STATE_UNOBSERVED;
                int color = stateColor(state);
                boolean observed = state != FleetState.STATE_UNOBSERVED
                        && state != FleetState.STATE_OFFLINE;
                float px = dp(24) + step * (i + 0.5f);
                line.setColor(observed ? color : COLOR_BORDER);
                canvas.drawLine(cx, localY + dp(22), px, peerY - dp(16), line);
                int dotColor = state == FleetState.STATE_UNOBSERVED
                        ? Color.argb(115, Color.red(COLOR_MUTED),
                                Color.green(COLOR_MUTED), Color.blue(COLOR_MUTED))
                        : color;
                drawNode(canvas, px - nodeW / 2, peerY - dp(16),
                        px + nodeW / 2, peerY + dp(16),
                        truncate(peer, 12), observed, color,
                        observed ? COLOR_TEXT : COLOR_MUTED, dotColor,
                        state == FleetState.STATE_ONLINE);
            }
        } else {
            mono.setColor(COLOR_MUTED);
            mono.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("NO PEER NODES REGISTERED", cx, peerY + dp(4), mono);
        }
    }

    private void drawNode(Canvas canvas, float left, float top, float right, float bottom,
                          String text, boolean active, int borderColor, int textColor,
                          int dotColor, boolean pulseDot) {
        RectF rect = new RectF(left, top, right, bottom);
        fill.setColor(active ? tint(borderColor) : COLOR_BG);
        canvas.drawRect(rect, fill);
        stroke.setColor(borderColor);
        canvas.drawRect(rect, stroke);

        float cy = (top + bottom) / 2f;
        boolean hasDot = dotColor != 0;
        if (hasDot) {
            fill.setColor(dotColor);
            fill.setAlpha(pulseDot ? (int) (255 * pulseAlpha) : 255);
            canvas.drawCircle(left + dp(8), cy, dp(3f), fill);
            fill.setAlpha(255);
        }
        mono.setColor(textColor);
        mono.setTextAlign(Paint.Align.CENTER);
        float y = cy - (mono.descent() + mono.ascent()) / 2f;
        float tx = hasDot ? (left + right) / 2f + dp(5) : (left + right) / 2f;
        canvas.drawText(text, tx, y, mono);
    }

    /** Dark state-tinted node fill, matching the command center's soft tags. */
    private static int tint(int color) {
        return Color.rgb(
                (int) (10 * 0.88f + Color.red(color) * 0.12f),
                (int) (16 * 0.88f + Color.green(color) * 0.12f),
                (int) (12 * 0.88f + Color.blue(color) * 0.12f));
    }

    private static int stateColor(int state) {
        switch (state) {
            case FleetState.STATE_ONLINE:
                return COLOR_ACCENT;
            case FleetState.STATE_WARNING:
                return COLOR_WARN;
            case FleetState.STATE_ERROR:
                return COLOR_ERROR;
            default:
                return COLOR_MUTED;
        }
    }

    private int linkColor() {
        switch (health) {
            case FleetState.STATE_ONLINE:
                return COLOR_ACCENT;
            case FleetState.STATE_WARNING:
                return COLOR_WARN;
            case FleetState.STATE_ERROR:
                return COLOR_ERROR;
            default:
                return COLOR_MUTED;
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
