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

/**
 * Minimal hub-and-spoke connectivity diagram. Shows the one real control
 * channel (this phone's bot <-> Telegram) and locally registered peer ids as
 * passive external nodes. Never fabricates peer online/battery data.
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

    void update(String id, int state, List<String> peerIds) {
        this.deviceId = id == null ? "" : id;
        this.health = state;
        this.peers = peerIds == null ? java.util.Collections.emptyList() : peerIds;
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
                "TELEGRAM RELAY", false, COLOR_BORDER, COLOR_MUTED);

        String localTitle = deviceId.isEmpty() ? "LOCAL NODE" : truncate(deviceId, 18);
        drawNode(canvas, cx - dp(96), localY - dp(22), cx + dp(96), localY + dp(22),
                localTitle, true, linkColor, COLOR_TEXT);

        // Status dot inside local node
        fill.setColor(linkColor);
        fill.setAlpha(health == FleetState.STATE_ONLINE ? (int) (255 * pulseAlpha) : 255);
        canvas.drawCircle(cx - dp(80), localY, dp(3.5f), fill);
        fill.setAlpha(255);

        // Passive peer nodes (external bots, not directly observable)
        int shown = Math.min(peers.size(), 4);
        if (shown > 0) {
            float usable = w - dp(48);
            float step = usable / shown;
            float nodeW = Math.min(dp(88), step - dp(10));
            for (int i = 0; i < shown; i++) {
                float px = dp(24) + step * (i + 0.5f);
                line.setColor(COLOR_BORDER);
                canvas.drawLine(cx, localY + dp(22), px, peerY - dp(16), line);
                drawNode(canvas, px - nodeW / 2, peerY - dp(16),
                        px + nodeW / 2, peerY + dp(16),
                        truncate(peers.get(i), 12), false, COLOR_BORDER, COLOR_MUTED);
            }
        } else {
            mono.setColor(COLOR_MUTED);
            mono.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("NO PEER NODES REGISTERED", cx, peerY + dp(4), mono);
        }
    }

    private void drawNode(Canvas canvas, float left, float top, float right, float bottom,
                          String text, boolean active, int borderColor, int textColor) {
        RectF rect = new RectF(left, top, right, bottom);
        fill.setColor(active ? Color.parseColor("#0B2413") : COLOR_BG);
        canvas.drawRect(rect, fill);
        stroke.setColor(borderColor);
        canvas.drawRect(rect, stroke);

        mono.setColor(textColor);
        mono.setTextAlign(Paint.Align.CENTER);
        float y = (top + bottom) / 2f - (mono.descent() + mono.ascent()) / 2f;
        float tx = active ? (left + right) / 2f + dp(6) : (left + right) / 2f;
        canvas.drawText(text, tx, y, mono);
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
