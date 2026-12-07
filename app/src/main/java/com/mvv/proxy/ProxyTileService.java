package com.mvv.proxy;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Плитка в шторке: включить / выключить VPN. */
public class ProxyTileService extends TileService {

    /** Просит систему обновить плитку, когда состояние VPN изменилось. */
    static void requestUpdate(Context c) {
        try {
            TileService.requestListeningState(c, new ComponentName(c, ProxyTileService.class));
        } catch (Exception ignored) { /* плитка не добавлена */ }
    }

    @Override public void onStartListening() {
        update();
    }

    @Override public void onClick() {
        if (ProxyVpnService.running || ProxyVpnService.starting) {
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_STOP));
        } else if (Servers.selected(this) == null || VpnService.prepare(this) != null) {
            openApp();   // нужен сервер или разрешение на VPN — это спрашивается в приложении
            return;
        } else {
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_START));
        }
        update();
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("autostart", true);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(i);
        }
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = ProxyVpnService.running;
        boolean busy = !on && ProxyVpnService.starting;
        t.setLabel("MVV proxy");
        t.setState(on || busy ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            t.setSubtitle(on ? "Подключено" : busy ? "Подключение…" : "Отключено");
        }
        t.updateTile();
    }
}
