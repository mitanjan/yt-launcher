package com.example.youtubelauncher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Transparent receiver for PackageInstaller session status. When the system
 * asks for confirmation, this activity launches that dialog so the user can
 * approve the update (Android always requires that final tap).
 */
public class UpdateStatusActivity extends Activity {

    static final String ACTION_STATUS = "com.mit.ytlauncher.UPDATE_INSTALL_STATUS";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        int status = intent.getIntExtra(
                PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                try {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(confirm);
                    UpdateInstaller.lastMessage = "Confirm the system dialog to finish updating";
                } catch (Exception e) {
                    UpdateInstaller.lastMessage = "Could not open the install confirmation";
                    Toast.makeText(this, UpdateInstaller.lastMessage, Toast.LENGTH_LONG).show();
                }
            } else {
                UpdateInstaller.lastMessage = "Install confirmation was not provided";
                Toast.makeText(this, UpdateInstaller.lastMessage, Toast.LENGTH_LONG).show();
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            UpdateInstaller.lastMessage = "Update installed";
            Toast.makeText(this, "Update installed", Toast.LENGTH_LONG).show();
        } else {
            String message = "Update failed (status " + status + ")";
            String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (detail != null && !detail.isEmpty()) {
                message += ": " + detail;
            }
            UpdateInstaller.lastMessage = message;
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
