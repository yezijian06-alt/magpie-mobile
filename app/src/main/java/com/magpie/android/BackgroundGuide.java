package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 首次安装后的后台保活引导：通知权限 → 电池优化 →（小米）手动步骤。
 *
 * <p>每一步都能跳到对应的系统设置页；允许「以后再说」与「不再提示」。
 * 引导只是减少系统限制后台的概率，**不承诺**网关永不被杀。
 */
public final class BackgroundGuide {

    private BackgroundGuide() {
    }

    /** @param entry true=从设置页进入（底部按钮是“完成”）；false=首次启动（含以后再说/不再提示）。 */
    public static void show(Activity activity, boolean entry) {
        int[] c = M3.current(activity);

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        box.setPadding(pad, dp(activity, 4), pad, 0);

        LinearLayout rowN = step(activity, c,
                activity.getString(R.string.background_guide_notifications),
                activity.getString(R.string.background_guide_notifications_hint),
                activity.getString(R.string.background_guide_open),
                () -> openNotificationSettings(activity));
        box.addView(rowN);

        LinearLayout rowB = step(activity, c,
                activity.getString(R.string.background_guide_battery),
                activity.getString(R.string.background_guide_battery_hint),
                activity.getString(R.string.background_guide_open),
                () -> openBatterySettings(activity));
        box.addView(rowB);

        String brand = (Build.BRAND == null ? "" : Build.BRAND) + " "
                + (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);
        String bl = brand.toLowerCase(java.util.Locale.US);
        String xTitle;
        String xHint;
        if (bl.contains("vivo") || bl.contains("iqoo")) {
            xTitle = "OriginOS / iQOO 后台高耗电与自启动";
            xHint = "关键：设置 → 电池 → 后台耗电管理（或 i管家 → 省电管理）→ Magpie 纯净版 → 允许后台高耗电；"
                    + "并在 i管家 → 权限管理 → 自启动 开启、联网管理允许后台联网。";
        } else if (bl.contains("xiaomi") || bl.contains("redmi") || bl.contains("poco")) {
            xTitle = activity.getString(R.string.background_guide_xiaomi);
            xHint = activity.getString(R.string.background_guide_xiaomi_hint);
        } else if (bl.contains("honor")) {
            xTitle = "荣耀 MagicOS 应用启动管理";
            xHint = "设置 → 应用 → 应用启动管理 → Magpie 纯净版 → 关闭自动管理，勾选允许自启动/关联启动/后台活动。";
        } else if (bl.contains("huawei")) {
            xTitle = "华为 HarmonyOS / EMUI 应用启动管理";
            xHint = "手机管家 → 应用启动管理（或 设置 → 应用和服务）→ Magpie 纯净版 → 手动管理三项全开。";
        } else if (bl.contains("oppo") || bl.contains("oneplus") || bl.contains("realme")) {
            xTitle = "ColorOS 耗电管理与睡眠待机优化";
            xHint = "设置 → 电池 → 应用耗电管理 → Magpie 纯净版 → 允许后台运行；关闭睡眠待机优化、移出应用速冻。";
        } else {
            xTitle = "品牌后台运行设置";
            xHint = "系统不提供通用接口核验厂商自启动/省电策略。请确认电池优化设为「无限制」，并在多任务界面锁定卡片。";
        }
        LinearLayout rowX = step(activity, c, xTitle, xHint, null, null);
        if (!bl.contains("xiaomi") && !bl.contains("redmi")) {
            LinearLayout brandBtn = step(activity, c, "厂商后台高耗电 / 自启动详细指引", null,
                    "查看并跳转厂商设置", () -> ReviveGuide.openBrandBgSettings(activity));
            box.addView(brandBtn);
        }
        box.addView(rowX);

        TextView note = new TextView(activity);
        note.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(activity, 11f));
        note.setTextColor(c[M3.OUTLINE]);
        note.setText(R.string.lan_security);
        note.setPadding(0, dp(activity, 12), 0, 0);
        box.addView(note);

        AlertDialog dlg = new AlertDialog.Builder(activity)
                .setTitle(R.string.background_guide_title)
                .setMessage(R.string.background_guide_intro)
                .setView(Ui.cappedScroll(activity, box, 0.58f))
                .setNegativeButton(entry
                        ? R.string.background_guide_done
                        : R.string.background_guide_later, null)
                .setPositiveButton(entry
                        ? android.R.string.ok
                        : R.string.background_guide_never,
                        (d, w) -> Prefs.setBackgroundGuideSeen(activity, true))
                .create();
        style(dlg, c);
        dlg.show();
        // “不再提示”只在首次引导里出现；从设置页进入时不动已读标记
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Prefs.setBackgroundGuideSeen(activity, true);
            dlg.dismiss();
        });
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            // "以后再说"只关闭本次，不写永久标记；"不再提示"才写
            if (entry) {
                // 从设置页进入："完成"只关闭，不动已读标记
            } else {
                // 首次引导："以后再说"不写永久标记，下次还会提醒
            }
            dlg.dismiss();
        });
    }

    /** 首次打开 App 时使用：只有一次，之后被“以后再说/不再提示”关掉。 */
    static void maybeShowOnLaunch(Activity activity) {
        if (!Prefs.backgroundGuideSeen(activity)) {
            show(activity, false);
        }
    }

    private static LinearLayout step(Activity activity, int[] c, String title,
                                     String hint, String action, Runnable onAction) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 10);
        row.setLayoutParams(lp);

        TextView t = new TextView(activity);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(activity, 13.5f));
        t.setTextColor(c[M3.ON_SURFACE]);
        t.setText(I18n.t(title));
        row.addView(t);

        TextView h = new TextView(activity);
        h.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(activity, 12f));
        h.setTextColor(c[M3.ON_SURFACE_VARIANT]);
        h.setText(I18n.t(hint));
        row.addView(h);

        if (action != null && onAction != null) {
            TextView go = new TextView(activity);
            go.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(activity, 12.5f));
            go.setTextColor(c[M3.PRIMARY]);
            go.setText(I18n.t(action));
            go.setPadding(0, dp(activity, 4), 0, 0);
            go.setOnClickListener(v -> onAction.run());
            row.addView(go);
        }
        return row;
    }

    private static void style(AlertDialog dlg, int[] c) {
        int stroke = (c[M3.PRIMARY] & 0x00FFFFFF) | 0x52000000;
        android.graphics.drawable.GradientDrawable dbg =
                new android.graphics.drawable.GradientDrawable();
        dbg.setColor(M3.pageBg(dlg.getContext(), c));
        dbg.setCornerRadius(dp(dlg.getContext(), 28));
        dbg.setStroke(Math.max(1, dp(dlg.getContext(), 2)), stroke);
        android.graphics.drawable.GradientDrawable btnBg =
                new android.graphics.drawable.GradientDrawable();
        btnBg.setColor(0x00000000);
        btnBg.setCornerRadius(dp(dlg.getContext(), 999));
        btnBg.setStroke(Math.max(1, dp(dlg.getContext(), 1)), stroke);
        dlg.setOnShowListener(x -> {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(dbg);
            }
            for (int id : new int[]{AlertDialog.BUTTON_POSITIVE,
                    AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE}) {
                android.widget.Button b = dlg.getButton(id);
                if (b != null) {
                    b.setTextColor(c[M3.PRIMARY]);
                    b.setBackground(btnBg);
                }
            }
        });
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static void openNotificationSettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
            ctx.startActivity(i);
        } catch (Exception e) {
            ctx.startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private static void openBatterySettings(Context ctx) {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + ctx.getPackageName())));
        } catch (Exception e) {
            ctx.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }
}
