package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 「导入到手机 Agent」适配中心：Magpie → 手机 Agent。
 *
 * <p>流程：选择目标 → 确认网关状态 / 地址（同机回环或跨设备局域网）→ 选择或新建可单独撤销的
 * 网关密钥 → 搜索多选模型并设首选 → 查看脱敏预览 → 导出（默认不含密钥；含密钥需二次确认）
 * 或按引导逐项配置 → 打开目标客户端完成导入与测试。
 */
public class AgentImportActivity extends I18nActivity {

    private Ui ui;
    private LinearLayout rootColumn;
    private LinearLayout pageBox;

    private AgentSpec currentSpec;
    private AgentSpec.Category filterCategory;
    private String searchQuery = "";
    private String installedFilter = "all";

    private String targetHost = "127.0.0.1";
    private int targetPort;
    private boolean crossDevice;
    private AgentModels.KeyOption selectedKey;
    private final List<AgentModels.KeyOption> keyOptions = new ArrayList<>();
    private final List<AgentModels.ModelInfo> allModels = new ArrayList<>();
    private final List<String> selectedModels = new ArrayList<>();
    private String primaryModel;
    private String modelQuery = "";
    private String statusMessage = "";
    private boolean busyProbe;
    private boolean busyStream;
    private volatile boolean cachedGwUp;
    private volatile boolean gwCheckedOnce;
    private boolean preserveDefaultModel = true;
    private String existingConfigText = "";
    private String mergedPreviewText;
    private final Set<String> visibleSecretLabels = new LinkedHashSet<>();

    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    public static void open(Activity act) {
        open(act, null);
    }

    public static final String EXTRA_SPEC_ID = "spec_id";

    public static void open(Activity act, String specId) {
        if (act == null) {
            return;
        }
        try {
            Intent i = new Intent(act, AgentImportActivity.class);
            if (specId != null && !specId.isEmpty()) {
                i.putExtra(EXTRA_SPEC_ID, specId);
            }
            act.startActivity(i);
        } catch (Throwable t) {
            I18n.toast(act, "无法打开导入中心：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Ui(this);
        Ui.setupImmersive(this, ui);
        targetPort = GatewayService.gatewayPort(this);
        AgentModels.KeyOption loop = new AgentModels.KeyOption("", "本机回环占位（magpie）",
                "magpie", "magpie（本机回环免鉴权）", false, "适用于 127.0.0.1 本机回环调用");
        selectedKey = loop;
        keyOptions.add(loop);

        FrameLayoutHolder holder = buildShell();
        setContentView(holder.root);
        AgentExportHelper.cleanOld(this, 2 * 60 * 60 * 1000L);
        renderListPage();
        refreshGatewayAsync(true);
        String initialSpec = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_SPEC_ID);
        if (initialSpec != null) {
            AgentSpec spec = AgentRegistry.byId(initialSpec);
            if (spec != null) {
                openSpecDetail(spec);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String id = intent == null ? null : intent.getStringExtra(EXTRA_SPEC_ID);
        if (id != null) {
            AgentSpec spec = AgentRegistry.byId(id);
            if (spec != null) {
                openSpecDetail(spec);
            }
        }
    }

    private static final class FrameLayoutHolder {
        final android.widget.FrameLayout root;
        FrameLayoutHolder(android.widget.FrameLayout r) {
            this.root = r;
        }
    }

    private FrameLayoutHolder buildShell() {
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(ui.pageBg());
        rootColumn = ui.column();
        rootColumn.setPadding(0, Ui.statusBarHeight(this), 0, Ui.navBarHeight(this));
        root.addView(rootColumn, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout topBar = ui.row();
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(ui.dp(6), ui.dp(8), ui.dp(12), ui.dp(8));
        TextView back = ui.text("‹", 28f, M3.ON_SURFACE, false);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("返回");
        back.setMinWidth(ui.dp(48));
        back.setMinHeight(ui.dp(44));
        back.setOnClickListener(v -> handleBack());
        topBar.addView(back);

        LinearLayout titleCol = ui.column();
        titleBarTitle = ui.text("导入到手机 Agent", 19f, M3.ON_SURFACE, true);
        titleBarTitle.setSingleLine(true);
        titleCol.addView(titleBarTitle);
        subtitleView = ui.text("把本机 Magpie 网关接入其他手机应用（Magpie → Agent）",
                11f, M3.ON_SURFACE_VARIANT, false);
        subtitleView.setSingleLine(true);
        titleCol.addView(subtitleView);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView menuBtn = ui.text("管理", 12.5f, M3.PRIMARY, true);
        menuBtn.setGravity(Gravity.CENTER);
        menuBtn.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        menuBtn.setBackground(ui.roundStroke(ui.col(M3.SURFACE_CONTAINER_HIGH), 999f, ui.col(M3.OUTLINE_VARIANT), 1f));
        menuBtn.setContentDescription("更多工具");
        menuBtn.setOnClickListener(v -> showTopToolsDialog());
        topBar.addView(menuBtn);
        rootColumn.addView(topBar);

        pageBox = ui.column();
        rootColumn.addView(pageBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return new FrameLayoutHolder(root);
    }

    private TextView titleBarTitle;
    private TextView subtitleView;

    private void handleBack() {
        if (currentSpec != null) {
            currentSpec = null;
            mergedPreviewText = null;
            existingConfigText = "";
            preserveDefaultModel = true;
            visibleSecretLabels.clear();
            renderListPage();
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gwCheckedOnce) {
            refreshGatewayAsync(false);
            loadKeysAndModelsAsync();
        }
    }

    // ======================================================================
    // 通用小部件
    // ======================================================================

    private TextView pill(String label, boolean selected, Runnable onClick) {
        TextView t = ui.text(label, 12f, selected ? M3.ON_PRIMARY : M3.ON_SURFACE, selected);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(ui.dp(13), ui.dp(8), ui.dp(13), ui.dp(8));
        GradientDrawable bg = selected
                ? ui.round(ui.col(M3.PRIMARY), 999f)
                : ui.roundStroke(ui.col(M3.SURFACE_CONTAINER_HIGH), 999f, ui.col(M3.OUTLINE_VARIANT), 1f);
        ui.clickable(t, bg);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private LinearLayout cardBox(String title, String subtitle) {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13));
        card.setBackground(ui.roundStroke(ui.polishedCardFill(), 18f, ui.polishedLine(), 1f));
        LinearLayout.LayoutParams lp = ui.matchWrap(10);
        lp.leftMargin = ui.dp(14);
        lp.rightMargin = ui.dp(14);
        card.setLayoutParams(lp);
        if (title != null && !title.isEmpty()) {
            card.addView(ui.text(title, 14.5f, M3.ON_SURFACE, true));
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = ui.text(subtitle, 11.5f, M3.ON_SURFACE_VARIANT, false);
            s.setLineSpacing(ui.dp(2), 1f);
            s.setLayoutParams(ui.matchWrap(4));
            card.addView(s);
        }
        return card;
    }

    private void addButtonRow(LinearLayout parent, String[][] buttons, boolean[] isPrimary, int[] actions) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i] == null) {
                continue;
            }
            for (int j = 0; j < buttons[i].length; j++) {
                String s = buttons[i][j];
                if (s != null && !s.isEmpty()) {
                    labels.add(s);
                }
            }
        }
        if (labels.isEmpty()) {
            return;
        }
        if (actions == null || actions.length != labels.size()) {
            AppTrace.add("ui", "addButtonRow labels/actions count mismatch: "
                    + labels.size() + " vs " + (actions == null ? -1 : actions.length));
        }
        for (int k = 0; k < labels.size(); k++) {
            final int actionCode = actions[Math.min(k, actions.length - 1)];
            String label = labels.get(k);
            LinearLayout b = ui.actionButton(0, label, isPrimary != null && k < isPrimary.length && isPrimary[k] ? 2 : 1, true);
            b.setGravity(Gravity.CENTER);
            b.setBaselineAligned(false);
            b.setContentDescription(label);
            b.setOnClickListener(v -> runUiAction(actionCode));
            TextView inner = (TextView) b.getChildAt(b.getChildCount() - 1);
            if (inner != null) {
                inner.setSingleLine(false);
                inner.setGravity(Gravity.CENTER);
                inner.setMaxLines(3);
                inner.setPadding(ui.dp(2), ui.dp(4), ui.dp(2), ui.dp(4));
            }
            b.setMinimumHeight(ui.dp(labels.size() >= 3 ? 48 : 42));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (k > 0) {
                lp.leftMargin = ui.dp(7);
            }
            row.addView(b, lp);
        }
        parent.addView(row, ui.matchWrap(9));
    }

    private EditText makeInput(String hint, String initial, boolean multiline, boolean sensitive) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(initial == null ? "" : initial);
        e.setTextSize(13f);
        e.setTextColor(ui.col(M3.ON_SURFACE));
        e.setHintTextColor(ui.col(M3.OUTLINE));
        e.setSingleLine(!multiline);
        e.setBackground(ui.roundStroke(ui.col(M3.SURFACE_CONTAINER_HIGH), 12f, ui.col(M3.OUTLINE_VARIANT), 1f));
        e.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        if (sensitive) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        e.setLayoutParams(ui.matchWrap(8));
        return e;
    }

    private LinearLayout switchRow(String title, String desc, boolean checked,
                                   android.widget.CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = ui.column();
        col.addView(ui.text(title, 13f, M3.ON_SURFACE, true));
        if (desc != null && !desc.isEmpty()) {
            TextView d = ui.text(desc, 11f, M3.ON_SURFACE_VARIANT, false);
            d.setLineSpacing(ui.dp(1), 1f);
            col.addView(d);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Toggle sw = ui.toggle(checked);
        sw.setOnCheckedChangeListener(listener);
        sw.setContentDescription(title);
        row.addView(sw, new LinearLayout.LayoutParams(ui.dp(50), ui.dp(30)));
        return row;
    }

    private void toast(String s) {
        I18n.toast(this, s, Toast.LENGTH_LONG).show();
    }

    private Dialog confirmDialog(String title, String tag, String message, String positive,
                                 Runnable onOk, String negative, Runnable onCancel) {
        return PopDialogs.centerCard(this, ui, title, tag, message, positive, null, onOk, negative, onCancel);
    }

    private static String joinCsv(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private void runUiAction(int action) {
        switch (action) {
            case 101:
                openTargetApp();
                break;
            case 102:
                openSourcePage();
                break;
            case 103:
                openMarketOrSourcePage();
                break;
            case 110:
                applyPendingPortInputIfPresent();
                runProbeAction();
                break;
            case 111:
                startGatewayNow();
                break;
            case 112:
                showChangePortDialog();
                break;
            case 113:
                PortLanDialog.show(this, ui);
                mainHandler.postDelayed(this::renderDetailPage, 800);
                break;
            case 120:
                showCreateKeyDialog();
                break;
            case 121:
                confirmRevokeSelectedKey();
                break;
            case 122:
                loadKeysAndModelsAsync();
                toast("正在刷新密钥列表…");
                break;
            case 130: {
                try {
                    String txt = AgentModels.redactSecrets(buildFragmentText(false),
                            selectedKey != null ? selectedKey.secret : null);
                    Clip.plain(this, "Magpie redacted preview", txt);
                    toast("已复制脱敏预览（不含真实密钥）");
                } catch (Throwable t) {
                    toast("复制失败：" + t.getMessage());
                }
                break;
            }
            case 131: {
                try {
                    String txt = buildFragmentText(false);
                    Clip.plain(this, "Magpie config (no secret)", txt);
                    toast("已复制完整配置片段（未写入真实密钥，密钥位置为占位 magpie）");
                } catch (Throwable t) {
                    toast("复制失败：" + t.getMessage());
                }
                break;
            }
            case 132: {
                try {
                    String s = AgentFormats.kelivoShareString(buildExportContext(false), previewLabel());
                    Clip.plain(this, "Kelivo provider share", s);
                    toast("已复制 Kelivo 官方导入分享串（不含真实密钥）\n请到 Kelivo → 供应商 → 右上角导入图标粘贴并点「导入」。");
                } catch (Throwable t) {
                    toast("生成失败：" + t.getMessage());
                }
                break;
            }
            case 133: {
                final AgentModels.KeyOption key = selectedKey;
                if (key == null || key.secret == null || key.secret.length() < 8 || "magpie".equals(key.secret)) {
                    toast("请先选择或新建一把有效的专用网关密钥。");
                    break;
                }
                confirmDialog("复制含真实网关密钥的 Kelivo 分享串？", "敏感",
                        "将生成包含网关密钥（" + key.masked + "）的 ai-provider:v1: 字符串并写入系统剪贴板（带敏感标记）。\n"
                                + "Base64 只是编码不是加密，任何拿到该字符串的人都能解出密钥。请勿外发！",
                        "确认复制", () -> {
                            try {
                                String s = AgentFormats.kelivoShareString(buildExportContext(true), previewLabel());
                                Clip.sensitive(this, "Kelivo provider share (secret)", s);
                                toast("已以敏感标记复制含密钥分享串，请尽快粘贴并清理剪贴板");
                            } catch (Throwable t) {
                                toast("生成失败：" + t.getMessage());
                            }
                        }, "取消", null);
                break;
            }
            case 134: {
                if (currentSpec == null || currentSpec.webViewOrigin == null
                        || currentSpec.webViewOrigin.isEmpty()) {
                    break;
                }
                final String origin = currentSpec.webViewOrigin;
                confirmDialog("允许网页来源 " + origin + " 调用网关？",
                        "CORS 白名单",
                        "部分客户端（如 Chatbox Android）是内嵌 WebView，发请求时会携带 Origin: " + origin + "。\n\n"
                                + "Magpie 内核默认拒绝未在白名单里的网页来源（返回 403），本操作将调用内核官方接口把 "
                                + origin + " 加入「Settings → 网络与共享 → 允许调用的网页」白名单（保留你已有的全部白名单，立即生效，不重启网关）。\n\n"
                                + "安全提示：① 仅限你信任的网页来源；② 加入后该来源必须携带有效专用网关密钥（sk-magpie-key-…）才能调用模型，占位 magpie 会返回 401；"
                                + "③ 可在 Magpie 控制台设置页随时移除该来源。",
                        "确认允许 " + origin, () -> allowWebOriginAsync(origin), "取消", null);
                break;
            }
            case 135: {
                try {
                    String json = AgentFormats.chatboxProviderJson(buildExportContext(false), previewLabel());
                    Clip.plain(this, "Chatbox provider JSON (no secret)", json);
                    toast("已复制 Chatbox 官方格式供应商 JSON（密钥位置为占位 magpie）。\n"
                            + "提示：实测 Chatbox v1.25.2 移动版导入弹窗入口不稳定，请优先按下方引导手动添加。");
                } catch (Throwable t) {
                    toast("生成失败：" + t.getMessage());
                }
                break;
            }
            case 136: {
                final AgentModels.KeyOption key = selectedKey;
                if (key == null || key.secret == null || key.secret.length() < 8 || "magpie".equals(key.secret)) {
                    toast("请先选择或新建一把有效的专用网关密钥。");
                    break;
                }
                confirmDialog("复制含真实网关密钥的 Chatbox 导入 JSON？", "敏感",
                        "JSON 内将写入网关密钥（" + key.masked + "）。请勿外发给他人；若之后分享截图请脱敏。",
                        "确认复制", () -> {
                            try {
                                String json = AgentFormats.chatboxProviderJson(buildExportContext(true), previewLabel());
                                Clip.sensitive(this, "Chatbox provider JSON (secret)", json);
                                toast("已以敏感标记复制含密钥 Chatbox JSON");
                            } catch (Throwable t) {
                                toast("生成失败：" + t.getMessage());
                            }
                        }, "取消", null);
                break;
            }
            case 140:
            case 141:
            case 142:
            case 143:
                exportAction(action, action == 142 || action == 143);
                break;
            case 150:
                applyPendingPortInputIfPresent();
                runProbeAction();
                break;
            case 151:
                confirmStreamTest();
                break;
            default:
                break;
        }
    }

    private void showChangePortDialog() {
        LinearLayout wrap = ui.column();
        final EditText pIn = makeInput("端口号（1024–65535）",
                String.valueOf(GatewayService.gatewayPort(this)), false, false);
        pIn.setHint("API 端口号（1024–65530，控制台自动用 +5）");
        pIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        wrap.addView(pIn);
        TextView pHint = ui.text("默认 API 端口 3425、控制台端口 3430（API + 5）。与原版 Magpie 并存时可将本应用改为 3525（控制台 3530）。保存前会预检端口是否被其它应用占用。",
                11.5f, M3.ON_SURFACE_VARIANT, false);
        pHint.setLineSpacing(ui.dp(2), 1f);
        wrap.addView(pHint, ui.matchWrap(6));
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("修改本机 Magpie 监听端口")
                .setMessage("适用于与原版 Magpie 并存时避免抢占默认 3425/3430。修改后本机网关会重启生效。")
                .setView(wrap)
                .setPositiveButton("保存并重启", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(d -> {
            Ui.style(this, dlg);
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String raw = pIn.getText().toString().trim();
                int curP = GatewayService.gatewayPort(this);
                String invalid = AgentModels.validateLocalListenPort(raw, curP);
                if (invalid != null) {
                    toast(invalid);
                    return;
                }
                final int p = Integer.parseInt(raw);
                if (p == curP) {
                    dlg.dismiss();
                    toast("端口未变化（当前即 " + p + "）");
                    return;
                }
                final android.widget.Button okBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
                okBtn.setEnabled(false);
                okBtn.setText("预检中…");
                final String host = Prefs.browserHost(this);
                new Thread(() -> {
                    int newWeb = p + 5;
                    boolean apiBusy = GatewayService.portOpen(host, p);
                    boolean webBusy = GatewayService.portOpen(host, newWeb);
                    boolean ourGatewayUp = GatewayService.portOpen(host, GatewayService.webPort(this));
                    String blockReason = null;
                    if (apiBusy || webBusy) {
                        blockReason = "目标端口已被占用（API " + p + (apiBusy ? " 占用中" : " 空闲")
                                + "，控制台 " + newWeb + (webBusy ? " 占用中" : " 空闲")
                                + "）。若是原版 Magpie 或其它实例正在运行，请先停止对方或换用其它端口（如 3525）。";
                    }
                    final String reason = blockReason;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        okBtn.setEnabled(true);
                        okBtn.setText("保存并重启");
                        if (reason != null) {
                            toast(reason);
                            return;
                        }
                        Prefs.setPort(this, String.valueOf(p));
                        targetPort = p;
                        dlg.dismiss();
                        mainHandler.postDelayed(() -> {
                            GatewayService.restart(this);
                            toast("端口已修改为 " + p + "（控制台 " + newWeb + "），网关正在重启…");
                            afterGatewayStateChanged();
                        }, ourGatewayUp ? 1200 : 200);
                    });
                }, "check-port-free").start();
            });
        });
        dlg.show();
    }

    private void showTopToolsDialog() {
        if (currentSpec == null) {
            LinearLayout items = ui.column();
            String[][] opts = {
                    {"统计与已适配概览", "overview"},
                    {"清理临时导出文件", "clean"},
                    {"隐私与权限说明", "privacy"},
                    {"后台保活中心（切到其他 Agent 后继续可用）", "keepalive"},
                    {"网关与局域网端口设置", "port"}};
            AlertDialog dlg = new AlertDialog.Builder(this)
                    .setTitle("导入中心工具")
                    .setItems(new String[]{
                            opts[0][0], opts[1][0], opts[2][0], opts[3][0], opts[4][0]
                    }, (d, which) -> {
                        if (which == 0) {
                            showOverviewStatsDialog();
                        } else if (which == 1) {
                            int n = AgentExportHelper.cleanAll(this);
                            toast("已清理 " + n + " 个临时导出文件");
                        } else if (which == 2) {
                            showPrivacyDialog();
                        } else if (which == 3) {
                            KeepAliveCenter.show(this, ui, (g, i, t) -> { });
                        } else {
                            PortLanDialog.show(this, ui);
                        }
                    })
                    .setNegativeButton("关闭", null)
                    .create();
            Ui.style(this, dlg);
            dlg.show();
        } else {
            showPrivacyDialog();
        }
    }

    private void showOverviewStatsDialog() {
        List<AgentSpec> all = AgentRegistry.all();
        int supported = 0, adaptedAuto = 0, guided = 0;
        for (AgentSpec s : all) {
            if (s.importMethod != AgentModels.ImportMethod.UNSUPPORTED) {
                supported++;
                if (s.importMethod == AgentModels.ImportMethod.GUIDED) {
                    guided++;
                } else {
                    adaptedAuto++;
                }
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("适配中心概览")
                .setMessage("注册表条目总数：" + all.size() + "\n"
                        + "可接入总数：" + supported + "（其中文件/深链等自动传递格式 " + adaptedAuto
                        + " 项，引导配置 " + guided + " 项——引导配置不计为自动导入）\n"
                        + "通用兜底卡：1 项（单列，不冒充特定 App 自动适配）\n\n"
                        + "实测通过数以交付文档 COMPATIBILITY.md 中「实测状态」一栏为准，界面不虚报。")
                .setPositiveButton("知道了", null).show();
    }

    private void showPrivacyDialog() {
        new AlertDialog.Builder(this)
                .setTitle("数据保护与权限说明")
                .setMessage("1. 本页只读取：网关监听端口、Web 端口、模型目录（GET /v1/models）与网关密钥（caller-keys）。"
                        + "绝不读取或导出上游 API Key、OAuth 令牌、Cookie 或签名私钥。\n\n"
                        + "2. 导出默认不含真实密钥：文件里写入公开占位 \"magpie\"；只有你主动选择「含密钥导出」并通过二次风险确认后，"
                        + "才会把当前选中的网关密钥写入文件。\n\n"
                        + "3. 临时文件：写入本 App 私有 cacheDir/export，通过只读 content:// URI 分享（仅授予读取权限），"
                        + "2 小时自动清理，也可在「管理 → 清理临时导出文件」一键立即清除。\n\n"
                        + "4. 剪贴板：复制密钥需单独点击确认，并打上系统敏感标记（Android 13+ 隐藏预览）。\n\n"
                        + "5. 无障碍：本页不使用无障碍模拟点击绕过任何目标应用的确认弹窗，所有导入确认均由你本人在目标应用中点按。")
                .setPositiveButton("知道了", null).show();
    }

    private void openTargetApp() {
        if (currentSpec == null) {
            return;
        }
        String installedPkg = findInstalledPackage(currentSpec);
        if (installedPkg == null) {
            toast("未检测到目标应用已安装（本操作不会发送任何配置）。如需安装，请点上方「来源/商店页」前往官方渠道。");
            return;
        }
        if (currentSpec.openDeepLinkTemplate != null && !currentSpec.openDeepLinkTemplate.isEmpty()) {
            try {
                String link = currentSpec.buildOpenLink(buildExportContext(false));
                Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                view.setPackage(installedPkg);
                startActivity(view);
                toast("已发送页面打开请求（如未直达目标设置页，请按下方步骤手动进入）");
                return;
            } catch (Throwable ignored) {
            }
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(installedPkg);
        if (launch != null) {
            try {
                startActivity(launch);
                return;
            } catch (Throwable ignored) {
            }
        }
        toast("未能拉起目标应用，请从桌面手动打开");
    }

    private void openSourcePage() {
        openUrl(currentSpec.sourceUrl);
    }

    private void openMarketOrSourcePage() {
        if (currentSpec.marketUrl != null && !currentSpec.marketUrl.isEmpty()) {
            openUrl(currentSpec.marketUrl);
        } else {
            openUrl(currentSpec.sourceUrl);
        }
    }

    private void openUrl(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Clip.plain(this, "url", url);
            toast("未找到浏览器，链接已复制到剪贴板");
        } catch (Throwable t) {
            toast("无法打开链接：" + t.getMessage());
        }
    }

    private void renderListPage() {
        titleBarTitle.setText("导入到手机 Agent");
        subtitleView.setText("Magpie → 手机 Agent · 适配核查日期 " + AgentRegistry.RESEARCH_DATE);
        pageBox.removeAllViews();

        LinearLayout topPanel = ui.column();
        topPanel.setPadding(ui.dp(14), ui.dp(0), ui.dp(14), ui.dp(4));

        LinearLayout statusCard = ui.row();
        statusCard.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10));
        statusCard.setBackground(ui.roundStroke(ui.polishedCardFill(), 16f, ui.polishedLine(), 1f));
        boolean gwUp = cachedGwUp;
        LinearLayout stCol = ui.column();
        stCol.addView(ui.text(gwUp ? "● 网关运行中" : "○ 网关未运行", 13f,
                gwUp ? M3.TERTIARY : M3.ERROR, true));
        stCol.addView(ui.text("API 端口 " + GatewayService.gatewayPort(this)
                + " · 控制台端口 " + GatewayService.webPort(this)
                + "（两者不同，勿混用）", 11f, M3.ON_SURFACE_VARIANT, false));
        statusCard.addView(stCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout startBtn = ui.actionButton(0, gwUp ? "刷新状态" : "启动网关", 0, true);
        startBtn.setContentDescription("网关启动或刷新按钮");
        startBtn.setOnClickListener(v -> {
            if (gwUp) {
                toast("正在刷新网关状态与模型列表…");
                refreshGatewayAsync(true);
                loadKeysAndModelsAsync();
            } else {
                startGatewayNow();
            }
        });
        statusCard.addView(startBtn);
        topPanel.addView(statusCard, ui.matchWrap(2));

        EditText search = makeInput("搜索应用名、包名或场景（如 Minis、工具、Claude…）", searchQuery, false, false);
        search.setContentDescription("应用搜索框");
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString();
                renderAgentRowsOnly();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        topPanel.addView(search, ui.matchWrap(10));

        final String[] catLabels = {"全部", "原生 Agent", "聊天客户端", "手机终端", "通用兜底"};
        final AgentSpec.Category[] cats = {null, AgentSpec.Category.NATIVE_AGENT, AgentSpec.Category.CHAT_CLIENT,
                AgentSpec.Category.TERMINAL, AgentSpec.Category.FALLBACK};
        LinearLayout catRow = ui.row();
        for (int i = 0; i < catLabels.length; i++) {
            final int idx = i;
            int selCat = filterCategory == cats[i] ? 1 : 0;
            final TextView p = pill(catLabels[i], selCat == 1, () -> {});
            p.setOnClickListener(v -> {
                filterCategory = cats[idx];
                renderListPage();
            });
            LinearLayout.LayoutParams lp = ui.wrap();
            lp.rightMargin = ui.dp(6);
            catRow.addView(p, lp);
        }
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.addView(catRow);
        topPanel.addView(catScroll, ui.matchWrap(10));

        LinearLayout subFilter = ui.row();
        String[][] modes = {{"全部状态", "all"}, {"仅未安装", "not"}, {"仅已安装", "yes"}};
        for (int i = 0; i < modes.length; i++) {
            final String val = modes[i][1];
            TextView p = pill(modes[i][0], val.equals(installedFilter), () -> {});
            p.setOnClickListener(v -> {
                installedFilter = val;
                renderListPage();
            });
            LinearLayout.LayoutParams lp = ui.wrap();
            lp.rightMargin = ui.dp(6);
            subFilter.addView(p, lp);
        }
        LinearLayout countBox = new LinearLayout(this);
        countBox.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        listCountLabel = ui.text("", 11f, M3.ON_SURFACE_VARIANT, false);
        countBox.addView(listCountLabel);
        subFilter.addView(countBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topPanel.addView(subFilter, ui.matchWrap(8));

        TextView legend = ui.text("标注说明：文件导入=目标支持官方文件入口（仍需你在目标内确认）；"
                + "引导配置=手动按步骤填入；未实测不等于不可用。",
                10.5f, M3.ON_SURFACE_VARIANT, false);
        legend.setLineSpacing(ui.dp(2), 1f);
        topPanel.addView(legend, ui.matchWrap(8));
        pageBox.addView(topPanel);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        listContainer = ui.column();
        listContainer.setPadding(0, ui.dp(2), 0, ui.dp(28));
        scroll.addView(listContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageBox.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        renderAgentRowsOnly();
    }

    private LinearLayout listContainer;
    private TextView listCountLabel;

    private void renderAgentRowsOnly() {
        if (listContainer == null) {
            return;
        }
        listContainer.removeAllViews();
        List<AgentSpec> results = AgentRegistry.search(searchQuery, filterCategory);
        int shown = 0;
        int accessibleCount = 0;
        for (AgentSpec s : results) {
            if (s.importMethod != AgentModels.ImportMethod.UNSUPPORTED) {
                accessibleCount++;
            }
            String installedPkg = findInstalledPackage(s);
            boolean installed = installedPkg != null;
            if ("not".equals(installedFilter) && installed) {
                continue;
            }
            if ("yes".equals(installedFilter) && !installed) {
                continue;
            }
            shown++;
            addAgentRow(s, installedPkg);
        }
        if (listCountLabel != null) {
            listCountLabel.setText("显示 " + shown + " / 共 " + AgentRegistry.all().size() + " 项");
        }
        if (shown == 0) {
            LinearLayout empty = cardBox("没有匹配的应用", "试试清空搜索词，或切换上方分类胶囊。");
            listContainer.addView(empty);
        }
    }

    private void addAgentRow(AgentSpec s, String installedPkg) {
        LinearLayout card = cardBox(null, null);
        LinearLayout head = ui.row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = ui.text(s.name, 14f, M3.ON_SURFACE, true);
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String methodShort = shortMethod(s.importMethod);
        int methodRole = s.importMethod == AgentModels.ImportMethod.UNSUPPORTED ? M3.OUTLINE
                : (s.importMethod == AgentModels.ImportMethod.GUIDED ? M3.TERTIARY : M3.PRIMARY);
        TextView tag = ui.text(methodShort, 10.5f, methodRole, true);
        tag.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        tag.setBackground(ui.round(ui.col(s.importMethod == AgentModels.ImportMethod.UNSUPPORTED
                ? M3.SURFACE_CONTAINER_HIGH : M3.PRIMARY_CONTAINER), 999f));
        LinearLayout.LayoutParams tlp = ui.wrap();
        tlp.leftMargin = ui.dp(6);
        head.addView(tag, tlp);
        card.addView(head);

        String pkgText = s.packageNames == null || s.packageNames.length == 0
                ? "运行环境：Termux / 手机 Linux / 远端" : "包名：" + joinPackages(s.packageNames);
        String installState = s.category == AgentSpec.Category.CLOSED_OFFICIAL
                ? " · 可打开官方 App" : (installedPkg != null ? " · 已安装 ✓" : " · 未安装");
        TextView meta = ui.text(s.category.label + installState + "\n" + pkgText,
                11f, installedPkg != null ? M3.TERTIARY : M3.ON_SURFACE_VARIANT, false);
        meta.setLineSpacing(ui.dp(2), 1f);
        meta.setLayoutParams(ui.matchWrap(5));
        card.addView(meta);

        TextView summary = ui.text(s.summary, 12f, M3.ON_SURFACE, false);
        summary.setLineSpacing(ui.dp(2), 1f);
        summary.setLayoutParams(ui.matchWrap(5));
        card.addView(summary);

        String verShort = s.supportedVersions == null ? "" : s.supportedVersions;
        if (verShort.length() > 52) {
            verShort = verShort.substring(0, 52) + "…";
        }
        TextView ver = ui.text("适用版本：" + verShort, 10.5f, M3.ON_SURFACE_VARIANT, false);
        ver.setLayoutParams(ui.matchWrap(4));
        card.addView(ver);

        card.setClickable(true);
        card.setContentDescription("选择目标 " + s.name);
        card.setOnClickListener(v -> openSpecDetail(s));
        listContainer.addView(card);
    }

    private static String joinPackages(String[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) {
                sb.append(" / ");
            }
            sb.append(arr[i]);
        }
        return sb.toString();
    }

    private static String shortMethod(AgentModels.ImportMethod m) {
        if (m == AgentModels.ImportMethod.DEEPLINK) {
            return "一键深链";
        }
        if (m == AgentModels.ImportMethod.SHARE_FILE) {
            return "文件导入";
        }
        if (m == AgentModels.ImportMethod.SAVE_IMPORT) {
            return "文件导入";
        }
        if (m == AgentModels.ImportMethod.UNSUPPORTED) {
            return "不支持网关";
        }
        return "引导配置";
    }

    private String findInstalledPackage(AgentSpec s) {
        if (s.packageNames == null) {
            return null;
        }
        PackageManager pm = getPackageManager();
        for (String p : s.packageNames) {
            try {
                pm.getPackageInfo(p, 0);
                return p;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void openSpecDetail(AgentSpec s) {
        currentSpec = s;
        crossDevice = s.defaultLocation == AgentModels.Location.REMOTE;
        targetHost = crossDevice ? defaultLanHost() : "127.0.0.1";
        targetPort = GatewayService.gatewayPort(this);
        existingConfigText = "";
        mergedPreviewText = null;
        preserveDefaultModel = true;
        visibleSecretLabels.clear();
        if (crossDevice && (selectedKey == null || "magpie".equals(selectedKey.secret))) {
            // 跨设备不能默认用免鉴权占位密钥，延迟等密钥列表加载后自动选第一把真实密钥
            selectedKey = null;
        } else if (!crossDevice && selectedKey == null) {
            selectedKey = new AgentModels.KeyOption("", "本机回环占位（magpie）",
                    "magpie", "magpie（本机回环免鉴权）", false, "适用于 127.0.0.1");
        }
        renderDetailPage(true);
        refreshGatewayAsync(true);
        loadKeysAndModelsAsync();
    }

    private String defaultLanHost() {
        try {
            String ip = LanInfo.localIp();
            return ip == null || ip.isEmpty() ? "" : ip;
        } catch (Throwable t) {
            return "";
        }
    }

    private void startGatewayNow() {
        try {
            if (Prefs.dashboardActive(this)) {
                toast("当前处于「看板模式」（只读远端），看板模式下不会启动本机网关。请先在菜单关闭看板模式。");
                return;
            }
            GatewayService.startUser(this);
            toast("已请求启动本机网关，正在等待内核就绪…");
            new Thread(() -> {
                for (int k = 0; k < 25; k++) {
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (AgentGatewaySource.isGatewayRunning(this)) {
                        runOnUiThread(() -> {
                            toast("网关已启动，正在拉取模型列表…");
                            afterGatewayStateChanged();
                        });
                        return;
                    }
                }
                runOnUiThread(() -> {
                    toast("网关尚未就绪，请检查首页是否有端口冲突提示或查看网关日志。");
                    afterGatewayStateChanged();
                });
            }, "import-gw-wait").start();
        } catch (Throwable t) {
            toast("启动失败：" + t.getMessage());
        }
    }

    private void afterGatewayStateChanged() {
        if (currentSpec == null) {
            renderListPage();
        } else {
            refreshGatewayAsync(true);
            loadKeysAndModelsAsync();
            renderDetailPage();
        }
    }

    private void refreshGatewayAsync(boolean includeModels) {
        new Thread(() -> {
            boolean running = AgentGatewaySource.isGatewayRunning(this)
                    || AgentGatewaySource.portReachable("127.0.0.1", GatewayService.gatewayPort(this), 800);
            String ph = AgentModels.isLoopbackHost(targetHost) ? "127.0.0.1" : targetHost;
            String key = selectedKey != null && selectedKey.secret != null && !selectedKey.secret.isEmpty()
                    ? selectedKey.secret : "magpie";
            AgentGatewaySource.ProbeResult pr = AgentGatewaySource.probe(this, ph, targetPort, key);
            final boolean runningFinal = running || (pr.portOk && pr.httpCode == 200);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                cachedGwUp = runningFinal;
                gwCheckedOnce = true;
                applyProbeResult(pr, includeModels);
            });
        }, "import-gw-probe").start();
    }

    private void applyProbeResult(AgentGatewaySource.ProbeResult pr, boolean replaceModels) {
        statusMessage = pr.detail;
        if (pr.portOk && pr.httpCode == 200 && pr.modelsOk) {
            cachedGwUp = true;
        }
        // 只要密钥鉴权通过并拿到了 models 列表（哪怕是空的），就立即替换本地缓存的模型列表；
        // 否则切换「限定模型白名单/无可用模型」的密钥时会残留上一把密钥的模型并误导导出。
        if (replaceModels && pr.modelsOk && pr.models != null) {
            allModels.clear();
            allModels.addAll(pr.models);
            reconcileSelectedModels();
        } else if (replaceModels && pr.httpCode == 401) {
            // 鉴权失败时不能继续保留旧密钥看到的模型去误导导出
            allModels.clear();
            reconcileSelectedModels();
        }
        if (currentSpec != null) {
            renderDetailPage();
        } else {
            renderListPage();
        }
    }

    private void reconcileSelectedModels() {
        List<String> validIds = new ArrayList<>();
        for (AgentModels.ModelInfo m : allModels) {
            validIds.add(m.id);
        }
        List<String> keep = new ArrayList<>();
        for (String id : selectedModels) {
            if (validIds.contains(id)) {
                keep.add(id);
            }
        }
        selectedModels.clear();
        selectedModels.addAll(keep);
        if (selectedModels.isEmpty() && !validIds.isEmpty()) {
            selectedModels.add(validIds.get(0));
        }
        if (primaryModel == null || !selectedModels.contains(primaryModel)) {
            primaryModel = selectedModels.isEmpty() ? null : selectedModels.get(0);
        }
    }

    private void loadKeysAndModelsAsync() {
        new Thread(() -> {
            cachedGwUp = AgentGatewaySource.isGatewayRunning(this)
                    || AgentGatewaySource.portReachable("127.0.0.1", GatewayService.gatewayPort(this), 800);
            gwCheckedOnce = true;
            List<AgentModels.KeyOption> keys = AgentGatewaySource.listGatewayKeys(this);
            final String h = targetHost;
            final int p = targetPort;
            final String keyAtStart = selectedKey != null && selectedKey.secret != null && !selectedKey.secret.isEmpty()
                    ? selectedKey.secret : "magpie";
            final String probeKey = keyAtStart;
            AgentGatewaySource.ProbeResult pr = AgentGatewaySource.probe(this, h, p, probeKey);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                keyOptions.clear();
                keyOptions.addAll(keys);
                if (selectedKey == null || !"magpie".equals(selectedKey.secret)) {
                    boolean stillValid = false;
                    if (selectedKey != null) {
                        for (AgentModels.KeyOption k : keys) {
                            if (k.secret.equals(selectedKey.secret)) {
                                selectedKey = k;
                                stillValid = true;
                                break;
                            }
                        }
                    }
                    if (!stillValid) {
                        selectedKey = findDefaultKeyForMode(keys);
                    }
                }
                // 若探测期间用户已切换了密钥，丢弃过期结果避免覆盖新密钥的模型
                String keyNow = selectedKey != null && selectedKey.secret != null && !selectedKey.secret.isEmpty()
                        ? selectedKey.secret : "magpie";
                if (keyNow.equals(keyAtStart)) {
                    applyProbeResult(pr, true);
                } else {
                    loadModelsOnlyAsync();
                }
            });
        }, "import-keys-models").start();
    }

    /** 切换密钥后单独按当前密钥刷新可见模型列表（不改动密钥列表与用户已选模型之外的设置）。 */
    private void loadModelsOnlyAsync() {
        final String keySecret = selectedKey != null && selectedKey.secret != null && !selectedKey.secret.isEmpty()
                ? selectedKey.secret : "magpie";
        final String h = targetHost;
        final int p = targetPort;
        new Thread(() -> {
            AgentGatewaySource.ProbeResult pr = AgentGatewaySource.probe(this, h, p, keySecret);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                String now = selectedKey != null && selectedKey.secret != null && !selectedKey.secret.isEmpty()
                        ? selectedKey.secret : "magpie";
                if (!now.equals(keySecret)) {
                    return;
                }
                applyProbeResult(pr, true);
            });
        }, "import-models-for-key").start();
    }

    private AgentModels.KeyOption findDefaultKeyForMode(List<AgentModels.KeyOption> keys) {
        if (!crossDevice) {
            return new AgentModels.KeyOption("", "本机回环占位（magpie）",
                    "magpie", "magpie（本机回环免鉴权）", false, "适用于 127.0.0.1");
        }
        for (AgentModels.KeyOption k : keys) {
            if (k.revocable && k.secret != null && k.secret.startsWith("sk-magpie-")) {
                return k;
            }
        }
        for (AgentModels.KeyOption k : keys) {
            if (k.secret != null && k.secret.length() > 6 && !"magpie".equals(k.secret)) {
                return k;
            }
        }
        return new AgentModels.KeyOption("", "未选择有效密钥", "", "", false, "请点「新建专用密钥」");
    }

    // ======================================================================
    // 详情页（目标适配详情）
    // ======================================================================

    private void renderDetailPage() {
        renderDetailPage(false);
    }

    private void renderDetailPage(boolean resetScroll) {
        if (currentSpec == null || pageBox == null) {
            return;
        }
        titleBarTitle.setText(currentSpec.name);
        subtitleView.setText(currentSpec.category.label + " · " + shortMethod(currentSpec.importMethod)
                + " · " + (currentSpec.capability != null ? currentSpec.capability.label : ""));
        int oldScrollY = 0;
        if (!resetScroll && detailScroll != null) {
            oldScrollY = detailScroll.getScrollY();
        }
        pageBox.removeAllViews();

        detailScroll = new ScrollView(this);
        detailScroll.setClipToPadding(false);
        detailScroll.setFillViewport(true);
        LinearLayout box = ui.column();
        box.setPadding(0, 0, 0, ui.dp(36));
        detailScroll.addView(box);
        pageBox.addView(detailScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildDetailOverview(box);
        buildGatewayAddressSection(box);
        if (currentSpec.importMethod != AgentModels.ImportMethod.UNSUPPORTED) {
            buildKeySection(box);
            buildModelSection(box);
            buildConfigPreviewSection(box);
            buildExportSection(box);
            buildGuideSection(box);
            buildTestSection(box);
        } else {
            buildUnsupportedSection(box);
        }
        final int restoreY = oldScrollY;
        final ScrollView sv = detailScroll;
        sv.post(() -> {
            sv.scrollTo(0, restoreY);
            // 内容若分两段测量增高，首帧 scrollTo 可能被夹到旧高度，下一帧再校正一次
            sv.post(() -> sv.scrollTo(0, restoreY));
        });
    }

    private ScrollView detailScroll;

    private void buildDetailOverview(LinearLayout box) {
        LinearLayout card = cardBox("适配信息", null);
        card.addView(rowLine("导入方式", currentSpec.importMethod.label));
        card.addView(rowLine("适用版本", currentSpec.supportedVersions));
        card.addView(rowLine("最佳操作", currentSpec.summary));
        card.addView(rowLine("能力说明", currentSpec.capability != null ? currentSpec.capability.label : "-"));
        if (currentSpec.packageNames != null && currentSpec.packageNames.length > 0) {
            String ipkg = findInstalledPackage(currentSpec);
            card.addView(rowLine("安装状态", ipkg != null ? "已安装（" + ipkg + "）" : "未安装（可打开来源页获取）"));
        } else {
            card.addView(rowLine("运行位置", "终端 / Linux 环境（非独立 APK）"));
        }
        TextView limits = ui.text("限制与说明：" + currentSpec.limitations,
                12f, M3.ON_SURFACE_VARIANT, false);
        limits.setLineSpacing(ui.dp(3), 1f);
        limits.setLayoutParams(ui.matchWrap(8));
        limits.setVisibility(View.GONE);
        card.addView(limits);

        TextView toggleLimits = ui.text("展开限制与注意事项 ›", 12f, M3.PRIMARY, true);
        toggleLimits.setPadding(0, ui.dp(10), 0, ui.dp(2));
        toggleLimits.setOnClickListener(v -> {
            boolean show = limits.getVisibility() != View.VISIBLE;
            limits.setVisibility(show ? View.VISIBLE : View.GONE);
            toggleLimits.setText(I18n.t(show ? "收起限制与注意事项 ›" : "展开限制与注意事项 ›"));
        });
        card.addView(toggleLimits);

        TextView tip = ui.text("提示：导入后需要在目标应用中手动选择刚导入的模型（或手动拉取模型列表），默认模型不会自动切换。",
                11.5f, M3.PRIMARY, true);
        tip.setLineSpacing(ui.dp(2), 1f);
        tip.setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(9));
        tip.setBackground(ui.round(ui.col(M3.PRIMARY_CONTAINER), 12f));
        tip.setLayoutParams(ui.matchWrap(10));
        card.addView(tip);

        String evidence = currentSpec.evidence != null ? currentSpec.evidence : "";
        TextView evBtn = ui.text("查看核实依据与源码证据 ›", 12f, M3.PRIMARY, true);
        evBtn.setPadding(0, ui.dp(8), 0, ui.dp(4));
        evBtn.setClickable(true);
        evBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("核实依据（" + currentSpec.name + "）")
                .setMessage("协议说明：\n" + currentSpec.protocolNote + "\n\n证据来源：\n" + evidence
                        + "\n\n官方/项目链接：\n" + currentSpec.sourceUrl)
                .setPositiveButton("知道了", null)
                .setNeutralButton("复制来源链接", (d, w) -> {
                    Clip.plain(this, "sourceUrl", currentSpec.sourceUrl);
                    toast("来源链接已复制");
                }).show());
        card.addView(evBtn);

        addButtonRow(card,
                new String[][]{{"打开目标应用"}, {"来源/商店页"}},
                new boolean[]{false, false}, new int[]{101, 102});
        box.addView(card);
    }

    private void buildUnsupportedSection(LinearLayout box) {
        LinearLayout card = cardBox("为什么没有「一键导入」？", null);
        TextView body = ui.text(currentSpec.protocolNote + "\n\n" + currentSpec.limitations,
                12.5f, M3.ON_SURFACE, false);
        body.setLineSpacing(ui.dp(3), 1f);
        card.addView(body);
        String ipkg = findInstalledPackage(currentSpec);
        addButtonRow(card, new String[][]{{ipkg != null ? "打开官方 App 查看" : "前往官方下载页"}},
                new boolean[]{true}, new int[]{ipkg != null ? 101 : 103});
        box.addView(card);
    }

    private TextView rowLine(String label, String value) {
        TextView t = ui.text(label + "：" + (value == null ? "" : value), 12f, M3.ON_SURFACE, false);
        t.setLineSpacing(ui.dp(2), 1f);
        t.setTextIsSelectable(false);
        t.setLayoutParams(ui.matchWrap(6));
        return t;
    }

    private void buildGatewayAddressSection(LinearLayout box) {
        LinearLayout card = cardBox("1. 网关连接地址", "区分 API 端口与控制台端口；默认使用本机回环 127.0.0.1，不自动开启局域网。");
        final boolean gwUp = cachedGwUp;
        int conflict = GatewayService.portConflict;
        TextView statusT = ui.text(gwUp ? "网关状态：运行中（API 端口 " + GatewayService.gatewayPort(this)
                        + "，Web 控制台端口 " + GatewayService.webPort(this) + "）"
                        : "网关状态：未运行", 12.5f, gwUp ? M3.TERTIARY : M3.ERROR, true);
        statusT.setLayoutParams(ui.matchWrap(4));
        card.addView(statusT);
        if (conflict != 0) {
            TextView cft = ui.text("⚠ 检测到端口冲突（端口 " + conflict + " 被其他实例占用）。如果与原版 Magpie 并存且同时运行，"
                    + "两个实例会互相抢 3425/3430 端口导致退出，请先停止原版或在下方改端口。", 12f, M3.ERROR, true);
            cft.setLineSpacing(ui.dp(2), 1f);
            cft.setLayoutParams(ui.matchWrap(6));
            card.addView(cft);
        }

        if (Prefs.dashboardActive(this)) {
            TextView dash = ui.text("当前处于看板模式（只读远端），本机网关不会运行。如需本机导入，请先退出看板模式。", 12f, M3.ERROR, true);
            dash.setLayoutParams(ui.matchWrap(6));
            card.addView(dash);
        }

        LinearLayout portRow = ui.row();
        portRow.setGravity(Gravity.CENTER_VERTICAL);
        portRow.addView(ui.text("API 端口", 12.5f, M3.ON_SURFACE, true), ui.wrap());
        final EditText portInput = makeInput("3425", String.valueOf(targetPort), false, false);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setContentDescription("目标 API 端口输入框");
        portInputField = portInput;
        LinearLayout.LayoutParams plp = ui.weight(1f);
        plp.leftMargin = ui.dp(10);
        portRow.addView(portInput, plp);
        card.addView(portRow, ui.matchWrap(8));

        LinearLayout switchHost = switchRow("跨设备 / 局域网访问（非 127.0.0.1）",
                crossDevice ? "当前使用局域网地址。127.0.0.1 在另一台设备上指向它自己，不能使用！"
                        : "同机应用请保持关闭；仅当 Agent 在另一台手机/电脑/远端发起请求时才开启",
                crossDevice, (b, checked) -> {
                    if (checked == crossDevice) {
                        return;
                    }
                    applyCrossDeviceToggle(checked);
                });
        switchHost.setLayoutParams(ui.matchWrap(10));
        card.addView(switchHost);

        if (crossDevice) {
            final EditText hostInput = makeInput("手机局域网 IP，如 192.168.1.100", targetHost, false, false);
            hostInput.setContentDescription("局域网地址输入框");
            card.addView(hostInput, ui.matchWrap(8));
            String lan = defaultLanHost();
            TextView lanHint = ui.text("检测到本机局域网 IP：" + (lan.isEmpty() ? "未获取到（请确认已连 Wi-Fi）" : lan)
                    + "\n局域网当前开关：" + (Prefs.lan(this) ? "已开启" : "未开启")
                    + "。跨设备必须把 Magpie 的「允许局域网访问」打开，并使用专用密钥鉴权。", 11.5f, M3.ON_SURFACE_VARIANT, false);
            lanHint.setLineSpacing(ui.dp(2), 1f);
            card.addView(lanHint, ui.matchWrap(5));
            LinearLayout applyBtn = ui.actionButton(0, "应用地址并测试", 0, true);
            applyBtn.setOnClickListener(v -> {
                applyHostAndPort(crossDevice ? hostInput.getText().toString().trim() : "127.0.0.1",
                        portInput.getText().toString().trim());
            });
            card.addView(applyBtn, ui.matchWrap(8));
        } else {
            TextView addrTxt = ui.text("API Base URL：http://" + targetHost + ":" + targetPort
                    + "（OpenAI 客户端填 http://" + targetHost + ":" + targetPort + "/v1）\n"
                    + "Web 控制台地址（本机）：http://127.0.0.1:" + GatewayService.webPort(this)
                    + "（仅供人浏览，不能当 API 地址填！）\n改上方「API 端口」后点「应用端口」更新导出地址；"
                    + "若要把 Magpie 本机监听端口改掉（如避开原版占用），点下方「改本机监听端口」。", 11.5f, M3.ON_SURFACE_VARIANT, false);
            addrTxt.setLineSpacing(ui.dp(2), 1f);
            card.addView(addrTxt, ui.matchWrap(8));
            LinearLayout applyLocalPort = ui.actionButton(0, "应用端口（更新导出地址并测试）", 0, true);
            applyLocalPort.setContentDescription("应用端口按钮");
            applyLocalPort.setOnClickListener(v -> {
                applyHostAndPort("127.0.0.1", portInput.getText().toString().trim());
            });
            card.addView(applyLocalPort, ui.matchWrap(8));
            addButtonRow(card, new String[][]{
                            {gwUp ? "测试连接" : "启动网关", "改本机监听端口", "网关/局域网设置"}},
                    new boolean[]{true, false, false}, new int[]{gwUp ? 110 : 111, 112, 113});
        }

        if (statusMessage != null && !statusMessage.isEmpty()) {
            TextView stMsg = ui.text(statusMessage, 11.5f, M3.ON_SURFACE, false);
            stMsg.setLineSpacing(ui.dp(2), 1f);
            stMsg.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
            stMsg.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGH), 10f));
            stMsg.setContentDescription("连接状态提示");
            card.addView(stMsg, ui.matchWrap(8));
        }
        box.addView(card);
    }

    private void applyCrossDeviceToggle(boolean on) {
        if (!on) {
            crossDevice = false;
            targetHost = "127.0.0.1";
            selectedKey = findDefaultKeyForMode(keyOptions);
            preserveDefaultModel = true;
            renderDetailPage();
            refreshGatewayAsync(true);
            return;
        }
        confirmDialog("开启跨设备 / 局域网模式？", "风险提示",
                "1) 127.0.0.1 只在本机有效。跨设备/远端 Agent 访问时必须填手机的局域网 IP（或用反向代理地址）。\n"
                        + "2) 同一局域网内任何拿到网关密钥的设备都能调用你的模型并消耗额度，务必使用专用密钥并妥善保管。\n"
                        + "3) 本操作不会自动开启局域网开关。若 Magpie 尚未允许局域网访问，需要在确认弹窗中显式开启（网关将重启）。\n"
                        + "4) 明文 HTTP 在不可信公共 Wi-Fi 下可能被窃听，请只在可信家庭/办公网络使用。",
                "开启并使用局域网地址", () -> {
                    crossDevice = true;
                    targetHost = defaultLanHost();
                    selectedKey = findDefaultKeyForMode(keyOptions);
                    renderDetailPage();
                    if (!Prefs.lan(this)) {
                        confirmEnableLanAndRestart();
                    } else {
                        refreshGatewayAsync(true);
                    }
                }, "取消", null);
    }

    private void confirmEnableLanAndRestart() {
        confirmDialog("需要开启「允许局域网访问」",
                null,
                "检测到 Magpie 当前仅监听本机回环（局域网未开启）。跨设备访问必须开启局域网共享并让网关重启一次。\n\n"
                        + "仅当你确实要从另一台设备访问时才确认。",
                "开启并重启网关", () -> {
                    try {
                        LanSync.set(this, true);
                        GatewayService.restart(this);
                        toast("已开启局域网共享并重启网关，请稍候…");
                        mainHandler.postDelayed(() -> loadKeysAndModelsAsync(), 6000);
                    } catch (Throwable t) {
                        toast("开启失败：" + t.getMessage());
                    }
                }, "暂不开启（仅改地址）", () -> refreshGatewayAsync(true));
    }

    private transient EditText portInputField;

    private void applyPendingPortInputIfPresent() {
        if (portInputField == null) {
            return;
        }
        String raw = portInputField.getText().toString().trim();
        if (AgentModels.validateTargetPort(raw) != null) {
            return;
        }
        int p = Integer.parseInt(raw);
        if (p != targetPort) {
            targetPort = p;
        }
    }

    private void applyHostAndPort(String host, String portStr) {
        if (host == null || host.isEmpty()) {
            toast("请输入可达的地址（同机为 127.0.0.1，跨设备为手机局域网 IP）");
            return;
        }
        String portErr = AgentModels.validateTargetPort(portStr);
        if (portErr != null) {
            toast(portErr);
            return;
        }
        int p = Integer.parseInt(portStr.trim());
        if (!AgentModels.isLoopbackHost(host) && selectedKey != null && "magpie".equals(selectedKey.secret)) {
            crossDevice = true;
            selectedKey = findDefaultKeyForMode(keyOptions);
            toast("已切换到非回环地址，自动为你选用专用网关密钥（回环占位密钥不可用于跨设备）");
        }
        targetHost = host;
        targetPort = p;
        renderDetailPage();
        loadKeysAndModelsAsync();
    }

    private void buildKeySection(LinearLayout box) {
        LinearLayout card = cardBox("2. 网关密钥", "只使用 Magpie 网关密钥（绝不接触上游 API Key、Cookie 或 OAuth 令牌）。优先选可单独撤销的专用密钥。");
        if (keyOptions.isEmpty()) {
            card.addView(rowLine("加载状态", "正在读取密钥列表…（网关需已启动）"));
        }
        for (AgentModels.KeyOption opt : keyOptions) {
            final AgentModels.KeyOption item = opt;
            boolean sel = selectedKey != null && item.secret.equals(selectedKey.secret);
            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(9));
            row.setBackground(sel
                    ? ui.roundStroke(ui.col(M3.PRIMARY_CONTAINER), 12f, ui.col(M3.PRIMARY), 1.5f)
                    : ui.roundStroke(ui.col(M3.SURFACE_CONTAINER_HIGH), 12f, ui.col(M3.OUTLINE_VARIANT), 1f));
            LinearLayout info = ui.column();
            info.addView(ui.text((sel ? "● " : "○ ") + item.name, 12.5f, M3.ON_SURFACE, true));
            TextView sk = ui.text(item.masked + "\n" + item.scopeLabel, 10.5f, M3.ON_SURFACE_VARIANT, false);
            sk.setTypeface(Typeface.MONOSPACE);
            info.addView(sk, ui.matchWrap(2));
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (item.secret != null && item.secret.length() >= 8 && !"magpie".equals(item.secret)) {
                TextView copySk = ui.text("复制密钥", 11f, M3.PRIMARY, true);
                copySk.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
                copySk.setClickable(true);
                copySk.setContentDescription("复制密钥 " + item.name);
                copySk.setOnClickListener(v -> confirmCopySecret(item));
                row.addView(copySk);
            }
            row.setClickable(true);
            row.setContentDescription("选择密钥 " + item.name);
            row.setOnClickListener(v -> {
                selectedKey = item;
                statusMessage = "已切换密钥「" + item.name + "」，正在按该密钥权限刷新可用模型…";
                renderDetailPage();
                loadModelsOnlyAsync();
            });
            card.addView(row, ui.matchWrap(7));
        }
        addButtonRow(card, new String[][]{
                        {"新建专用密钥", "撤销选中密钥", "刷新密钥"}},
                new boolean[]{true, false, false}, new int[]{120, 121, 122});
        box.addView(card);
    }

    private void confirmCopySecret(AgentModels.KeyOption item) {
        confirmDialog("复制网关密钥到剪贴板？",
                "敏感操作",
                "密钥「" + item.name + "」将以敏感标记写入系统剪贴板（Android 13+ 自动隐藏预览）。"
                        + "请勿粘贴到不可信聊天群或网页。密钥明文：" + item.masked,
                "确认复制（敏感）", () -> {
                    Clip.sensitive(this, "Magpie gateway key", item.secret);
                    toast("已以敏感标记复制密钥到剪贴板");
                }, "取消", null);
    }

    private void showCreateKeyDialog() {
        final EditText[] holder = new EditText[1];
        Dialog dlg = PopDialogs.centerCard(this, ui, "新建客户端专用网关密钥", "可撤销",
                "将创建一把独立的网关密钥（sk-magpie-key-…），专供当前目标客户端使用，可随时单独撤销，不影响其它客户端。",
                "创建并选中", into -> {
                    EditText nameIn = makeInput("密钥名称，如 RikkaHub-本机", defaultKeyName(), false, false);
                    nameIn.setContentDescription("新密钥名称输入框");
                    into.addView(nameIn, ui.matchWrap(10));
                    holder[0] = nameIn;
                }, () -> {
                    EditText nameIn = holder[0];
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) {
                        name = defaultKeyName();
                    }
                    final String finalName = name;
                    toast("正在创建专用密钥…");
                    new Thread(() -> {
                        try {
                            List<String> restrict = currentSpec != null && currentSpec.multiModel
                                    ? new ArrayList<>(selectedModels) : null;
                            AgentModels.KeyOption created = AgentGatewaySource.createDedicatedKey(
                                    this, finalName, null);
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                keyOptions.add(0, created);
                                selectedKey = created;
                                toast("专用密钥已创建：" + created.masked + "\n密钥明文不会显示在界面上；导出含密钥文件需单独确认。");
                                renderDetailPage();
                            });
                        } catch (Throwable t) {
                            runOnUiThread(() -> toast("创建密钥失败：" + t.getMessage()
                                    + "（请确认网关已运行，且未在看板模式）"));
                        }
                    }, "create-dedicated-key").start();
                }, "取消", null);
    }

    private String defaultKeyName() {
        String base = currentSpec != null ? currentSpec.id : "agent";
        String t = new SimpleDateFormat("MMddHHmm", Locale.US).format(new Date());
        return "Magpie-" + base + "-" + t;
    }

    private void confirmRevokeSelectedKey() {
        if (selectedKey == null || !selectedKey.revocable || selectedKey.id == null || selectedKey.id.isEmpty()) {
            toast("请先选择一把「网关密钥」（sk-magpie-key-…）再撤销；回环占位 magpie 不是独立密钥，无需撤销。");
            return;
        }
        confirmDialog("撤销这把网关密钥？",
                "不可恢复",
                "将永久撤销「" + selectedKey.name + "」（" + selectedKey.masked + "）。\n"
                        + "撤销后：\n· 所有仍在使用这把密钥的应用将无法再调用网关；\n"
                        + "· 本操作只撤销密钥本身，不会删除目标应用里已经保存的配置；\n"
                        + "· 之后请回到目标应用重新选择其它密钥。",
                "确认撤销此密钥", () -> {
                    final String kid = selectedKey.id;
                    new Thread(() -> {
                        try {
                            AgentGatewaySource.revokeDedicatedKey(this, kid);
                            runOnUiThread(() -> {
                                toast("该网关密钥已撤销");
                                selectedKey = findDefaultKeyForMode(AgentGatewaySource.listGatewayKeys(this));
                                loadKeysAndModelsAsync();
                            });
                        } catch (Throwable t) {
                            runOnUiThread(() -> toast("撤销失败：" + t.getMessage()));
                        }
                    }, "revoke-dedicated-key").start();
                }, "取消", null);
    }

    private void buildModelSection(LinearLayout box) {
        LinearLayout card = cardBox("3. 选择模型", currentSpec.multiModel
                ? "支持多选；带 ★ 的为首选模型（字段行和主模型引用使用首选）。默认只勾选第一个可用模型。"
                : "目标格式主要使用单个模型，这里取首选模型写入配置。");
        if (allModels.isEmpty()) {
            TextView emptyTip = ui.text("尚未获取到可用模型。\n可能原因：网关未运行、网关还没添加/开启上游供应商，或专用密钥限定了模型白名单。\n"
                    + "你也可以点击下方「手动添加模型 ID」直接输入。", 12f, M3.ON_SURFACE_VARIANT, false);
            emptyTip.setLineSpacing(ui.dp(2), 1f);
            card.addView(emptyTip, ui.matchWrap(6));
        } else {
            TextView selInfo = ui.text("已发现 " + allModels.size() + " 个模型 · 已勾选 "
                    + selectedModels.size() + " 个 · 首选：" + (primaryModel != null ? primaryModel : "未设置"),
                    12f, M3.PRIMARY, true);
            card.addView(selInfo, ui.matchWrap(6));

            final EditText mSearch = makeInput("搜索模型 ID（输入即过滤列表）", modelQuery, false, false);
            mSearch.setContentDescription("模型搜索框");
            mSearch.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    modelQuery = s == null ? "" : s.toString();
                    renderModelListInto(modelListBox);
                }

                @Override
                public void afterTextChanged(Editable s) {
                }
            });
            card.addView(mSearch, ui.matchWrap(8));

            LinearLayout quick = ui.row();
            TextView selFirst = quickLink("仅选首个");
            selFirst.setOnClickListener(v -> {
                selectedModels.clear();
                if (!allModels.isEmpty()) {
                    selectedModels.add(allModels.get(0).id);
                }
                primaryModel = selectedModels.isEmpty() ? null : selectedModels.get(0);
                renderDetailPage();
            });
            LinearLayout.LayoutParams q1 = ui.wrap();
            q1.rightMargin = ui.dp(14);
            quick.addView(selFirst, q1);

            TextView selAllFiltered = quickLink("勾选筛选结果");
            selAllFiltered.setOnClickListener(v -> {
                if (!currentSpec.multiModel) {
                    toast("该目标格式主要使用单个模型，请直接勾选想要的模型");
                    return;
                }
                for (AgentModels.ModelInfo m : allModels) {
                    if (matchesModel(m, modelQuery) && !selectedModels.contains(m.id)) {
                        selectedModels.add(m.id);
                    }
                }
                if (primaryModel == null && !selectedModels.isEmpty()) {
                    primaryModel = selectedModels.get(0);
                }
                renderDetailPage();
            });
            LinearLayout.LayoutParams q2 = ui.wrap();
            q2.rightMargin = ui.dp(14);
            quick.addView(selAllFiltered, q2);

            TextView refreshM = quickLink("重新拉取");
            refreshM.setOnClickListener(v -> loadKeysAndModelsAsync());
            quick.addView(refreshM);
            card.addView(quick, ui.matchWrap(6));

            modelListBox = ui.column();
            card.addView(modelListBox, ui.matchWrap(6));
            renderModelListInto(modelListBox);
        }
        LinearLayout manualRow = ui.row();
        TextView manualAdd = quickLink("＋ 手动添加模型 ID");
        manualAdd.setOnClickListener(v -> showAddManualModelDialog());
        manualRow.addView(manualAdd);
        card.addView(manualRow, ui.matchWrap(8));
        box.addView(card);
    }

    private LinearLayout modelListBox;

    private TextView quickLink(String text) {
        TextView t = ui.text(text, 12f, M3.PRIMARY, true);
        t.setPadding(ui.dp(4), ui.dp(6), ui.dp(8), ui.dp(6));
        t.setClickable(true);
        return t;
    }

    private boolean matchesModel(AgentModels.ModelInfo m, String q) {
        if (q == null || q.trim().isEmpty()) {
            return true;
        }
        String needle = q.trim().toLowerCase(Locale.ROOT);
        return m.id.toLowerCase(Locale.ROOT).contains(needle)
                || m.displayName.toLowerCase(Locale.ROOT).contains(needle)
                || m.provider.toLowerCase(Locale.ROOT).contains(needle);
    }

    private void renderModelListInto(LinearLayout container) {
        if (container == null) {
            return;
        }
        container.removeAllViews();
        int count = 0;
        int maxShow = 80;
        for (final AgentModels.ModelInfo m : allModels) {
            if (!matchesModel(m, modelQuery)) {
                continue;
            }
            if (count >= maxShow) {
                container.addView(ui.text("已显示前 " + maxShow + " 个匹配项，请用上方搜索框精确查找其余模型。",
                        11f, M3.ON_SURFACE_VARIANT, false), ui.matchWrap(4));
                break;
            }
            count++;
            final boolean sel = selectedModels.contains(m.id);
            final boolean isPrimary = m.id.equals(primaryModel);
            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(8), ui.dp(7), ui.dp(8), ui.dp(7));
            row.setBackground(sel ? ui.round(ui.col(M3.PRIMARY_CONTAINER), 10f)
                    : ui.round(ui.col(M3.SURFACE_CONTAINER_HIGH), 10f));
            TextView cb = ui.text(sel ? "☑" : "☐", 16f, sel ? M3.PRIMARY : M3.ON_SURFACE_VARIANT, true);
            row.addView(cb);

            LinearLayout mid = ui.column();
            TextView idt = ui.text(m.id, 12f, M3.ON_SURFACE, sel);
            idt.setTypeface(Typeface.MONOSPACE);
            mid.addView(idt);
            String meta = m.provider.isEmpty() ? "" : ("来源 " + m.provider);
            if (m.contextWindow > 0) {
                meta += (meta.isEmpty() ? "" : " · ") + "上下文 " + (m.contextWindow / 1000) + "K";
            }
            if (m.reasoning) {
                meta += (meta.isEmpty() ? "" : " · ") + "推理";
            }
            if (!meta.isEmpty()) {
                mid.addView(ui.text(meta, 10.5f, M3.ON_SURFACE_VARIANT, false));
            }
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = ui.dp(8);
            row.addView(mid, mlp);

            if (sel) {
                TextView star = ui.text(isPrimary ? "★首选" : "☆设首选", 11f,
                        isPrimary ? M3.PRIMARY : M3.ON_SURFACE_VARIANT, true);
                star.setPadding(ui.dp(8), ui.dp(4), ui.dp(4), ui.dp(4));
                star.setClickable(true);
                star.setContentDescription("设为首选模型 " + m.id);
                star.setOnClickListener(v -> {
                    primaryModel = m.id;
                    renderDetailPage();
                });
                row.addView(star);
            }
            row.setClickable(true);
            row.setContentDescription("勾选模型 " + m.id);
            row.setOnClickListener(v -> {
                toggleModelSelection(m.id);
                renderDetailPage();
            });
            container.addView(row, ui.matchWrap(5));
        }
    }

    private void toggleModelSelection(String id) {
        if (selectedModels.contains(id)) {
            selectedModels.remove(id);
            if (id.equals(primaryModel)) {
                primaryModel = selectedModels.isEmpty() ? null : selectedModels.get(0);
            }
        } else {
            if (!currentSpec.multiModel) {
                selectedModels.clear();
            }
            selectedModels.add(id);
            if (primaryModel == null || !selectedModels.contains(primaryModel)) {
                primaryModel = id;
            }
        }
        mergedPreviewText = null;
    }

    private void showAddManualModelDialog() {
        LinearLayout wrap = ui.column();
        final EditText in = makeInput("模型 ID（如 provider/model 或分组名）", "", false, false);
        in.setContentDescription("手动模型 ID 输入框");
        wrap.addView(in);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("手动添加模型 ID")
                .setMessage("当网关模型列表为空、或密钥只列出了部分模型时，可手动填入已确认可用的模型 ID。")
                .setView(wrap)
                .setPositiveButton("添加", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(d -> {
            Ui.style(this, dlg);
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String id = in.getText().toString().trim();
                if (id.isEmpty()) {
                    toast("模型 ID 不能为空");
                    return;
                }
                boolean found = false;
                for (AgentModels.ModelInfo m : allModels) {
                    if (m.id.equals(id)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    allModels.add(0, new AgentModels.ModelInfo(id, id, "手动添加"));
                }
                if (!selectedModels.contains(id)) {
                    selectedModels.add(id);
                }
                primaryModel = id;
                mergedPreviewText = null;
                dlg.dismiss();
                renderDetailPage();
            });
        });
        dlg.show();
    }

    // ======================================================================
    // 配置预览、合并与导出
    // ======================================================================

    private String uniqueLabel() {
        return AgentModels.uniqueLabel(currentSpec != null ? "Magpie" : "Magpie",
                Collections.singletonList("magpie"));
    }

    private String previewLabel() {
        if (currentSpec == null) {
            return "Magpie";
        }
        String base = "Magpie";
        if ("minis".equals(currentSpec.id)) {
            base = "Magpie-Minis";
        } else if ("rikkahub".equals(currentSpec.id)) {
            base = "Magpie-Rikka";
        } else if ("operit".equals(currentSpec.id)) {
            base = "Magpie-Operit";
        }
        if (selectedKey != null && selectedKey.revocable && !selectedKey.id.isEmpty()) {
            base = base + "·" + (selectedKey.id.length() >= 4
                    ? selectedKey.id.substring(selectedKey.id.length() - 4) : selectedKey.id);
        }
        return base;
    }

    private AgentModels.Context buildExportContext(boolean withSecret) {
        AgentModels.Context c = AgentGatewaySource.buildBaseContext(this, targetHost, targetPort);
        c.location = crossDevice ? AgentModels.Location.REMOTE
                : (currentSpec != null ? currentSpec.defaultLocation : AgentModels.Location.LOCAL_APP);
        c.keyOption = selectedKey;
        c.apiKey = withSecret && selectedKey != null && selectedKey.secret != null
                && !selectedKey.secret.isEmpty() ? selectedKey.secret : "magpie";
        c.selectedModels.clear();
        c.selectedModels.addAll(selectedModels);
        if (c.selectedModels.isEmpty() && primaryModel != null) {
            c.selectedModels.add(primaryModel);
        }
        c.primaryModel = primaryModel != null ? primaryModel : c.primaryModelOrFirst();
        c.primaryContextWindow = 0;
        for (AgentModels.ModelInfo mi : allModels) {
            if (mi.id != null && mi.id.equals(c.primaryModel) && mi.contextWindow > 0) {
                c.primaryContextWindow = mi.contextWindow;
                break;
            }
        }
        c.providerLabel = previewLabel();
        c.preserveDefaultModel = preserveDefaultModel;
        c.existingConfig = existingConfigText;
        return c;
    }

    private boolean supportsMergeJson() {
        if (currentSpec == null) {
            return false;
        }
        String id = currentSpec.id;
        return "claude-code".equals(id) || "opencode-cli".equals(id)
                || "openclaw-cli".equals(id) || "openclaw-termux-app".equals(id)
                || "gemini-cli".equals(id);
    }

    private String buildFragmentText(boolean withSecret) throws Exception {
        AgentModels.Context ctx = buildExportContext(withSecret);
        String label = previewLabel();
        if (mergedPreviewText != null && supportsMergeJson()) {
            return mergedPreviewText;
        }
        if (supportsMergeJson()) {
            return AgentFormats.mergeExistingJson(currentSpec.id, existingConfigText,
                    ctx, preserveDefaultModel);
        }
        if ("chatterui".equals(currentSpec.id)) {
            return AgentFormats.chatterUiValuesJson(ctx, label);
        }
        if ("minis".equals(currentSpec.id) || "twoagent".equals(currentSpec.id)
                || "operit".equals(currentSpec.id)) {
            return currentSpec.configBuilder != null
                    ? currentSpec.configBuilder.build(ctx, label)
                    : AgentFormats.genericOpenAiJson(ctx);
        }
        if (currentSpec.configBuilder != null) {
            return currentSpec.configBuilder.build(ctx, label);
        }
        return AgentFormats.genericOpenAiJson(ctx);
    }

    private void buildConfigPreviewSection(LinearLayout box) {
        LinearLayout card = cardBox("4. 脱敏配置预览", "预览中所有真实网关密钥（含 Base64 编码后的形式）都会被替换为掩码，可放心查看与截图。");
        String rawText;
        try {
            rawText = buildFragmentText(selectedKey != null
                    && selectedKey.secret != null && selectedKey.secret.length() >= 8);
        } catch (Throwable t) {
            rawText = "（配置生成提示：" + t.getMessage() + "）";
        }
        String safePreview = AgentModels.redactSecrets(rawText,
                selectedKey != null ? selectedKey.secret : null);
        TextView preview = ui.mono(safePreview, 11f, M3.ON_SURFACE);
        preview.setTextIsSelectable(true);
        preview.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
        preview.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGH), 12f));
        preview.setContentDescription("脱敏预览文本");
        ScrollView ps = new ScrollView(this);
        ps.addView(preview);
        int maxH = ui.dp(230);
        ps.getLayoutParams();
        LinearLayout.LayoutParams pslp = ui.matchWrap(8);
        pslp.height = Math.min(maxH, Math.max(ui.dp(80), safePreview.length() * ui.dp(5) / 3));
        card.addView(ps, pslp);

        addButtonRow(card, new String[][]{
                        {"复制脱敏预览", "复制完整片段（默认不含真实密钥）"}},
                new boolean[]{false, true}, new int[]{130, 131});

        if (supportsMergeJson()) {
            LinearLayout mergeBox = ui.column();
            TextView mt = ui.text("合并到你现有的 JSON 配置（不覆盖原有其他配置）", 13f, M3.ON_SURFACE, true);
            mergeBox.addView(mt, ui.matchWrap(10));
            final EditText existIn = makeInput("在此粘贴现有的 settings.json / opencode.json / openclaw.json 全文",
                    existingConfigText, true, false);
            existIn.setMinLines(3);
            existIn.setContentDescription("现有 JSON 粘贴框");
            mergeBox.addView(existIn);
            LinearLayout keepRow = switchRow("合并时保留原有默认模型（推荐）",
                    "开启：只合并 provider / env 地址与密钥，保留你原有的默认 model；关闭才会写入新的默认 model",
                    preserveDefaultModel, (b, checked) -> {
                        preserveDefaultModel = checked;
                        mergedPreviewText = null;
                    });
            mergeBox.addView(keepRow, ui.matchWrap(6));
            LinearLayout mergeBtn = ui.actionButton(0, "合并并预览", 0, true);
            mergeBtn.setContentDescription("执行合并预览按钮");
            mergeBtn.setOnClickListener(v -> {
                existingConfigText = existIn.getText().toString();
                AgentModels.Context ctx = buildExportContext(selectedKey != null
                        && selectedKey.secret != null && selectedKey.secret.length() >= 8);
                try {
                    mergedPreviewText = AgentFormats.mergeExistingJson(currentSpec.id,
                            existingConfigText, ctx, preserveDefaultModel);
                    toast("合并成功，已在上方预览（已脱敏）。");
                    renderDetailPage();
                } catch (Throwable t) {
                    toast("合并失败：你粘贴的内容不是有效的 JSON 对象（" + t.getMessage() + "）。原有内容未做任何修改。");
                }
            });
            mergeBox.addView(mergeBtn, ui.matchWrap(8));
            card.addView(mergeBox, ui.matchWrap(4));
        }

        if ("minis".equals(currentSpec.id) || "twoagent".equals(currentSpec.id)) {
            LinearLayout altRow = ui.row();
            TextView alt = quickLink("备选：复制 minis-config 指令（粘贴到 Minis 对话内由它执行）");
            alt.setOnClickListener(v -> {
                AgentModels.Context ctx = buildExportContext(selectedKey != null
                        && selectedKey.secret != null && selectedKey.secret.length() >= 8);
                String cmd = AgentFormats.minisConfigCommand(ctx, previewLabel());
                Clip.plain(this, "minis-config", cmd);
                toast("已复制 minis-config 指令（含密钥时指令内有密钥明文，请仅发给本机 Minis）。\n"
                        + "注意：普通 App 不能跨进程直接运行 minis-config，需你粘贴到 Minis 对话后确认执行。");
            });
            altRow.addView(alt);
            card.addView(altRow, ui.matchWrap(6));
        }
        box.addView(card);
    }

    private Object buildFilePayload(boolean withSecret) throws Exception {
        AgentModels.Context ctx = buildExportContext(withSecret);
        if (currentSpec.fileBuilder != null) {
            return currentSpec.fileBuilder.build(ctx, previewLabel());
        }
        if (currentSpec.configBuilder != null) {
            Object o = currentSpec.configBuilder.build(ctx, previewLabel());
            if (o != null) {
                return o;
            }
        }
        return buildFragmentText(withSecret);
    }

    private String exportFileName() {
        String prefix = currentSpec.fileNamePrefix == null ? "magpie-config" : currentSpec.fileNamePrefix;
        String ext = currentSpec.fileExtension == null ? ".json" : currentSpec.fileExtension;
        String t = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return prefix + "-" + t + ext;
    }

    private void buildExportSection(LinearLayout box) {
        LinearLayout card = cardBox("5. 导入到 " + currentSpec.name, currentSpec.summary);
        String targetPkg = findInstalledPackage(currentSpec);

        if ("kelivo".equals(currentSpec.id)) {
            addButtonRow(card, new String[][]{
                            {"复制 Kelivo 导入分享串", "复制含密钥分享串"}},
                    new boolean[]{true, false}, new int[]{132, 133});
            TextView tip = ui.text("复制后切到 Kelivo：设置 → 供应商 → 右上角「云下载/导入」图标 → 在「导入供应商」弹窗粘贴 → 点「导入」。",
                    11.5f, M3.ON_SURFACE_VARIANT, false);
            tip.setLineSpacing(ui.dp(2), 1f);
            card.addView(tip, ui.matchWrap(6));
        }

        if (currentSpec.webViewOrigin != null && !currentSpec.webViewOrigin.isEmpty()) {
            addButtonRow(card, new String[][]{
                    {"允许本机网页来源 " + currentSpec.webViewOrigin + " 调用网关"}},
                    new boolean[]{true}, new int[]{134});
        }
        if ("chatbox-mobile".equals(currentSpec.id)) {
            addButtonRow(card, new String[][]{
                            {"复制 Chatbox 导入 JSON", "复制含密钥 JSON"}},
                    new boolean[]{true, false}, new int[]{135, 136});
        }

        if (currentSpec.fileBuilder != null || currentSpec.configBuilder != null
                || currentSpec.importMethod != AgentModels.ImportMethod.GUIDED) {
            TextView safeNote = ui.text("• 安全默认：分享/保存导出的文件默认不含真实网关密钥（写入公开回环占位 magpie）。\n"
                    + "• 当格式要求非空字段时，占位 magpie 可保证目标解析通过；若你的网关开启鉴权或为跨设备访问，"
                    + "可在导入后于目标内手动填入专用密钥，或点下方「含密钥导出」（需二次确认）。", 11.5f, M3.ON_SURFACE_VARIANT, false);
            safeNote.setLineSpacing(ui.dp(2), 1f);
            card.addView(safeNote, ui.matchWrap(6));

            boolean isFileImport = currentSpec.fileBuilder != null;
            if (isFileImport) {
                String shareLabel = ("minis".equals(currentSpec.id) || "twoagent".equals(currentSpec.id))
                        ? "分享给 " + shortTargetName() : "分享文件给目标应用";
                String[][] row1 = targetPkg != null
                        ? new String[][]{{shareLabel}, {"保存后导入"}}
                        : new String[][]{{"分享文件"}, {"保存后导入"}};
                addButtonRow(card, row1, new boolean[]{true, false}, new int[]{140, 141});
            }
            addButtonRow(card, new String[][]{
                            {isFileImport ? "含密钥导出并分享" : "含密钥导出配置"},
                            {"含密钥保存文件"}},
                    new boolean[]{false, false}, new int[]{142, 143});

            if (currentSpec.fileBuilder != null) {
                TextView formatHint = ui.text("生成文件格式：*" + currentSpec.fileExtension + "（"
                        + currentSpec.fileMime + "）", 11f, M3.ON_SURFACE_VARIANT, false);
                card.addView(formatHint, ui.matchWrap(6));
            }
        }

        if (targetPkg != null) {
            TextView sendNote = ui.text("状态提示：Magpie 把配置发出后无法知道目标应用内部结果。发送成功仅表示「已发送，请在目标应用确认」，不代表已导入完成。",
                    11f, M3.TERTIARY, false);
            sendNote.setLineSpacing(ui.dp(2), 1f);
            card.addView(sendNote, ui.matchWrap(8));
        }
        box.addView(card);
    }

    private void allowWebOriginAsync(final String origin) {
        toast("正在写入网关白名单…");
        new Thread(() -> {
            try {
                final String msg = AgentGatewaySource.allowCorsOrigin(this, origin);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        statusMessage = msg;
                        renderDetailPage();
                        toast(msg);
                    }
                });
            } catch (Throwable t) {
                final String err = String.valueOf(t.getMessage());
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        statusMessage = "写入网页白名单失败：" + err + "（请确认网关正在运行，也可在网页控制台 设置 → 网络与共享 手动添加）";
                        renderDetailPage();
                        toast(statusMessage);
                    }
                });
            }
        }, "allow-cors-origin").start();
    }

    private String shortTargetName() {
        String n = currentSpec.name;
        int p = n.indexOf('（');
        return p > 0 ? n.substring(0, p) : n;
    }

    private void exportAction(int code, boolean withSecret) {
        if (withSecret) {
            if (selectedKey == null || selectedKey.secret == null || selectedKey.secret.length() < 8
                    || "magpie".equals(selectedKey.secret)) {
                toast("当前未选中真实网关密钥（回环占位 magpie 无需作为秘密导出）。"
                        + "如需把真实密钥写入文件，请先点「新建专用密钥」或选择已有网关密钥。");
                return;
            }
            final String mask = selectedKey.masked;
            final boolean saveOnly = (code == 143);
            confirmDialog("确认导出含真实密钥的配置？", "高风险",
                    "你选择了把真实网关密钥写入导出文件（当前密钥：" + mask + "）。\n\n"
                            + "风险提示：\n"
                            + "1) 任何拿到该文件的人都能读取密钥并调用你的 Magpie 额度。\n"
                            + "2) 切勿上传到群聊、网盘公开链接或不受信任的应用。\n"
                            + "3) 临时分享文件通过只读 content:// URI 授权传输，存储于私有缓存，2 小时后自动清理，也可随时点右上角「管理 → 清理临时导出文件」。\n\n"
                            + "建议：仅在可信本机导入确有需要时这样做，完成后及时清理临时文件或撤销密钥。",
                    saveOnly ? "我已了解风险，保存含密钥文件" : "我已了解风险，分享含密钥文件",
                    () -> performExport(code == 143 || code == 141, withSecret),
                    "改用无密钥导出", () -> performExport(code == 141 || code == 143, false));
        } else {
            performExport(code == 141, false);
        }
    }

    private void performExport(boolean saveOnly, boolean withSecret) {
        toast("正在生成配置…");
        new Thread(() -> {
            try {
                final Object payload = buildFilePayload(withSecret);
                final String fname = exportFileName();
                final String mime = currentSpec.fileMime != null ? currentSpec.fileMime : "application/json";
                final File temp = AgentExportHelper.writeTempFile(this, fname, payload);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (saveOnly) {
                        try {
                            File saved = AgentExportHelper.saveToDownloads(this, temp, fname, mime);
                            toast("已保存到「下载」目录：" + fname
                                    + "\n请按下方步骤在目标应用中导入（不会覆盖已有同名配置或切换默认模型）。");
                            mergedPreviewText = null;
                        } catch (Throwable t) {
                            toast("保存失败：" + t.getMessage());
                        }
                    } else {
                        boolean direct = currentSpec != null
                                && ("minis".equals(currentSpec.id) || "twoagent".equals(currentSpec.id));
                        String pkg = currentSpec != null && currentSpec.packageNames != null
                                && currentSpec.packageNames.length > 0 ? currentSpec.packageNames[0] : null;
                        AgentExportHelper.shareFile(this, temp, mime, pkg, direct);
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> toast("生成文件失败：" + t.getMessage()));
            }
        }, "export-config").start();
    }

    // ======================================================================
    // 引导配置（步骤 + 逐项复制）
    // ======================================================================

    private void buildGuideSection(LinearLayout box) {
        LinearLayout card = cardBox("6. 在目标应用中的操作步骤",
                currentSpec.importMethod == AgentModels.ImportMethod.GUIDED
                        ? "本目标当前适配方式为「引导配置」（手动步骤）：请按以下步骤逐项复制填入。未标为自动导入。"
                        : "最短菜单路径（请手动在目标应用中确认最终结果）：");
        List<String> steps = currentSpec.renderSteps(buildExportContext(false), previewLabel());
        for (int i = 0; i < steps.size(); i++) {
            TextView st = ui.text((i + 1) + ". " + steps.get(i), 12f, M3.ON_SURFACE, false);
            st.setLineSpacing(ui.dp(3), 1f);
            st.setTextIsSelectable(true);
            st.setContentDescription("步骤 " + (i + 1));
            card.addView(st, ui.matchWrap(7));
        }

        TextView fieldHeader = ui.text("逐项复制字段（点击右侧按钮复制；密钥项需单独确认并打敏感标记）",
                12.5f, M3.PRIMARY, true);
        card.addView(fieldHeader, ui.matchWrap(12));

        List<String[]> fields = currentSpec.fieldRows(buildExportContext(false), previewLabel());
        AgentModels.Context exportCtx = buildExportContext(true);
        for (String[] row : fields) {
            final String k = row[0];
            final String v = row[1];
            final boolean isKeyField = k.contains("API Key") || k.contains("密钥") || k.contains("Key");
            LinearLayout r = ui.row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
            r.setBackground(ui.roundStroke(ui.col(M3.SURFACE_CONTAINER_HIGH), 10f, ui.col(M3.OUTLINE_VARIANT), 1f));
            LinearLayout col = ui.column();
            col.addView(ui.text(k, 11.5f, M3.ON_SURFACE_VARIANT, true));
            String displayVal = v;
            if (isKeyField && v.length() >= 8 && !"magpie".equals(v)) {
                displayVal = AgentModels.maskSecret(v);
            }
            TextView val = ui.mono(displayVal, 11.5f, M3.ON_SURFACE);
            val.setTextIsSelectable(true);
            col.addView(val, ui.matchWrap(2));
            r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView cp = ui.text("复制", 11.5f, M3.PRIMARY, true);
            cp.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
            cp.setBackground(ui.round(ui.col(M3.PRIMARY_CONTAINER), 999f));
            cp.setClickable(true);
            cp.setContentDescription("复制字段 " + k);
            cp.setOnClickListener(vw -> {
                String actual = v;
                if (isKeyField) {
                    actual = exportCtx.apiKey;
                    if (actual == null || actual.isEmpty()) {
                        actual = "magpie";
                    }
                    final String toCopy = actual;
                    confirmDialog("复制网关密钥？", "敏感",
                            "字段「" + k + "」属于密钥信息，将以系统敏感剪贴板标记复制（不显示明文预览）。确认继续？",
                            "复制密钥", () -> {
                                Clip.sensitive(this, k, toCopy);
                                toast("已以敏感标记复制「" + k + "」");
                            }, "取消", null);
                    return;
                }
                Clip.plain(this, k, actual);
                toast("已复制「" + k + "」");
            });
            r.addView(cp, ui.wrap());
            card.addView(r, ui.matchWrap(6));
        }
        box.addView(card);
    }

    // ======================================================================
    // 连接测试（免费模型探测 vs 需确认的流式推理）
    // ======================================================================

    private void buildTestSection(LinearLayout box) {
        LinearLayout card = cardBox("7. 测试网关连接与模型可用性",
                "① 连接测试只请求 GET /v1/models，不调用模型、不产生费用。\n"
                        + "② 流式推理测试会真实调用模型（消耗少量上游额度），必须由你确认后发起。");
        if (statusMessage != null && !statusMessage.isEmpty()) {
            TextView res = ui.text(statusMessage, 12f, M3.ON_SURFACE, false);
            res.setLineSpacing(ui.dp(3), 1f);
            res.setTextIsSelectable(true);
            res.setContentDescription("测试结果文本");
            card.addView(res, ui.matchWrap(8));
        }
        addButtonRow(card, new String[][]{
                        {busyProbe ? "测试中…" : "免费连接测试"},
                        {busyStream ? "推理测试中…" : "流式推理测试（需确认）"}},
                new boolean[]{true, false}, new int[]{150, 151});

        TextView help = ui.text("异常排查速查：\n"
                + "· 端口未通（Connection refused）→ 网关未启动，或原版 Magpie 与纯净版抢端口冲突。\n"
                + "· HTTP 401 / 403 → 密钥错误或已撤销（跨设备访问时严格校验密钥；本机 127.0.0.1 默认免鉴权）。\n"
                + "· 模型列表为空 → 网关尚未添加供应商，或该密钥在「模型白名单」中被限制。\n"
                + "· Cleartext HTTP not permitted → 目标客户端禁止明文 HTTP（下方已核实的官方版本均允许明文 HTTP）。",
                10.5f, M3.ON_SURFACE_VARIANT, false);
        help.setLineSpacing(ui.dp(2), 1f);
        card.addView(help, ui.matchWrap(10));
        box.addView(card);
    }

    private void runProbeAction() {
        if (busyProbe) {
            return;
        }
        busyProbe = true;
        statusMessage = "正在测试连接 " + targetHost + ":" + targetPort + "（GET /v1/models）…";
        renderDetailPage();
        new Thread(() -> {
            AgentGatewaySource.ProbeResult pr = AgentGatewaySource.probe(this, targetHost, targetPort,
                    selectedKey != null ? selectedKey.secret : "magpie");
            runOnUiThread(() -> {
                busyProbe = false;
                applyProbeResult(pr, true);
            });
        }, "manual-probe").start();
    }

    private void confirmStreamTest() {
        if (busyStream) {
            return;
        }
        if (selectedModels.isEmpty() && primaryModel == null) {
            toast("请先拉取模型或手动输入一个模型 ID 后再测试流式推理。");
            return;
        }
        final String model = primaryModel != null ? primaryModel : selectedModels.get(0);
        confirmDialog("发起一次真实流式推理测试？", "消耗额度",
                "本次测试会向 Magpie 网关发送一次最小对话请求（POST /v1/chat/completions，stream=true，max_tokens=32）：\n\n"
                        + "模型：" + model + "\n"
                        + "网关：" + targetHost + ":" + targetPort + "\n"
                        + "提示词：「请只回复四个字：网关正常。不要调用任何工具。」\n\n"
                        + "该请求会真实调用你配置的上游模型并消耗少量额度，请确认发起。",
                "我已知晓，发起流式测试", () -> runStreamTest(model),
                "取消", null);
    }

    private void runStreamTest(String model) {
        if (busyStream) {
            return;
        }
        busyStream = true;
        final String key = selectedKey != null ? selectedKey.secret : "magpie";
        statusMessage = "正在对模型「" + model + "」发起流式推理测试…";
        renderDetailPage();
        new Thread(() -> {
            String out;
            try {
                out = AgentGatewaySource.streamInferenceTest(targetHost, targetPort, key, model);
            } catch (Throwable t) {
                String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                m = AgentModels.redactSecrets(m, key);
                if (m.contains("401") || m.contains("403")) {
                    out = "流式推理鉴权失败：" + m + "\n请换用有效的专用网关密钥。";
                } else if (m.contains("No model") || m.contains("model") || m.contains("404")) {
                    out = "流式推理失败（可能是模型不存在、未开启或无可用路由）：" + m;
                } else {
                    out = "流式推理异常：" + m;
                }
            }
            final String finalOut = out;
            runOnUiThread(() -> {
                busyStream = false;
                statusMessage = finalOut;
                renderDetailPage();
            });
        }, "stream-test").start();
    }
}
