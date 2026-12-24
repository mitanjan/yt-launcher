package com.example.youtubelauncher;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs a verified update APK through a PackageInstaller session, the same
 * store-style path used by app stores. Android's own confirmation dialog is
 * still shown — no app can silently install an APK.
 */
final class UpdateInstaller {

    private static final String TAG = "UpdateInstaller";
    static volatile String lastMessage = "";

    private UpdateInstaller() {
    }

    static boolean canInstall(Context context) {
        return context.getPackageManager().canRequestPackageInstalls();
    }

    /** Opens Android's "Install unknown apps" screen for this app. */
    static void requestInstallPermission(Context context) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", context.getPackageName(), null));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    static void install(Context context, File apk, String versionLabel) {
        lastMessage = "Installing " + versionLabel + "...";
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        try {
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int sessionId = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite("update", 0, apk.length())) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    session.fsync(out);
                }

                Intent status = new Intent(context, UpdateStatusActivity.class)
                        .setAction(UpdateStatusActivity.ACTION_STATUS);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) {
                    flags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent pendingIntent =
                        PendingIntent.getActivity(context, sessionId, status, flags);
                session.commit(pendingIntent.getIntentSender());
                Log.i(TAG, "Update session committed: " + sessionId);
                return;
            }
        } catch (Exception e) {
            Log.w(TAG, "Session install unavailable, using legacy install", e);
        }
        legacyInstall(context, apk);
    }

    private static void legacyInstall(Context context, File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(
                    context, context.getPackageName() + ".updateprovider", apk);
            Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "Legacy install failed", e);
            lastMessage = "Install failed: " + (e.getMessage() == null ? "unknown error" : e.getMessage());
        }
    }
}
