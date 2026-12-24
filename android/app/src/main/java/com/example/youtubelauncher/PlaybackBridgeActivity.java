package com.example.youtubelauncher;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * Invisible, short-lived bridge that lets a Telegram command open the real
 * YouTube app while the fleet phone is locked.
 *
 * Android only allows a background app to start an activity when it has the
 * background-launch (Display over other apps) exemption, and a secure keyguard
 * can only be dismissed by the user. When the keyguard is not secure, this
 * activity wakes and dismisses it, then hands the video straight to YouTube.
 * With a PIN/pattern keyguard, the user's unlock triggers the same handoff.
 *
 * No accessibility service and no overlay window is used, and no playback is
 * claimed until the YouTube app actually receives the intent.
 */
public final class PlaybackBridgeActivity extends Activity {

    static final String EXTRA_VIDEO_ID = "yt_video_id";
    static final String EXTRA_QUERY = "yt_query";
    private static final String TAG = "YTL-Bridge";
    private static final long WAIT_TIMEOUT_MS = 5 * 60 * 1000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BroadcastReceiver userPresent = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                Log.i(TAG, "User present, completing playback handoff");
                handoff();
            }
        }
    };
    private boolean checked;
    private boolean finished;
    private boolean initialLocked;
    private String videoId;
    private String query;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setShowWhenLocked(true);
        setTurnScreenOn(true);

        Intent intent = getIntent();
        videoId = intent == null ? null : intent.getStringExtra(EXTRA_VIDEO_ID);
        query = intent == null ? null : intent.getStringExtra(EXTRA_QUERY);
        if ((videoId == null || videoId.isEmpty()) && (query == null || query.isEmpty())) {
            finishBridge();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (checked || finished) {
            return;
        }
        checked = true;
        registerReceiver(userPresent, new IntentFilter(Intent.ACTION_USER_PRESENT));

        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        final boolean locked = keyguard != null && keyguard.isKeyguardLocked();
        initialLocked = locked;
        if (!locked) {
            handoff();
            return;
        }
        EventStore.record(this, EventStore.INFO, "Awaiting device unlock",
                "Keyguard locked · playback starts on unlock");
        main.postDelayed(this::finishBridge, WAIT_TIMEOUT_MS);
        if (keyguard != null) {
            keyguard.requestDismissKeyguard(this,
                    new KeyguardManager.KeyguardDismissCallback() {
                        @Override
                        public void onDismissSucceeded() {
                            Log.i(TAG, "Keyguard dismiss succeeded");
                            handoff();
                        }

                        @Override
                        public void onDismissCancelled() {
                            Log.i(TAG, "Keyguard dismiss cancelled");
                            finishBridge();
                        }

                        @Override
                        public void onDismissError() {
                            Log.w(TAG, "Keyguard dismiss failed");
                            finishBridge();
                        }
                    });
        }
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(userPresent);
        } catch (IllegalArgumentException ignored) {
            // Receiver was not registered.
        }
        super.onDestroy();
    }

    private void handoff() {
        if (finished) {
            return;
        }
        boolean launched;
        if (videoId != null && !videoId.isEmpty()) {
            launched = ControlService.launch(this, videoId);
            if (launched) {
                ControlService.recordPlaybackLaunched(this, videoId, initialLocked);
            } else {
                ControlService.recordPlaybackFailed(this, videoId);
            }
        } else {
            launched = ControlService.openSearch(this, query);
            if (launched) {
                EventStore.record(this, EventStore.WARN, "Search results opened",
                        "Could not resolve a video id for \"" + query + "\""
                                + (initialLocked ? " (after unlock)" : ""));
            } else {
                EventStore.record(this, EventStore.ERROR, "Search failed",
                        "YouTube app not installed");
            }
        }
        finishBridge();
    }

    private void finishBridge() {
        if (finished) {
            return;
        }
        finished = true;
        main.removeCallbacksAndMessages(null);
        finish();
    }
}
