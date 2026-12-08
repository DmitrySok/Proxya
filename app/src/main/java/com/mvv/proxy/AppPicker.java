package com.mvv.proxy;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Окно выбора приложений для раздельного туннелирования: список с иконками и поиском. */
final class AppPicker {
    private AppPicker() {}

    interface Done { void onDone(Set<String> selected); }

    private static final class Item { String pkg; String label; Drawable icon; }

    private static final class Holder { ImageView icon; TextView name, pkg; CheckBox box; }

    static void show(final Activity a, Set<String> initial, final Done done) {
        final Set<String> selected = new HashSet<>(initial);
        final Set<String> snapshot = new HashSet<>(initial);
        final List<Item> all = new ArrayList<>();
        final List<Item> shown = new ArrayList<>();
        final Dialog[] dref = new Dialog[1];
        final int pad = Ui.dp(a, 18);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, Ui.dp(a, 14));

        box.addView(Ui.text(a, "Приложения через VPN", 20, Ui.TEXT, true));
        final TextView counter = Ui.text(a, "", 12, Ui.MUTED, false);
        counter.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 10));
        box.addView(counter);

        final EditText search = Ui.field(a, "Поиск приложения",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(search);

        final TextView loading = Ui.text(a, "Загрузка списка приложений…", 14, Ui.MUTED, false);
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(0, Ui.dp(a, 30), 0, 0);
        box.addView(loading);

        final ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setVisibility(View.GONE);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        ll.topMargin = Ui.dp(a, 8);
        box.addView(list, ll);

        final Runnable updateCounter = new Runnable() {
            @Override public void run() { counter.setText("Выбрано: " + selected.size()); }
        };
        updateCounter.run();

        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int pos, View cv, ViewGroup parent) {
                Holder h;
                if (cv == null) {
                    LinearLayout row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(Ui.dp(a, 4), Ui.dp(a, 8), Ui.dp(a, 4), Ui.dp(a, 8));
                    h = new Holder();
                    h.icon = new ImageView(a);
                    row.addView(h.icon, new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40)));
                    LinearLayout col = new LinearLayout(a);
                    col.setOrientation(LinearLayout.VERTICAL);
                    h.name = Ui.text(a, "", 15, Ui.TEXT, false);
                    h.name.setSingleLine(true);
                    h.name.setEllipsize(TextUtils.TruncateAt.END);
                    h.pkg = Ui.text(a, "", 11, Ui.HINT, false);
                    h.pkg.setSingleLine(true);
                    h.pkg.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(h.name);
                    col.addView(h.pkg);
                    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    cl.leftMargin = Ui.dp(a, 12);
                    cl.rightMargin = Ui.dp(a, 8);
                    row.addView(col, cl);
                    h.box = new CheckBox(a);
                    h.box.setClickable(false);
                    h.box.setFocusable(false);
                    int[][] states = {{android.R.attr.state_checked}, {}};
                    h.box.setButtonTintList(new ColorStateList(states, new int[]{Ui.GREEN, Ui.MUTED}));
                    row.addView(h.box);
                    row.setTag(h);
                    cv = row;
                } else {
                    h = (Holder) cv.getTag();
                }
                Item it = shown.get(pos);
                h.icon.setImageDrawable(it.icon);
                h.name.setText(it.label);
                h.pkg.setText(it.pkg);
                h.box.setChecked(selected.contains(it.pkg));
                return cv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            String pk = shown.get(position).pkg;
            if (!selected.remove(pk)) selected.add(pk);
            adapter.notifyDataSetChanged();
            updateCounter.run();
        });

        final Runnable filter = new Runnable() {
            @Override public void run() {
                String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                shown.clear();
                for (Item it : all) {
                    if (q.isEmpty() || it.label.toLowerCase(Locale.ROOT).contains(q)
                            || it.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                        shown.add(it);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { filter.run(); }
        });

        LinearLayout btns = new LinearLayout(a);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        Button clear = Ui.ghost(a, "Сбросить", Ui.MUTED);
        clear.setOnClickListener(v -> {
            selected.clear();
            adapter.notifyDataSetChanged();
            updateCounter.run();
        });
        btns.addView(clear, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 44)));
        btns.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        Button ok = Ui.primary(a, "Готово", 15);
        ok.setOnClickListener(v -> {
            done.onDone(new HashSet<>(selected));
            dref[0].dismiss();
        });
        btns.addView(ok, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 44)));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = Ui.dp(a, 12);
        box.addView(btns, bl);

        dref[0] = Ui.sheet(a, box);
        dref[0].show();

        // список приложений грузим в фоне: иконки читаются заметно дольше, чем рисуется окно
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                PackageManager pm = a.getPackageManager();
                Intent main = new Intent(Intent.ACTION_MAIN);
                main.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
                Map<String, Item> map = new HashMap<>();
                for (ResolveInfo ri : ris) {
                    String p = ri.activityInfo.packageName;
                    if (p.equals(a.getPackageName()) || map.containsKey(p)) continue;
                    Item it = new Item();
                    it.pkg = p;
                    it.label = String.valueOf(ri.loadLabel(pm));
                    it.icon = ri.loadIcon(pm);
                    map.put(p, it);
                }
                final List<Item> items = new ArrayList<>(map.values());
                for (String p : snapshot) {            // выбранные, которых нет в списке запуска, не теряем
                    if (!map.containsKey(p)) {
                        Item it = new Item();
                        it.pkg = p;
                        it.label = p;
                        it.icon = pm.getDefaultActivityIcon();
                        items.add(it);
                    }
                }
                Collections.sort(items, (x, y) -> {
                    boolean sx = snapshot.contains(x.pkg), sy = snapshot.contains(y.pkg);
                    if (sx != sy) return sx ? -1 : 1;
                    return x.label.compareToIgnoreCase(y.label);
                });
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        all.addAll(items);
                        filter.run();
                        loading.setVisibility(View.GONE);
                        list.setVisibility(View.VISIBLE);
                    }
                });
            }
        }, "mvv-apps");
        t.setDaemon(true);
        t.start();
    }
}
