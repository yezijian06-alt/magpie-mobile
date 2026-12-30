package com.magpie.android;

import android.app.Activity;
import android.app.NotificationManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The three things worth touching on a phone: which port the gateway listens
 * on, whether it is reachable from other devices on the same Wi-Fi, and
 * where magpie looks for its own updates.
 *
 * <p>外观部分只有一处真来源：{@link M3} 令牌表。莫奈开关只决定令牌从系统取
 * 还是从八套种子色生成，页面自己不留任何硬编码颜色。
 *
 * Nothing here is written to magpie's own settings.json — the port and the
 * bind address are handed over as MAGPIE_ADDR when GatewayService starts
 * magpie, and everything else lives in magpie's portable data directory.
 */
public class SettingsActivity extends I18nActivity {

    private EditText port;
    private RadioGroup unitsGroup;
    private RadioGroup themeGroup;
    /** 释放时机药丸列表（选中态由 Ui.pillGroup 维护，这里只记下标）。 */
    private LinearLayout webReleasePills;
    /** 当前选中的释放档位：0 从不 / 1 十分钟 / 2 十五 / 3 三十 / 4 自定义。 */
    private int webReleaseSelected;
    private EditText webReleaseCustomMinutes;

    private int[] c;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        c = M3.current(this);

        // 沉浸模式下自己让出状态栏，否则第一行被时间和电量压住
        int sbId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (sbId > 0) {
            View page = findViewById(R.id.settings_root);
            page.setPadding(page.getPaddingLeft(),
                    getResources().getDimensionPixelSize(sbId) + page.getPaddingTop(),
                    page.getPaddingRight(), page.getPaddingBottom());
        }

        port = findViewById(R.id.port);
        webReleaseCustomMinutes = findViewById(R.id.web_release_custom_minutes);
        setupWebReleasePicker();
        findViewById(R.id.open_notification_settings).setOnClickListener(v -> openNotificationSettings());
        findViewById(R.id.open_battery_settings).setOnClickListener(v -> openBatterySettings());
        findViewById(R.id.open_background_guide).setOnClickListener(v ->
                BackgroundGuide.show(SettingsActivity.this, false));

        port.setText(String.valueOf(Prefs.port(this)));
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);

        // 「允许局域网访问」已移到原生设置页（设置 → 网关），这里不再有入口。

        // 外观：深色 / 浅色 / 跟随系统
        // 外观：分段控件（跟随系统 / 深色 / 浅色）。
        // 原来是三个 RadioButton 平铺 —— 灰色圆圈 + 文字，占一整行且不精致；
        // 分段控件把状态压成一行，选中格白底凸起，深浅主题下都看得清。
        int tm = Prefs.themeMode(this);
        LinearLayout themeSlot = findViewById(R.id.theme_slot);
        final Ui lui = new Ui(this);
        themeSlot.addView(lui.segmented(
                new String[]{"跟随系统", "深色", "浅色"},
                tm == 1 ? 1 : tm == 2 ? 2 : 0,
                idx -> {
                    int mode = idx == 1 ? 1 : idx == 2 ? 2 : 0;
                    if (mode == Prefs.themeMode(SettingsActivity.this)) {
                        return;
                    }
                    Prefs.setThemeMode(SettingsActivity.this, mode);
                    recreate();
                }));

        // 语言：跟随系统 / 简体中文 / English。切换后整页重建，其它页面回前台时也会重建。
        LinearLayout languageSlot = findViewById(R.id.language_slot);
        languageSlot.addView(lui.segmented(
                new String[]{getString(R.string.language_system),
                        getString(R.string.language_zh), getString(R.string.language_en)},
                Prefs.languageMode(this),
                idx -> {
                    if (idx == Prefs.languageMode(SettingsActivity.this)) {
                        return;
                    }
                    Prefs.setLanguageMode(SettingsActivity.this, idx);
                    I18n.refresh(SettingsActivity.this);
                    try {
                        GatewayService.createChannel(SettingsActivity.this);
                    } catch (Throwable ignored) {
                    }
                    try {
                        MagpieWidgetProvider.refresh(SettingsActivity.this);
                    } catch (Throwable ignored) {
                    }
                    recreate();
                }));

        // 数字单位：英文 K/M/B ↔ 中文 万/亿，选了立刻生效
        // 数字单位：分段控件（K/M/B ↔ 万/亿），选了立刻生效。
        LinearLayout unitsSlot = findViewById(R.id.units_slot);
        unitsSlot.addView(new Ui(this).segmented(
                new String[]{"K / M / B", "万 / 亿"},
                Prefs.unitMode(this) == 1 ? 1 : 0,
                idx -> {
                    int mode = idx == 1 ? 1 : 0;
                    Prefs.setUnitMode(SettingsActivity.this, mode);
                    NativeData.setUnitMode(mode);
                }));

        // 货币符号：$ ↔ ¥。只换符号不换数值 —— 内核计价是美元，
        // 真要换算得接汇率，那是另一件事。
        LinearLayout currencySlot = findViewById(R.id.currency_slot);
        currencySlot.addView(new Ui(this).segmented(
                new String[]{"$ 美元", "¥ 人民币"},
                Prefs.currencyMode(this) == 1 ? 1 : 0,
                idx -> {
                    Prefs.setCurrencyMode(SettingsActivity.this, idx == 1 ? 1 : 0);
                    // 立刻重画整页，让费用数字跟着变
                    recreate();
                }));

        // 保存并重启网关。
        //
        // 旧版是「停网关 + 杀进程 + AlarmManager 延迟拉起 NativeHome」。Android 12+
        // 会拦截这种后台 Activity 启动（Android 15 实测 BAL_BLOCK），进程被杀后
        // App 不会回来、网关也不会在新端口重启。本页保存的端口 / 释放时间都由
        // GatewayService 启动时读取，直接按新值重启网关即可，无需杀进程。
        Button save = findViewById(R.id.save);
        save.setOnClickListener(v -> {
            if (!saveWebReleasePicker()) {
                return;
            }
            Prefs.setPort(SettingsActivity.this, port.getText().toString());
            GatewayService.restartUser(SettingsActivity.this);
            setResult(RESULT_OK);
            finish();
        });

        // 「立即重启网关」：不停 App，只重启网关进程，改动立刻生效
        Button restart = findViewById(R.id.restart);
        restart.setOnClickListener(v -> {
            if (!saveWebReleasePicker()) {
                return;
            }
            Prefs.setPort(SettingsActivity.this, port.getText().toString());
            GatewayService.restart(SettingsActivity.this);
            setResult(RESULT_OK);
            finish();
        });

        // 纯净版：已移除蓝奏云下载入口与原版 APK 自动检查。

        paint();
    }

    /** 后台 WebView 释放时间：0/15/30/用户自定义分钟。 */
    /**
     * 后台释放管理页 WebView 的时机：五档，用药丸列表而不是 RadioButton。
     *
     * <p>五个圆圈竖排像表单；药丸靠整行填充表达选中，点哪行都是一次大目标点击，
     * 也顺手把「自定义」那档的输入框显隐挂到同一条回调上。
     */
    private void setupWebReleasePicker() {
        int minutes = Prefs.webReleaseMinutes(this);
        int sel = minutes == 10 ? 1 : minutes == 15 ? 2 : minutes == 30 ? 3
                : minutes > 0 ? 4 : 0;
        if (sel == 4) {
            webReleaseCustomMinutes.setText(String.valueOf(minutes));
            webReleaseCustomMinutes.setVisibility(View.VISIBLE);
        }
        LinearLayout slot = findViewById(R.id.web_release_slot);
        final Ui ui = new Ui(this);
        final LinearLayout pills = ui.pillGroup(
                new String[]{"从不释放", "后台 10 分钟后释放", "后台 15 分钟后释放",
                        "后台 30 分钟后释放", "自定义时间"},
                sel,
                idx -> webReleaseCustomMinutes.setVisibility(
                        idx == 4 ? View.VISIBLE : View.GONE));
        slot.addView(pills);
        webReleasePills = pills;
        webReleaseSelected = sel;
    }

    private boolean saveWebReleasePicker() {
        int minutes = 0;
        int sel = webReleaseSelected;
        if (sel == 1) {
            minutes = 10;
        } else if (sel == 2) {
            minutes = 15;
        } else if (sel == 3) {
            minutes = 30;
        } else if (sel == 4) {
            try {
                minutes = Integer.parseInt(webReleaseCustomMinutes.getText().toString().trim());
            } catch (Exception ignored) {
                minutes = 0;
            }
            if (minutes < 1 || minutes > 1440) {
                I18n.toast(this, R.string.settings_web_custom_invalid, Toast.LENGTH_LONG).show();
                return false;
            }
        }
        Prefs.setWebReleaseMinutes(this, minutes);
        return true;
    }

    private void openNotificationSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    /** 打开「内核更新设置」页（更新渠道与官方内核更新源）。 */
    private void openUpdateSettings() {
        try {
            startActivity(new android.content.Intent(this, UpdateSettingsActivity.class));
        } catch (Throwable t) {
            I18n.toast(this, "打不开更新设置：" + t.getClass().getSimpleName(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** 给系统 AlertDialog 换 M3 底色，把标题/正文/按钮刷成对应前景。 */
    private void styleDialog(android.app.AlertDialog dlg) {
        int[] c = M3.current(this);
        int stroke = (c[M3.PRIMARY] & 0x00FFFFFF) | 0x52000000;
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(M3.pageBg(this, c));
        dbg.setCornerRadius(dp(28));
        dbg.setStroke(Math.max(1, dp(2)), stroke);
        dlg.setOnShowListener(x -> {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(dbg);
            }
            int titleId = getResources().getIdentifier("alertTitle", "id", "android");
            TextView title = titleId > 0 ? dlg.findViewById(titleId) : null;
            if (title != null) {
                title.setTextColor(c[M3.ON_SURFACE]);
            }
            TextView msg = dlg.findViewById(android.R.id.message);
            if (msg != null) {
                msg.setTextColor(c[M3.ON_SURFACE_VARIANT]);
            }
            GradientDrawable btnBg = new GradientDrawable();
            btnBg.setColor(0x00000000);
            btnBg.setCornerRadius(dp(999));
            btnBg.setStroke(Math.max(1, dp(1)), stroke);
            for (int id : new int[]{android.app.AlertDialog.BUTTON_POSITIVE,
                    android.app.AlertDialog.BUTTON_NEUTRAL,
                    android.app.AlertDialog.BUTTON_NEGATIVE}) {
                Button b = dlg.getButton(id);
                if (b != null) {
                    b.setTextColor(c[M3.PRIMARY]);
                    b.setBackground(btnBg);
                }
            }
        });
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            I18n.toast(this, url, Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------
    // M3 主题

    private void paint() {
        int surface = c[M3.SURFACE];
        findViewById(R.id.settings_root).setBackgroundColor(surface);
        TextView stTitle = ((TextView) findViewById(R.id.settings_title));
        stTitle.setTextColor(c[M3.ON_SURFACE]);
        stTitle.setTextSize(22f);
        stTitle.setTypeface(android.graphics.Typeface.create("sans-serif",
                android.graphics.Typeface.BOLD));
        applySansToTree(findViewById(R.id.settings_root));

        int[] cards = {R.id.card_port, R.id.card_background,
                R.id.card_background_guide, R.id.card_appearance, R.id.card_language,
                R.id.card_units,
                R.id.card_currency};
        for (int id : cards) {
            View card = findViewById(id);
            GradientDrawable bg = new GradientDrawable();
            // 以前这里用 pageBg —— 和页面底色完全一样，卡片等于隐形，
            // 整页看起来就是一片灰底上浮着裸露的文字。改成比页面亮一档的
            // 容器色 + 一圈极细描边，卡片才真的「浮」在浅灰底上。
            bg.setColor(c[M3.SURFACE_CONTAINER_LOWEST]);
            bg.setCornerRadius(dp(18));
            bg.setStroke(Math.max(1, dp(1)), c[M3.OUTLINE_VARIANT]);
            card.setBackground(bg);
        }

        int[] labels = {R.id.label_port, R.id.label_web_memory, R.id.label_background_guide,
                R.id.label_appearance, R.id.label_language, R.id.label_units, R.id.label_currency,
                };
        for (int id : labels) {
            ((TextView) findViewById(id)).setTextColor(c[M3.ON_SURFACE]);
        }
        int[] hints = {R.id.hint_port, R.id.hint_web_memory,
                R.id.hint_background_guide, R.id.hint_appearance, R.id.hint_language,
                R.id.hint_units,
                R.id.hint_currency};
        for (int id : hints) {
            ((TextView) findViewById(id)).setTextColor(c[M3.ON_SURFACE_VARIANT]);
        }

        field(port);
        field(webReleaseCustomMinutes);
        // 单选项已换成分段控件 / 药丸列表，选中态由 Ui 自己按令牌画，无需再 tint。

        // 镜像选择框已移到更新设置页，这里不再有

        outlined(findViewById(R.id.open_notification_settings));
        outlined(findViewById(R.id.open_battery_settings));
        outlined(findViewById(R.id.open_background_guide));

        filled(findViewById(R.id.save));
        tonal(findViewById(R.id.restart));
    }

    /** 输入框：M3 filled text field 的简化版。 */
    private void field(EditText e) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c[M3.SURFACE_CONTAINER_HIGHEST]);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), c[M3.OUTLINE_VARIANT]);
        e.setBackground(bg);
        e.setTextColor(c[M3.ON_SURFACE]);
        e.setHintTextColor(c[M3.ON_SURFACE_VARIANT]);
    }

    private void tintSwitch(Switch sw) {
        ColorStateList thumb = new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {-android.R.attr.state_checked}},
                new int[]{c[M3.ON_PRIMARY], c[M3.OUTLINE]});
        ColorStateList track = new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {-android.R.attr.state_checked}},
                new int[]{c[M3.PRIMARY], c[M3.SURFACE_CONTAINER_HIGHEST]});
        sw.setThumbTintList(thumb);
        sw.setTrackTintList(track);
    }


    private void applySansToTree(android.view.View v) {
        if (v instanceof TextView) {
            android.graphics.Typeface cur = ((TextView) v).getTypeface();
            boolean bold = cur != null && cur.isBold();
            if (v == findViewById(R.id.settings_title)) {
                bold = true;
            }
            ((TextView) v).setTypeface(android.graphics.Typeface.create(
                    "sans-serif", bold ? android.graphics.Typeface.BOLD
                            : android.graphics.Typeface.NORMAL));
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                applySansToTree(g.getChildAt(i));
            }
        }
    }

    private void outlined(Button b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c[M3.SURFACE_CONTAINER_LOWEST]);
        // 药丸：半径取高度的一半（按钮高 48dp），比 20dp 更饱满
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), c[M3.OUTLINE]);
        b.setBackground(bg);
        b.setTextColor(c[M3.PRIMARY]);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
    }

    /** M3 filled：primary 底 + on-primary 字。 */
    private void filled(Button b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c[M3.PRIMARY]);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setTextColor(c[M3.ON_PRIMARY]);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
    }

    /** M3 filled tonal：secondary container 底。 */
    private void tonal(Button b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c[M3.SECONDARY_CONTAINER]);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setTextColor(c[M3.ON_SECONDARY_CONTAINER]);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

}
