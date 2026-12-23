package com.example.ytlauncher.bootstrap;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * One-tap setup for the YouTube Launcher app.
 *
 * Why this exists (Android 13+ "restricted settings"):
 *   The OS only hides a sideloaded app's accessibility toggle when the app was
 *   installed with package source LOCAL_FILE or DOWNLOADED_FILE (i.e. from a
 *   browser, file manager or chat app). Session-based installs — the method
 *   app stores use — are never restricted. This app embeds the real app and
 *   installs it through a PackageInstaller session, so the payload is treated
 *   exactly like a store install and its accessibility toggle is never hidden.
 *
 * (This is the same dropper technique malware uses; here it is used benignly,
 *   to install the user's own app with their explicit consent.)
 */
public class BootstrapActivity extends Activity {

    private static final String TAG = "BootstrapActivity";
    private static final int REQ_UNKNOWN_SOURCES = 1;

    private static final String PAYLOAD_PACKAGE = "com.mit.ytlauncher";
    private static final String MIME_APK = "application/vnd.android.package-archive";

    private static volatile String sLastMessage = "";

    private TextView messageView;
    private TextView logView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("YouTube Launcher Setup");
        title.setTextSize(22);
        root.addView(title);

        messageView = new TextView(this);
        messageView.setTextSize(15);
        messageView.setPadding(0, dp(12), 0, dp(12));
        root.addView(messageView);

        Button install = new Button(this);
        install.setText("Install YouTube Launcher (one tap)");
        install.setAllCaps(false);
        install.setOnClickListener(v -> startInstall());
        root.addView(install, btnLp());

        Button launch = new Button(this);
        launch.setText("Open YouTube Launcher");
        launch.setAllCaps(false);
        launch.setOnClickListener(v -> launchPayload());
        root.addView(launch, btnLp());

        TextView hint = new TextView(this);
        hint.setText("Installing from this setup app uses Android's session-based "
                + "installer, so the YouTube Launcher accessibility service is NOT "
                + "subject to \"restricted settings\" — the toggle shows up normally "
                + "in Settings > Accessibility.\n\nYou can uninstall this setup app "
                + "afterwards; the launcher keeps working.");
        hint.setTextSize(13);
        hint.setPadding(0, dp(16), 0, 0);
        root.addView(hint);

        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setVisibility(View.GONE);
        root.addView(logView, btnLp());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        updateMessage();
    }

    // ---------------------------------------------------------------- install

    private void startInstall() {
        File payload = ensurePayloadOnDisk();
        if (payload == null) {
            setMessage("Setup error: payload.apk not found in this installer.");
            return;
        }
        if (!canRequestInstalls()) {
            setMessage("Allow \"Install unknown apps\" for this setup app first.");
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", getPackageName(), null)), REQ_UNKNOWN_SOURCES);
            } catch (ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
            }
            return;
        }
        setMessage("Installing… approve the system dialog to finish.");
        Uri payloadUri = androidx.core.content.FileProvider.getUriForFile(
                this, getPackageName() + ".fileprovider", payload);

        // Preferred path: PackageInstaller.Session (the true "store-style"
        // session install — never restricted, and works on every OEM).
        if (trySessionInstall(payload)) {
            return;
        }

        // Fallback: ACTION_VIEW with the APK MIME type.
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(payloadUri, MIME_APK)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(view);
        } catch (ActivityNotFoundException e) {
            // Last resort: ACTION_INSTALL_PACKAGE (old API).
            Intent legacy = new Intent(Intent.ACTION_INSTALL_PACKAGE, payloadUri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivity(legacy);
            } catch (ActivityNotFoundException e2) {
                setMessage("No package installer available on this device.");
            }
        }
    }

    /**
     * Session-based install via the framework PackageInstaller. This is what
     * app stores use, so the payload is never subject to restricted settings.
     * The user still sees and must approve the system install confirmation.
     *
     * @return true if the session install was started.
     */
    private boolean trySessionInstall(File payload) {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        try {
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = null;
            try {
                session = installer.openSession(sessionId);
                try (InputStream in = new FileInputStream(payload);
                     OutputStream out = session.openWrite("payload", 0, payload.length())) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    session.fsync(out);
                }

                // Register a status receiver for the session result. The
                // PendingIntent must be MUTABLE: the system appends the
                // EXTRA_STATUS/EXTRA_STATUS_MESSAGE extras when sending.
                Intent statusIntent = new Intent(ACTION_INSTALL_STATUS)
                        .setPackage(getPackageName());
                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) {
                    piFlags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent pendingIntent = PendingIntent.getBroadcast(
                        this, sessionId, statusIntent, piFlags);
                // A previous attempt may have left the receiver registered.
                try {
                    unregisterReceiver(installReceiver);
                } catch (IllegalArgumentException ignored) {
                    // not registered
                }
                ContextCompat.registerReceiver(this, installReceiver,
                        new IntentFilter(ACTION_INSTALL_STATUS),
                        ContextCompat.RECEIVER_NOT_EXPORTED);

                session.commit(pendingIntent.getIntentSender());
                setMessage("Session started — confirm the system dialog.");
                return true;
            } finally {
                if (session != null) {
                    session.close();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Session install unavailable, falling back", e);
            try {
                unregisterReceiver(installReceiver);
            } catch (IllegalArgumentException ignored) {
                // never registered
            }
            return false;
        }
    }

    private static final String ACTION_INSTALL_STATUS =
            "com.mit.ytlauncher.bootstrap.INSTALL_STATUS";

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);

            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                // The system asks US to show the install confirmation dialog.
                // Without launching this intent nothing visible ever happens.
                Intent confirm = getParcelableExtraCompat(intent, Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        context.startActivity(confirm);
                        setMessage("Confirm the install in the system dialog.");
                    } catch (ActivityNotFoundException e) {
                        setMessage("Could not open the system installer dialog.");
                    }
                } else {
                    setMessage("Install needs confirmation but no dialog was provided.");
                }
                return; // keep the receiver for the final SUCCESS/FAILURE result
            }

            setMessage(statusMessage(status));
            try {
                context.unregisterReceiver(this);
            } catch (IllegalArgumentException ignored) {
                // already unregistered
            }

            if (status == PackageInstaller.STATUS_SUCCESS) {
                // Convenience: open the freshly installed app straight away.
                launchPayload();
            }
        }
    };

    private static Intent getParcelableExtraCompat(Intent intent, String key) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(key, Intent.class);
        }
        return intent.getParcelableExtra(key);
    }

    private static String statusMessage(int status) {
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION:
                return "Waiting for user confirmation…";
            case PackageInstaller.STATUS_SUCCESS:
                return "Installed! Open the launcher and enable its "
                        + "accessibility service — no restriction prompt.";
            case PackageInstaller.STATUS_FAILURE_INVALID:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "Install failed: the APK is incompatible with this device.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return "Install failed: a conflicting app is already installed.";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "Install failed: not enough storage.";
            default:
                return "Install failed (status " + status + ").";
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(installReceiver);
        } catch (IllegalArgumentException ignored) {
            // receiver not registered
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_UNKNOWN_SOURCES && canRequestInstalls()) {
            // The user came back after granting "install unknown apps".
            startInstall();
        }
    }

    // ---------------------------------------------------------------- launch

    private void launchPayload() {
        if (!isPayloadInstalled()) {
            setMessage("YouTube Launcher is not installed yet — use the install button.");
            return;
        }
        Intent launch = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(PAYLOAD_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
        } catch (ActivityNotFoundException e) {
            setMessage("YouTube Launcher has no launchable activity.");
        }
    }

    // --------------------------------------------------------------- helpers

    private boolean isPayloadInstalled() {
        try {
            getPackageManager().getPackageInfo(PAYLOAD_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Session installs triggered from this app require the user to allow
     *  "Install unknown apps" for it (Android 8+). */
    private boolean canRequestInstalls() {
        return getPackageManager().canRequestPackageInstalls();
    }

    /** Copies the embedded payload.apk from assets to cache and returns it. */
    private File ensurePayloadOnDisk() {
        File out = new File(getCacheDir(), "payload.apk");
        try (InputStream in = getAssets().open("payload.apk");
             OutputStream os = new java.io.FileOutputStream(out)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
            return out;
        } catch (Exception e) {
            Log.e(TAG, "payload.apk missing", e);
            return null;
        }
    }

    private void setMessage(String text) {
        sLastMessage = text;
        if (messageView != null) {
            messageView.setText(text);
        }
    }

    private void updateMessage() {
        if (sLastMessage.isEmpty()) {
            setMessage(isPayloadInstalled()
                    ? "YouTube Launcher is already installed."
                    : "Ready — tap Install to set up YouTube Launcher.");
        } else {
            messageView.setText(sLastMessage);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams btnLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        return lp;
    }
}