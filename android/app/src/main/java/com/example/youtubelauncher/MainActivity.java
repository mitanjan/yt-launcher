package com.example.youtubelauncher;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.card.MaterialCardView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int SUCCESS_BG = 0xFFE7F5EE;
    private static final int SUCCESS_FG = 0xFF1E7A4C;
    private static final int ERROR_BG = 0xFFFBEAEA;
    private static final int ERROR_FG = 0xFFBA1A1A;

    private MaterialCardView statusCard;
    private TextView statusView;
    private TextView updateStatusView;
    private EditText tokenField;
    private EditText deviceField;
    private EditText usersField;
    private EditText intervalField;
    private EditText manualField;
    private Button updateButton;
    private boolean updating;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusCard = findViewById(R.id.status_card);
        statusView = findViewById(R.id.status_text);
        updateStatusView = findViewById(R.id.update_status);
        tokenField = findViewById(R.id.field_token);
        deviceField = findViewById(R.id.field_device);
        usersField = findViewById(R.id.field_users);
        intervalField = findViewById(R.id.field_interval);
        manualField = findViewById(R.id.field_manual);
        updateButton = findViewById(R.id.btn_update);

        tokenField.setText(TelegramConfig.token(this));
        deviceField.setText(TelegramConfig.deviceId(this));
        usersField.setText(TelegramConfig.allowedUsersRaw(this));
        intervalField.setText(String.valueOf(TelegramConfig.pollIntervalSeconds(this)));
        showUpdateStatus("Current version: " + currentVersionLabel());

        findViewById(R.id.btn_accessibility).setOnClickListener(v -> openAccessibilitySettings());
        findViewById(R.id.btn_restricted).setOnClickListener(v -> openAppInfo());
        findViewById(R.id.btn_save).setOnClickListener(v -> saveTelegramSettings());
        findViewById(R.id.btn_test).setOnClickListener(v -> testBotToken());
        findViewById(R.id.btn_play).setOnClickListener(v -> playManually());
        updateButton.setOnClickListener(v -> startUpdate());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        if (!updating && !UpdateInstaller.lastMessage.isEmpty()) {
            showUpdateStatus(UpdateInstaller.lastMessage);
        }
    }

    // ------------------------------------------------------------ actions

    private void openAccessibilitySettings() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        Toast.makeText(this, "Enable \"YouTube Launcher autoplay\"", Toast.LENGTH_LONG).show();
    }

    /** App info is where (⋮) > "Allow restricted settings" unhides the
     *  accessibility toggle on Android 13+. */
    private void openAppInfo() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
        Toast.makeText(this, "Tap (⋮) > \"Allow restricted settings\", then enable the service",
                Toast.LENGTH_LONG).show();
    }

    /**
     * Android 13+ sets the hidden ACCESS_RESTRICTED_SETTINGS app-op to
     * MODE_IGNORED for apps sideloaded from a browser or file manager. The
     * platform constant is hidden, so the op string is used directly.
     */
    private boolean isAccessibilityRestricted() {
        if (Build.VERSION.SDK_INT < 33) {
            return false;
        }
        AppOpsManager appOps = getSystemService(AppOpsManager.class);
        if (appOps == null) {
            return false;
        }
        try {
            int mode = appOps.unsafeCheckOpNoThrow(
                    "android:access_restricted_settings",
                    Process.myUid(), getPackageName());
            return mode == AppOpsManager.MODE_IGNORED;
        } catch (SecurityException e) {
            // Android 15+ blocks this query for ordinary apps; treat as
            // unrestricted and let the Settings UI be the source of truth.
            return false;
        }
    }

    private void saveTelegramSettings() {
        TelegramConfig.save(this,
                text(tokenField), text(deviceField), text(usersField), text(intervalField));
        tokenField.setText(TelegramConfig.token(this));
        deviceField.setText(TelegramConfig.deviceId(this));
        usersField.setText(TelegramConfig.allowedUsersRaw(this));
        intervalField.setText(String.valueOf(TelegramConfig.pollIntervalSeconds(this)));
        refreshStatus();
        Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show();
    }

    private void testBotToken() {
        String token = text(tokenField);
        if (token.isEmpty()) {
            Toast.makeText(this, "Enter this phone's bot token first", Toast.LENGTH_SHORT).show();
            return;
        }
        TelegramClient.testAsync(token, result -> {
            if (result.startsWith("Connected as @")) {
                TelegramConfig.saveBotUsername(this,
                        result.substring("Connected as @".length()));
            }
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
        });
    }

    private void playManually() {
        String input = text(manualField);
        if (input.isEmpty()) {
            Toast.makeText(this, "Enter a link, video id, or search query", Toast.LENGTH_SHORT).show();
            return;
        }
        AutoPlayService service = AutoPlayService.getInstance();
        if (service == null) {
            Toast.makeText(this, "Enable the accessibility service first",
                    Toast.LENGTH_LONG).show();
            return;
        }
        service.playCommand(input);
        Toast.makeText(this, "Playing: " + input, Toast.LENGTH_SHORT).show();
    }

    /** One tap: check, download, verify signature, install. */
    private void startUpdate() {
        if (updating) {
            return;
        }
        updating = true;
        updateButton.setEnabled(false);
        updateButton.setText("Checking...");
        showUpdateStatus("Checking for updates...");
        UpdateChecker.checkAsync(this, result -> {
            if (result.error != null) {
                finishUpdate("Update check failed: " + result.error);
                return;
            }
            if (!result.updateAvailable) {
                finishUpdate("Up to date (" + currentVersionLabel() + ")");
                return;
            }
            String latest = (result.latestVersionName == null || result.latestVersionName.isEmpty())
                    ? String.valueOf(result.latestVersionCode)
                    : result.latestVersionName + " (" + result.latestVersionCode + ")";
            showUpdateStatus("Downloading " + latest + "...");
            updateButton.setText("Downloading...");
            UpdateChecker.downloadAndVerifyAsync(this, result.apkUrl,
                    result.latestVersionCode, (apk, error) -> {
                        if (error != null) {
                            finishUpdate("Download failed: " + error);
                            return;
                        }
                        if (!UpdateInstaller.canInstall(this)) {
                            finishUpdate("Allow unknown-app installs for YT Launcher, then tap Update");
                            UpdateInstaller.requestInstallPermission(this);
                            return;
                        }
                        showUpdateStatus("Installing " + latest + "...");
                        UpdateInstaller.install(this, apk, latest);
                        updating = false;
                        updateButton.setEnabled(true);
                        updateButton.setText("Update");
                    });
        });
    }

    private void finishUpdate(String message) {
        updating = false;
        updateButton.setEnabled(true);
        updateButton.setText("Update");
        showUpdateStatus(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void showUpdateStatus(String message) {
        if (updateStatusView != null) {
            UpdateInstaller.lastMessage = message;
            updateStatusView.setText(message);
        }
    }

    private static String text(EditText field) {
        return field == null ? "" : field.getText().toString().trim();
    }

    private String currentVersionLabel() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            String name = info.versionName == null ? "?" : info.versionName;
            return name + " (" + info.getLongVersionCode() + ")";
        } catch (Exception e) {
            return "?";
        }
    }

    private void refreshStatus() {
        if (statusView == null) {
            return;
        }
        boolean enabled = isServiceEnabled();
        StringBuilder status = new StringBuilder(enabled
                ? "Accessibility: ENABLED"
                : "Accessibility: DISABLED — background playback will be blocked");
        status.append("\nTelegram: ").append(TelegramConfig.configured(this)
                ? "configured (" + TelegramConfig.allowedUsers(this).size() + " allowed user(s))"
                : "not configured");
        status.append("\nDevice id: ").append(TelegramConfig.deviceId(this));
        long polled = AutoPlayService.getLastPollAt();
        status.append("\nLast poll: ").append(polled == 0 ? "never"
                : new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(polled)));
        String error = AutoPlayService.getLastPollError();
        if (error != null) {
            status.append("\nPoll error: ").append(error);
        }
        String command = AutoPlayService.getLastCommand();
        if (command != null) {
            status.append("\nLast command: ").append(command);
        }
        if (isAccessibilityRestricted()) {
            status.append("\nRESTRICTED SETTINGS ACTIVE — use \"Fix hidden toggle\" above.");
        }
        statusView.setText(status);
        statusView.setTextColor(enabled ? SUCCESS_FG : ERROR_FG);
        statusCard.setCardBackgroundColor(enabled ? SUCCESS_BG : ERROR_BG);
    }

    private boolean isServiceEnabled() {
        AccessibilityManager manager = getSystemService(AccessibilityManager.class);
        List<AccessibilityServiceInfo> services =
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        for (AccessibilityServiceInfo info : services) {
            if (getPackageName().equals(info.getResolveInfo().serviceInfo.packageName)) {
                return true;
            }
        }
        return false;
    }
}
