package com.mvv.proxy;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Плитка в шторке: включить / выключить VPN. */
public class ProxyTileService extends TileService {

    /** Плитка, которая сейчас на экране (шторка открыта). */
    private static volatile ProxyTileService active;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Вызывается сервисом VPN при каждой смене состояния. */
    static void requestUpdate(Context c) {
        final ProxyTileService t = active;
        if (t != null) {
            // шторка открыта — обновляем плитку сразу
            MAIN.post(new Runnable() {
                @Override public void run() { t.update(); }
            });
        } else {
            // шторка закрыта — система сама вызовет onStartListening при открытии
            try {
                TileService.requestListeningState(c, new ComponentName(c, ProxyTileService.class));
            } catch (Exception ignored) { /* плитка не добавлена */ }
        }
    }

    @Override public void onStartListening() {
        active = this;
        update();
    }

    @Override public void onStopListening() {
        if (active == this) active = null;
    }

    @Override public void onTileRemoved() {
        if (active == this) active = null;
    }

    @Override public void onClick() {
        if (ProxyVpnService.running || ProxyVpnService.starting) {
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_STOP));
            apply(false, "Отключено");          // сразу гасим, не дожидаясь сервиса
        } else if (Servers.selected(this) == null || Servers.migrationPending() || VpnService.prepare(this) != null) {
            openApp();   // нужен сервер или разрешение на VPN — это спрашивается в приложении
        } else {
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_START));
            apply(true, "Подключение…");        // сразу зажигаем; точное состояние придёт от сервиса
        }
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

    private void apply(boolean activeState, String subtitle) {
        Tile t = getQsTile();
        if (t == null) return;
        t.setLabel("Proxya");
        t.setState(activeState ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(subtitle);
        t.updateTile();
    }

    /** Показывает фактическое состояние VPN. */
    private void update() {
        boolean on = ProxyVpnService.running;
        boolean busy = !on && ProxyVpnService.starting;
        apply(on || busy, on ? "Подключено" : busy ? "Подключение…" : "Отключено");
    }
}
