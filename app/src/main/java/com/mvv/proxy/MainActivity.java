package com.mvv.proxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private static final int REQ_VPN = 1;
    private static final int REQ_AWG_IMPORT = 2;
    private boolean pendingAwgStart;
    private static final String[] SCHEMES = {"socks5", "socks4", "http", "https"};
    private static final String[] SCHEME_TITLES = {"SOCKS5", "SOCKS4", "HTTP", "HTTPS"};
    private static final String[] MODES = {"selected", "all", "except"};
    private static final String[] MODE_TITLES = {
            "Только сайты из списка", "Всё через прокси", "Всё, кроме сайтов из списка"};
    private static final String[] APP_MODE_TITLES = {"Все приложения", "Только выбранные"};

    private PowerButton power;
    private TextView status, subStatus, gear, logLink, logView, serversHint, sitesEmpty;
    private LinearLayout settingsCard, logCard, serverList;
    private FlowLayout chips;
    private EditText siteInput;
    private Switch bypassLocal, blockOnFail;
    private final TextView[] modeRows = new TextView[3];
    private final TextView[] appModeRows = new TextView[2];
    private TextView appsSummary;
    private Switch secureSwitch;
    private boolean appsOnly;

    // пинг серверов
    private final Map<String, TextView> pingViews = new HashMap<>();
    private final Map<String, Integer> pings = new ConcurrentHashMap<>();
    private final ExecutorService pingPool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "mvv-ping");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean pingBusy;
    private final Runnable pingTick = new Runnable() {
        @Override public void run() {
            runPings();
            handler.postDelayed(this, 5000);
        }
    };

    private final List<String> siteList = new ArrayList<>();
    private int modeIndex;
    private boolean loading;

    private boolean settingsOpen, logOpen;
    private boolean pending, sawStarting;
    private long pendingSince;
    private String lastSig = "";
    private final Set<String> lookupTried = new HashSet<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 400);
        }
    };

    private int dp(int v) { return Ui.dp(this, v); }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(14);
        return lp;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.shape(this, Ui.CARD, 18, Ui.LINE, 1));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        return c;
    }

    private Switch toggleRow(String text) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextSize(14);
        s.setTextColor(Ui.TEXT);
        s.setPadding(0, dp(10), 0, dp(10));
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{Ui.GREEN, 0xFF8A93B8}));
        s.setTrackTintList(new ColorStateList(states, new int[]{0x6622E3A5, 0x55000000}));
        return s;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Ui.BG_TOP);
        getWindow().setNavigationBarColor(Ui.BG_BOTTOM);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(20), dp(18), dp(28));

        /* шапка */
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(Ui.text(this, "MVV proxy", 22, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        gear = Ui.text(this, "⚙", 26, Ui.MUTED, false);
        gear.setPadding(dp(12), dp(4), dp(4), dp(4));
        gear.setOnClickListener(v -> setSettingsOpen(!settingsOpen));
        header.addView(gear);
        root.addView(header, matchWrap());

        /* кнопка */
        power = new PowerButton(this);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(280), dp(280));
        pl.gravity = Gravity.CENTER_HORIZONTAL;
        pl.topMargin = dp(10);
        power.setOnClickListener(v -> onToggle());
        root.addView(power, pl);

        status = Ui.text(this, "", 24, Ui.TEXT, true);
        status.setGravity(Gravity.CENTER);
        root.addView(status, matchWrap());

        subStatus = Ui.text(this, "", 13, Ui.MUTED, false);
        subStatus.setGravity(Gravity.CENTER);
        subStatus.setPadding(0, dp(4), 0, dp(4));
        root.addView(subStatus, matchWrap());

        /* серверы */
        LinearLayout.LayoutParams sl = matchWrap();
        sl.topMargin = dp(10);
        root.addView(Ui.label(this, "СЕРВЕРЫ"), sl);

        serverList = new LinearLayout(this);
        serverList.setOrientation(LinearLayout.VERTICAL);
        root.addView(serverList, matchWrap());

        Button addServer = Ui.ghost(this, "＋  Добавить сервер", Ui.GREEN);
        LinearLayout.LayoutParams asl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        asl.topMargin = dp(2);
        addServer.setOnClickListener(v -> showServerDialog(null));
        root.addView(addServer, asl);

        Button importAwg = Ui.ghost(this, "Импортировать AmneziaWG 3.1", Ui.AMBER);
        LinearLayout.LayoutParams awgImportParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        awgImportParams.topMargin = dp(8);
        importAwg.setOnClickListener(v -> chooseAwgConfig());
        root.addView(importAwg, awgImportParams);

        Button setupVps = Ui.ghost(this, "Настроить VPS · AmneziaWG 3.1", Ui.AMBER);
        LinearLayout.LayoutParams setupVpsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        setupVpsParams.topMargin = dp(8);
        setupVps.setOnClickListener(v -> showVpsSetupDialog());
        root.addView(setupVps, setupVpsParams);

        /* настройки (скрыты) */
        settingsCard = card();
        settingsCard.setVisibility(View.GONE);

        settingsCard.addView(Ui.label(this, "ЧТО ПУСКАТЬ ЧЕРЕЗ ПРОКСИ"));
        settingsCard.addView(Ui.text(this,
                "Правила сайтов относятся к proxy-режиму. Для AmneziaWG сейчас доступны полный туннель или выбранные приложения; маршрутизация по доменам будет добавлена отдельно.",
                12, Ui.HINT, false));
        for (int i = 0; i < MODES.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, "", 14, Ui.MUTED, false);
            t.setPadding(dp(14), dp(12), dp(14), dp(12));
            t.setOnClickListener(v -> {
                modeIndex = idx;
                styleModes();
                saveSettings();
            });
            modeRows[i] = t;
            LinearLayout.LayoutParams ml = matchWrap();
            ml.bottomMargin = dp(8);
            settingsCard.addView(t, ml);
        }

        settingsCard.addView(Ui.label(this, "САЙТЫ"));
        LinearLayout siteRow = new LinearLayout(this);
        siteRow.setOrientation(LinearLayout.HORIZONTAL);
        siteRow.setGravity(Gravity.CENTER_VERTICAL);
        siteInput = Ui.field(this, "youtube.com", Ui.urlInput());
        siteInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        siteInput.setOnEditorActionListener((TextView v, int actionId, KeyEvent e) -> {
            addSite();
            return true;
        });
        siteRow.addView(siteInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addSiteBtn = Ui.primary(this, "+", 20);
        addSiteBtn.setPadding(0, 0, 0, 0);
        addSiteBtn.setOnClickListener(v -> addSite());
        LinearLayout.LayoutParams abl = new LinearLayout.LayoutParams(dp(48), dp(46));
        abl.leftMargin = dp(10);
        siteRow.addView(addSiteBtn, abl);
        settingsCard.addView(siteRow, matchWrap());

        chips = new FlowLayout(this, dp(8), dp(8));
        chips.setPadding(0, dp(12), 0, 0);
        settingsCard.addView(chips, matchWrap());
        sitesEmpty = Ui.text(this, "Список пуст — добавьте сайты выше", 12, Ui.HINT, false);
        sitesEmpty.setPadding(0, dp(10), 0, 0);
        settingsCard.addView(sitesEmpty);

        settingsCard.addView(Ui.label(this, "ПРИЛОЖЕНИЯ"));
        for (int i = 0; i < APP_MODE_TITLES.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, "", 14, Ui.MUTED, false);
            t.setPadding(dp(14), dp(12), dp(14), dp(12));
            t.setOnClickListener(v -> {
                setAppsOnly(idx == 1);
                if (idx == 1 && Prefs.apps(this).isEmpty()) pickApps();
            });
            appModeRows[i] = t;
            LinearLayout.LayoutParams aml = matchWrap();
            aml.bottomMargin = dp(8);
            settingsCard.addView(t, aml);
        }
        Button pickAppsBtn = Ui.ghost(this, "Выбрать приложения", Ui.GREEN);
        pickAppsBtn.setOnClickListener(v -> pickApps());
        settingsCard.addView(pickAppsBtn,
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        appsSummary = Ui.text(this, "", 12, Ui.HINT, false);
        appsSummary.setPadding(0, dp(8), 0, 0);
        settingsCard.addView(appsSummary);

        settingsCard.addView(Ui.label(this, "ТИП ПОДКЛЮЧЕНИЯ"));
        Switch awgMode = toggleRow("Использовать AmneziaWG 3.1 вместо proxy");
        awgMode.setChecked(Prefs.sp(this).getBoolean("useAwg", false));
        awgMode.setOnCheckedChangeListener((button, checked) -> {
            Prefs.sp(this).edit().putBoolean("useAwg", checked).apply();
            if (checked && Prefs.sp(this).getString("awgConfig", "").isEmpty()) {
                Toast.makeText(this, "Сначала импортируйте профиль AmneziaWG", Toast.LENGTH_LONG).show();
                awgMode.setChecked(false);
            }
        });
        settingsCard.addView(awgMode);

        settingsCard.addView(Ui.label(this, "ПАРАМЕТРЫ"));
        bypassLocal = toggleRow("Локальные адреса — напрямую");
        settingsCard.addView(bypassLocal);
        blockOnFail = toggleRow("Блокировать, если прокси недоступен");
        settingsCard.addView(blockOnFail);
        secureSwitch = toggleRow("Скрывать окно приложения от скриншотов и превью");
        settingsCard.addView(secureSwitch);

        TextView killHint = Ui.text(this,
                "Защита от утечек при сбоях: в системных настройках VPN откройте ⚙ рядом с MVV proxy и включите "
                + "«Постоянная VPN» и «Блокировать соединения без VPN».", 12, Ui.HINT, false);
        killHint.setPadding(0, dp(10), 0, dp(6));
        settingsCard.addView(killHint);
        Button vpnSettings = Ui.ghost(this, "Открыть настройки VPN", Ui.AMBER);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        vpnSettings.setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_VPN_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "Откройте: Настройки → Сеть → VPN", Toast.LENGTH_LONG).show();
            }
        });
        settingsCard.addView(vpnSettings, vl);

        Button tile = Ui.ghost(this, "Добавить плитку в шторку", Ui.GREEN);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        tl.topMargin = dp(14);
        tile.setOnClickListener(v -> addTile());
        settingsCard.addView(tile, tl);

        root.addView(settingsCard, cardParams());

        /* журнал (скрыт) */
        logLink = Ui.text(this, "Показать журнал", 13, Ui.MUTED, false);
        logLink.setGravity(Gravity.CENTER);
        logLink.setPadding(0, dp(18), 0, dp(6));
        logLink.setOnClickListener(v -> {
            logOpen = !logOpen;
            logLink.setText(logOpen ? "Скрыть журнал" : "Показать журнал");
            showHide(logCard, logOpen);
        });
        root.addView(logLink, matchWrap());

        logCard = card();
        logCard.setVisibility(View.GONE);
        logView = Ui.text(this, "", 11, 0xFFC9CEE8, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logCard.addView(logView);
        root.addView(logCard, matchWrap());

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Ui.BG_TOP, Ui.BG_BOTTOM}));
        sv.addView(root);
        setContentView(sv);

        load();
        bypassLocal.setOnCheckedChangeListener((b, c) -> saveSettings());
        blockOnFail.setOnCheckedChangeListener((b, c) -> saveSettings());
        secureSwitch.setOnCheckedChangeListener((b, c) -> {
            Prefs.sp(this).edit().putBoolean("secure", c).apply();
            applySecure(c);
        });

        if (savedInstanceState == null) {
            handler.post(() -> {
                if (getIntent().getBooleanExtra("autostart", false)) {
                    getIntent().removeExtra("autostart");
                    startIfIdle();
                } else if (Servers.selected(MainActivity.this) == null) {
                    showServerDialog(null);   // первый запуск: сразу предлагаем добавить сервер
                }
            });
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("autostart", false)) {
            intent.removeExtra("autostart");
            startIfIdle();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(tick);
        handler.post(pingTick);   // пока приложение открыто — пинг каждые 5 секунд
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        handler.removeCallbacks(pingTick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        pingPool.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onStop() {
        // приложение свернули — прячем настройки и журнал
        if (settingsOpen) {
            settingsOpen = false;
            settingsCard.animate().cancel();
            settingsCard.setAlpha(1f);
            settingsCard.setVisibility(View.GONE);
            gear.animate().cancel();
            gear.setRotation(0f);
        }
        if (logOpen) {
            logOpen = false;
            logCard.animate().cancel();
            logCard.setAlpha(1f);
            logCard.setVisibility(View.GONE);
            logLink.setText("Показать журнал");
        }
        super.onStop();
    }

    private void showHide(final View v, boolean show) {
        if (show) {
            v.setAlpha(0f);
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setDuration(220).start();
        } else {
            v.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                if (v == settingsCard ? !settingsOpen : !logOpen) v.setVisibility(View.GONE);
            }).start();
        }
    }

    private void setSettingsOpen(boolean open) {
        settingsOpen = open;
        gear.animate().rotation(open ? 90f : 0f).setDuration(250).start();
        showHide(settingsCard, open);
    }

    /* ───────── серверы ───────── */

    private String serverName(Servers.Server s, int index) {
        if (!s.country.isEmpty()) return GeoIp.countryName(s.country);
        return "Сервер " + (index + 1);
    }

    private String serverTitle(Servers.Server s, int index) {
        String flag = s.country.isEmpty() ? "🌐" : GeoIp.flag(s.country);
        return flag + "  " + serverName(s, index);
    }

    private View serverItem(final Servers.Server s, int index, final boolean selected) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(6), dp(12));
        row.setBackground(Ui.ripple(this,
                Ui.shape(this, Ui.CARD, 16, selected ? Ui.GREEN : Ui.LINE, selected ? 2 : 1), 16));
        row.setClickable(true);
        row.setOnClickListener(v -> {
            Servers.select(this, s.id);
            if (ProxyVpnService.running) {
                Toast.makeText(this, "Сервер сменится после перезапуска VPN", Toast.LENGTH_SHORT).show();
            }
            lastSig = "";
            refresh();
        });

        TextView flag = Ui.text(this, s.country.isEmpty() ? "🌐" : GeoIp.flag(s.country), 26, Ui.TEXT, false);
        flag.setGravity(Gravity.CENTER);
        row.addView(flag, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(this, serverName(s, index), 16, Ui.TEXT, true));
        col.addView(Ui.text(this, s.scheme.toUpperCase(Locale.ROOT)
                + (selected ? " · выбран" : ""), 12, selected ? Ui.GREEN : Ui.MUTED, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView ping = Ui.text(this, "…", 12, Ui.MUTED, true);
        ping.setGravity(Gravity.CENTER);
        pingViews.put(s.id, ping);
        row.addView(ping, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView edit = Ui.text(this, "✎", 20, Ui.MUTED, false);
        edit.setGravity(Gravity.CENTER);
        edit.setOnClickListener(v -> showServerDialog(s));
        row.addView(edit, new LinearLayout.LayoutParams(dp(48), dp(44)));
        return row;
    }

    private void rebuildServers(List<Servers.Server> list, Servers.Server sel) {
        StringBuilder sb = new StringBuilder(sel == null ? "-" : sel.id);
        for (Servers.Server s : list) sb.append('|').append(s.id).append(s.country).append(s.scheme).append(s.port);
        String sig = sb.toString();
        if (sig.equals(lastSig)) return;
        lastSig = sig;
        pingViews.clear();
        serverList.removeAllViews();
        if (list.isEmpty()) {
            TextView h = Ui.text(this, "Серверов пока нет", 13, Ui.HINT, false);
            h.setPadding(0, dp(4), 0, dp(10));
            serverList.addView(h);
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            Servers.Server s = list.get(i);
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            serverList.addView(serverItem(s, i, sel != null && s.id.equals(sel.id)), lp);
        }
        updatePingViews();
    }

    private void showServerDialog(final Servers.Server existing) {
        final boolean isNew = existing == null;
        final Servers.Server s = isNew ? new Servers.Server() : existing;
        final Dialog[] dref = new Dialog[1];

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.addView(Ui.text(this, isNew ? "Новый сервер" : "Сервер", 20, Ui.TEXT, true));

        box.addView(Ui.label(this, "ТИП ПРОКСИ"));
        final int[] sch = {0};
        for (int i = 0; i < SCHEMES.length; i++) if (SCHEMES[i].equals(s.scheme)) sch[0] = i;
        final TextView[] sc = new TextView[SCHEMES.length];
        final Runnable restyle = () -> {
            for (int i = 0; i < sc.length; i++) {
                boolean on = i == sch[0];
                sc[i].setBackground(Ui.shape(this, on ? Ui.GREEN : Ui.FIELD, 12, Ui.LINE, on ? 0 : 1));
                sc[i].setTextColor(on ? Ui.BG_TOP : Ui.MUTED);
            }
        };
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < SCHEMES.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, SCHEME_TITLES[i], 12, Ui.MUTED, true);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(v -> { sch[0] = idx; restyle.run(); });
            sc[i] = t;
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(40), 1f);
            if (i > 0) cl.leftMargin = dp(6);
            chipRow.addView(t, cl);
        }
        restyle.run();
        box.addView(chipRow, matchWrap());

        box.addView(Ui.label(this, "АДРЕС СЕРВЕРА"));
        final EditText h = Ui.field(this, "example.com или 1.2.3.4", Ui.urlInput());
        h.setText(s.host);
        box.addView(h);

        box.addView(Ui.label(this, "ПОРТ"));
        final EditText p = Ui.field(this, "1080", InputType.TYPE_CLASS_NUMBER);
        p.setText(String.valueOf(s.port));
        box.addView(p);

        box.addView(Ui.label(this, "ЛОГИН (НЕОБЯЗАТЕЛЬНО)"));
        final EditText u = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        u.setText(s.user);
        box.addView(u);

        box.addView(Ui.label(this, "ПАРОЛЬ (НЕОБЯЗАТЕЛЬНО)"));
        final EditText pw = Ui.password(this, "");
        pw.setText(s.pass);
        box.addView(pw);

        final TextView err = Ui.text(this, "", 12, Ui.RED, false);
        err.setPadding(0, dp(10), 0, 0);
        err.setVisibility(View.GONE);
        box.addView(err);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        if (!isNew) {
            final Button del = Ui.ghost(this, "Удалить", Ui.RED);
            final boolean[] armed = {false};
            del.setOnClickListener(v -> {
                if (!armed[0]) {
                    armed[0] = true;
                    del.setText("Точно удалить?");
                } else {
                    Servers.delete(this, s.id);
                    dref[0].dismiss();
                    lastSig = "";
                    refresh();
                    Toast.makeText(this, "Сервер удалён", Toast.LENGTH_SHORT).show();
                }
            });
            btns.addView(del, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
        btns.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        Button cancel = Ui.ghost(this, "Отмена", Ui.MUTED);
        cancel.setOnClickListener(v -> dref[0].dismiss());
        LinearLayout.LayoutParams cnl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        cnl.rightMargin = dp(8);
        btns.addView(cancel, cnl);
        Button save = Ui.primary(this, "Сохранить", 15);
        save.setOnClickListener(v -> {
            String hv = h.getText().toString().trim();
            if (hv.isEmpty()) {
                err.setText("Укажите адрес сервера");
                err.setVisibility(View.VISIBLE);
                return;
            }
            int pt;
            try { pt = Integer.parseInt(p.getText().toString().trim()); } catch (NumberFormatException e) { pt = -1; }
            if (pt < 1 || pt > 65535) {
                err.setText("Порт должен быть от 1 до 65535");
                err.setVisibility(View.VISIBLE);
                return;
            }
            boolean addrChanged = isNew || !hv.equals(s.host);
            s.scheme = SCHEMES[sch[0]];
            s.host = hv;
            s.port = pt;
            s.user = u.getText().toString();
            s.pass = pw.getText().toString();
            if (addrChanged) s.country = "";
            if (!Servers.upsert(this, s, isNew)) {
                err.setText("Не удалось надёжно сохранить пароль на этом устройстве — сервер не сохранён");
                err.setVisibility(View.VISIBLE);
                return;
            }
            if (addrChanged) lookupTried.remove(s.id);
            dref[0].dismiss();
            lastSig = "";
            refresh();
            if (ProxyVpnService.running) {
                Toast.makeText(this, "Изменения применятся после перезапуска VPN", Toast.LENGTH_SHORT).show();
            }
        });
        btns.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        LinearLayout.LayoutParams bl = matchWrap();
        bl.topMargin = dp(18);
        box.addView(btns, bl);

        dref[0] = Ui.dialog(this, box);
        dref[0].show();
    }

    private void runPings() {
        if (pingBusy) return;
        final List<Servers.Server> list = Servers.list(this);
        if (list.isEmpty()) return;
        pingBusy = true;
        final AtomicInteger left = new AtomicInteger(list.size());
        for (final Servers.Server s : list) {
            pingPool.execute(() -> {
                int ms = Pinger.FAIL;
                try { ms = Pinger.tcp(s.host, s.port, 2500); } catch (Exception ignored) { /* нет ответа */ }
                pings.put(s.id, ms);
                if (left.decrementAndGet() == 0) pingBusy = false;
                runOnUiThread(this::updatePingViews);
            });
        }
    }

    private void updatePingViews() {
        for (Map.Entry<String, TextView> e : pingViews.entrySet()) {
            Integer ms = pings.get(e.getKey());
            TextView t = e.getValue();
            if (ms == null) {
                t.setText("…");
                t.setTextColor(Ui.MUTED);
            } else if (ms < 0) {
                t.setText("нет связи");
                t.setTextColor(Ui.RED);
            } else {
                t.setText(ms + " мс");
                t.setTextColor(ms < 120 ? Ui.GREEN : ms < 300 ? Ui.AMBER : Ui.RED);
            }
        }
    }

    private void startLookup(final String id, final String host) {
        final Context app = getApplicationContext();
        Thread t = new Thread(() -> {
            String code = GeoIp.lookup(host);
            if (code != null) Servers.setCountry(app, id, code);
        }, "mvv-geoip");
        t.setDaemon(true);
        t.start();
    }

    /* ───────── плитка в шторке ───────── */

    private void addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                StatusBarManager sbm = getSystemService(StatusBarManager.class);
                sbm.requestAddTileService(new ComponentName(this, ProxyTileService.class), "MVV proxy",
                        Icon.createWithResource(this, R.drawable.ic_tile), getMainExecutor(),
                        new Consumer<Integer>() {
                            @Override public void accept(Integer result) { /* ответ системы не нужен */ }
                        });
                return;
            } catch (Exception ignored) { /* покажем ручную инструкцию */ }
        }
        Toast.makeText(this, "Потяните шторку вниз → значок ✎ (изменить) → перетащите плитку «MVV proxy»",
                Toast.LENGTH_LONG).show();
    }

    /* ───────── настройки ───────── */

    /** Внешний интент может только включить VPN, но не выключить. */
    private void startIfIdle() {
        if (!ProxyVpnService.running && !ProxyVpnService.starting) onToggle();
    }

    private void applySecure(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void setAppsOnly(boolean only) {
        appsOnly = only;
        Prefs.sp(this).edit().putString("appMode", only ? "only" : "all").apply();
        styleAppModes();
        if (ProxyVpnService.running) {
            Toast.makeText(this, "Применится после перезапуска VPN", Toast.LENGTH_SHORT).show();
        }
    }

    private void pickApps() {
        AppPicker.show(this, new HashSet<>(Prefs.apps(this)), selected -> {
            Prefs.sp(this).edit().putString("apps", String.join("\n", selected)).apply();
            if (!selected.isEmpty() && !appsOnly) setAppsOnly(true);
            else styleAppModes();
            if (ProxyVpnService.running) {
                Toast.makeText(this, "Применится после перезапуска VPN", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void styleAppModes() {
        for (int i = 0; i < appModeRows.length; i++) {
            boolean on = (i == 1) == appsOnly;
            appModeRows[i].setText((on ? "●  " : "○  ") + APP_MODE_TITLES[i]);
            appModeRows[i].setTextColor(on ? Ui.TEXT : Ui.MUTED);
            appModeRows[i].setBackground(Ui.ripple(this,
                    Ui.shape(this, Ui.FIELD, 12, on ? Ui.GREEN : Ui.LINE, on ? 2 : 1), 12));
        }
        int n = Prefs.apps(this).size();
        appsSummary.setText(!appsOnly ? "Через VPN идут все приложения"
                : n == 0 ? "Список пуст — выберите приложения, пока он пуст, через VPN идут все"
                : "Через VPN идут только выбранные приложения: " + n);
    }

    private void styleModes() {
        for (int i = 0; i < modeRows.length; i++) {
            boolean on = i == modeIndex;
            modeRows[i].setText((on ? "●  " : "○  ") + MODE_TITLES[i]);
            modeRows[i].setTextColor(on ? Ui.TEXT : Ui.MUTED);
            modeRows[i].setBackground(Ui.ripple(this,
                    Ui.shape(this, Ui.FIELD, 12, on ? Ui.GREEN : Ui.LINE, on ? 2 : 1), 12));
        }
    }

    private void rebuildChips() {
        chips.removeAllViews();
        for (final String site : new ArrayList<>(siteList)) {
            TextView c = Ui.text(this, site + "   ✕", 13, Ui.TEXT, false);
            c.setBackground(Ui.ripple(this, Ui.shape(this, Ui.FIELD, 16, Ui.LINE, 1), 16));
            c.setPadding(dp(12), dp(7), dp(12), dp(7));
            c.setOnClickListener(v -> {
                siteList.remove(site);
                rebuildChips();
                saveSettings();
            });
            chips.addView(c);
        }
        sitesEmpty.setVisibility(siteList.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void load() {
        loading = true;
        SharedPreferences p = Prefs.sp(this);
        siteList.clear();
        for (String t : p.getString("sites", "").split("[\\s,;]+")) if (!t.isEmpty()) siteList.add(t);
        bypassLocal.setChecked(p.getBoolean("bypassLocal", true));
        blockOnFail.setChecked(p.getBoolean("blockOnFail", true));
        String mode = p.getString("mode", "all");
        modeIndex = 1;   // по умолчанию «Всё через прокси»
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(mode)) modeIndex = i;
        appsOnly = Prefs.appsOnly(this);
        secureSwitch.setChecked(p.getBoolean("secure", false));
        applySecure(secureSwitch.isChecked());
        styleAppModes();
        styleModes();
        rebuildChips();
        loading = false;
    }

    private void saveSettings() {
        if (loading) return;
        Prefs.sp(this).edit()
                .putString("mode", MODES[modeIndex])
                .putString("sites", String.join("\n", siteList))
                .putBoolean("bypassLocal", bypassLocal.isChecked())
                .putBoolean("blockOnFail", blockOnFail.isChecked())
                .apply();
    }

    private void addSite() {
        String t = siteInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        t = t.replaceFirst("^[a-z][a-z0-9+.-]*://", "");
        int slash = t.indexOf('/');
        if (slash >= 0) t = t.substring(0, slash);
        if (t.isEmpty()) return;
        if (siteList.contains(t)) {
            Toast.makeText(this, "Уже в списке: " + t, Toast.LENGTH_SHORT).show();
            return;
        }
        siteList.add(t);
        siteInput.setText("");
        rebuildChips();
        saveSettings();
        if (ProxyVpnService.running) {
            Toast.makeText(this, "Применится после перезапуска VPN", Toast.LENGTH_SHORT).show();
        }
    }

    private void showVpsSetupDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.addView(Ui.text(this, "Первичная настройка VPS", 20, Ui.TEXT, true));
        box.addView(Ui.text(this,
                "Сначала проверим SSH-ключ сервера. Пароль не сохраняется и не отправляется в чат.",
                12, Ui.HINT, false));

        EditText host = Ui.field(this, "IP-адрес VPS", Ui.urlInput());
        host.setText("45.132.252.240");
        box.addView(Ui.label(this, "IP-АДРЕС"));
        box.addView(host);

        EditText port = Ui.field(this, "22", InputType.TYPE_CLASS_NUMBER);
        port.setText("22");
        box.addView(Ui.label(this, "SSH ПОРТ"));
        box.addView(port);

        EditText user = Ui.field(this, "root", InputType.TYPE_CLASS_TEXT);
        user.setText("root");
        user.setEnabled(false);
        box.addView(Ui.label(this, "ПОЛЬЗОВАТЕЛЬ"));
        box.addView(user);

        EditText password = Ui.password(this, "SSH пароль");
        box.addView(Ui.label(this, "ПАРОЛЬ (ТОЛЬКО НА ВРЕМЯ УСТАНОВКИ)"));
        box.addView(password);

        Button verify = Ui.primary(this, "Проверить SSH-отпечаток", 14);
        LinearLayout.LayoutParams verifyParams = matchWrap();
        verifyParams.topMargin = dp(14);
        box.addView(verify, verifyParams);

        Dialog dialog = Ui.dialog(this, box);
        verify.setOnClickListener(v -> {
            String address = host.getText().toString().trim();
            int sshPort;
            try { sshPort = Integer.parseInt(port.getText().toString().trim()); }
            catch (NumberFormatException e) { sshPort = -1; }
            if (address.isEmpty() || sshPort < 1 || sshPort > 65535) {
                Toast.makeText(this, "Проверьте IP и SSH-порт", Toast.LENGTH_SHORT).show();
                return;
            }
            verify.setEnabled(false);
            AlertDialog progress = new AlertDialog.Builder(this)
                    .setMessage("Получаем SSH-отпечаток без отправки пароля…")
                    .setCancelable(false).create();
            progress.show();
            final int finalPort = sshPort;
            new Thread(() -> {
                try {
                    String fingerprint = VpsSshClient.captureHostFingerprint(address, finalPort);
                    runOnUiThread(() -> {
                        progress.dismiss();
                        verify.setEnabled(true);
                        String pinned = Prefs.sp(this).getString("vpsHostFingerprint", "");
                        if (!pinned.isEmpty() && !pinned.equals(fingerprint)) {
                            new AlertDialog.Builder(this)
                                    .setTitle("SSH-ключ сервера изменился")
                                    .setMessage("Получен новый отпечаток:\n" + fingerprint
                                            + "\n\nСохранённый отпечаток не совпадает. Подключение заблокировано. "
                                            + "Проверь ключ через панель хостинга.")
                                    .setPositiveButton("Понятно", null).show();
                            return;
                        }
                        new AlertDialog.Builder(this)
                                .setTitle("Подтвердите SSH-отпечаток")
                                .setMessage("Сверьте этот отпечаток с панелью VPS или известным ключом сервера. "
                                        + "Если он не совпадает, отмените установку.\n\n"
                                        + fingerprint)
                                .setNegativeButton("Отмена", null)
                                .setPositiveButton("Отпечаток верный", (d, which) -> {
                                    Prefs.sp(this).edit()
                                            .putString("vpsHost", address)
                                            .putInt("vpsSshPort", finalPort)
                                            .putString("vpsSshUser", "root")
                                            .putString("vpsHostFingerprint", fingerprint)
                                            .apply();
                                    char[] secret = password.getText().toString().toCharArray();
                                    password.setText("");
                                    if (secret.length == 0) {
                                        Toast.makeText(this, "Введите SSH-пароль", Toast.LENGTH_SHORT).show();
                                        return;
                                    }
                                    dialog.dismiss();
                                    runVpsPreflight(address, finalPort, "root", fingerprint, secret);
                                }).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        progress.dismiss();
                        verify.setEnabled(true);
                        Toast.makeText(this, "SSH-проверка не удалась: " + e.getMessage(),
                                Toast.LENGTH_LONG).show();
                    });
                }
            }, "mvv-ssh-fingerprint").start();
        });
        dialog.show();
    }

    private String readAssetText(String name) throws Exception {
        try (InputStream in = getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void runVpsPreflight(String host, int port, String user, String fingerprint, char[] password) {
        final String script;
        try { script = readAssetText("preflight-ubuntu2204.sh"); }
        catch (Exception e) {
            java.util.Arrays.fill(password, '\0');
            Toast.makeText(this, "Не удалось открыть скрипт проверки: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        AlertDialog progress = new AlertDialog.Builder(this)
                .setMessage("Проверяем Ubuntu 22.04/24.04, Docker, контейнеры и порты. Изменений на VPS не будет…")
                .setCancelable(false).create();
        progress.show();
        new Thread(() -> {
            try {
                VpsSshClient.Result result = VpsSshClient.runScript(
                        host, port, user, password, fingerprint, host, script, 120000);
                runOnUiThread(() -> {
                    progress.dismiss();
                    String output = result.stdout + (result.stderr.isEmpty() ? "" : "\n" + result.stderr);
                    if (!result.isSuccess() || !output.contains("PREFLIGHT ONLY")) {
                        new AlertDialog.Builder(this).setTitle("Проверка VPS не пройдена")
                                .setMessage(output.isEmpty() ? "Сервер не вернул результат проверки." : output)
                                .setPositiveButton("Закрыть", null).show();
                        return;
                    }
                    new AlertDialog.Builder(this)
                            .setTitle("Предварительная проверка завершена")
                            .setMessage(output + "\n\nСледующий этап установит Docker при необходимости, "
                                    + "AmneziaWG 3.1 и локальный API, затем создаст первый профиль. "
                                    + "Существующие контейнеры не будут принудительно пересоздаваться. "
                                    + "Для установки потребуется ещё раз ввести SSH-пароль.")
                            .setNegativeButton("Отмена", null)
                            .setPositiveButton("Показать план установки", (d, which) ->
                                    showVpsInstallPlan(host, port, user, fingerprint))
                            .show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    Toast.makeText(this, "Ошибка SSH-проверки: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }, "mvv-vps-preflight").start();
    }

    private void showVpsInstallPlan(String host, int port, String user, String fingerprint) {
        String plan = "Будут выполнены действия на " + host + ":\n\n"
                + "• Установка Docker и Compose, если их нет.\n"
                + "• Установка AmneziaWG 3.1 в контейнер amnezia-awg2, если его нет.\n"
                + "• Существующие контейнеры и ключи не будут удаляться или пересоздаваться. "
                + "При обнаружении старого AWG-контейнера установка остановится для ручной проверки.\n"
                + "• Установка Amnezia API версии 2.0.0; API будет слушать только 127.0.0.1:4001 "
                + "и будет доступен через SSH, а не из интернета. Контейнер API получит доступ к Docker socket "
                + "для управления VPN-контейнером.\n"
                + "• Создание первого клиентского профиля AmneziaWG 3.1 и его зашифрованное сохранение на телефоне.\n\n"
                + "Для VPN будет использован UDP-порт из конфигурации сервера (для новой установки — 55424). "
                + "Правила firewall автоматически не меняются.";
        new AlertDialog.Builder(this).setTitle("План изменений VPS")
                .setMessage(plan)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Подтверждаю установку", (d, which) ->
                        showVpsPasswordPrompt(host, port, user, fingerprint))
                .show();
    }

    private void showVpsPasswordPrompt(String host, int port, String user, String fingerprint) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.addView(Ui.text(this, "Подтверждение установки", 19, Ui.TEXT, true));
        box.addView(Ui.text(this, "Введите root-пароль ещё раз. Он используется только для этого SSH-сеанса.",
                12, Ui.HINT, false));
        EditText password = Ui.password(this, "SSH пароль");
        box.addView(password);
        Button install = Ui.primary(this, "Установить AmneziaWG 3.1 и API", 14);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(14);
        box.addView(install, lp);
        Dialog dialog = Ui.dialog(this, box);
        install.setOnClickListener(v -> {
            char[] secret = password.getText().toString().toCharArray();
            password.setText("");
            if (secret.length == 0) {
                Toast.makeText(this, "Введите SSH-пароль", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            runVpsProvision(host, port, user, fingerprint, secret);
        });
        dialog.show();
    }

    private void runVpsProvision(String host, int port, String user, String fingerprint, char[] password) {
        final String script;
        try { script = readAssetText("provision-ubuntu2204.sh"); }
        catch (Exception e) {
            java.util.Arrays.fill(password, '\0');
            Toast.makeText(this, "Не удалось открыть установщик: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        AlertDialog progress = new AlertDialog.Builder(this)
                .setMessage("Настраиваем VPS. Это может занять несколько минут…")
                .setCancelable(false).create();
        progress.show();
        new Thread(() -> {
            try {
                VpsSshClient.Result result = VpsSshClient.runScript(
                        host, port, user, password, fingerprint, host, script, 15 * 60 * 1000);
                String apiKey = markerValue(result.stdout, "PROXYA_API_KEY=");
                String vpnUri = markerValue(result.stdout, "PROXYA_VPN_URI=");
                String clientId = markerValue(result.stdout, "PROXYA_CLIENT_ID=");
                String awgPortText = markerValue(result.stdout, "PROXYA_AWG_PORT=");
                int awgPort = 55424;
                try { if (!awgPortText.isEmpty()) awgPort = Integer.parseInt(awgPortText); }
                catch (NumberFormatException ignored) { }
                String safeOutput = result.stdout
                        .replaceAll("(?m)^PROXYA_API_KEY=.*$", "[API-ключ сохранён в зашифрованном виде]")
                        .replaceAll("(?m)^PROXYA_VPN_URI=.*$", "[VPN-профиль получен и проверяется]");
                if (!result.isSuccess())
                    throw new IllegalStateException("Код завершения: " + result.exitCode
                            + "\n" + safeOutput + "\n" + result.stderr);
                if (apiKey.isEmpty() || vpnUri.isEmpty())
                    throw new IllegalStateException("Установщик не вернул API-ключ или профиль.\n" + safeOutput);
                String config = AwgProfileDecoder.toConfig(vpnUri);
                org.amnezia.awg.config.Config.parse(
                        new java.io.ByteArrayInputStream(config.getBytes(StandardCharsets.UTF_8)));
                Prefs.sp(this).edit()
                        .putString("vpsHost", host)
                        .putInt("vpsSshPort", port)
                        .putString("vpsSshUser", user)
                        .putString("vpsHostFingerprint", fingerprint)
                        .putString("amneziaApiKey", Vault.enc(apiKey))
                        .putString("awgClientId", clientId)
                        .putInt("awgServerPort", awgPort)
                        .putString("awgConfig", Vault.enc(config))
                        .putBoolean("useAwg", true)
                        .apply();
                runOnUiThread(() -> {
                    progress.dismiss();
                    pending = false;
                    Toast.makeText(this, "VPS настроен, профиль AmneziaWG 3.1 сохранён", Toast.LENGTH_LONG).show();
                    refresh();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    new AlertDialog.Builder(this).setTitle("Не удалось завершить установку")
                            .setMessage(e.getMessage() == null ? "Неизвестная ошибка" : e.getMessage())
                            .setPositiveButton("Закрыть", null).show();
                });
            }
        }, "mvv-vps-provision").start();
    }

    private static String markerValue(String output, String marker) {
        if (output == null) return "";
        for (String line : output.split("\\r?\\n")) {
            if (line.startsWith(marker)) return line.substring(marker.length()).trim();
        }
        return "";
    }

    /* ───────── запуск VPN ───────── */

    private void onToggle() {
        if (AwgTunnelController.isRunning()) {
            pending = false;
            new Thread(() -> {
                try { AwgTunnelController.stop(); }
                catch (Exception e) { ProxyVpnService.addLog("Ошибка остановки AmneziaWG: " + e); }
                runOnUiThread(this::refresh);
            }, "mvv-awg-stop").start();
            return;
        }
        if (ProxyVpnService.running || ProxyVpnService.starting) {
            pending = false;
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_STOP));
            return;
        }
        String awgStored = Prefs.sp(this).getString("awgConfig", "");
        boolean useAwg = Prefs.sp(this).getBoolean("useAwg", false);
        boolean hasAwg = useAwg && !awgStored.isEmpty();
        if (useAwg && awgStored.isEmpty()) {
            Toast.makeText(this, "Импортируйте профиль AmneziaWG 3.1", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hasAwg && Servers.selected(this) == null) {
            Toast.makeText(this, "Добавьте proxy-сервер или импортируйте профиль AmneziaWG", Toast.LENGTH_LONG).show();
            return;
        }
        saveSettings();
        pending = true;
        pendingAwgStart = hasAwg;
        sawStarting = false;
        pendingSince = SystemClock.elapsedRealtime();
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) startActivityForResult(prepare, REQ_VPN);
        else if (hasAwg) startAwgVpn();
        else startVpn();
    }

    private void chooseAwgConfig() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        startActivityForResult(pick, REQ_AWG_IMPORT);
    }

    private void importAwgConfig(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) throw new IllegalStateException("Не удалось открыть файл");
            byte[] buffer = new byte[8192];
            int total = 0, n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > 256 * 1024) throw new IllegalArgumentException("Файл конфигурации слишком большой");
                out.write(buffer, 0, n);
            }
            String imported = new String(out.toByteArray(), StandardCharsets.UTF_8);
            String text = AwgProfileDecoder.toConfig(imported);
            org.amnezia.awg.config.Config.parse(
                    new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            Prefs.sp(this).edit()
                    .putString("awgConfig", Vault.enc(text))
                    .putBoolean("useAwg", true)
                    .apply();
            Toast.makeText(this, "Профиль AmneziaWG сохранён в зашифрованном виде и выбран", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось импортировать AWG: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void startAwgVpn() {
        String stored = Prefs.sp(this).getString("awgConfig", "");
        String config = Vault.dec(stored);
        List<String> apps = Prefs.apps(this);
        boolean only = Prefs.appsOnly(this);
        new Thread(() -> {
            try {
                AwgTunnelController.start(getApplicationContext(), config, only, apps);
                runOnUiThread(() -> {
                    pending = false;
                    Toast.makeText(this, "AmneziaWG подключён", Toast.LENGTH_SHORT).show();
                    refresh();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    pending = false;
                    Toast.makeText(this, "Ошибка AmneziaWG: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    refresh();
                });
            }
        }, "mvv-awg-start").start();
    }

    private void startVpn() {
        startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_START));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_AWG_IMPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null)
                importAwgConfig(data.getData());
            return;
        }
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                pendingSince = SystemClock.elapsedRealtime();
                if (pendingAwgStart) startAwgVpn(); else startVpn();
            } else {
                pending = false;
                pendingAwgStart = false;
                ProxyVpnService.addLog("Разрешение на VPN не выдано.");
            }
        }
    }

    private void refresh() {
        boolean awgOn = AwgTunnelController.isRunning();
        boolean on = ProxyVpnService.running || awgOn;
        if (on) {
            pending = false;
        } else if (ProxyVpnService.starting) {
            sawStarting = true;
        } else if (pending && (sawStarting || SystemClock.elapsedRealtime() - pendingSince > 8000)) {
            pending = false;
        }
        int st = on ? PowerButton.ON : (ProxyVpnService.starting || pending) ? PowerButton.CONNECTING : PowerButton.OFF;
        power.setState(st);

        List<Servers.Server> list = Servers.list(this);
        Servers.Server sel = Servers.selected(this);
        int idx = 0;
        if (sel != null) for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(sel.id)) idx = i;
        for (Servers.Server s : list) {
            if (s.country.isEmpty() && lookupTried.add(s.id)) startLookup(s.id, s.host);
        }
        rebuildServers(list, sel);

        if (st == PowerButton.ON) {
            status.setText("Подключено");
            status.setTextColor(Ui.GREEN);
            subStatus.setText(awgOn ? "AmneziaWG 3.1" : (sel == null ? "" : serverTitle(sel, idx) + " · " + MODE_TITLES[modeIndex]));
        } else if (st == PowerButton.CONNECTING) {
            status.setText("Подключение…");
            status.setTextColor(Ui.AMBER);
            subStatus.setText("Нажмите, чтобы отменить");
        } else {
            status.setText("Отключено");
            status.setTextColor(0xFFC9CEE8);
            subStatus.setText(sel == null ? "Добавьте сервер, чтобы начать" : "Нажмите, чтобы включить");
        }

        if (logOpen) {
            String log = ProxyVpnService.getLog();
            if (log.length() > 3000) log = log.substring(log.length() - 3000);
            if (!log.contentEquals(logView.getText())) logView.setText(log);
        }
    }
}
