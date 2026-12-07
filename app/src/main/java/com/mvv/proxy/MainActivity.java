package com.mvv.proxy;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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

public class MainActivity extends Activity {
    private static final int REQ_VPN = 1;
    private static final String[] SCHEMES = {"socks5", "socks4", "http", "https"};
    private static final String[] MODES = {"selected", "all", "except"};
    private static final String[] MODE_TITLES = {
            "Только сайты из списка", "Всё через прокси", "Всё, кроме сайтов из списка"};

    private Spinner scheme;
    private EditText host, port, user, pass, sites;
    private RadioGroup modeGroup;
    private final int[] modeIds = new int[3];
    private CheckBox bypassLocal, blockOnFail;
    private Button toggle;
    private TextView logView;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView label(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(14);
        v.setPadding(0, dp(14), 0, dp(2));
        return v;
    }

    private EditText edit(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(true);
        return e;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));

        TextView title = new TextView(this);
        title.setText("Proxy VPN");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        root.addView(label("Тип прокси"));
        scheme = new Spinner(this);
        scheme.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, SCHEMES));
        root.addView(scheme);

        root.addView(label("Адрес сервера"));
        host = edit("example.com или 1.2.3.4", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(host);

        root.addView(label("Порт"));
        port = edit("1080", InputType.TYPE_CLASS_NUMBER);
        root.addView(port);

        root.addView(label("Логин (необязательно)"));
        user = edit("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(user);

        root.addView(label("Пароль (необязательно)"));
        pass = edit("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(pass);

        root.addView(label("Что пускать через прокси"));
        modeGroup = new RadioGroup(this);
        for (int i = 0; i < MODES.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(MODE_TITLES[i]);
            rb.setId(View.generateViewId());
            modeIds[i] = rb.getId();
            modeGroup.addView(rb);
        }
        root.addView(modeGroup);

        root.addView(label("Список сайтов (по одному в строке)"));
        sites = new EditText(this);
        sites.setHint("youtube.com\ntwitter.com");
        sites.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_VARIATION_URI);
        sites.setMinLines(4);
        sites.setGravity(Gravity.TOP | Gravity.START);
        root.addView(sites);

        bypassLocal = new CheckBox(this);
        bypassLocal.setText("Локальные адреса — напрямую");
        root.addView(bypassLocal);

        blockOnFail = new CheckBox(this);
        blockOnFail.setText("Блокировать, если прокси недоступен");
        root.addView(blockOnFail);

        toggle = new Button(this);
        toggle.setTextSize(16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        toggle.setLayoutParams(lp);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onToggle(); }
        });
        root.addView(toggle);

        root.addView(label("Журнал"));
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextIsSelectable(true);
        root.addView(logView);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(root);
        setContentView(sv);

        load();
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

    private void load() {
        SharedPreferences p = Prefs.sp(this);
        String sch = p.getString("scheme", "socks5");
        for (int i = 0; i < SCHEMES.length; i++) if (SCHEMES[i].equals(sch)) scheme.setSelection(i);
        host.setText(p.getString("host", ""));
        port.setText(String.valueOf(p.getInt("port", 1080)));
        user.setText(p.getString("user", ""));
        pass.setText(p.getString("pass", ""));
        sites.setText(p.getString("sites", ""));
        bypassLocal.setChecked(p.getBoolean("bypassLocal", true));
        blockOnFail.setChecked(p.getBoolean("blockOnFail", true));
        String mode = p.getString("mode", "selected");
        int idx = 0;
        for (int i = 0; i < MODES.length; i++) if (MODES[i].equals(mode)) idx = i;
        modeGroup.check(modeIds[idx]);
    }

    private void save() {
        int pt;
        try { pt = Integer.parseInt(port.getText().toString().trim()); } catch (NumberFormatException e) { pt = 1080; }
        if (pt < 1 || pt > 65535) pt = 1080;
        int mi = 0;
        for (int i = 0; i < modeIds.length; i++) if (modeIds[i] == modeGroup.getCheckedRadioButtonId()) mi = i;
        Prefs.sp(this).edit()
                .putString("scheme", SCHEMES[scheme.getSelectedItemPosition()])
                .putString("host", host.getText().toString().trim())
                .putInt("port", pt)
                .putString("user", user.getText().toString())
                .putString("pass", pass.getText().toString())
                .putString("mode", MODES[mi])
                .putString("sites", sites.getText().toString())
                .putBoolean("bypassLocal", bypassLocal.isChecked())
                .putBoolean("blockOnFail", blockOnFail.isChecked())
                .apply();
    }

    private void onToggle() {
        if (ProxyVpnService.running) {
            startService(new Intent(this, ProxyVpnService.class).setAction(ProxyVpnService.ACTION_STOP));
            return;
        }
        save();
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
            if (resultCode == RESULT_OK) startVpn();
            else ProxyVpnService.addLog("Разрешение на VPN не выдано.");
        }
    }

    private void refresh() {
        toggle.setText(ProxyVpnService.running ? "Выключить" : "Включить");
        String log = ProxyVpnService.getLog();
        if (log.length() > 3000) log = log.substring(log.length() - 3000);
        if (!log.contentEquals(logView.getText())) logView.setText(log);
    }
}
