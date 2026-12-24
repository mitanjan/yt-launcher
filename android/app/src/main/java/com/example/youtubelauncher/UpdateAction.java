package com.example.youtubelauncher;

import android.content.Context;

/** Shared one-tap update flow for the admin and fleet installations. */
final class UpdateAction {

    interface Host {
        void onUpdateStatus(String status);
        void onUpdateToast(String message);
        String versionLabel();
        void refreshUi();
    }

    private static volatile boolean running;

    private UpdateAction() {
    }

    static boolean isRunning() {
        return running;
    }

    static void requestInstallPermission(Context context) {
        UpdateInstaller.requestInstallPermission(context);
    }

    static void run(Context context, Host host) {
        if (running) {
            return;
        }
        running = true;
        host.onUpdateStatus("Checking for updates...");
        host.refreshUi();
        UpdateChecker.checkAsync(context, result -> {
            if (result.error != null) {
                finish(context, host, "Update check failed: " + result.error, EventStore.ERROR);
                return;
            }
            if (!result.updateAvailable) {
                finish(context, host, "Up to date (" + host.versionLabel() + ")", EventStore.INFO);
                return;
            }
            String latest = (result.latestVersionName == null || result.latestVersionName.isEmpty())
                    ? String.valueOf(result.latestVersionCode)
                    : result.latestVersionName + " (" + result.latestVersionCode + ")";
            host.onUpdateStatus("Downloading " + latest + "...");
            host.refreshUi();
            UpdateChecker.downloadAndVerifyAsync(context, result.apkUrl,
                    result.latestVersionCode, (apk, error) -> {
                        if (error != null) {
                            finish(context, host, "Download failed: " + error, EventStore.ERROR);
                            return;
                        }
                        if (!UpdateInstaller.canInstall(context)) {
                            finish(context, host,
                                    "Allow unknown-app installs, then tap Update", EventStore.WARN);
                            UpdateInstaller.requestInstallPermission(context);
                            return;
                        }
                        host.onUpdateStatus("Installing " + latest + "...");
                        host.refreshUi();
                        UpdateInstaller.install(context, apk, latest);
                        EventStore.record(context, EventStore.SUCCESS, "Update install started",
                                latest);
                        running = false;
                    });
        });
    }

    private static void finish(Context context, Host host, String message, int eventType) {
        running = false;
        host.onUpdateStatus(message);
        EventStore.record(context, eventType, "Update check", message);
        host.onUpdateToast(message);
        host.refreshUi();
    }
}
