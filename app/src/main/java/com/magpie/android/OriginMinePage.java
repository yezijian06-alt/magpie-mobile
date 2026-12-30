package com.magpie.android;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * OriginOS「我的」页：收纳网关、脱敏、路由、保活、备份、插件、主题与关于等全部功能。
 */
final class OriginMinePage extends NativePage {

    private LinearLayout menuRoot;
    private NativePage embedded;
    private LinearLayout embeddedWrap;
    private TextView gwSummary;

    OriginMinePage(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "我的";
    }

    @Override
    boolean handleBack() {
        if (embedded != null) {
            closeEmbedded();
            return true;
        }
        return false;
    }

    @Override
    void onDetach() {
        super.onDetach();
        if (embedded != null) embedded.onDetach();
    }

    @Override
    void onAttach() {
        super.onAttach();
        if (embedded != null) embedded.onAttach();
    }

    @Override
    void refresh(boolean force) {
        if (embedded != null) {
            embedded.refresh(force);
            return;
        }
        super.refresh(force);
    }

    @Override
    void load() {
        boolean running = host.gatewayReady || (GatewayService.isAlive() && !GatewayService.isUserStopped(host));
        host.post(() -> {
            renderMenu(running);
            done();
        });
    }

    private void renderMenu(boolean running) {
        content.removeAllViews();
        content.setPadding(0, ui.dp(2), 0, NativeHome.bottomInset(ui) + ui.dp(12));

        menuRoot = ui.column();
        content.addView(menuRoot);

        LinearLayout profile = ui.oCardWithMargin();
        LinearLayout pRow = ui.row();
        pRow.setGravity(Gravity.CENTER_VERTICAL);
        pRow.addView(ui.oBadge(R.drawable.ic_magpie_mark, 0xFFE8F2FF, 0xFF223556, 0xFF245DE8, 50, 32));

        LinearLayout pCol = ui.column();
        LinearLayout.LayoutParams pclp = new LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pclp.leftMargin = ui.dp(12);
        pCol.addView(ui.textColor(I18n.t("Magpie 纯净版"), 18f, ui.cOText(), true));
        String ver = "1.0.0";
        try {
            ver = host.getPackageManager().getPackageInfo(host.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        pCol.addView(ui.textColor("v" + ver, 12f, ui.cOSub(), false), ui.matchWrap(3));
        gwSummary = ui.textColor(I18n.t(running ? "网关运行中 · 端口 " : "网关已停止 · 端口 ")
                + GatewayService.gatewayPort(host), 12f, running ? ui.cOGreen() : ui.cOSub(), false);
        gwSummary.setLayoutParams(ui.matchWrap(4));
        pCol.addView(gwSummary);
        pRow.addView(pCol, pclp);

        android.widget.FrameLayout sWrap = new android.widget.FrameLayout(host);
        android.widget.ImageView sIc = ui.icon(R.drawable.ic_settings, M3.ON_SURFACE_VARIANT, 20);
        sIc.setColorFilter(ui.cOSub());
        sWrap.addView(sIc, new android.widget.FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER));
        sWrap.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        sWrap.setContentDescription("应用设置");
        sWrap.setOnClickListener(v -> host.openSettingsPage());
        pRow.addView(sWrap, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        profile.addView(pRow);
        menuRoot.addView(profile);

        addGroup("网关与控制",
                item(R.drawable.ic_monitor_cog, "打开控制后台", "完整网页功能：模型、路由组、插件市场", 0xFFE8F2FF, 0xFF2563EB,
                        () -> host.openWebViewFor(null)),
                item(R.drawable.ic_gauge, "网关信息与密钥", "查看地址、复制密钥与调用示例", 0xFFE8F2FF, 0xFF2563EB,
                        () -> host.showGatewayInfo()),
                item(R.drawable.ic_radio, "局域网共享", "允许局域网内其它设备连接网关", 0xFFE4F8F1, 0xFF10B981,
                        () -> host.showLanInfo()));

        addGroup("数据与路由",
                item(R.drawable.ic_shield_check, "隐私脱敏", "敏感词替换与请求脱敏规则", 0xFFE4F8F1, 0xFF10B981,
                        () -> openEmbedded(new NativePageMasking(host), "隐私脱敏")),
                item(R.drawable.ic_route, "实时路由与请求流", "查看实时转发决策与历史请求", 0xFFF1ECFF, 0xFF7C3AED,
                        () -> openEmbedded(new NativePageRoutes(host), "路由")),
                item(R.drawable.ic_database, "备份与恢复", "导出或恢复网关配置", 0xFFFFF3E2, 0xFFEA580C,
                        () -> host.runMenuAction(7, 0, "备份与恢复")));

        addGroup("保活与运行",
                item(R.drawable.ic_battery, "后台保活中心", "保活策略、自启动与冻结防护", 0xFFE4F8F1, 0xFF10B981,
                        () -> host.runMenuAction(9, 0, "保活中心")),
                item(R.drawable.ic_stethoscope, "运行条件体检", "检查系统权限与后台限制", 0xFFE8F2FF, 0xFF2563EB,
                        () -> host.runMenuAction(8, 0, "运行条件")),
                item(R.drawable.ic_circle_user_round, "悬浮球与保活实验室", "悬浮窗开关与高级保活实验", 0xFFF1ECFF, 0xFF7C3AED,
                        () -> host.showFloatingOptions()));

        addGroup("外观与个性化",
                item(R.drawable.ic_settings, "界面主题", "OriginOS / 天光 / 玻璃 / 深色与极简模式", 0xFFE8F2FF, 0xFF2563EB,
                        () -> ThemeSheet.show(host, ui)),
                item(R.drawable.ic_sliders_horizontal, "布局与字体大小", "缩放比例与显示密度", 0xFFFFF3E2, 0xFFEA580C,
                        () -> LayoutScaleSheet.show(host, ui)),
                item(R.drawable.ic_layout_dashboard, "语言与显示设置", "语言、币种、布局、网页后台选项", 0xFFE4F8F1, 0xFF10B981,
                        () -> host.openSettingsPage()));

        addGroup("扩展与工具",
                item(R.drawable.ic_plug, "插件中心", "插件安装、市场与内建工具", 0xFFF1ECFF, 0xFF7C3AED,
                        () -> host.openWebViewFor("plugins")),
                item(R.drawable.ic_folder, "文件与缓存", "文件管理与缓存清理", 0xFFE8F2FF, 0xFF2563EB,
                        () -> host.showFileTools()));

        addGroup("支持与关于",
                item(R.drawable.ic_download, "内核更新", "检查 magpie 内核新版本", 0xFFE8F2FF, 0xFF2563EB,
                        () -> host.runMenuAction(5, 0, "内核更新")),
                item(R.drawable.ic_file_text, "错误诊断", "导出脱敏诊断包帮助排查问题", 0xFFFFF3E2, 0xFFEA580C,
                        () -> host.runMenuAction(0, 3, "错误诊断")),
                item(R.drawable.ic_info, "关于与开源许可证", "版本信息、作者署名与 MIT 许可", 0xFFF1ECFF, 0xFF7C3AED,
                        () -> host.showAboutPage()));
    }

    private View item(int iconRes, String title, String sub, int bgLight, int fg, Runnable action) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(13));

        android.widget.ImageView icon = ui.oBadge(iconRes, bgLight, (fg & 0x00FFFFFF) | 0x30000000, fg, 40, 20);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40));
        iconParams.setMarginEnd(ui.dp(13));
        row.addView(icon, iconParams);

        LinearLayout col = ui.column();
        col.addView(ui.textColor(I18n.t(title), 14.5f, ui.cOText(), true));
        TextView subtitle = ui.textColor(I18n.t(sub), 12f, ui.cOSub(), false);
        col.addView(subtitle, ui.matchWrap(4));
        row.addView(col, new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = ui.textColor("›", 20f, ui.cOSub(), false);
        LinearLayout.LayoutParams alp = ui.wrap();
        alp.leftMargin = ui.dp(6);
        row.addView(arrow, alp);

        row.setOnClickListener(v -> action.run());
        row.setContentDescription(I18n.t(title));
        return row;
    }

    private void addGroup(String title, View... rows) {
        TextView h = ui.textColor(I18n.t(title), 12.5f, ui.cOSub(), true);
        h.setPadding(ui.dp(24), ui.dp(10), ui.dp(24), ui.dp(5));
        menuRoot.addView(h);

        LinearLayout card = ui.oCardWithMargin();
        card.setPadding(0, ui.dp(2), 0, ui.dp(2));
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                View div = new View(host);
                div.setBackgroundColor(M3.dark(host) ? 0x10FFFFFF : 0x0D000000);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
                dlp.leftMargin = ui.dp(70);
                dlp.rightMargin = ui.dp(16);
                card.addView(div, dlp);
            }
            card.addView(rows[i]);
        }
        menuRoot.addView(card);
    }

    private void openEmbedded(NativePage page, String title) {
        if (embedded != null) closeEmbedded();
        embedded = page;
        page.onAttach();

        embeddedWrap = ui.column();
        LinearLayout bar = ui.row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(ui.dp(10), ui.dp(4), ui.dp(16), ui.dp(6));
        TextView back = ui.textColor("‹ " + I18n.t("我的"), 14f, ui.cOAccent(), true);
        back.setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(8));
        back.setOnClickListener(v -> closeEmbedded());
        bar.addView(back);
        bar.addView(ui.textColor(I18n.t(title), 16f, ui.cOText(), true));
        embeddedWrap.addView(bar);

        content.removeAllViews();
        content.setPadding(0, ui.dp(2), 0, NativeHome.bottomInset(ui) + ui.dp(12));
        content.addView(embeddedWrap, new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        int heightPx = (int) ((host.getResources().getDisplayMetrics().heightPixels
                - host.getResources().getDisplayMetrics().density * 250f));
        android.widget.FrameLayout wrapBody = new android.widget.FrameLayout(host);
        embeddedWrap.addView(wrapBody);
        wrapBody.addView(page.view(), new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, heightPx));
        page.refresh(true);
    }

    private void closeEmbedded() {
        if (embedded != null) {
            embedded.onDetach();
            if (embedded.view().getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) embedded.view().getParent()).removeView(embedded.view());
            }
            embedded = null;
        }
        embeddedWrap = null;
        boolean running = host.gatewayReady || (GatewayService.isAlive() && !GatewayService.isUserStopped(host));
        renderMenu(running);
    }
}
