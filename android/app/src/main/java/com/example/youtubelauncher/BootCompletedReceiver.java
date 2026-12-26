package com.example.youtubelauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Resumes the Telegram control poller after a reboot when Android allows it. */
public class BootCompletedReceiver extends BroadcastReceiver {

    private static final String TAG = "BootCompletedReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null
                || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        if (!ControlService.canStartFromBoot()) {
            Log.i(TAG, "Boot completed — deferring control service until app opens");
            EventStore.record(context, EventStore.WARN, "Control service deferred",
                    "Android blocked boot-start; open the app once after reboot");
            return;
        }
        Log.i(TAG, "Boot completed — starting control service");
        ControlService.start(context);
    }
}
