package com.mvv.proxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private static final int REQ_VPN = 1;
    private static final String[] SCHEMES = {"socks5", "socks4", "http", "https"};
    private static final String[] MODES = {"selected", "all", "except"};
    private static final String[] MODE_TITLES = {
            "Только сайты из списка", "Всё через прокси", "Всё, кроме сайтов из списка"};

    private static final int BG_TOP = 0xFF0E1224, BG_BOTTOM = 0xFF1A1F3C, CARD = 0xFF1B2040;
    private static final int MUTED = 0xFF9AA3C7, GREEN = 0xFF22E3A5, AMBER = 0xFFFFB84D;

    private PowerButton power;
    private TextView status, subStatus, gear, sitesCount, logLink, logView;
    private TextView serverTitleView, serverSubView, serverEdit;
    private LinearLayout settingsCard, logCard;
    private EditText quickSite, sites;
    private RadioGroup modeGroup;
    private final int[] modeIds = new int[3];
    private CheckBox bypassLocal, blockOnFail;

    private boolean settingsOpen, logOpen;
    private boolean pending, sawStarting;
    private long pendingSince;
    private final Set<String> lookupTried = new HashSet<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 400);
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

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
        c.setBackground(round(CARD, 18));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        return c;
    }

    private TextView label(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(12);
        v.setTextColor(MUTED);
        v.setPadding(0, dp(12), 0, dp(2));
        return v;
    }

    private EditText edit(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF6B7499);
        return e;
    }

    private Button pill(String text, int sizeSp) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(sizeSp);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(BG_TOP);
        b.setBackground(round(GREEN, 22));
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG_TOP);
        getWindow().setNavigationBarColor(BG_BOTTOM);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(20), dp(18), dp(28));

        /* шапка */
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Proxy VPN");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(26);
        gear.setTextColor(MUTED);
        gear.setPadding(dp(12), dp(4), dp(4), dp(4));
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setSettingsOpen(!settingsOpen); }
        });
        header.addView(gear);
        root.addView(header, matchWrap());

        /* кнопка */
        power = new PowerButton(this);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(280), dp(280));
        pl.gravity = Gravity.CENTER_HORIZONTAL;
        pl.topMargin = dp(10);
        power.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onToggle(); }
        });
        root.addView(power, pl);

        status = new TextView(this);
        status.setTextSize(24);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER);
        root.addView(status, matchWrap());

        subStatus = new TextView(this);
        subStatus.setTextSize(13);
        subStatus.setTextColor(MUTED);
        subStatus.setGravity(Gravity.CENTER);
        subStatus.setPadding(0, dp(4), 0, dp(4));
        root.addView(subStatus, matchWrap());

        /* выбранный сервер */
        LinearLayout serverCard = card();
        serverCard.setOrientation(LinearLayout.HORIZONTAL);
        serverCard.setGravity(Gravity.CENTER_VERTICAL);
        serverCard.setClickable(true);
        serverCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicker(); }
        });
        LinearLayout serverText = new LinearLayout(this);
        serverText.setOrientation(LinearLayout.VERTICAL);
        serverTitleView = new TextView(this);
        serverTitleView.setTextSize(18);
        serverTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        serverTitleView.setTextColor(Color.WHITE);
        serverSubView = new TextView(this);
        serverSubView.setTextSize(12);
        serverSubView.setTextColor(MUTED);
        serverText.addView(serverTitleView);
        serverText.addView(serverSubView);
        serverCard.addView(serverText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        serverEdit = new TextView(this);
        serverEdit.setText("✎");
        serverEdit.setTextSize(22);
        serverEdit.setTextColor(MUTED);
        serverEdit.setPadding(dp(16), dp(6), dp(4), dp(6));
        serverEdit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Servers.Server s = Servers.selected(MainActivity.this);
                if (s != null) editServer(s);
            }
        });
        serverCard.addView(serverEdit);
        root.addView(serverCard, cardParams());

        /* быстрое добавление сайта */
        LinearLayout quick = card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        quickSite = edit("Добавить сайт, например youtube.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        quickSite.setImeOptions(EditorInfo.IME_ACTION_DONE);
        quickSite.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                addSite();
                return true;
            }
        });
        row.addView(quickSite, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button add = pill("+", 20);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { addSite(); }
        });
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(48), dp(44));
        al.leftMargin = dp(10);
        row.addView(add, al);
        quick.addView(row, matchWrap());
        sitesCount = new TextView(this);
        sitesCount.setTextSize(12);
        sitesCount.setTextColor(MUTED);
        sitesCount.setPadding(0, dp(8), 0, 0);
        quick.addView(sitesCount);
        root.addView(quick, cardParams());

        /* настройки (скрыты) */
        settingsCard = card();
        settingsCard.setVisibility(View.GONE);

        settingsCard.addView(label("Что пускать через прокси"));
        modeGroup = new RadioGroup(this);
        for (int i = 0; i < MODES.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(MODE_TITLES[i]);
            rb.setTextColor(Color.WHITE);
            rb.setId(View.generateViewId());
            modeIds[i] = rb.getId();
            modeGroup.addView(rb);
        }
        settingsCard.addView(modeGroup);

        settingsCard.addView(label("Список сайтов (по одному в строке)"));
        sites = new EditText(this);
        sites.setHint("youtube.com\ntwitter.com");
        sites.setTextColor(Color.WHITE);
        sites.setHintTextColor(0xFF6B7499);
        sites.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_VARIATION_URI);
        sites.setMinLines(4);
        sites.setGravity(Gravity.TOP | Gravity.START);
        settingsCard.addView(sites);

        bypassLocal = new CheckBox(this);
        bypassLocal.setText("Локальные адреса — напрямую");
        bypassLocal.setTextColor(Color.WHITE);
        settingsCard.addView(bypassLocal);

        blockOnFail = new CheckBox(this);
        blockOnFail.setText("Блокировать, если прокси недоступен");
        blockOnFail.setTextColor(Color.WHITE);
        settingsCard.addView(blockOnFail);

        Button tile = pill("Добавить плитку в шторку", 14);
        tile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { addTile(); }
        });
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        tl.topMargin = dp(14);
        settingsCard.addView(tile, tl);

        root.addView(settingsCard, cardParams());

        /* журнал (скрыт) */
        logLink = new TextView(this);
        logLink.setText("Показать журнал");
        logLink.setTextColor(MUTED);
        logLink.setTextSize(13);
        logLink.setGravity(Gravity.CENTER);
        logLink.setPadding(0, dp(18), 0, dp(6));
        logLink.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                logOpen = !logOpen;
                logLink.setText(logOpen ? "Скрыть журнал" : "Показать журнал");
                showHide(logCard, logOpen);
            }
        });
        root.addView(logLink, matchWrap());

        logCard = card();
        logCard.setVisibility(View.GONE);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextColor(0xFFC9CEE8);
        logView.setTextIsSelectable(true);
        logCard.addView(logView);
        root.addView(logCard, matchWrap());

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BG_TOP, BG_BOTTOM}));
        sv.addView(root);
        setContentView(sv);

        load();

        if (savedInstanceState == null) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (getIntent().getBooleanExtra("autostart", false)) {
                        getIntent().removeExtra("autostart");
                        onToggle();
                    } else if (Servers.selected(MainActivity.this) == null) {
                        editServer(null);   // первый запуск: сразу предлагаем добавить сервер
                    }
                }
            });
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("autostart", false)) {
            intent.removeExtra("autostart");
            onToggle();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        save();
        super.onPause();
    }

    private void showHide(final View v, boolean show) {
        if (show) {
            v.setAlpha(0f);
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setDuration(220).start();
        } else {
            v.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
                @Override public void run() {
                    if (v == settingsCard ? !settingsOpen : !logOpen) v.setVisibility(View.GONE);
                }
            }).start();
        }
    }

    private void setSettingsOpen(boolean open) {
        settingsOpen = open;
        gear.animate().rotation(open ? 90f : 0f).setDuration(250).start();
        showHide(settingsCard, open);
    }

    /* ───────── серверы ───────── */

    private String serverTitle(Servers.Server s, int index) {
        if (!s.country.isEmpty()) return GeoIp.flag(s.country) + "  " + GeoIp.countryName(s.country);
        return "🌐  Сервер " + (index + 1);
    }

    private void showPicker() {
        final List<Servers.Server> l = Servers.list(this);
        Servers.Server sel = Servers.selected(this);
        final String[] items = new String[l.size() + 1];
        for (int i = 0; i < l.size(); i++) {
            Servers.Server s = l.get(i);
            items[i] = serverTitle(s, i) + (sel != null && s.id.equals(sel.id) ? "   ✓" : "");
        }
        items[l.size()] = "＋  Добавить сервер";
        new AlertDialog.Builder(this)
                .setTitle("Сервер")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which < l.size()) {
                            Servers.select(MainActivity.this, l.get(which).id);
                            if (ProxyVpnService.running) {
                                Toast.makeText(MainActivity.this,
                                        "Сервер сменится после перезапуска VPN", Toast.LENGTH_SHORT).show();
                            }
                            refresh();
                        } else {
                            editServer(null);
                        }
                    }
                })
                .show();
    }

    private void editServer(final Servers.Server existing) {
        final boolean isNew = existing == null;
        final Servers.Server s = isNew ? new Servers.Server() : existing;

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(8), dp(22), dp(8));

        form.addView(label("Тип прокси"));
        final Spinner sch = new Spinner(this);
        sch.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, SCHEMES));
        for (int i = 0; i < SCHEMES.length; i++) if (SCHEMES[i].equals(s.scheme)) sch.setSelection(i);
        form.addView(sch);

        form.addView(label("Адрес сервера"));
        final EditText h = edit("example.com или 1.2.3.4", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        h.setText(s.host);
        form.addView(h);

        form.addView(label("Порт"));
        final EditText p = edit("1080", InputType.TYPE_CLASS_NUMBER);
        p.setText(String.valueOf(s.port));
        form.addView(p);

        form.addView(label("Логин (необязательно)"));
        final EditText u = edit("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        u.setText(s.user);
        form.addView(u);

        form.addView(label("Пароль (необязательно)"));
        final EditText pw = edit("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setText(s.pass);
        form.addView(pw);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(isNew ? "Новый сервер" : "Сервер")
                .setView(scroll)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена", null);
        if (!isNew) {
            b.setNeutralButton("Удалить", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    Servers.delete(MainActivity.this, s.id);
                    Toast.makeText(MainActivity.this, "Сервер удалён", Toast.LENGTH_SHORT).show();
                    refresh();
                }
            });
        }
        final AlertDialog dlg = b.create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String hv = h.getText().toString().trim();
                if (hv.isEmpty()) { h.setError("Укажите адрес"); return; }
                int pt;
                try { pt = Integer.parseInt(p.getText().toString().trim()); } catch (NumberFormatException e) { pt = -1; }
                if (pt < 1 || pt > 65535) { p.setError("Порт от 1 до 65535"); return; }

                boolean addrChanged = isNew || !hv.equals(s.host);
                s.scheme = SCHEMES[sch.getSelectedItemPosition()];
                s.host = hv;
                s.port = pt;
                s.user = u.getText().toString();
                s.pass = pw.getText().toString();
                if (addrChanged) s.country = "";
                Servers.upsert(MainActivity.this, s, isNew);
                if (addrChanged) lookupTried.remove(s.id);
                dlg.dismiss();
                refresh();
                if (ProxyVpnService.running) {
                    Toast.makeText(MainActivity.this,
                            "Изменения применятся после перезапуска VPN", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void startLookup(final String id, final String host) {
        final android.content.Context app = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String code = GeoIp.lookup(host);
                if (code != null) Servers.setCountry(app, id, code);
            }
        }, "mvv-geoip");
        t.setDaemon(true);
        t.start();
    }

    /* ───────── плитка в шторке ───────── */

    private void addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                StatusBarManager sbm = getSystemService(StatusBarManager.class);
                sbm.requestAddTileService(new ComponentName(this, ProxyTileService.class), "Proxy VPN",
                        Icon.createWithResource(this, R.drawable.ic_tile), getMainExecutor(),
                        new Consumer<Integer>() {
                            @Override public void accept(Integer result) { /* ответ системы не нужен */ }
                        });
                return;
            } catch (Exception ignored) { /* покажем ручную инструкцию */ }
        }
        Toast.makeText(this, "Потяните шторку вниз → значок ✎ (изменить) → перетащите плитку «Proxy VPN»",
                Toast.LENGTH_LONG).show();
    }

    /* ───────── настройки и запуск ───────── */

    private void load() {
        SharedPreferences p = Prefs.sp(this);
        sites.setText(p.getString("sites", ""));
        bypassLocal.setChecked(p.getBoolean("bypassLocal", true));
        blockOnFail.setChecked(p.getBoolean("blockOnFail", true));
        String mode = p.getString("mode", "selected");
        int idx = 0;
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(mode)) idx = i;
        modeGroup.check(modeIds[idx]);
    }

    private void save() {
        int mi = 0;
        for (int i = 0; i < modeIds.length; i++) if (modeIds[i] == modeGroup.getCheckedRadioButtonId()) mi = i;
        Prefs.sp(this).edit()
                .putString("mode", MODES[mi])
                .putString("sites", sites.getText().toString())
                .putBoolean("bypassLocal", bypassLocal.isChecked())
                .putBoolean("blockOnFail", blockOnFail.isChecked())
                .apply();
    }

    private void addSite() {
        String t = quickSite.getText().toString().trim().toLowerCase(Locale.ROOT);
        t = t.replaceFirst("^[a-z][a-z0-9+.-]*://", "");
        int slash = t.indexOf('/');
        if (slash >= 0) t = t.substring(0, slash);
        if (t.isEmpty()) return;
        String cur = sites.getText().toString().trim();
        for (String s : cur.split("[\\s,;]+")) {
            if (s.equalsIgnoreCase(t)) {
                Toast.makeText(this, "Уже в списке: " + t, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        sites.setText(cur.isEmpty() ? t : cur + "\n" + t);
        quickSite.setText("");
        save();
        Toast.makeText(this, ProxyVpnService.running
                ? "Добавлено: " + t + ". Применится после перезапуска VPN"
                : "Добавлено: " + t, Toast.LENGTH_SHORT).show();
    }

    private void onToggle() {
        if (ProxyVpnService.running || ProxyVpnService.starting) {
            pending = false;
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_STOP));
            return;
        }
        if (Servers.selected(this) == null) {
            Toast.makeText(this, "Сначала добавьте сервер", Toast.LENGTH_SHORT).show();
            editServer(null);
            return;
        }
        save();
        pending = true;
        sawStarting = false;
        pendingSince = SystemClock.elapsedRealtime();
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) startActivityForResult(prepare, REQ_VPN);
        else startVpn();
    }

    private void startVpn() {
        startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_START));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                pendingSince = SystemClock.elapsedRealtime();
                startVpn();
            } else {
                pending = false;
                ProxyVpnService.addLog("Разрешение на VPN не выдано.");
            }
        }
    }

    private String modeTitle() {
        String mode = Prefs.sp(this).getString("mode", "selected");
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(mode)) return MODE_TITLES[i];
        return MODE_TITLES[0];
    }

    private void refresh() {
        boolean on = ProxyVpnService.running;
        if (on) {
            pending = false;
        } else if (ProxyVpnService.starting) {
            sawStarting = true;
        } else if (pending && (sawStarting || SystemClock.elapsedRealtime() - pendingSince > 8000)) {
            pending = false;
        }
        int st = on ? PowerButton.ON : (ProxyVpnService.starting || pending) ? PowerButton.CONNECTING : PowerButton.OFF;
        power.setState(st);

        /* карточка сервера */
        List<Servers.Server> list = Servers.list(this);
        Servers.Server sel = Servers.selected(this);
        int idx = 0;
        if (sel != null) for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(sel.id)) idx = i;
        if (sel == null) {
            serverTitleView.setText("＋  Добавить сервер");
            serverSubView.setText("Нажмите, чтобы указать прокси");
            serverEdit.setVisibility(View.GONE);
        } else {
            serverTitleView.setText(serverTitle(sel, idx));
            serverSubView.setText(sel.scheme.toUpperCase(Locale.ROOT) + " · нажмите, чтобы сменить сервер");
            serverEdit.setVisibility(View.VISIBLE);
            if (sel.country.isEmpty() && lookupTried.add(sel.id)) startLookup(sel.id, sel.host);
        }

        if (st == PowerButton.ON) {
            status.setText("Подключено");
            status.setTextColor(GREEN);
            subStatus.setText(sel == null ? "" : serverTitle(sel, idx) + " · " + modeTitle());
        } else if (st == PowerButton.CONNECTING) {
            status.setText("Подключение…");
            status.setTextColor(AMBER);
            subStatus.setText("Нажмите, чтобы отменить");
        } else {
            status.setText("Отключено");
            status.setTextColor(0xFFC9CEE8);
            subStatus.setText(sel == null ? "Добавьте сервер, чтобы начать" : "Нажмите, чтобы включить");
        }

        int n = 0;
        for (String s : sites.getText().toString().split("[\\s,;]+")) if (!s.isEmpty()) n++;
        sitesCount.setText("Сайтов в списке: " + n);

        if (logOpen) {
            String log = ProxyVpnService.getLog();
            if (log.length() > 3000) log = log.substring(log.length() - 3000);
            if (!log.contentEquals(logView.getText())) logView.setText(log);
        }
    }
}
