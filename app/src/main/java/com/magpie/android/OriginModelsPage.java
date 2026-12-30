package com.magpie.android;

import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

/**
 * OriginOS「模型」页：完整复用账号/额度管理，顶部增加模型设置与连通测试入口。
 */
final class OriginModelsPage extends NativePageAccounts {

    private ModelPingCard pingCard;

    OriginModelsPage(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "模型";
    }

    @Override
    void render(JSONArray quotas) {
        super.render(quotas);
        insertOriginHeader(quotas);
    }

    @Override
    void load() {
        super.load();
    }

    @Override
    void onDetach() {
        super.onDetach();
        if (pingCard != null) {
            pingCard.stopAndHide();
        }
    }

    @Override
    void refresh(boolean force) {
        super.refresh(force);
        if (pingCard != null && pingCard.view().getParent() != null) {
            pingCard.onShown();
        }
    }

    private void insertOriginHeader(JSONArray quotas) {
        LinearLayout wrap = ui.column();
        wrap.setPadding(0, ui.dp(2), 0, ui.dp(4));

        LinearLayout titleRow = ui.row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(ui.dp(22), ui.dp(4), ui.dp(22), ui.dp(8));
        titleRow.addView(ui.textColor(I18n.t("模型与供应商"), 20f, ui.cOText(), true),
                new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = ui.textColor("+ " + I18n.t("添加"), 13f, 0xFFFFFFFF, true);
        add.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
        add.setBackground(ui.round(ui.cOAccent(), 999));
        add.setOnClickListener(v -> host.startActivity(new Intent(host, AddProviderActivity.class)));
        titleRow.addView(add);
        wrap.addView(titleRow);

        LinearLayout tools = ui.oCardWithMargin();
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        row.addView(toolCell(R.drawable.ic_sliders_horizontal, "模型设置", "选择模型与参数", 0xFFE8F2FF, 0xFF2563EB,
                () -> host.startActivity(new Intent(host, AddProviderActivity.class))), ui.weight(1));
        row.addView(toolCell(R.drawable.ic_q_wave, "连通测试", "检查可用性与速度", 0xFFE4F8F1, 0xFF079A74,
                this::showPingSheet), ui.weight(1));
        tools.addView(row);

        TextView web = ui.textColor(I18n.t("网页控制台 · 模型与路由组 ›"), 13f, ui.cOAccent(), true);
        web.setGravity(Gravity.CENTER);
        web.setPadding(ui.dp(12), ui.dp(13), ui.dp(12), ui.dp(13));
        ui.clickable(web, ui.oPastel(0xFFF1F5FF, 0xFF223556, 16));
        web.setOnClickListener(v -> host.openWebViewFor("routing"));
        tools.addView(web, ui.matchWrap(12));
        wrap.addView(tools);

        content.addView(wrap, 0);
    }

    private LinearLayout toolCell(int iconRes, String title, String sub, int bgLight, int fgColor, Runnable action) {
        LinearLayout col = ui.column();
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(8));
        col.addView(ui.oBadge(iconRes, bgLight, (fgColor & 0x00FFFFFF) | 0x30000000, fgColor, 46, 24));
        TextView label = ui.textColor(I18n.t(title), 15f, ui.cOText(), true);
        label.setGravity(Gravity.CENTER);
        col.addView(label, ui.matchWrap(10));
        TextView subtitle = ui.textColor(I18n.t(sub), 12f, ui.cOSub(), false);
        subtitle.setGravity(Gravity.CENTER);
        col.addView(subtitle, ui.matchWrap(4));
        col.setOnClickListener(v -> action.run());
        return col;
    }

    private void showPingSheet() {
        android.app.Dialog dialog = new android.app.Dialog(host, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        root.setPadding(0, ui.dp(14), 0, ui.dp(18) + MainActivity.barHeightOf(host, "navigation_bar_height"));
        root.setBackground(ui.round(ui.pageBg(), 28f));

        LinearLayout head = ui.row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(10));
        head.addView(ui.textColor(I18n.t("模型连通测试"), 18f, ui.cOText(), true),
                new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = ui.textColor("✕", 18f, ui.cOSub(), false);
        close.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        close.setOnClickListener(v -> dialog.dismiss());
        head.addView(close);
        root.addView(head);

        android.widget.ScrollView sv = new android.widget.ScrollView(host);
        LinearLayout body = ui.column();
        ModelPingCard card = new ModelPingCard(host, ui);
        pingCard = card;
        body.addView(card.view());
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            card.stopAndHide();
            if (pingCard == card) pingCard = null;
        });
        dialog.show();
        card.onShown();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(ui.oCardBg(28f));
    }

}
