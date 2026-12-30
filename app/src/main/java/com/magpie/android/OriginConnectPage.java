package com.magpie.android;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * OriginOS「接入」一级页：已安装优先、真实图标、简洁说明，点条目直接进入配置详情。
 */
final class OriginConnectPage extends NativePage {

    private static final String[] FILTERS = {"已安装", "全部应用", "原生 Agent", "聊天客户端", "手机终端"};
    private String filter = "已安装";
    private String query = "";
    private LinearLayout listBox;
    private EditText searchIn;

    OriginConnectPage(NativeHome host) {
        super(host);
    }

    @Override
    void savePageState(android.os.Bundle out) {
        out.putString("filter", filter);
        out.putString("query", query);
    }

    @Override
    void restorePageState(android.os.Bundle in) {
        String f = in.getString("filter");
        if (f != null && !f.isEmpty()) filter = f;
        String q = in.getString("query");
        if (q != null) query = q;
    }

    @Override
    String name() {
        return "接入";
    }

    @Override
    void load() {
        final List<AgentSpec> all = AgentRegistry.all();
        host.bg(() -> {
            for (AgentSpec s : all) {
                String pkg = findInstalledPackage(host, s);
                s.setInstalledPackage(pkg);
            }
            host.post(() -> {
                renderPage(all);
                done();
            });
        });
    }

    static String findInstalledPackage(android.content.Context ctx, AgentSpec s) {
        if (s == null || s.packageNames == null) return null;
        PackageManager pm = ctx.getPackageManager();
        for (String p : s.packageNames) {
            try {
                pm.getPackageInfo(p, 0);
                return p;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void renderPage(List<AgentSpec> all) {
        content.removeAllViews();
        content.setPadding(0, ui.dp(2), 0, NativeHome.bottomInset(ui) + ui.dp(12));

        LinearLayout topCard = ui.oCardWithMargin();
        topCard.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(18));

        LinearLayout head = ui.row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.textColor(I18n.t("接入应用"), 20f, ui.cOText(), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView countTv = ui.textColor("", 12f, ui.cOAccent(), true);
        countTv.setBackground(ui.oPastel(0xFFEBF2FF, 0xFF223556, 999));
        countTv.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
        head.addView(countTv);
        topCard.addView(head);

        LinearLayout searchWrap = ui.row();
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setPadding(ui.dp(14), 0, ui.dp(14), 0);
        searchWrap.setMinimumHeight(ui.dp(52));
        searchWrap.setBackground(ui.roundStroke(
                M3.dark(host) ? 0x12FFFFFF : 0xFFF3F5F9, 18f,
                M3.dark(host) ? 0x18FFFFFF : 0x0D111827, 1f));
        ImageView sIcon = ui.icon(R.drawable.ic_search, M3.ON_SURFACE_VARIANT, 19);
        sIcon.setColorFilter(ui.cOSub());
        searchWrap.addView(sIcon);
        searchIn = new EditText(host);
        searchIn.setHint(I18n.t("搜索应用名或场景"));
        searchIn.setHintTextColor(ui.cOSub());
        searchIn.setTextColor(ui.cOText());
        searchIn.setTextSize(14.5f);
        searchIn.setSingleLine(true);
        searchIn.setBackground(null);
        searchIn.setPadding(ui.dp(12), ui.dp(13), 0, ui.dp(13));
        searchIn.setText(query);
        searchIn.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                query = s == null ? "" : s.toString();
                renderList(all, countTv);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchWrap.addView(searchIn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topCard.addView(searchWrap, ui.matchWrap(18));

        LinearLayout chipGrid = ui.column();
        int[][] rows = {{0, 1, 2}, {3, 4}};
        for (int r = 0; r < rows.length; r++) {
            LinearLayout rowLine = ui.row();
            for (int c = 0; c < rows[r].length; c++) {
                final String f = FILTERS[rows[r][c]];
                boolean on = filter.equals(f);
                TextView chip = ui.textColor(I18n.t(f), 13f, on ? 0xFFFFFFFF : ui.cOText(), on);
                chip.setGravity(Gravity.CENTER);
                chip.setMinHeight(ui.dp(42));
                chip.setPadding(ui.dp(4), ui.dp(9), ui.dp(4), ui.dp(9));
                chip.setSelected(on);
                ui.clickable(chip, on ? ui.round(0xFF245DE8, 999) : ui.oPastel(0xFFF3F5F9, 0xFF292F39, 999));
                chip.setOnClickListener(v -> {
                    filter = f;
                    renderPage(all);
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (c > 0) clp.leftMargin = ui.dp(8);
                rowLine.addView(chip, clp);
            }
            chipGrid.addView(rowLine, ui.matchWrap(r == 0 ? 0 : 10));
        }
        topCard.addView(chipGrid, ui.matchWrap(16));
        content.addView(topCard);

        listBox = ui.column();
        content.addView(listBox);
        renderList(all, countTv);
    }

    private void renderList(List<AgentSpec> all, TextView countTv) {
        if (listBox == null) return;
        listBox.removeAllViews();
        String q = query.trim().toLowerCase(java.util.Locale.ROOT);
        List<AgentSpec> shown = new ArrayList<>();
        List<AgentSpec> rest = new ArrayList<>();
        for (AgentSpec s : all) {
            boolean installed = s.installedPackage != null;
            if ("已安装".equals(filter) && !installed) continue;
            if ("原生 Agent".equals(filter) && s.category != AgentSpec.Category.NATIVE_AGENT) continue;
            if ("聊天客户端".equals(filter) && s.category != AgentSpec.Category.CHAT_CLIENT) continue;
            if ("手机终端".equals(filter) && s.category != AgentSpec.Category.TERMINAL) continue;
            if (!q.isEmpty()) {
                String hay = (s.name + " " + s.id + " " + s.summary).toLowerCase(java.util.Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            if ("全部应用".equals(filter) && installed) {
                shown.add(s);
            } else {
                rest.add(s);
            }
        }
        if ("全部应用".equals(filter)) {
            shown.addAll(rest);
        } else {
            shown.addAll(rest);
        }

        countTv.setText(I18n.t(shown.size() + " 个应用"));
        if (shown.isEmpty()) {
            LinearLayout empty = ui.oCardWithMargin();
            TextView t = ui.textColor(I18n.t("当前筛选下还没有匹配的应用"), 14.5f, ui.cOText(), true);
            empty.addView(t);
            TextView sub = ui.textColor(
                    I18n.t("已安装".equals(filter) ? "可以切到「全部应用」查看尚未安装的目标。" : "试试清空搜索词或切换分类。"),
                    12.5f, ui.cOSub(), false);
            sub.setLayoutParams(ui.matchWrap(6));
            empty.addView(sub);
            TextView btn = ui.textColor(I18n.t("查看全部应用"), 13f, 0xFFFFFFFF, true);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10));
            btn.setBackground(ui.round(ui.cOAccent(), 999));
            btn.setOnClickListener(v -> {
                filter = "全部应用";
                query = "";
                renderPage(all);
            });
            empty.addView(btn, ui.matchWrap(14));
            listBox.addView(empty);
            return;
        }

        boolean groupInstalled = "全部应用".equals(filter) && q.isEmpty();
        boolean wroteInstalledHeader = false;
        for (int i = 0; i < shown.size(); i++) {
            AgentSpec s = shown.get(i);
            if (groupInstalled && s.installedPackage != null && !wroteInstalledHeader) {
                listBox.addView(sectionTitle("已安装 · 点击即可配置"));
                wroteInstalledHeader = true;
            }
            if (groupInstalled && s.installedPackage == null) {
                boolean anyRestHeader = false;
                for (int j = i; j < shown.size(); j++) {
                    if (shown.get(j).installedPackage == null) { anyRestHeader = true; break; }
                }
                if (anyRestHeader && (i == 0 || shown.get(i - 1).installedPackage != null)) {
                    listBox.addView(sectionTitle("更多可接入应用"));
                }
            }
            listBox.addView(agentRow(s));
        }
    }

    private View sectionTitle(String s) {
        TextView t = ui.textColor(I18n.t(s), 12.5f, ui.cOSub(), true);
        t.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(6));
        return t;
    }

    private View agentRow(AgentSpec s) {
        LinearLayout card = ui.oCard();
        card.setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(13));
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setLayoutParams(ui.oCardMargins());
        ui.clickable(card, ui.oCardBg(24));

        FrameLayoutWrap iconWrap = new FrameLayoutWrap(host, s);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        ilp.rightMargin = ui.dp(13);
        card.addView(iconWrap.view, ilp);

        LinearLayout col = ui.column();
        TextView name = ui.textColor(s.name, 14.5f, ui.cOText(), true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(name);

        String method = s.importMethod == null ? "引导配置" : s.importMethod.label.split("（")[0];
        String sub = s.category.label + " · " + method;
        TextView subTv = ui.textColor(sub, 11.5f, ui.cOSub(), false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subTv.setLayoutParams(ui.matchWrap(3));
        col.addView(subTv);

        boolean installed = s.installedPackage != null;
        TextView state = ui.textColor(installed ? I18n.t("已安装 · 已验证") : I18n.t(s.importMethod == AgentModels.ImportMethod.GUIDED ? "引导配置" : "可导入"),
                10.5f, installed ? ui.cOGreen() : ui.cOAccent(), true);
        state.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
        state.setBackground(ui.round(installed
                ? (M3.dark(host) ? 0x2610B981 : 0xFFE7F8EF)
                : (M3.dark(host) ? 0x223B82F6 : 0xFFE8F2FF), 999));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = ui.dp(5);
        col.addView(state, slp);

        card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = ui.textColor("›", 22f, ui.cOSub(), false);
        LinearLayout.LayoutParams alp = ui.wrap();
        alp.leftMargin = ui.dp(8);
        card.addView(arrow, alp);

        card.setOnClickListener(v -> AgentImportActivity.open(host, s.id));
        card.setContentDescription("配置 " + s.name);
        return card;
    }

    private static final class FrameLayoutWrap {
        final android.widget.FrameLayout view;
        FrameLayoutWrap(android.content.Context ctx, AgentSpec s) {
            view = new android.widget.FrameLayout(ctx);
            Drawable d = null;
            if (s.packageNames != null) {
                PackageManager pm = ctx.getPackageManager();
                for (String p : s.packageNames) {
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                        d = ai.loadIcon(pm);
                        break;
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (d != null) {
                ImageView iv = new ImageView(ctx);
                iv.setImageDrawable(d);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                view.addView(iv, new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            } else {
                TextView t = new TextView(ctx);
                String n = s.name == null || s.name.isEmpty() ? "M" : s.name;
                t.setText(n.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
                t.setTextSize(18f);
                t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                int hue = (Math.abs(s.id.hashCode()) % 4);
                int bg = hue == 0 ? 0xFFE8F2FF : hue == 1 ? 0xFFF1ECFF : hue == 2 ? 0xFFE4F8F1 : 0xFFFFF3E2;
                int fg = hue == 0 ? 0xFF2563EB : hue == 1 ? 0xFF7C3AED : hue == 2 ? 0xFF10B981 : 0xFFEA580C;
                if (M3.dark(ctx)) {
                    bg = (bg & 0x00FFFFFF) | 0x2E000000;
                }
                t.setTextColor(fg);
                t.setGravity(Gravity.CENTER);
                t.setBackground(uiRound(ctx, bg));
                view.addView(t, new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
        }

        private static android.graphics.drawable.GradientDrawable uiRound(android.content.Context ctx, int color) {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(ctx.getResources().getDisplayMetrics().density * 14f);
            return g;
        }
    }
}
