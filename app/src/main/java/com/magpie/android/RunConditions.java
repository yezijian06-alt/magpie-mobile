package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 「运行条件」：识别当前手机品牌，逐项检查后台被限制的原因，并给出直接跳转的入口。
 *
 * <p>为什么要有它：网关被杀/被冻结的根因在各家 ROM 里都不一样（OPPO 的「睡眠待机优化」、
 * 小米的「省电策略」、华为的「应用启动管理」……），用户在自己手机里找不到那几项设置。
 * 这里把能自动查的查出来，查不到的写成品牌专属路径，配「去设置」一键跳过去。
 *
 * <p>查得到的（真正读取系统状态）：
 * <ul>
 *   <li>电池优化是否已豁免（PowerManager.isIgnoringBatteryOptimizations）</li>
 *   <li>通知是否开启（NotificationManager.areNotificationsEnabled）</li>
 *   <li>后台是否被系统限制（ActivityManager.isBackgroundRestricted，API 28+）</li>
 *   <li>系统省电模式是否打开</li>
 *   <li>网关前台服务当前是否在运行</li>
 * </ul>
 * 查不到的（各家私有开关，没有公开 API）：「自启动」「关联启动」「后台运行」——
 * 这些只能给路径让用户自己确认。
 */
final class RunConditions {

    /** 0 = 已满足；1 = 有问题；2 = 查不到，需要用户自己确认。 */
    static final int OK = 0, WARN = 1, UNKNOWN = 2;

    static final class Check {
        final String name;
        int state;
        String hint;
        Intent action;
        String actionLabel;
        String manualHint;
        String kind;

        Check(String name, int state, String hint) {
            this.name = name;
            this.state = state;
            this.hint = hint;
        }
    }

    private RunConditions() {
    }

    // ------------------------------------------------------------------
    // 机型识别
    // ------------------------------------------------------------------

    static String brandOf() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        if (m.isEmpty()) {
            return "Android";
        }
        return m.substring(0, 1).toUpperCase(Locale.US) + m.substring(1);
    }

    static String deviceLabel() {
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        return brandOf() + " " + model + " · Android " + Build.VERSION.RELEASE;
    }

    /** 按品牌与 Android 版本给「后台保活」的具体设置路径（荣耀与华为分开）。 */
    static String[] brandGuide() {
        String b = brandOf().toLowerCase(Locale.US);
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (b.contains("vivo") || b.contains("iqoo")) {
            lines.add("① 后台高耗电（关键）：设置 → 电池 → 后台耗电管理（部分版本在「更多设置」或 i管家 → 省电管理）→ Magpie 纯净版 → 允许后台高耗电");
            lines.add("② 自启动：i管家 → 应用管理 → 权限管理 → 自启动 → Magpie 纯净版（或 设置 → 应用与权限 → 权限管理 → 自启动）");
            lines.add("③ 后台联网：i管家 → 流量管理/联网管理 → Magpie 纯净版 → 允许 WLAN、移动数据及后台联网");
            lines.add("④ 电池优化白名单：设置 → 电池 → 更多设置 → 电池优化 → Magpie 纯净版 → 不优化（或点上方「去豁免」）");
            lines.add("⑤ 最近任务加锁：多任务界面下拉 Magpie 卡片出现锁头；睡眠模式/熄屏断网：设置 → 电池 → 更多设置 → 关闭或加白名单");
        } else if (b.contains("oppo") || b.contains("realme") || b.contains("oneplus")
                || b.contains("oplus")) {
            lines.add("① 设置 → 电池 → 应用耗电管理 → Magpie 纯净版：允许后台运行 / 自启动 / 关联启动");
            lines.add("② 设置 → 电池 → 更多设置（高级设置）→ 睡眠待机优化：关闭（或把 Magpie 加入不受限制）");
            lines.add("③ 设置 → 电池 → 应用速冻：把 Magpie 纯净版移出速冻名单");
            lines.add("④ 多任务界面下拉 Magpie 卡片（或点 ⋮）→ 锁定");
        } else if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            lines.add("① 设置 → 应用设置 → 应用管理 → Magpie 纯净版 → 省电策略：无限制（HyperOS 2/3 在 设置 → 电池 → 应用省电策略）");
            lines.add("② 同一页 → 允许自启动 / 允许后台活动；手机管家 → 自启动管理确认开启");
            lines.add("③ 应用信息 → 联网控制：勾选 WLAN 与移动数据");
            lines.add("④ 多任务界面长按或下拉 Magpie 卡片 → 锁定（小锁图标）");
        } else if (b.contains("honor")) {
            lines.add("① 荣耀 MagicOS：设置 → 应用 → 应用启动管理 → Magpie 纯净版 → 关闭「自动管理」改手动管理");
            lines.add("② 手动管理里三项全勾：允许自启动 / 允许关联启动 / 允许后台活动");
            lines.add("③ 设置 → 电池 → 更多电池设置 → 休眠时始终保持网络连接：开启");
            lines.add("④ 多任务界面下拉 Magpie 卡片 → 锁定");
        } else if (b.contains("huawei")) {
            lines.add("① 华为 HarmonyOS/EMUI：设置 → 应用和服务 → 应用启动管理（或手机管家 → 应用启动管理）→ Magpie 纯净版 → 手动管理");
            lines.add("② 手动管理里打开：允许自启动 / 允许关联启动 / 允许后台活动");
            lines.add("③ 设置 → 电池 → 更多电池设置 → 休眠时始终保持网络连接：开启");
            lines.add("④ 多任务界面下拉 Magpie 卡片 → 锁定");
        } else if (b.contains("samsung")) {
            lines.add("① 设置 → 电池 → 后台使用限制 → 「永不休眠的应用」：加入 Magpie 纯净版（勿放进休眠/深度休眠应用）");
            lines.add("② 设置 → 应用程序 → Magpie 纯净版 → 电池 → 不受限制");
        } else {
            lines.add("① 设置 → 应用 → Magpie 纯净版 → 电池：设为「无限制 / 不优化」");
            lines.add("② 允许后台活动；最近任务锁定 Magpie 卡片避免被一键清理");
        }
        if (Build.VERSION.SDK_INT >= 31) {
            lines.add("版本限制（Android " + Build.VERSION.RELEASE + "）：Android 12+ 限制从后台启动前台服务（开机广播豁免但有厂商限制），首次启动或异常恢复后若未拉起，请打开 App 点「启动网关」。");
        }
        if (Build.VERSION.SDK_INT >= 33) {
            lines.add("通知权限：Android 13+ 通知为运行时权限；通知被关不会直接停前台服务，但看不到「运行中/异常恢复」状态和「停止网关」按钮。");
        }
        if (Build.VERSION.SDK_INT >= 34) {
            lines.add("FGS 规则：Android 14/15 对前台服务类型与启动时限更严格，本应用声明 specialUse 类型托管本机内核；系统「强行停止」后按规则不会自动恢复，需手动启动。");
        }
        return lines.toArray(new String[0]);
    }

    /** 统一的安全跳转（含手动路径回退），供 RunConditions 与 KeepAliveCenter 共用。 */
    static void openCheck(Activity act, Check c) {
        if (act == null || c == null) {
            return;
        }
        if ("autostart".equals(c.kind)) {
            ReviveGuide.openAutostart(act);
            return;
        }
        if ("bg".equals(c.kind)) {
            ReviveGuide.openBrandBgSettings(act);
            return;
        }
        ReviveGuide.tryStart(c.action, act, c.manualHint);
    }

    // ------------------------------------------------------------------
    // 检查项
    // ------------------------------------------------------------------

    private static Intent appDetails(Context ctx) {
        try {
            return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + ctx.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } catch (Throwable t) {
            return null;
        }
    }

    static List<Check> checks(Context ctx) {
        List<Check> out = new ArrayList<>();

        // 1) 电池优化豁免
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean ok = Build.VERSION.SDK_INT >= 23 && pm != null
                    && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            Check c = new Check("Android 电池优化豁免", ok ? OK : WARN,
                    ok ? "已豁免 Android 电池优化，可降低标准省电限制；厂商后台策略仍需单独确认"
                            : "Android 电池优化尚未豁免；建议豁免以降低息屏限制风险（不保证厂商策略放行）");
            if (!ok) {
                try {
                    c.action = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + ctx.getPackageName()));
                    c.actionLabel = "去豁免";
                } catch (Throwable ignored) {
                }
            }
            out.add(c);
        } catch (Throwable ignored) {
        }

        // 2) 通知
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean ok = nm != null && nm.areNotificationsEnabled();
            Check c = new Check("通知权限", ok ? OK : WARN,
                    ok ? "通知允许显示，方便查看网关前台服务状态和异常恢复提醒"
                            : "通知关闭不等于前台服务一定停止；但状态与异常恢复提醒可能看不到");
            if (!ok) {
                try {
                    c.action = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.actionLabel = "去开启";
                } catch (Throwable ignored) {
                }
            }
            out.add(c);
        } catch (Throwable ignored) {
        }

        // 3) 系统是否限制了后台（API 28+）
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager)
                        ctx.getSystemService(Context.ACTIVITY_SERVICE);
                boolean restricted = am != null && am.isBackgroundRestricted();
                Check c = new Check("系统后台限制", restricted ? WARN : OK,
                        restricted ? "Android 报告本应用受到后台限制；这可能影响后台运行"
                                : "Android 未报告标准后台限制；厂商自有策略仍可能另有限制");
                if (restricted) {
                    c.action = appDetails(ctx);
                    c.actionLabel = "去设置";
                }
                out.add(c);
            } catch (Throwable ignored) {
            }
        }

        // 4) 省电模式
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean saver = pm != null && pm.isPowerSaveMode();
            Check c = new Check("省电模式", saver ? WARN : OK,
                    saver ? "系统开着省电模式，会限制后台网络和唤醒"
                            : "没开省电模式");
            if (saver) {
                try {
                    c.action = new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.actionLabel = "去设置";
                } catch (Throwable ignored) {
                }
            }
            out.add(c);
        } catch (Throwable ignored) {
        }

        // 5) 网关前台服务
        boolean ready = GatewayService.isReady();
        boolean alive = GatewayService.isAlive();
        boolean starting = GatewayService.isStarting();
        String gwHint;
        int gwState;
        if (ready) {
            gwState = OK;
            gwHint = "网关正在运行";
        } else if (starting) {
            gwState = WARN;
            gwHint = "网关正在启动，稍等一会儿";
        } else if (alive) {
            gwState = WARN;
            gwHint = "进程还在但网关没起来，去「重启网关」试试";
        } else {
            gwState = WARN;
            gwHint = "网关没有在运行";
        }
        out.add(new Check("网关状态", gwState, gwHint));

        // 6) 悬浮球保活（能查）
        boolean ball = Prefs.ballEnabled(ctx);
        out.add(new Check("悬浮球保活", ball ? OK : UNKNOWN,
                ball ? "已开启；可能改善部分系统的后台处理，但不保证免于冻结或回收"
                        : "未开启。部分机型上可能有帮助，但效果因系统版本而异（菜单 → 保活）"));

        // 7~9) 各家私有开关：查不到，只能给路径
        Check auto = new Check("自启动 / 关联启动", UNKNOWN,
                "系统不提供查询接口，请手动确认。手动路径：" + ReviveGuide.manualAutostartPath());
        auto.kind = "autostart";
        auto.actionLabel = "去自启动设置";
        auto.manualHint = ReviveGuide.manualAutostartPath();
        out.add(auto);

        String brandLower = brandOf().toLowerCase(Locale.US);
        if (brandLower.contains("vivo") || brandLower.contains("iqoo")) {
            Check hp = new Check("OriginOS 后台高耗电与后台联网", UNKNOWN,
                    "vivo/iQOO 后台管控重点在「电池 → 后台耗电管理 → 允许后台高耗电」，以及 i管家联网管理允许后台联网");
            hp.kind = "bg";
            hp.actionLabel = "查看指引";
            out.add(hp);
        } else if (brandLower.contains("oppo") || brandLower.contains("realme") || brandLower.contains("oneplus")) {
            Check slp = new Check("睡眠待机优化 / 应用速冻", UNKNOWN,
                    "ColorOS 息屏后可能进入睡眠待机优化或应用速冻，需在电池设置里对本应用关闭");
            slp.kind = "bg";
            slp.actionLabel = "查看指引";
            out.add(slp);
        } else if (brandLower.contains("honor") || brandLower.contains("huawei")
                || brandLower.contains("samsung") || brandLower.contains("xiaomi")) {
            Check more = new Check("厂商后台省电策略指引", UNKNOWN,
                    "点右侧按钮查看本品牌（荣耀/华为/三星/小米已分别适配）的完整设置路径与直达尝试");
            more.kind = "bg";
            more.actionLabel = "查看指引";
            out.add(more);
        }

        if (Build.VERSION.SDK_INT >= 31) {
            Check fgs = new Check("Android 12+ 后台启动限制", UNKNOWN,
                    "Android " + Build.VERSION.RELEASE + " 限制在后台启动前台服务：开机自启受系统临时豁免与厂商策略影响；若后台恢复失败，通知会提示手动启动");
            fgs.kind = "bg";
            fgs.actionLabel = "查看说明";
            out.add(fgs);
        }

        Check kill = new Check("最近任务加锁", UNKNOWN,
                "部分 ROM 在最近任务里划掉卡片会连带清理后台服务；可在多任务界面下拉/长按卡片加锁");
        out.add(kill);

        return out;
    }

    // ------------------------------------------------------------------
    // 界面
    // ------------------------------------------------------------------

    static void show(final Activity act, final Ui ui) {
        show(act, ui, null);
    }

    /** @param host 返回设置页时要用它分发点击；为 null 时返回键只关掉本页。 */
    static void show(final Activity act, final Ui ui, final MenuSheet.Host host) {
        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        // 返回
        LinearLayout bar = ui.row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, ui.dp(2), 0, ui.dp(8));
        android.widget.ImageView back = ui.icon(R.drawable.ic_chevron_right, M3.ON_SURFACE, 20);
        back.setRotation(180f);
        LinearLayout backHit = ui.row();
        backHit.setGravity(Gravity.CENTER);
        backHit.setPadding(ui.dp(4), ui.dp(8), ui.dp(12), ui.dp(8));
        backHit.setClickable(true);
        backHit.setFocusable(true);
        backHit.addView(back, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        backHit.setOnClickListener(v -> {
            dialog.dismiss();
            if (host != null) {
                MenuAllSheet.show(act, ui, host);
            }
        });
        bar.addView(backHit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = ui.text("运行条件", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(4);
        bar.addView(title, tlp);
        // 重新检查按钮：从系统设置返回后刷新权限状态
        TextView refresh = ui.text("刷新", Ui.SP_BODY, M3.PRIMARY, true);
        refresh.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        refresh.setOnClickListener(v -> {
            dialog.dismiss();
            show(act, ui, host);
        });
        bar.addView(refresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(bar);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = ui.column();
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 机型
        TextView dev = ui.text(deviceLabel(), 13, M3.ON_SURFACE_VARIANT, false);
        dev.setPadding(ui.dp(8), 0, 0, ui.dp(8));
        list.addView(dev);

        // 检查结果
        List<Check> list2 = checks(act);
        LinearLayout card = ui.column();
        card.setBackground(ui.card(18));
        for (int i = 0; i < list2.size(); i++) {
            if (i > 0) {
                card.addView(divider(act, ui));
            }
            card.addView(checkRow(act, ui, dialog, list2.get(i)));
        }
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        list.addView(card, clp2);

        // 品牌专属路径
        TextView gh = ui.text("按你这台手机，需要确认这些", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, true);
        gh.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.setMargins(ui.dp(8), ui.dp(16), 0, ui.dp(8));
        list.addView(gh, glp);

        LinearLayout guide = ui.column();
        guide.setBackground(ui.card(18));
        guide.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        for (String line : brandGuide()) {
            TextView t = ui.text(line, Ui.SP_BODY, M3.ON_SURFACE, false);
            t.setLineSpacing(ui.dp(4), 1f);
            t.setLayoutParams(ui.matchWrap(6));
            guide.addView(t);
        }
        TextView manual = ui.text("上面的厂商开关无法由 Android 通用接口读取，请手动确认；显示已开启不代表 ROM 一定按时执行后台任务。设置名称随 OriginOS / HyperOS / MIUI / MagicOS / HarmonyOS / ColorOS / One UI 版本变化，无法直达时会回退到应用详情并给出手动路径。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        manual.setLineSpacing(ui.dp(2), 1f);
        manual.setLayoutParams(ui.matchWrap(8));
        guide.addView(manual);
        LinearLayout.LayoutParams glp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        list.addView(guide, glp2);

        TextView tip = ui.text("每次更新 App（尤其是卸载重装过的）都要回来重新看一遍 —— "
                + "很多系统会在应用更新后把这些权限重置成默认值。", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        tip.setLineSpacing(ui.dp(4), 1f);
        LinearLayout.LayoutParams tlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp2.setMargins(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(8));
        list.addView(tip, tlp2);

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                d.dismiss();
                if (host != null) {
                    MenuAllSheet.show(act, ui, host);
                }
            }
            return true;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        Ui.setupImmersiveDialog(dialog, ui);
        dialog.show();
        Ui.installDialogInsets(root, ui, 16, 12, 16);
    }

    private static View divider(Activity act, Ui ui) {
        View line = new View(act);
        line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.leftMargin = ui.dp(50);
        line.setLayoutParams(lp);
        return line;
    }

    private static View checkRow(final Activity act, final Ui ui, final Dialog parent,
                                 final Check c) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12));

        // 状态点：绿=OK、橙=有问题、灰=查不到
        int color = c.state == OK ? M3.TERTIARY
                : c.state == WARN ? M3.ERROR : M3.OUTLINE_VARIANT;
        View dot = new View(act);
        dot.setBackground(ui.round(ui.col(color), 999));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dlp.rightMargin = ui.dp(12);
        dlp.gravity = Gravity.CENTER_VERTICAL;
        row.addView(dot, dlp);

        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = ui.text(c.name, Ui.SP_TITLE, M3.ON_SURFACE, false);
        texts.addView(name);
        TextView hint = ui.text(c.hint, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        hint.setLineSpacing(ui.dp(1.5f), 1f);
        hint.setLayoutParams(ui.matchWrap(2));
        texts.addView(hint);

        if (c.action != null || c.kind != null) {
            TextView go = ui.text(c.actionLabel == null ? "去设置" : c.actionLabel,
                    Ui.SP_BODY, M3.PRIMARY, true);
            go.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
            go.setOnClickListener(v -> openCheck(act, c));
            LinearLayout.LayoutParams glp = ui.wrap();
            glp.leftMargin = ui.dp(8);
            row.addView(go, glp);
        }
        return row;
    }
}
