package com.handmade.devinfo;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private LinearLayout container;
    private TextView subtitle;
    private List<InfoCollector.Section> data;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        container = findViewById(R.id.container);
        ((TextView) findViewById(R.id.ver)).setText(getString(R.string.build_version));
        subtitle = findViewById(R.id.subtitle);

        findViewById(R.id.btn_copy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyAll();
            }
        });
        findViewById(R.id.btn_refresh).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                render();
            }
        });

        // Shizuku 授权结果回调
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(permListener);
            // binder 是异步到的，等它就绪再判断要不要授权
            rikka.shizuku.Shizuku.addBinderReceivedListenerSticky(binderListener);
        } catch (Throwable ignored) {
        }

        findViewById(R.id.btn_shizuku).setOnClickListener(v -> askShizuku());

        render();
    }

    private static final int REQ_SHIZUKU = 100;

    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener permListener =
            (requestCode, grantResult) -> {
                if (requestCode != REQ_SHIZUKU) return;
                runOnUiThread(() -> {
                    Toast.makeText(this, grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED
                            ? "Shizuku 已授权，正在重新读取" : "Shizuku 授权被拒绝，序列号仍然读不到",
                            Toast.LENGTH_LONG).show();
                    render();
                });
            };

    private final rikka.shizuku.Shizuku.OnBinderReceivedListener binderListener = () -> {
        runOnUiThread(() -> {
            askShizukuIfNeeded();
            render();
        });
    };

    /** 只在第一次启动主动问一次，之后要点「授权」按钮才问，免得每次开机都弹 */
    private void askShizukuIfNeeded() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) return;
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            android.content.SharedPreferences sp = getSharedPreferences("sz", MODE_PRIVATE);
            if (sp.getBoolean("asked", false)) return;
            sp.edit().putBoolean("asked", true).apply();
            rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable ignored) {
        }
    }

    /** 手动点「授权」按钮 */
    private void askShizuku() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) {
                Toast.makeText(this, "Shizuku 没在运行：先打开 Shizuku 并点「启动」",
                        Toast.LENGTH_LONG).show();
                return;
            }
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "已经授权过了", Toast.LENGTH_SHORT).show();
                render();
                return;
            }
            rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            Toast.makeText(this, "调用 Shizuku 失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        try {
            rikka.shizuku.Shizuku.removeRequestPermissionResultListener(permListener);
            rikka.shizuku.Shizuku.removeBinderReceivedListener(binderListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private int renderSeq = 0;

    private void render() {
        final int seq = ++renderSeq;
        subtitle.setText("正在读取…");
        // 采集放后台：万一某个系统接口卡住，也不会让界面无响应
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<InfoCollector.Section> result;
            try {
                result = InfoCollector.collect(app);
            } catch (Throwable t) {
                result = new java.util.ArrayList<>();
                InfoCollector.Section e = new InfoCollector.Section("读取异常");
                e.add("异常", String.valueOf(t));
                result.add(e);
            }
            final List<InfoCollector.Section> r = result;
            runOnUiThread(() -> {
                if (seq != renderSeq) return;   // 已经有更新的一轮在读，丢掉这次的结果
                data = r;
                draw();
            });
        }, "devinfo-collect").start();
    }

    private void draw() {
        if (isFinishing() || isDestroyed()) return;
        try {
            container.removeAllViews();
            for (InfoCollector.Section s : data) {
                container.addView(buildCard(s));
            }
            int items = 0;
            for (InfoCollector.Section s : data) items += s.items.size();
            subtitle.setText(data.size() + " 组 · " + items + " 项 · "
                    + new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()) + " 读取");
        } catch (Throwable t) {
            subtitle.setText("渲染失败：" + t);
        }
    }

    private View buildCard(InfoCollector.Section section) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(16), dp(14), dp(16), dp(10));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);

        TextView title = new TextView(this);
        title.setText(section.title);
        title.setTextColor(0xFF22D3EE);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.06f);
        title.setPadding(0, 0, 0, dp(8));
        card.addView(title);

        for (int i = 0; i < section.items.size(); i++) {
            InfoCollector.Item item = section.items.get(i);
            card.addView(buildRow(item));
            if (i != section.items.size() - 1) {
                View line = new View(this);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1);
                line.setLayoutParams(llp);
                line.setBackgroundColor(0xFF1B2740);
                card.addView(line);
            }
        }
        return card;
    }

    private View buildRow(InfoCollector.Item item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));

        TextView label = new TextView(this);
        label.setText(item.label);
        label.setTextColor(0xFF8FA3BF);
        label.setTextSize(13);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.rightMargin = dp(14);
        label.setLayoutParams(llp);
        label.setSingleLine(true);

        TextView value = new TextView(this);
        value.setText(item.value);
        value.setTextColor(0xFFE2E8F0);
        value.setTextSize(14);
        value.setGravity(Gravity.END);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        value.setLayoutParams(vlp);

        row.addView(label);
        row.addView(value);
        return row;
    }

    private void copyAll() {
        if (data == null || data.isEmpty()) {
            Toast.makeText(this, "还在读取，等一秒再点复制", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("设备看板 ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(new Date())).append("\n");
        for (InfoCollector.Section s : data) {
            sb.append("\n【").append(s.title).append("】\n");
            for (InfoCollector.Item i : s.items) {
                sb.append(i.label).append("：").append(i.value).append("\n");
            }
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("设备信息", sb.toString()));
            Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}