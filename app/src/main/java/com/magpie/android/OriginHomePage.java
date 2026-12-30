package com.magpie.android;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * OriginOS 风格首页：网关状态主卡 + 今日用量曲线 + 三色快捷入口 + 最近请求。
 */
final class OriginHomePage extends NativePage {

    private volatile int gen;

    OriginHomePage(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "首页";
    }

    @Override
    void load() {
        final int myGen = ++gen;
        host.bg(() -> {
            boolean stopped = !Prefs.dashboardActive(host) && GatewayService.isUserStopped(host);
            boolean running = !stopped && GatewayService.isAlive() && !GatewayService.isUserStopped(host);
            if (Prefs.dashboardActive(host)) {
                running = host.gatewayReady;
            }
            JSONObject usage = readUsageOffline(host, "/api/usage?period=today");
            JSONObject reqs = readUsageOffline(host, "/api/usage/requests?period=today&limit=5");
            JSONObject provJson = null;
            if (!stopped) {
                MagpieApi.Result usageR = MagpieApi.usage(host, "today", 12000);
                MagpieApi.Result reqR = MagpieApi.requests(host, "today", 5, 12000);
                MagpieApi.Result provR = MagpieApi.providersLast(host, 10000);
                if (usageR != null && usageR.ok() && usageR.json() != null) usage = usageR.json();
                if (reqR != null && reqR.ok() && reqR.json() != null) reqs = reqR.json();
                if (provR != null && provR.ok() && provR.json() != null) provJson = provR.json();
            }
            int modelCount = 0;
            int providerCount = 0;
            try {
                String h = Prefs.dashboardActive(host) ? "127.0.0.1" : "127.0.0.1";
                int port = Prefs.dashboardActive(host) ? MagpieApi.dashboardPort(host) : GatewayService.gatewayPort(host);
                if (running) {
                    AgentGatewaySource.ProbeResult pr = AgentGatewaySource.probe(host, h, port, "magpie");
                    if (pr.modelsOk && pr.models != null) {
                        modelCount = pr.models.size();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (provJson == null) {
                MagpieApi.Result cachedProv = MagpieApi.cached(host, "/api/providers?last=1");
                if (cachedProv != null && cachedProv.json() != null) provJson = cachedProv.json();
            }
            if (provJson != null) {
                JSONArray arr = provJson.optJSONArray("providers");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject p = arr.optJSONObject(i);
                        if (p != null && !p.optBoolean("off")) {
                            providerCount++;
                        }
                    }
                }
            }
            final int fModels = modelCount;
            final int fProviders = providerCount;
            final boolean fRunning = running;
            final JSONObject fUsage = usage;
            final JSONObject fReqs = reqs;
            host.post(() -> {
                if (myGen != gen || host.isFinishing() || host.isDestroyed()) {
                    return;
                }
                renderAll(fRunning, fProviders, fModels, fUsage, fReqs);
                done();
            });
        });
    }

    private static JSONObject readUsageOffline(NativeHome host, String path) {
        try {
            MagpieApi.Result cached = MagpieApi.cached(host, path);
            return cached != null ? cached.json() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    void onDetach() {
        gen++;
        super.onDetach();
    }

    @Override
    void onGatewayStopped() {
        if (isAttached()) {
            refresh(true);
        }
    }

    private void renderAll(boolean running, int providers, int models, JSONObject usage, JSONObject reqs) {
        content.removeAllViews();
        content.setPadding(0, ui.dp(2), 0, NativeHome.bottomInset(ui) + ui.dp(12));
        content.addView(heroCard(running, providers, models), ui.oCardMargins());
        content.addView(quickRow(), ui.oCardMargins());
        content.addView(usageCard(usage));
        content.addView(recentCard(reqs));
    }

    private View heroCard(boolean running, int providers, int models) {
        FrameLayout frame = new FrameLayout(host);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                M3.dark(host)
                        ? new int[]{0xFF183167, 0xFF204C95, 0xFF296FA8}
                        : new int[]{0xFF244BE1, 0xFF3678F6, 0xFF58B4FC});
        bg.setCornerRadius(ui.dp(26));
        frame.setBackground(bg);
        frame.setClipToOutline(true);

        ImageView feather = new ImageView(host);
        feather.setImageResource(R.drawable.ic_feather);
        feather.setScaleType(ImageView.ScaleType.FIT_END);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(ui.dp(124), ui.dp(112), Gravity.END | Gravity.BOTTOM);
        feather.setAlpha(0.52f);
        frame.addView(feather, flp);

        LinearLayout body = ui.column();
        body.setPadding(ui.dp(20), ui.dp(18), ui.dp(18), ui.dp(20));
        frame.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(host);
        int dotColor = running ? 0xFF68F7CB : (GatewayService.isAlive() ? 0xFFF59E0B : 0xFFFF9999);
        dot.setBackground(ui.round(dotColor, 999));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ui.dp(10), ui.dp(10));
        dlp.rightMargin = ui.dp(10);
        top.addView(dot, dlp);

        String statusText = running ? I18n.t("网关运行中")
                : (GatewayService.isAlive() ? I18n.t("网关启动中") : I18n.t("网关已停止"));
        TextView status = ui.textColor(statusText, 19f,
                0xFFFFFFFF, true);
        top.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView toggle = ui.textColor(running ? I18n.t("停止") : I18n.t("启动"), 13f,
                0xFF204DC8, true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setPadding(ui.dp(18), ui.dp(9), ui.dp(18), ui.dp(9));
        toggle.setContentDescription(running ? "停止网关" : "启动网关");
        ui.clickable(toggle, ui.round(0xFFFFFFFF, 999));
        toggle.setOnClickListener(v -> {
            if (running) {
                host.runMenuAction(13, 1, "停止网关");
            } else {
                host.runMenuAction(13, 0, "启动网关");
            }
            host.postDelayed(() -> refresh(true), 600);
        });
        top.addView(toggle);
        body.addView(top);

        LinearLayout addrRow = ui.row();
        addrRow.setGravity(Gravity.CENTER_VERTICAL);
        String addr = (Prefs.lan(host) && !Prefs.dashboardActive(host) ? LanInfo.localIp() : "127.0.0.1")
                + ":" + (Prefs.dashboardActive(host) ? MagpieApi.dashboardPort(host) : GatewayService.gatewayPort(host));
        TextView addrTv = ui.textColor(addr, 14.5f, 0xFFF1F7FF, false);
        addrTv.setTypeface(android.graphics.Typeface.MONOSPACE);
        addrRow.addView(addrTv);

        ImageView copy = ui.icon(R.drawable.ic_copy, M3.ON_SURFACE_VARIANT, 15);
        copy.setColorFilter(0xFFF1F7FF);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
        clp.leftMargin = ui.dp(8);
        addrRow.addView(copy, clp);
        addrRow.setContentDescription("复制网关地址");
        addrRow.setPadding(0, ui.dp(8), 0, ui.dp(8));
        addrRow.setOnClickListener(v -> {
            String url = "http://" + addr + "/v1";
            ClipboardManager cm = (ClipboardManager) host.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("magpie", url));
            }
            host.toastPublic("已复制 " + url);
        });
        body.addView(addrRow, ui.matchWrap(2));
        TextView counts = ui.textColor(I18n.t(providers + " 个供应商 · " + models + " 个可用模型"),
                13f, 0xFFFFFFFF, false);
        body.addView(counts, ui.matchWrap(8));
        return frame;
    }

    private View usageCard(JSONObject usage) {
        LinearLayout card = ui.oCardWithMargin();
        LinearLayout head = ui.row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.textColor(I18n.t("今日用量"), 16f, ui.cOText(), true);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView detail = ui.textColor(I18n.t("详情 ›"), 13.5f, ui.cOSub(), false);
        detail.setPadding(ui.dp(8), ui.dp(2), 0, ui.dp(2));
        detail.setOnClickListener(v -> host.selectTab(3, true));
        head.addView(detail);
        card.addView(head);

        long in = NativeData.lng(usage, "input");
        long out = NativeData.lng(usage, "output");
        long cr = NativeData.lng(usage, "cache_read");
        long cw = NativeData.lng(usage, "cache_write");
        long total = in + out + cr + cw;
        long calls = NativeData.lng(usage, "calls");
        double cost = NativeData.dec(usage, "cost");

        LinearLayout nums = ui.row();
        nums.setGravity(Gravity.CENTER_VERTICAL);
        nums.addView(numBlock(NativeData.tokens(total), "Token", Gravity.START), ui.weight(1));
        nums.addView(numBlock(NativeData.count(calls), "请求", Gravity.CENTER_HORIZONTAL), ui.weight(1));
        nums.addView(numBlock(NativeData.cost(cost), "费用", Gravity.END), ui.weight(1));
        card.addView(nums, ui.matchWrap(16));
        ui.clickable(card, ui.oCardBg(24));
        card.setOnClickListener(v -> host.selectTab(3, true));
        if (total == 0) return card;

        Sparkline chart = new Sparkline(host);
        JSONArray series = NativeData.arr(usage, "series");
        int n = Math.max(12, series.length());
        float[] vals = new float[n];
        String[] labels = new String[n];
        for (int i = 0; i < n; i++) {
            if (i < series.length()) {
                JSONObject p = NativeData.at(series, i);
                vals[i] = (float) (NativeData.lng(p, "input") + NativeData.lng(p, "output")
                        + NativeData.lng(p, "cache_read") + NativeData.lng(p, "cache_write"));
                labels[i] = NativeData.str(p, "label", "");
            } else {
                vals[i] = 0f;
                labels[i] = "";
            }
        }
        chart.setData(vals, labels);
        LinearLayout.LayoutParams clp = ui.matchWrap(6);
        clp.height = ui.dp(52);
        card.addView(chart, clp);
        return card;
    }

    private LinearLayout numBlock(String value, String label, int alignment) {
        LinearLayout col = ui.column();
        TextView number = ui.textColor(value, 24f, ui.cOText(), true);
        number.setGravity(alignment);
        number.setSingleLine(true);
        number.setAutoSizeTextTypeUniformWithConfiguration(15, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        col.addView(number, ui.matchWrap());
        TextView caption = ui.textColor(I18n.t(label), 12.5f, ui.cOSub(), false);
        caption.setGravity(alignment);
        col.addView(caption, ui.matchWrap(4));
        return col;
    }

    private View quickRow() {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER);
        row.addView(quickTile(R.drawable.ic_q_plus, "添加供应商", 0xFFE8F2FF, 0xFF223556, 0xFF3B82F6,
                () -> host.startActivity(new Intent(host, AddProviderActivity.class))),
                tileLp(0));
        row.addView(quickTile(R.drawable.ic_q_link, "接入应用", 0xFFF1ECFF, 0xFF312B4A, 0xFF8B5CF6,
                () -> host.selectTab(2, true)),
                tileLp(1));
        row.addView(quickTile(R.drawable.ic_q_wave, "连通测试", 0xFFE4F8F1, 0xFF1D3A33, 0xFF10B981,
                () -> host.openModelPing()),
                tileLp(2));
        return row;
    }

    private LinearLayout.LayoutParams tileLp(int index) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (index > 0) params.setMarginStart(ui.dp(10));
        return params;
    }

    private View quickTile(int iconRes, String label, int bgLight, int bgDark, int accent, Runnable action) {
        LinearLayout tile = ui.column();
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(ui.dp(4), ui.dp(15), ui.dp(4), ui.dp(14));
        ui.clickable(tile, ui.oCardBg(24));
        tile.addView(ui.oBadge(iconRes, bgLight, bgDark, accent, 48, 28));
        TextView title = ui.textColor(I18n.t(label), 13f, ui.cOText(), true);
        title.setGravity(Gravity.CENTER);
        tile.addView(title, ui.matchWrap(10));
        tile.setOnClickListener(v -> action.run());
        return tile;
    }

    private View recentCard(JSONObject reqs) {
        LinearLayout card = ui.oCardWithMargin();
        LinearLayout head = ui.row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.textColor(I18n.t("最近请求"), 16f, ui.cOText(), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView more = ui.textColor(I18n.t("全部 ›"), 13f, ui.cOSub(), false);
        more.setOnClickListener(v -> host.selectTab(3, true));
        head.addView(more);
        card.addView(head);

        JSONArray rows = NativeData.arr(reqs, "rows");
        if (rows.length() == 0) {
            TextView empty = ui.textColor(I18n.t("可通过「连通测试」发起首次请求。"),
                    13f, ui.cOSub(), false);
            empty.setLineSpacing(ui.dp(3), 1f);
            empty.setLayoutParams(ui.matchWrap(16));
            card.addView(empty);
            return card;
        }

        int count = Math.min(5, rows.length());
        for (int i = 0; i < count; i++) {
            JSONObject r = NativeData.at(rows, i);
            if (r == null) continue;
            LinearLayout line = ui.row();
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, ui.dp(11), 0, ui.dp(11));
            if (i > 0) {
                View hair = new View(host);
                hair.setBackgroundColor(M3.dark(host) ? 0x14FFFFFF : 0x12000000);
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
                card.addView(hair, hlp);
            }

            String agent = NativeData.str(r, "agentName", NativeData.str(r, "agent", ""));
            if (agent.isEmpty() || "unknown".equalsIgnoreCase(agent)) {
                agent = NativeData.str(r, "providerName", NativeData.str(r, "provider", "请求"));
            }
            TextView badge = ui.textColor(agent.isEmpty() ? "M" : agent.substring(0, 1).toUpperCase(),
                    14f, 0xFF2563EB, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(ui.oPastel(0xFFE8F2FF, 0xFF223556, 11f));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34));
            blp.rightMargin = ui.dp(11);
            line.addView(badge, blp);

            LinearLayout names = ui.column();
            TextView aTv = ui.textColor(agent, 13.5f, ui.cOText(), true);
            aTv.setSingleLine(true);
            aTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(aTv);
            String model = NativeData.str(r, "served", NativeData.str(r, "model", ""));
            if (!model.isEmpty()) {
                TextView mTv = ui.textColor(model, 11.5f, ui.cOSub(), false);
                mTv.setSingleLine(true);
                mTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mTv.setLayoutParams(ui.matchWrap(1));
                names.addView(mTv);
            }
            line.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            long ms = (long) NativeData.dec(r, "ms");
            TextView time = ui.textColor(NativeData.ms(ms), 13f, ui.cOSub(), false);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = ui.dp(8);
            tlp.rightMargin = ui.dp(8);
            line.addView(time, tlp);

            String[] st = MinimalPageOverview.requestStatus(r);
            boolean ok = "green".equals(st[1]);
            TextView stBadge = ui.textColor(ok ? "✓" : "!", 12f, 0xFFFFFFFF, true);
            stBadge.setGravity(Gravity.CENTER);
            stBadge.setBackground(ui.round(ok ? 0xFF2DD4A7 : 0xFFEF4444, 999));
            line.addView(stBadge, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));

            final JSONObject rowObj = r;
            line.setOnClickListener(v -> host.showRequestDetail(rowObj));
            card.addView(line);
        }
        return card;
    }

    /** 轻量平滑趋势曲线：渐变面积 + 末端圆点，贴合 OriginOS 首页效果图。 */
    static final class Sparkline extends View {
        private float[] values = new float[0];
        private String[] labels = new String[0];
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path area = new Path();
        private final float density;

        Sparkline(android.content.Context ctx) {
            super(ctx);
            density = ctx.getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(2.2f * density);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(0xFF3B82F6);
            dot.setStyle(Paint.Style.FILL);
            dot.setColor(0xFF3B82F6);
            ring.setStyle(Paint.Style.FILL);
            ring.setColor(0x263B82F6);
        }

        void setData(float[] v, String[] l) {
            values = v == null ? new float[0] : v;
            labels = l == null ? new String[0] : l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float padX = 4 * density, padT = 8 * density, padB = 8 * density;
            float cw = w - padX * 2, ch = h - padT - padB;
            int n = Math.max(2, values.length);
            float max = 1f;
            boolean any = false;
            for (float v : values) {
                if (v > 0) any = true;
                if (v > max) max = v;
            }
            max *= 1.2f;
            float[] xs = new float[n], ys = new float[n];
            for (int i = 0; i < n; i++) {
                float val = any && i < values.length ? values[i] : 0f;
                xs[i] = padX + cw * i / (n - 1);
                ys[i] = any ? (padT + ch * (1f - val / max)) : (padT + ch * 0.72f);
            }
            path.reset();
            area.reset();
            path.moveTo(xs[0], ys[0]);
            area.moveTo(xs[0], h);
            area.lineTo(xs[0], ys[0]);
            for (int i = 1; i < n; i++) {
                float mx = (xs[i - 1] + xs[i]) / 2f;
                path.cubicTo(mx, ys[i - 1], mx, ys[i], xs[i], ys[i]);
                area.cubicTo(mx, ys[i - 1], mx, ys[i], xs[i], ys[i]);
            }
            area.lineTo(xs[n - 1], h);
            area.close();
            fill.setShader(new LinearGradient(0, padT, 0, h,
                    new int[]{0x4D60A5FA, 0x0860A5FA}, null, Shader.TileMode.CLAMP));
            canvas.drawPath(area, fill);
            canvas.drawPath(path, line);
            float ex = xs[n - 1], ey = ys[n - 1];
            canvas.drawCircle(ex, ey, 10 * density, ring);
            canvas.drawCircle(ex, ey, 5 * density, dot);
        }
    }
}
