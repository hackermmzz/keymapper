package dev.codex.wasdoplus;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class MappingTile extends TileService {
    @Override public void onStartListening() { update(); }

    @Override public void onClick() {
        InputBridge bridge = InputBridge.current();
        Profiles.Profile profile = new Profiles(this).active();
        if (bridge != null && bridge.isMapping()) {
            bridge.stopMapping();
        } else {
            boolean lastLayoutAvailable = profile != null && !profile.packageName.trim().isEmpty();
            if (!lastLayoutAvailable || bridge == null || !bridge.isBackendReady() || !InputBridge.isShizukuRunning() || !InputBridge.hasShizukuPermission()
                    || !Settings.canDrawOverlays(this)) {
                openMain(lastLayoutAvailable);
            } else {
                try {
                    MainActivity.startBridge(bridge, profile);
                } catch (RuntimeException unavailable) {
                    android.util.Log.w("KeyMappingPlus", "Starting mapping from Quick Settings", unavailable);
                    openMain(true);
                }
            }
        }
        update();
    }

    private void openMain(boolean useLastLayout) {
        Intent open = MainActivity.fromTile(this, useLastLayout);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } else startActivityAndCollapse(open);
    }

    private void update() {
        Tile tile = getQsTile();
        if (tile == null) return;
        InputBridge bridge = InputBridge.current();
        tile.setState(bridge != null && bridge.isMapping() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
