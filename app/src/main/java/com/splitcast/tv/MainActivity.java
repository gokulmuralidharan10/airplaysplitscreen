package com.splitcast.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Setup status and settings. */
public final class MainActivity extends Activity {
    private static final long REFRESH_MS = 1000;

    private Settings settings;
    private TextView status;
    private LinearLayout column;
    private final Runnable refresh = this::refreshStatus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = new Settings(this);

        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(96, 48, 96, 48);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF14233B);
        scroll.addView(column);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        column.addView(title);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(15);
        status.setPadding(0, 16, 0, 24);
        column.addView(status);

        addButton(() -> "Position: " + settings.preset().label, service -> {
            settings.setPreset(settings.preset().next());
            service.applyLayout();
        }).requestFocus();
        addButton(() -> "Show a test window", MirrorService::showTestWindow);
        addButton(() -> "Phone sound: " + (settings.phoneSound() ? "on" : "off"), service -> {
            settings.setPhoneSound(!settings.phoneSound());
            service.applySound();
        });
        addButton(() -> "Picture quality: " + (settings.fullHd() ? "1080p" : "720p (try if choppy)"), service -> {
            settings.setFullHd(!settings.fullHd());
            service.restartServer();
        });
        addButton(() -> "Video decoder: " + (settings.softwareDecoder()
                ? "software (safest for your show)" : "hardware (smoother, may stop your show)"),
                service -> settings.setSoftwareDecoder(!settings.softwareDecoder()));
        addButton(() -> "Allow showing over other apps", service -> openOverlaySettings());
    }

    private Button addButton(Supplier<String> label, Consumer<MirrorService> action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label.get());
        button.setOnClickListener((View v) -> {
            MirrorService service = MirrorService.current();
            if (service == null) return; // still starting
            action.accept(service);
            button.setText(label.get());
        });
        column.addView(button);
        return button;
    }

    @Override
    protected void onResume() {
        super.onResume();
        MirrorService.start(this);
        refreshStatus();
    }

    @Override
    protected void onPause() {
        status.removeCallbacks(refresh);
        super.onPause();
    }

    private void refreshStatus() {
        MirrorService service = MirrorService.current();
        boolean running = service != null && service.isServerRunning();
        status.setText((running
                ? "✓ Ready. On your iPhone: Control Center > Screen Mirroring > " + settings.receiverName()
                : "… Starting the AirPlay receiver")
                + (canOverlay()
                ? "\n✓ Allowed to show over other apps"
                : "\n✗ Not allowed to show over other apps yet, so nothing will appear")
                + (remoteKeysEnabled()
                ? "\n✓ While mirroring, hold the Menu (☰) button to move and resize"
                : "\n✗ Remote control shortcut is off (optional, see the setup guide)"));
        status.removeCallbacks(refresh);
        status.postDelayed(refresh, REFRESH_MS);
    }

    private boolean canOverlay() {
        return android.provider.Settings.canDrawOverlays(this);
    }

    private boolean remoteKeysEnabled() {
        String enabled = android.provider.Settings.Secure.getString(getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/");
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "This TV hides that setting. Use the command in the setup guide.",
                    Toast.LENGTH_LONG).show();
        }
    }
}
