package com.example.youtubelauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Local command/provisioning entry point, callable only by this app
 * (non-exported). Remote fleet commands normally arrive through
 * AutoPlayService's Telegram poller; this receiver exists for in-app and
 * device-owner/MDM provisioning flows.
 */
public class PlayCommandReceiver extends BroadcastReceiver {

    private static final String TAG = "PlayCommandReceiver";
    public static final String ACTION_PLAY_COMMAND = "com.mit.ytlauncher.PLAY_COMMAND";
    public static final String ACTION_CONFIGURE = "com.mit.ytlauncher.CONFIGURE";
    public static final String EXTRA_INPUT = "input";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_CONFIGURE.equals(intent.getAction())) {
            // Provisioning for adb/MDM: no UI interaction needed, even when
            // the phone is locked. Still non-exported.
            TelegramConfig.save(context,
                    intent.getStringExtra("token"),
                    intent.getStringExtra("device"),
                    intent.getStringExtra("allowed_users"),
                    intent.getStringExtra("interval"));
            Log.i(TAG, "Telegram config saved for " + TelegramConfig.deviceId(context));
            return;
        }
        if (!ACTION_PLAY_COMMAND.equals(intent.getAction())) {
            return;
        }
        String input = intent.getStringExtra(EXTRA_INPUT);
        AutoPlayService service = AutoPlayService.getInstance();
        if (service != null) {
            service.playCommand(input);
        } else {
            Log.w(TAG, "Accessibility service is not running — command ignored");
        }
    }
}
