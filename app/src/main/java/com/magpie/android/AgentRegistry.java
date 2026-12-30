package com.magpie.android;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 可扩展的「导入到手机 Agent」适配器注册表。
 *
 * <p>核查日期：2026-12-28。所有包名、字段、深链、导入格式均来自官方文档、Play/应用宝/豌豆荚
 * 商店页、官方 Release APK 或官方仓库源码核实；未核实的一律归入「引导配置」，
 * 绝不臆造 URI、包名或 JSON。通用 OpenAI 配置卡仅作兜底，不用它冒充已适配条目。
 */
public final class AgentRegistry {

    public static final String RESEARCH_DATE = "2026-12-28";

    private static List<AgentSpec> cached;

    private AgentRegistry() {
    }

    public static synchronized List<AgentSpec> all() {
        if (cached == null) {
            cached = buildAll();
        }
        return new ArrayList<>(cached);
    }

    public static AgentSpec byId(String id) {
        for (AgentSpec s : all()) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return null;
    }

    public static List<AgentSpec> search(String query, AgentSpec.Category filterCat) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<AgentSpec> out = new ArrayList<>();
        for (AgentSpec s : all()) {
            if (filterCat != null && s.category != filterCat) {
                continue;
            }
            if (q.isEmpty()) {
                out.add(s);
                continue;
            }
            StringBuilder hay = new StringBuilder();
            hay.append(s.name).append(' ').append(s.id).append(' ').append(s.summary).append(' ');
            if (s.packageNames != null) {
                for (String p : s.packageNames) {
                    hay.append(p).append(' ');
                }
            }
            if (hay.toString().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(s);
            }
        }
        return out;
    }

    private static AgentSpec base(String id, String name, AgentSpec.Category c, AgentSpec.Capability cap,
                                  AgentModels.Location loc, AgentModels.ImportMethod method) {
        AgentSpec s = new AgentSpec();
        s.id = id;
        s.name = name;
        s.category = c;
        s.capability = cap;
        s.defaultLocation = loc;
        s.importMethod = method;
        return s;
    }

    private static List<AgentSpec> buildAll() {
        List<AgentSpec> list = new ArrayList<>();

        // ==============================================================
        // 一、原生 Agent（真正支持工具调用循环）
        // ==============================================================

        // 1. OpenMinis（用户称 Minis，沙箱内 minis-config 所属项目）
        AgentSpec minis = base("minis", "Minis（OpenMinis）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.SHARE_FILE);
        minis.packageNames = new String[]{"com.openminis.app"};
        minis.supportedVersions = "OpenMinis Android 1.13+（源码含 T-android-json-open-provider-import-prompt 分享导入；实测官方 1.16 build49）";
        minis.sourceUrl = "https://github.com/OpenMinis/OpenMinis";
        minis.evidence = "src/android/.../share/ShareReceiverActivity.kt（识别 providerType+credentialType+models 的 .json 并弹「导入服务商」确认框）、"
                + "ProviderRepository.importInstanceJSON、ProviderImportZip、DeepLinkHandler.kt、manual/config/providers.md";
        minis.protocolNote = "OpenAI 兼容：customBaseURL 填 http://<host>:<port>/v1，appendV1Suffix=true（不会重复拼 /v1）";
        minis.summary = "分享官方 JSON 给 Minis，弹出确认框点「导入服务商」即可（首选推荐）";
        minis.limitations = "明文 HTTP 可用（本机回环）；同名自动加 (2) 后缀不覆盖、不改默认模型。apiKey 在导出 JSON 中为标准 Base64（目标源码如此解码），"
                + "因此含密钥文件请勿二次转发给不可信的人。也可跳到 minis://settings/providers 在右上角「+ → 导入服务商」选文件。";
        minis.fileExtension = ".json";
        minis.fileMime = "application/json";
        minis.fileNamePrefix = "minis-provider";
        minis.openDeepLinkTemplate = "minis://settings/providers";
        minis.fileBuilder = (ctx, label) -> AgentFormats.openMinisProviderJson(ctx, label);
        minis.configBuilder = (ctx, label) -> {
            // 预览脱敏展示（仅用于预览时外部传入脱敏函数；这里返回真实用于导出，UI 预览单独脱敏）
            return AgentFormats.openMinisProviderJson(ctx, label);
        };
        minis.manualStepsTemplate = new String[]{
                "首选方式：点上方「分享给 Minis」，由本机直接拉起 Minis 的分享接收页（或在系统分享面板选「Minis」）",
                "Minis 弹出「检测到服务商配置」提示框（实测官方 1.16 文案）时，点右侧「导入为服务商」按钮",
                "若从文件手动导入：在 Minis 进入 设置 → AI 服务商（Providers）→ 右上角「+」→「导入服务商」，选择刚保存的 .json 文件",
                "导入后点顶栏「返回」即可看到服务商列表中的「{label}」；点进该服务商滑到「模型」处点「刷新模型列表」，确认已获取模型（同名会自动加 (2) 后缀，不覆盖原配置、不改动你原先的默认模型组）",
                "备选（对话内命令）：普通 Android App 不能跨进程执行 Minis 私有 minis-config，可点下方「复制 minis-config 指令」粘贴到 Minis 对话框由 Minis 执行（每次写入 Minis 都会向你弹窗确认）"
        };
        list.add(minis);

        // 2. 2Agent（基于 OpenMinis 的三核心衍生版，包名 com.ktwo.a2agent）
        AgentSpec twoAgent = base("twoagent", "2Agent（基于 OpenMinis）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.SHARE_FILE);
        twoAgent.packageNames = new String[]{"com.ktwo.a2agent"};
        twoAgent.supportedVersions = "2Agent 1.16.x（main 分支核实）";
        twoAgent.sourceUrl = "https://github.com/kktwo2923-creator/2Agent";
        twoAgent.evidence = "源码同 OpenMinis：ShareReceiverActivity.kt、ProviderRepository.importInstanceJSON、ProviderListScreen.kt；applicationId=com.ktwo.a2agent，深链 scheme 沿用 minis://";
        twoAgent.protocolNote = minis.protocolNote;
        twoAgent.summary = "分享官方 JSON 给 2Agent，弹窗确认导入（与 OpenMinis 同源格式）";
        twoAgent.limitations = minis.limitations + " 注意 2Agent 与 OpenMinis 包名不同，深链 scheme 均为 minis://，点「打开服务商页」时优先跳对应包名的设置页。";
        twoAgent.fileExtension = ".json";
        twoAgent.fileMime = "application/json";
        twoAgent.fileNamePrefix = "2agent-provider";
        twoAgent.fileBuilder = (ctx, label) -> AgentFormats.openMinisProviderJson(ctx, label);
        twoAgent.configBuilder = (ctx, label) -> AgentFormats.openMinisProviderJson(ctx, label);
        twoAgent.manualStepsTemplate = minis.manualStepsTemplate.clone();
        list.add(twoAgent);

        // 3. Operit（Operit AI 1.x，com.ai.assistance.operit）
        AgentSpec operit = base("operit", "Operit AI（安卓原生 Agent）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.SAVE_IMPORT);
        operit.packageNames = new String[]{"com.ai.assistance.operit"};
        operit.supportedVersions = "Operit 1.x（核实 v1.12.2 及 main 分支）";
        operit.sourceUrl = "https://github.com/AAswordman/Operit";
        operit.evidence = "ModelConfigData.kt（apiKey/apiEndpoint/modelName/apiProviderType=OPENAI_GENERIC）、ModelConfigManager.importConfigs()、"
                + "ChatBackupSettingsScreen.kt（OpenDocument type=application/json 导入模型配置）、EndpointCompleter.kt";
        operit.protocolNote = "OPENAI_GENERIC 类型：apiEndpoint 填 http://<host>:<port>/v1，Operit EndpointCompleter 自动补 /chat/completions（不会重复 /v1）";
        operit.summary = "生成真实「模型配置 JSON」，在 Operit 备份页「模型配置 → 导入」一键合并（可一次导入多模型配置）";
        operit.limitations = "Operit 不支持 provider 导入深链（ACTION_SEND 文件会作为聊天附件处理，不会自动导入配置），因此走「保存后导入」；"
                + "实测官方 v1.12.2：导入后「默认配置」本身不会被覆盖，聊天「对话功能」默认仍指向「默认配置」，需在「设置 → 功能模型配置 → 对话功能」或角色卡「高级选项 → 指定固定配置」手动选用导入的配置。"
                + "若需 OpenAI 原生 tools 工具调用，请在「模型与参数配置」页开启「模型支持ToolCall」开关（开启前 Operit 使用内置文本标记机制也能调工具）。";
        operit.fileExtension = ".json";
        operit.fileMime = "application/json";
        operit.fileNamePrefix = "operit-models";
        operit.fileBuilder = (ctx, label) -> AgentFormats.operitModelConfigsJson(ctx, label);
        operit.configBuilder = (ctx, label) -> AgentFormats.operitModelConfigsJson(ctx, label);
        operit.manualStepsTemplate = new String[]{
                "点上方「保存后导入」把模型配置 JSON 保存到手机 Download 目录（文件名 operit-models-*.json）",
                "打开 Operit（首次使用按提示完成初始化，可选「标准权限」即可）→ 展开左上角侧边栏 → 点底部「设置」（或窄栏齿轮图标）",
                "在设置页向下滑到「数据和权限」分组 → 点「数据备份与恢复」",
                "继续向下滑找到「模型配置」卡片（说明文字：备份与恢复所有模型设置，包括API密钥和参数）→ 点它下面的「导入」（注意别点成上方「聊天记录」的导入）",
                "在系统文件选择器中选中刚保存的 operit-models-*.json → 弹出「成功导入模型配置：新增配置：1个」（每次生成全新 UUID，绝不覆盖已有配置）",
                "返回设置主页 → 点「功能模型配置」→ 点第一项「对话功能」下方的「当前配置：默认配置」→ 在下拉列表中选择刚导入的「{label} - …」",
                "回到「AI 对话」即可在底部看到已选用「{model}」，发送消息测试；如需原生函数调用工具，先到「设置 → 模型与参数配置」开启「模型支持ToolCall」"
        };
        list.add(operit);

        // 4. Operit 2（app.operit，RC 跨平台 Rust 运行时版本）
        AgentSpec operit2 = base("operit2", "Operit 2（RC 跨平台版）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        operit2.packageNames = new String[]{"app.operit"};
        operit2.supportedVersions = "Operit 2 RC（核实 main 分支 applicationId=app.operit，包名与 1.x 不同）";
        operit2.sourceUrl = "https://github.com/AAswordman/Operit2";
        operit2.evidence = "apps/flutter/app/android/app/build.gradle.kts（applicationId = \"app.operit\"）；官网 https://operit.app/";
        operit2.protocolNote = "OpenAI 兼容接口：{baseUrl}（模型由客户端从网关拉取或手动添加）";
        operit2.summary = "引导配置：添加自定义 OpenAI 兼容服务商并填入网关地址与密钥（RC 期未核实固定文件导入 schema）";
        operit2.limitations = "Operit 2 处于 RC 迭代期，其内部数据库 schema 变动较快且未提供稳定的公开导入 deeplink；为避免生成不兼容文件或覆盖数据，首版提供经核实的菜单引导与逐项复制。";
        operit2.manualStepsTemplate = new String[]{
                "打开 Operit 2 → 进入 设置 / 模型与服务商（Settings → Providers / Models）",
                "点「添加服务商 / Add Provider」或「自定义 / Custom」，接口类型选 OpenAI 兼容（OpenAI Compatible）",
                "名称填「{label}」，Base URL 填「{baseUrl}」，API Key 填「{key}」",
                "保存后点击「拉取模型 / Refresh Models」或在模型列表添加「{model}」，返回对话选择该模型测试"
        };
        list.add(operit2);

        // 5. MobileAgent-Android（GiggleWang 原生可安装 GUI Agent）
        AgentSpec mobileAgent = base("mobileagent-android", "MobileAgent-Android（GiggleWang）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        mobileAgent.packageNames = new String[]{"com.mobileagent.app"};
        mobileAgent.supportedVersions = "官方 Release tag v1.1.0（包内 versionName 实际为 1.0.0，已下载官方 APK 实测）";
        mobileAgent.sourceUrl = "https://github.com/GiggleWang/MobileAgent-Android";
        mobileAgent.evidence = "app/build.gradle.kts applicationId=\"com.mobileagent.app\"；data/PreferencesManager.kt（provider/endpoint/api_key/model）；"
                + "api/OpenAiCompatibleClient.kt（endpoint 若不以 /chat/completions 结尾则自动追加 /chat/completions）";
        mobileAgent.protocolNote = "provider 选 openai（默认）：endpoint 填 http://<host>:<port>/v1，自动拼 /chat/completions";
        mobileAgent.summary = "引导配置：在设置页选 OpenAI 兼容，粘贴 Base URL、网关密钥和视觉模型 ID";
        mobileAgent.limitations = "【重要实测阻塞】已在模拟器安装官方 v1.1.0 Release APK（包内版本号 1.0.0）实测点击「测试延迟」："
                + "官方 APK 的 AndroidManifest 未设置 usesCleartextTraffic=true 也无 networkSecurityConfig，"
                + "直接填 http://127.0.0.1:3425/v1 会被 Android 系统明文策略拒绝，界面报："
                + "「测试失败: CLEARTEXT communication to 127.0.0.1 not permitted by network security policy」！"
                + "因此官方 APK 目前不能直连本机明文 HTTP Magpie（除非自行编译开启明文配置，或通过 HTTPS 隧道/反代）。本适配诚实标为引导配置并明确提示该限制，不承诺官方包一键直连。"
                + "另外它是视觉操控手机的 GUI Agent，需要具备图像理解（Vision）的模型才能看懂屏幕。";
        mobileAgent.manualStepsTemplate = new String[]{
                "打开 MobileAgent-Android → 底部「设置」（Settings）",
                "服务商（Provider）选择「OpenAI」/「openai」（不要选 local 本地模型或 anthropic）",
                "API 地址 / Endpoint 填「{baseUrl}」（程序会自动拼 /chat/completions）",
                "API Key 填「{key}」",
                "模型（Model）填支持视觉的模型 ID，例如「{model}」（请确保它在 magpie 中支持图片输入）",
                "点保存后回到首页授权无障碍/截屏权限，先用简单无副作用指令测试"
        };
        list.add(mobileAgent);

        // 6. ZeroClaw-Android（Rust 原生常驻 Agent）
        AgentSpec zeroclaw = base("zeroclaw-android", "ZeroClaw-Android",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        zeroclaw.packageNames = new String[]{"com.zeroclaw.android"};
        zeroclaw.supportedVersions = "官方 GitHub v0.0.37 Release（已安装官方 APK 实测）；main 分支源码同步核查";
        zeroclaw.sourceUrl = "https://github.com/Natfii/ZeroClaw-Android";
        zeroclaw.evidence = "ProviderRegistry.kt（custom-openai / custom-anthropic 自定义供应商）、ModelFetcher.kt（baseUrl.trimEnd('/') + \"/models\"）、README.MD";
        zeroclaw.protocolNote = "自定义 OpenAI 兼容：baseUrl 填 http://<host>:<port>/v1，客户端拼 /models 和 /chat/completions";
        zeroclaw.summary = "引导配置：先在 Settings → API Keys 添加 Custom OpenAI-compatible 凭据（填 Base URL/密钥），再到左栏 Connections 创建连接选用模型";
        zeroclaw.limitations = "个人项目（README 声明非 ZeroClaw Labs 官方团队），最后 GitHub Release v0.0.37 发布于 2026-03；主仓库 pushed 更新活跃，需在对应版本界面核对字段。"
                + "已核实官方 v0.0.37 APK 的 networkSecurityConfig 明确 cleartextTrafficPermitted=true（允许 HTTP）。注意新增 custom-openai 的 baseUrl 填带 /v1 的地址。";
        zeroclaw.manualStepsTemplate = new String[]{
                "先完成首次启动向导（9 步向导：API Provider 步可直接点 Next 跳过，最后的「Complete Setup」后进入 Dashboard；实测 v0.0.37 主界面已设置 FLAG_SECURE 防截屏）",
                "在左侧栏点「Settings」→ 点「API Keys」（说明文字：Manage provider credentials）→ 点右下角「+ / Add API key」按钮",
                "在「Add API Key」弹窗的 Provider 下拉列表中选择「Custom OpenAI-compatible」（id: custom-openai），Base URL 填「{baseUrl}」，API Key 填「{key}」，点 Validate 测试通过后 Save",
                "回到左侧栏点「Connections」→ 点右下角「+」（提示 Add new connection）",
                "在 New Connection 弹窗中填写昵称，选择刚添加的 Provider 凭据，Model 填「{model}」（可先在 API Keys 校验成功后从模型建议中选取），点「Create Connection」",
                "确认连接状态启用后即可通过聊天/频道使用该连接；如需把模型设为默认，在 Settings 或终端配置里核对 default model 设置"
        };
        list.add(zeroclaw);

        // 8. OpenClaw Assistant（现名 WakeHermesClaw，com.openclaw.assistant，支持 HTTP OpenAI 直连后端）
        AgentSpec openClawVoice = base("openclaw-assistant-http", "OpenClaw 助手 App（HTTP 直连 / WakeHermesClaw）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        openClawVoice.packageNames = new String[]{"com.openclaw.assistant"};
        openClawVoice.supportedVersions = "OpenClaw Assistant / WakeHermesClaw 新版（核实 main 分支）";
        openClawVoice.sourceUrl = "https://github.com/yuga-hashimoto/openclaw-assistant";
        openClawVoice.evidence = "README（支持 OpenClaw HTTP = OpenAI-compatible chat 后端）、SettingsRepository.kt#getChatCompletionsUrl（含 /v1/ 原样用，否则补 /v1/chat/completions）";
        openClawVoice.protocolNote = "HTTP 后端地址填 http://<host>:<port> 或 http://<host>:<port>/v1 均可（含 /v1/ 时不重复补）";
        openClawVoice.summary = "引导配置：把后端模式切到 HTTP（OpenAI 兼容）直连 magpie，不走 OpenClaw Gateway";
        openClawVoice.limitations = "它默认是 OpenClaw Gateway 语音/节点助手，必须手动把连接类型切为「HTTP」才会以 OpenAI 兼容方式直连模型服务；"
                + "不支持注入任意工具调用循环的完整 Agent 自主循环时以语音问答为主。";
        openClawVoice.manualStepsTemplate = new String[]{
                "打开 OpenClaw 助手（com.openclaw.assistant）→ 进入设置或首次配置向导（Setup Guide）",
                "连接类型（Connection Type）选择「HTTP」（不要选 Gateway WebSocket）",
                "HTTP 地址 / httpUrl 填「{origin}」（也可填 {baseUrl}，程序检测到 /v1 不会重复拼接）",
                "如界面有 Token / API Key 项，填「{key}」；模型名填「{model}」（若该版本固定用网关模型列表则无需手填）",
                "点「测试连接 / Verify」通过后保存并设为当前后端"
        };
        list.add(openClawVoice);

        // 9. OpenClaw Android 生态工具型客户端（openclaw-termux，包内 proot 跑 OpenClaw Gateway）
        AgentSpec openClawTermuxApp = base("openclaw-termux-app", "OpenClaw Termux 客户端（PRoot 内置 OpenClaw）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        openClawTermuxApp.packageNames = new String[]{"com.nxg.openclawproot"};
        openClawTermuxApp.supportedVersions = "openclaw-termux v2026.11+（第三方 PRoot 打包项目，非官方 OpenClaw 发布）";
        openClawTermuxApp.sourceUrl = "https://github.com/mithun50/openclaw-termux";
        openClawTermuxApp.evidence = "flutter_app/lib/models/ai_provider.dart（固定 7 家预设，openai.editableBaseUrl=false）、"
                + "CHANGELOG（AI Providers 页写入 PRoot 内 /root/.openclaw/openclaw.json）、installer.js";
        openClawTermuxApp.protocolNote = "在 PRoot Ubuntu 内运行 OpenClaw，openclaw.json 使用 models.providers.<id>.{baseUrl, apiKey, api:'openai-completions'}";
        openClawTermuxApp.summary = "引导配置：修改内置 OpenClaw 配置文件添加 magpie provider（或进入其终端执行配置命令）";
        openClawTermuxApp.limitations = "该 App 图形界面的「AI Providers」页目前只提供 7 家固定预设，不支持自定义 baseUrl（openai.editableBaseUrl=false）；"
                + "但 PRoot 环境共享 Android 主 loopback，127.0.0.1 可直接访问本机 Magpie。可通过其内置终端编辑 /root/.openclaw/openclaw.json 或运行下方 JSON 合并命令。它是第三方社区项目，非 OpenClaw 官方。";
        openClawTermuxApp.manualStepsTemplate = new String[]{
                "先在 App 内完成初始化和 OpenClaw 安装，进入底部「终端 / Terminal」",
                "用 App 内的「设置 → 维护 → 导出快照」先备份 openclaw.json（防止改坏配置）",
                "编辑 /root/.openclaw/openclaw.json（或使用内置编辑器），把下方「生成的 JSON 片段」中 models.providers.magpie 合并进 models.providers 下（不删除原有供应商）",
                "确认 gateway.mode 为 \"local\"（该 App 默认已设为 local），保存后在 App 仪表盘点「重启 Gateway」",
                "到模型选择里选用 magpie/<模型ID>（如需默认模型为 magpie 模型，在配置里把 agents.defaults.model 设为 \"magpie/{model}\"，也可后续自行切换）"
        };
        openClawTermuxApp.configBuilder = (ctx, label) -> AgentFormats.openClawJsonFragment(ctx);
        list.add(openClawTermuxApp);

        // 补充原生 Agent：OpenPhoneUse（已在官方 APK 实测流式与只读工具回传）
        AgentSpec phoneUse = base("openphoneuse", "OpenPhoneUse（手机操作 Agent）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        phoneUse.packageNames = new String[]{"com.phoneuse"};
        phoneUse.supportedVersions = "OpenPhoneUse v0.0.10（官方 GitHub Release APK 实测）";
        phoneUse.sourceUrl = "https://github.com/joungminsung/OpenPhoneUse";
        phoneUse.evidence = "官方 APK（包名 com.phoneuse，versionName 0.0.10）AndroidManifest 与 network_security_config（允许 127.0.0.1 / localhost / 10.0.2.2 明文 HTTP）；"
                + "实测设置路径 Settings → Other → OpenAI-compatible API";
        phoneUse.protocolNote = "OpenAI 兼容 Base URL：填 {baseUrl}（带 /v1/ 尾斜杠亦可）；需开启无障碍服务才能执行手机工具";
        phoneUse.summary = "引导配置：Settings → Other → OpenAI-compatible API 填 Base URL 与密钥，保存后点顶部模型胶囊选用模型（工具执行需开启无障碍）";
        phoneUse.limitations = "无公开配置导入深链，走引导配置。实测 v0.0.10：填写回环 Base URL 与密钥保存后会自动拉取 /v1/models，点顶部模型胶囊即可选用；"
                + "流式对话已通过；Agent 运行强制要求开启系统「无障碍服务」（否则界面提示 Please turn on the accessibility service），开启后只读工具 next_alarm 调用与结果回传已实测通过。"
                + "请只在可信场景下开启无障碍权限。";
        phoneUse.manualStepsTemplate = new String[]{
                "打开 OpenPhoneUse → 点底部导航「Settings」",
                "在 Settings 顶部一排胶囊标签中点「Other」",
                "找到「OpenAI-compatible API」区域：Base URL 填「{baseUrl}」，API Key 填「{key}」，点「Save」（保存后它会自动向网关请求模型列表）",
                "返回聊天/主界面，点顶部的模型胶囊按钮（未选模型时显示「Change」或默认模型名），在列表里勾选刚拉取到的模型「{model}」并确认",
                "发送普通消息即可测试流式回复；若要执行手机操作工具（如查询闹钟 next_alarm），按系统设置 → 无障碍 → 开启 OpenPhoneUse 无障碍服务后再下指令"
        };
        list.add(phoneUse);

        // 补充原生 Agent：AiCode（jieapi/AiCode，已在官方 v1.14.1 APK 实测）
        AgentSpec aiCode = base("aicode", "AiCode（编程 / 终端 Agent）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        aiCode.packageNames = new String[]{"com.aicode"};
        aiCode.supportedVersions = "v1.14.1（官方 Release APK 已实测）及 main 分支";
        aiCode.sourceUrl = "https://github.com/jieapi/AiCode";
        aiCode.evidence = "官方 Release v1.14.1 APK（com.aicode）实测；network_security_config.xml 明确 cleartextTrafficPermitted=true；"
                + "ProviderEditorScreen.kt（预设「自定义供应商」、OpenAI/Anthropic/Gemini 上游格式、useFullUrl/useResponseApi 开关、「拉取模型」与二次确认「全部添加」）、AIProvider.kt joinUrl";
        aiCode.protocolNote = "上游格式选 OpenAI（默认）：Base URL 填 {baseUrl}（joinUrl 自动去重 /v1 并拼 chat/completions）；保持「Response API」关闭即为 Chat Completions";
        aiCode.summary = "引导配置：设置 → AI 供应商 → + → 自定义供应商，填名称/密钥/Base URL 后在「模型」页「拉取模型 → 全部添加」保存并选用";
        aiCode.limitations = "无公开 provider 文件/深链导入（ACTION_SEND 非供应商导入），走引导配置。实测 v1.14.1：同名添加时自动命名为「名称 (2)」（不覆盖已有同名供应商）；"
                + "「拉取模型」能识别网关 /v1/models 中的 Tools 能力标签；流式对话通过；工具调用（readFile）与工具结果回传链路已通过。"
                + "注意：编辑页返回会自动保存当前内容（源码 saveAndNavigateBack），所以中途退出也会留下草稿供应商，可在列表左滑删除不需要的条目。";
        aiCode.manualStepsTemplate = new String[]{
                "打开 AiCode（首次出现「欢迎使用 AiCode」点「同意并继续」，新手引导可点「跳过」，通知权限弹窗可允许或拒绝）→ 点左上角菜单图标（或侧边栏手势）",
                "点侧边栏底部「设置」→ 在「AI 配置」分组点「AI 供应商」→ 点右上角「+（添加供应商）」",
                "在预设列表最上方点「自定义供应商」（openai）",
                "「名称」填「{label}」；「API Key」填「{key}」；「Base URL」填「{baseUrl}」；「上游格式」保持「OpenAI」，「完整 URL」与「Response API (新版)」保持关闭",
                "点底部「模型」标签 → 点右上角「拉取模型」→ 在弹窗右上角点「全部添加」→ 在二次确认弹窗「添加全部模型」中再点「全部添加」（也可用列表右侧单个 + 只加需要的模型）",
                "连按左上角「返回」两次回到 AI 供应商列表（确认「{label}」显示已启用），再返回聊天主页 → 点底部「模型图标」或顶部模型名 → 选中「{model}」发送测试消息"
        };
        list.add(aiCode);

        // 补充原生 Agent：Zafiro（BYOK Phone-Use Agent，已在官方 v23-2.2.1 APK 实测）
        AgentSpec zafiro = base("zafiro", "Zafiro（BYOK Phone-Use / Shell Agent）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        zafiro.packageNames = new String[]{"com.niki914.zafiro"};
        zafiro.supportedVersions = "v23-2.2.1（包内 versionName 2.2.1，官方 GitHub Release APK 已实测）";
        zafiro.sourceUrl = "https://github.com/niki914/zafiro";
        zafiro.evidence = "官方 Release v23-2.2.1 zafiro-release.apk（applicationId=com.niki914.zafiro）；AndroidManifest usesCleartextTraffic=true；"
                + "agent-runtime LlmProtocol.kt（OpenAiChatCompletions=openai-chat-completions，OpenAiResponses=openai-responses）与 OkiaSessionAssembler.kt（endpoint 为完整端点 URL，如 /v1/responses、/v1/chat/completions）";
        zafiro.protocolNote = "OpenAI Responses 模式接口地址填 {baseUrl}/responses（不带 /v1 重复），协议选 openai-responses；或协议选 openai-chat-completions、接口地址填 {chatUrl}";
        zafiro.summary = "引导配置：首次引导选 OpenAI → 填 API Key、模型代号、开启「自定义接口」填完整端点（在设置中也可随时修改）";
        zafiro.limitations = "无公开配置导入深链（备份 .zafiro 为整库恢复且默认剥离密钥，不适合单供应商导入），走引导配置。"
                + "实测 v23-2.2.1：接口地址需要填**完整端点路径**（如 http://127.0.0.1:3425/v1/responses），只填到 /v1 会请求失败；"
                + "实测流式对话通过，codemode 工具（沙箱内执行 JS 计算 17*23=391）调用与结果回传已完整闭环通过。内置 Shell / Python / 手机操控能力较强，请按需授权工具权限。";
        zafiro.manualStepsTemplate = new String[]{
                "首次打开 Zafiro 在引导「外观与语言」页直接点「下一步」，到「选择提供商」页点「OpenAI」；若已完成引导：点右上角「More Button（⋮）」→「设置」→「模型配置」→ 右上角「+」新建或点现有 OpenAI 右侧「编辑」",
                "点「API Key」展开输入框，粘贴网关密钥「{key}」，点页面顶部空白标题栏区域收起该输入行",
                "点「模型代号」输入「{model}」，点顶部空白处收起（模型代号内若含 / 不会被修改，可正常保存）",
                "确认「自定义接口」开关为开启状态（副标题显示「将使用自定义端点」），点「接口地址」输入完整地址：「{baseUrl}/responses」，点顶部空白处收起",
                "确认「协议」显示为 openai-responses（若用 Chat Completions 则改为 openai-chat-completions 且接口地址填 {chatUrl}），点底部「下一步 / 保存配置」",
                "进入聊天页底部输入消息发送测试流式回复；工具调用默认可用 codemode，其它 Shell/屏幕工具可在「设置 → 工具」里按需开启"
        };
        list.add(zafiro);

        // 补充终端编程 Agent（内置运行时 App）：and-code（已下载安装并核查源码）
        AgentSpec andCode = base("andcode", "AndCode（内置 OpenCode 编程 Agent）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        andCode.packageNames = new String[]{"com.yugahashimoto.andcode"};
        andCode.supportedVersions = "v1.2.95（官方 Release APK 已安装实测）及 main 分支";
        andCode.sourceUrl = "https://github.com/yuga-hashimoto/and-code";
        andCode.evidence = "app/build.gradle.kts（applicationId=com.yugahashimoto.andcode）；CustomProviderDialog.kt（Provider ID / Name / Base URL / API Key / Fetch models / Model IDs）、"
                + "CustomProviderStore.kt toProviderConfig（npm=@ai-sdk/openai-compatible，options.baseURL，models{}）与 SettingsViewModel.fetchCustomProviderModels（GET <baseURL>/models）";
        andCode.protocolNote = "OpenAI 兼容（@ai-sdk/openai-compatible）：Base URL 填 {baseUrl}，模型 ID 不带 magpie/ 前缀（provider 名前缀由运行时拼接）";
        andCode.summary = "引导配置：完成运行环境初始化后，设置 → Providers → 添加自定义提供方（Custom Provider）填 Base URL 并拉取模型";
        andCode.limitations = "走引导配置（无公开导入深链）。注意它有两种运行目标：本地模式（内置 Alpine PRoot + OpenCode 二进制，首次需下载 Linux rootfs 和 ~80MB OpenCode，"
                + "源码 LocalRuntimeInstaller 硬编码 nameserver 1.1.1.1 / 8.8.8.8，实测在部分网络下 UDP 53 不通导致 Alpine apk 仓库 DNS 解析失败、运行环境安装停在「未安装」）与远程 OpenCode Server 模式。"
                + "远程/已就绪环境下其「Custom Provider」对话框明确允许 http://127.0.0.1 回环地址并支持拉取 /models，请确保网关运行在同一网络命名空间（远程连电脑时不能用手机的 127.0.0.1）。"
                + "当前状态：源码已核实、APK 已安装，端到端对话未实测通过（受本地运行时安装网络阻塞）。";
        andCode.manualStepsTemplate = new String[]{
                "打开 AndCode → 处理首次弹窗（允许通知可选、GitHub Star 弹窗可点「稍后」）",
                "若内置本地运行时已完成安装：进入应用后点底部「Settings（设置）」→「Providers（提供商）」；若停在初始化向导，可在首页选「连接到电脑或 Mac」接入已启动的远程 OpenCode Server 后再进入 Settings → Providers",
                "在 Providers 页点「Add custom provider」（添加自定义提供方 / +）",
                "填写：Provider ID = magpie（小写字母或连字符，用于配置键名）；Name = {label}；Base URL = {baseUrl}；API Key = {key}",
                "点「Fetch models」从网关 GET {modelsUrl} 拉取模型（或在「Model IDs」手动输入 {models}，多个用英文逗号分隔），然后点右下角「Continue（继续）」",
                "按提示确认 API Key 并保存/重启本地 OpenCode 运行时 → 回到对话页在模型选择器中选择 magpie/{model} 测试对话"
        };
        list.add(andCode);

        // 补充原生 Agent：DeepSeek Harness Local（DSH Mobile，自定义服务商支持回环 HTTP）
        AgentSpec dsh = base("dsh-mobile", "DeepSeek Harness Local（DSH Mobile）",
                AgentSpec.Category.NATIVE_AGENT, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        dsh.packageNames = new String[]{"app.dsh.mobile"};
        dsh.supportedVersions = "v1.5.0（官方 GitHub Release APK 已安装实测）及 main 分支";
        dsh.sourceUrl = "https://github.com/Soodok/Deepseek-Harness-Local-Android";
        dsh.evidence = "官方 Release v1.5.0（arm64-v8a 与 x86_64 两种 APK）；内置引擎 Web 设置源码字符串「连接中转站、自部署服务或其他兼容 OpenAI / Anthropic 协议的接口，需填写 API 地址、协议和模型」；"
                + "@deepseek-ai/dsh-tool-bash schema（command/description 必填）；AndroidManifest network_security_config 放行 127.0.0.1/localhost cleartext。"
                + "MuMu 模拟器（x86_64）实测官方 x86_64 包 v1.5.0：自定义模型 API（OpenAI Chat Completions）模型发现、流式回复与 bash 工具执行结果回传全部通过";
        dsh.protocolNote = "自定义模型 API 填「API 地址 = {baseUrl}」、协议选「OpenAI Chat Completions」（openai-completions，内置 llm-pi-ai 自动拼接 /chat/completions）；回环地址允许 HTTP 携带密钥";
        dsh.summary = "引导配置：左侧边栏底部「… 更多 / 账号菜单」→ 设置 → 模型 → 添加模型提供商 → 自定义模型 API";
        dsh.limitations = "注意：左上角齿轮「设置」打开的是安卓壳外观/权限设置页（没有模型入口）；模型配置在左侧边栏底部「… 更多（账号菜单）→ 设置 → 模型」内。"
                + "「第三方模型提供商」目录页只走内置预设；选右侧「自定义模型 API」Tab 才支持自定义 API 地址与协议（回环 HTTP 带密钥实测可用）。"
                + "【架构注意】在 MuMu（x86_64 宿主）安装官方 arm64-v8a 包时内置引擎自检报「安装包内置的运行环境与设备 CPU 架构不匹配」无法启动；改用官方 x86_64 包 v1.5.0 后引擎原生启动，"
                + "实测添加 magpie 提供商、自动发现 2 个模型、流式回复与 bash 工具执行回传全部通过（模型回复内容由本机临时合成测试上游生成，非商业模型）。真机 ARM64 请安装 arm64-v8a 包。";
        dsh.manualStepsTemplate = new String[]{
                "安装与你手机 CPU 匹配的官方包（ARM64 真机选 arm64-v8a；x86_64 模拟器必须选 x86_64 包）→ 首次启动等引擎显示「引擎已就绪」，完成欢迎引导并建一个本机工作区（如默认 dsh-home）",
                "确保 Magpie 纯净版网关在本机运行，并在上方选择一把有效的专用网关密钥（不要用回环占位 magpie）",
                "在 DSH 主界面点左上角侧边栏按钮，点左下角「… 更多 / 账号菜单」→ 弹出菜单选「设置」→ 顶部切到「模型」Tab",
                "点页面下方「添加模型提供商」→ 切到「自定义模型 API」Tab（不要选第三方模型提供商预设 Tab）",
                "填写：Provider ID = magpie（小写字母开头，仅用 a-z/0-9/-）；显示名称 = {label}；API 地址 = {baseUrl}；API 协议 = OpenAI Chat Completions；API 密钥 = {key}",
                "点「获取可用模型」，在弹窗勾选 {models} 后点「更新列表」，确认模型已出现在模型目录列表中（也可点「添加模型」手输模型 ID），滑到底部点「创建提供商」",
                "关闭设置回到会话，点输入框旁模型选择器选「{label}」下的「{model}」，发送消息测试对话与工具调用"
        };
        list.add(dsh);

        // ==============================================================
        // 二、手机多模型客户端（区分工具能力与纯聊天能力）
        // ==============================================================

        // 11. RikkaHub（当前版本已支持工具调用、MCP、沙箱与 Phone Use）
        AgentSpec rikka = base("rikkahub", "RikkaHub（支持工具调用与 MCP）",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.SAVE_IMPORT);
        rikka.packageNames = new String[]{"me.rerere.rikkahub"};
        rikka.supportedVersions = "RikkaHub 3.x（核实源码 master 与官方 v3.4.1 Release）";
        rikka.sourceUrl = "https://github.com/rikkahub/rikkahub";
        rikka.evidence = "官方源码 CherryStudioProviderImporter.kt + BackupVM.restoreFromCherryStudio() + ImportExportTab.kt（「从 Cherry Studio 导入」入口，"
                + "导入后 providers = importProviders + existingProviders，不覆盖已有项）；ProviderSetting.OpenAI（baseUrl 以 /v1 结尾）";
        rikka.protocolNote = "OpenAI 兼容：baseUrl = http://<host>:<port>/v1，chatCompletionsPath 默认 /chat/completions";
        rikka.summary = "生成专用迁移 zip：在 RikkaHub「设置 → 数据备份 → 本地 → 从 Cherry Studio 导入」选择该 zip，即可一次性导入供应商与所选模型";
        rikka.limitations = "这是 RikkaHub 官方支持的「Cherry Studio 供应商迁移导入」，只提取其中的 providers（供应商+密钥+模型列表）追加到现有列表前，"
                + "不会覆盖你原有的聊天记录、其他供应商或全局默认模型（已在官方 3.4.1 实测验证）。仅支持单次导入 1 个 Magpie 供应商（里面可含多个已选模型）。"
                + "注意：RikkaHub 对未知模型 ID 会按 models.dev 匹配结果推断「工具调用」能力，若你的模型未被识别，请在「编辑模型 → 能力」里手动勾选「工具」。"
                + "RikkaHub 3.x 的 GitHub 版支持 MCP/工具调用、内置终端沙箱与 Phone Use；Play 版受商店政策限制不含无障碍 Phone Use。明文 HTTP 已默认允许。";
        rikka.fileExtension = ".zip";
        rikka.fileMime = "application/zip";
        rikka.fileNamePrefix = "rikkahub-magpie-import";
        rikka.fileBuilder = (ctx, label) -> AgentFormats.rikkaHubCherryZip(ctx, label);
        rikka.configBuilder = (ctx, label) -> {
            try {
                return "RikkaHub 导入文件说明（zip 内含 Cherry 兼容 data.json）：\n"
                        + "供应商名称：" + label + "\n"
                        + "类型：openai（OpenAI Chat Completions 兼容）\n"
                        + "Base URL：" + AgentModels.normalizeOpenAiBase(ctx.openaiBase) + "\n"
                        + "包含模型：" + AgentSpec.joinStrings(ctx.selectedModels, ", ") + "\n"
                        + "合并行为：RikkaHub 官方导入器将新供应商放在列表前面，不覆盖同名或已有供应商，不更改当前默认模型。";
            } catch (Exception e) {
                return e.getMessage();
            }
        };
        rikka.manualStepsTemplate = new String[]{
                "点上方「保存后导入」（实测 zip 会保存到系统「下载 / Download」目录，文件名 rikkahub-magpie-import-*.zip）",
                "打开 RikkaHub → 左上角「对话列表」→ 抽屉底部齿轮图标进入「设置」",
                "向下滑到「数据设置」→ 点「数据备份」→ 保持默认「本地」标签 → 在「从其他APP导入」卡片中点「从Cherry Studio导入」（3.4.1 已直接展开，无需再找折叠按钮）",
                "在系统文件选择器（SAF）中选中刚保存的 rikkahub-magpie-import-*.zip 文件",
                "导入成功后 RikkaHub 会弹出「重启应用：应用需要重启以使设置生效」对话框 → 点击右侧蓝色「重启应用」按钮",
                "重启后进入「设置 → 提供商」确认「{label}」已在列表顶部且「启用」；回聊天页手动点模型图标选择「{model}」发送测试消息（导入过程不会更改全局默认模型）"
        };
        list.add(rikka);

        // 12. Cherry Studio 移动版（com.cherryai.cherrystudio_app）——核实无 provider deeplink
        AgentSpec cherry = base("cherry-studio-mobile", "Cherry Studio 移动版",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        cherry.packageNames = new String[]{"com.cherryai.cherrystudio_app"};
        cherry.supportedVersions = "v0.7.3（核实官方 v0.7.3 APK 与 main 源码）";
        cherry.sourceUrl = "https://github.com/CherryHQ/cherry-studio-app";
        cherry.evidence = "官方 v0.7.3 APK aapt2 dump AndroidManifest.xml（仅 scheme=cherrystudio 用于 auth 回调，无 providers/api-keys 深链）；"
                + "src/app/(drawer)/settings/provider/new.tsx、url.ts formatApiHost（hasApiVersion 时不再重复拼 /v1）";
        cherry.protocolNote = "OpenAI Chat Completions：Base URL 填 http://<host>:<port>/v1（含 /v1 时不会重复补）；Anthropic 端点自动补 /v1/messages";
        cherry.summary = "引导配置：在移动版「添加服务商」中填名称、API Key、Base URL（桌面版 cherrystudio://providers 深链在移动版未实现）";
        cherry.limitations = "重要：桌面版 Cherry Studio 的 cherrystudio://providers/api-keys 配置导入深链在 Android 移动版 v0.7.3 中未实现，"
                + "因此本适配标为「引导配置」，不虚报一键导入配置。好消息是：官方 v0.7.3 实测「打开目标应用」按钮发送 Expo Router 链接 cherrystudio:///settings/provider/new 能直达「新建服务商」页！"
                + "官方 v0.7.3 的新建服务商页按协议分块填写 Base URL（OpenAI Chat / Anthropic / OpenAI Responses / Gemini 各自独立填地址），且已核实 usesCleartextTraffic=true。"
                + "工具调用说明：普通对话页不会默认挂载工具 schema；需要工具/MCP 时在智能体编辑页添加 MCP 或启用技能，并选用支持工具调用的模型。";
        cherry.openDeepLinkTemplate = "cherrystudio:///settings/provider/new";
        cherry.manualStepsTemplate = new String[]{
                "点上方「打开目标应用」：适配中心会自动发送已实测直达的深链 cherrystudio:///settings/provider/new（打开「新建服务商」页）；若失效，可手动进「模型服务」页点右上角「+ / 新建服务商」",
                "点顶部名称栏将「未命名服务商」改为「{label}」，然后点下方「API 密钥」右侧「+ 添加」（或输入框旁「添加」）",
                "在密钥编辑页输入网关密钥「{key}」后点添加，确认列表里出现该密钥且「已启用 1 / 1」，然后点左上角「返回」回到新建服务商页",
                "点「API 地址」下方的「OpenAI Chat」行，在弹窗里填入接口地址「{baseUrl}」（含 /v1，程序会自动追加请求路径，不会重复 /v1）并点「保存」",
                "确认「OpenAI Chat」标为「默认」后，点击右下角「继续」进入「同步模型」页",
                "Cherry 会自动请求 http://<host>:<port>/v1/models 并列出可用模型：勾选模型「{model}」（也可点「全选」）后点右上角「完成配置」",
                "回到服务商列表确认「{label}」已启用；返回聊天页点顶部助手名 →「模型」下拉 → 搜索并选中刚导入的模型，发送消息即可收到流式回复"
        };
        list.add(cherry);

        // 13. Chatbox 移动版（xyz.chatboxapp.chatbox，已在官方 v1.25.2 APK 实测）
        AgentSpec chatbox = base("chatbox-mobile", "Chatbox（Chatbox AI 移动版）",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        chatbox.packageNames = new String[]{"xyz.chatboxapp.chatbox"};
        chatbox.supportedVersions = "Android 官方 v1.25.2（已下载官网直链 APK 在模拟器实测）";
        chatbox.sourceUrl = "https://chatboxai.app/zh/download";
        chatbox.evidence = "官网 install_chatbox/android_apk 302 下载官方 v1.25.2 APK（versionName=1.25.2）；AndroidManifest 含 chatbox scheme 与 usesCleartextTraffic=true、"
                + "capacitor.config.json androidScheme=http；内嵌 bundle handleDeepLink / CustomProviderConfigSchema / AddProviderModal（新增自訂供應商 → 相容 OpenAI API，含独立 API 主機与 API 路徑）";
        chatbox.protocolNote = "自定义 OpenAI 兼容：API 主機填 http://<host>:<port>/v1，API 路徑留空（自动拼 /chat/completions）";
        chatbox.summary = "引导配置：设置 → 模型供應商 → 新增 → 新增自訂供應商（相容 OpenAI API）；内置 WebView 调用需允许网页来源 http://localhost（可点上方按钮一键加入网关白名单）";
        chatbox.webViewOrigin = "http://localhost";
        chatbox.limitations = "实测要点（官方 v1.25.2）：① 它是内嵌 WebView（Origin: http://localhost）发请求，Magpie 内核默认拦截未列入白名单的网页 Origin，"
                + "需先在本页点「允许本机网页来源 http://localhost 调用网关」（调用内核官方接口，无需重启）或去网页控制台「设置 → 网络与共享」手动添加 http://localhost；"
                + "② 加入白名单后网页来源强制要求携带有效网关密钥（sk-magpie-key-…），仅填占位 magpie 会返回 401，请先「新建专用密钥」或选用已有专用密钥；"
                + "③ 官方包内含 chatbox://provider/import?config= 深链处理代码，但实测在 v1.25.2 中发送深链未弹出导入确认框（路由参数被 navigateToSettings 吞掉），故本适配如实标为「引导配置」，"
                + "同时提供「复制 Chatbox 官方导入 JSON」作为备份资料。实测：手动添加后流式对话通过、工具调用回传链路通过（客户端拦截非法空参数写入，无副作用）。明文 HTTP 已允许。";
        chatbox.marketUrl = "https://play.google.com/store/apps/details?id=xyz.chatboxapp.chatbox";
        chatbox.configBuilder = (ctx, label) -> {
            try {
                return AgentFormats.chatboxProviderJson(ctx, label);
            } catch (Exception e) {
                return e.getMessage();
            }
        };
        chatbox.manualStepsTemplate = new String[]{
                "【必做前置 1：允许 WebView 来源】点本页上方「允许本机网页来源 http://localhost 调用网关」按钮，确认提示已完成（网关无需重启）",
                "【必做前置 2：选真实密钥】在本页「网关密钥」处点「新建专用密钥」（或选用列表中已有的 sk-magpie-key-… 专用密钥），不要用 magpie 占位（白名单网页无有效密钥会返回 401）",
                "打开 Chatbox → 若首次进入有 Boxy 引导弹窗，点「跳過引導 / 跳过引导，我知道如何配置 API 密钥」→ 左上角菜单（窄屏时）→ 左下角「設定 / 设置」",
                "点左侧「模型供應商」→ 列表底部「新增」→ 向下滚到底部「自訂新增」→ 点「新增自訂供應商（設定自訂的 OpenAI 相容供應商）」",
                "在「新增供應商」弹窗填名稱「{label}」，「API 模式」保持「相容 OpenAI API」，点「新增」",
                "在右侧新服务商详情中填写：「API Key」= {key}；「API 主機」= {baseUrl}（含 /v1）；「API 路徑」留空（下方预览会显示 {chatUrl}）",
                "在「模型」右侧点「新增」（实测「獲取」在部分模型接口下需手动添加）：「模型 ID」填「{model}」，勾选「工具使用」（若需要工具调用），填上下文窗口（如 32768），点「儲存」",
                "点右上角「關閉 / ESC」关闭设置 → 点底部模型名「選擇模型」→ 展开列表底部「更多提供商 / BYOK」下的「{label}」分组 → 选中「{model}」，发送消息即可流式对话（支持 MCP / 记忆 / 对话工具）"
        };
        list.add(chatbox);

        // 14. Kelivo（com.psyche.kelivo）
        AgentSpec kelivo = base("kelivo", "Kelivo（多模型客户端 + 工具调用）",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        kelivo.packageNames = new String[]{"com.psyche.kelivo"};
        kelivo.supportedVersions = "v1.3.10+（核实官方 v1.3.10 Release 与 master 源码）";
        kelivo.sourceUrl = "https://github.com/Chevey339/kelivo";
        kelivo.evidence = "build.gradle.kts applicationId=\"com.psyche.kelivo\"；lib/core/utils/provider_url.dart；"
                + "经官方 v1.3.10 真机与源码双重核实：供应商列表右上角「云下载导入」按钮打开的是 import_provider_sheet.dart「导入供应商」"
                + "（支持粘贴 `ai-provider:v1:<Base64(JSON)>` 分享串或 ChatBox JSON），_decodeSingle 解析 type/openai/name/apiKey/baseUrl";
        kelivo.protocolNote = "OpenAI 类型 baseUrl 填 http://<host>:<port>/v1，请求拼 /chat/completions；Claude 类型 baseUrl 填不带 /v1 的 origin，拼 /messages";
        kelivo.summary = "官方「导入供应商」支持粘贴分享字符串一键导入：复制下方生成的 Kelivo 分享串，在 Kelivo「供应商」右上角导入图标里粘贴并点「导入」即可自动添加 OpenAI 服务商";
        kelivo.limitations = "导入方式为「引导配置（粘贴官方分享串，在目标内确认导入）」，不标为自动文件导入：Kelivo 无文件/深链接收声明，需你复制分享串后手动粘贴进它的「导入供应商」弹窗点「导入」。"
                + "官方导入器自动去重命名（重名加 (2)）、置于列表首位、不改动默认模型；导入后需在「模型」页拉取一次模型列表（models 默认为空）。官方 v1.3.10 APK 已核实允许明文 HTTP。";
        kelivo.manualStepsTemplate = new String[]{
                "点击下方「复制 Kelivo 官方导入分享串」按钮，复制生成的 `ai-provider:v1:…` 字符串（默认不含真实密钥，写入占位 magpie）",
                "打开 Kelivo → 左上角菜单 → 底部「设置」→「供应商」（供应商列表页）",
                "点右上角的「云下载/导入」图标（不是旁边的「+」号）→ 打开「导入供应商」弹窗",
                "在文本框内长按粘贴刚才复制的 `ai-provider:v1:…` 字符串 → 点击右下角「导入」按钮",
                "看到成功提示后，在服务商列表顶部找到新添加的「{label}」（若同名会自动带 - 1 / (2) 后缀，不会覆盖你原有的服务商）",
                "点进该服务商 → 模型列表 → 点「拉取模型」从网关获取模型（导入器默认 models 为空），勾选模型「{model}」后回聊天页选用测试"
        };
        kelivo.configBuilder = (ctx, label) -> {
            try {
                return AgentFormats.kelivoShareString(ctx, label);
            } catch (Exception e) {
                return e.getMessage();
            }
        };
        list.add(kelivo);

        // 15. ChatterUI（com.Vali98.ChatterUI）
        AgentSpec chatter = base("chatterui", "ChatterUI",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_CHAT,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        chatter.packageNames = new String[]{"com.Vali98.ChatterUI"};
        chatter.supportedVersions = "ChatterUI v0.10.1（已在官方 v0.10.1 APK 实测）；兼容 v0.10.x / v0.11.x 远程连接格式";
        chatter.sourceUrl = "https://github.com/Vali-98/ChatterUI";
        chatter.evidence = "app.config.js package=\"com.Vali98.ChatterUI\"；DefaultAPI.ts「Chat Completions」模板（endpoint 为完整 /v1/chat/completions 路径，modelEndpoint 为 /v1/models）；"
                + "connectionStore.ts（用户 API 配置存于 MMKV，无公开单配置导入 deeplink，备份 zip 含 SQLite 不宜部分合并）";
        chatter.protocolNote = "Chat Completions 模板要求完整端点路径：endpoint={chatUrl}，modelEndpoint={modelsUrl}";
        chatter.summary = "引导配置：选择「Chat Completions」远程模板，粘贴完整对话地址、模型列表地址、Key 和模型 ID";
        chatter.configBuilder = (ctx, label) -> AgentFormats.chatterUiValuesJson(ctx, label);
        chatter.limitations = "ChatterUI 主要定位角色扮演/对话客户端（含 llama.cpp 本地模型和远程 API），无公开单 API 配置导入深链；"
                + "注意：内置「OpenAI」预设锁死了接口地址（editableCompletionPath=false），必须选「Chat Completions」模板才能改地址。"
                + "不要恢复完整备份 zip（那会整体覆盖你的聊天记录与数据库），请用下方逐项复制手动添加。官方 v0.10.1 APK 已允许明文 HTTP。";
        chatter.multiModel = false;
        chatter.manualStepsTemplate = new String[]{
                "打开 ChatterUI → 点左上角图标打开侧边栏 → 点「本地/远程」切换按钮切到「远程」→ 点侧边栏出现的「API」菜单项进入「连接」页",
                "点底部「添加连接」→ 在列表最下方点选「Chat Completions」模板（Generic Chat Completions format，不要选最上面的 OpenAI 模板，它锁死官方地址）→ 点底部紫色「创造」按钮",
                "在「编辑连接」弹窗中：「友好名称」填「{label}」；「完成 URL」（注意提示：使用完整 URL 路径）填「{chatUrl}」",
                "「API 密钥」填「{key}」；「模型 URL」填「{modelsUrl}」（右侧按钮变「已连接」说明模型列表地址已打通）",
                "点「模型」下拉框「选择项目」，在下拉里点选网关返回的模型「{model}」，然后点右下角「保存」",
                "回到「连接」列表页，点击该「{label}」卡片最左侧的开关圆圈将其启用（卡片右侧图标是编辑，不是开关）→ 点左上角返回",
                "进入任意会话（如 AI Bot）→ 底部出现「信息...」输入框即代表远程连接已就绪，发送消息测试流式回复（ChatterUI 是对话客户端，自身不执行模型工具调用）"
        };
        list.add(chatter);

        // 16. GPTMobile（Taewan-P/gpt_mobile，已在官方 v0.10.0 APK 实测）
        AgentSpec gptMobile = base("gptmobile", "GPTMobile（gpt_mobile）",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_TOOLS,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        gptMobile.packageNames = new String[]{"dev.chungjungsoo.gptmobile"};
        gptMobile.supportedVersions = "v0.10.0（官方 GitHub Release APK 已实测）及含 Custom 平台的新版";
        gptMobile.sourceUrl = "https://github.com/Taewan-P/gpt_mobile";
        gptMobile.evidence = "官方 Release v0.10.0 GPTMobile-v0.10.0.apk（applicationId=dev.chungjungsoo.gptmobile）实测引导流程与聊天；"
                + "源码 ModelConstants.kt / OpenAIAPIImpl.kt（apiUrl 末尾需带 / 时自动拼 chat/completions）；内置 current_date 只读工具";
        gptMobile.protocolNote = "自定义 OpenAI 兼容（界面叫「自定义提供商」）：API 网址填 http://<host>:<port>/v1/（末尾带 /）";
        gptMobile.summary = "引导配置：添加「自定义提供商」，填名称、API 网址（带尾斜杠）、网关密钥和模型 ID（首次发送需补填上下文窗口）";
        gptMobile.limitations = "实测 v0.10.0：① API 网址要求以 / 结尾；② 模型 ID 需手动输入（无自动拉取按钮），首次点发送会弹「Conversation context / 请输入上下文容量」，填 32768 保存后即自动发送；"
                + "③ 发消息时会申请通知权限（可拒绝，不影响对话）；④ 内置 current_date 只读工具，实测模型调用与结果回传完整闭环通过。官方 v0.10.0 允许明文 HTTP。"
                + "注意开源包名是 dev.chungjungsoo.gptmobile，勿装应用商店同名仿冒 App。";
        gptMobile.manualStepsTemplate = new String[]{
                "打开 GPTMobile（首次进入点「开始使用」，在「你的提供商」页点「添加提供商」；已初始化则进设置 → 平台/提供商 → 添加提供商）",
                "在「选择提供商类型」列表滑到底部点「自定义提供商（连接到任意兼容 OpenAI 格式的 API 端点）」",
                "第 1 步「基本设置」：提供商名称填「{label}」，API 网址填「{baseUrl}/」（末尾必须有一个 /），点「继续」",
                "第 2 步「API 密钥」：填入网关密钥「{key}」，点「继续」",
                "第 3 步「模型」：严格按模型 ID 填「{model}」，点「完成」→ 回到「你的提供商」页点「继续」→ 点「Start chatting」",
                "点「Start a chat」进入会话，在输入框输入消息并点右下角纸飞机发送；首次会弹出「Context window (tokens)」输入框，填入 32768 点「保存」即可自动发出并收到流式回复"
        };
        list.add(gptMobile);

        // 17. PocketPal AI（com.pocketpalai，本地为主但新版支持远程 OpenAI 服务）
        AgentSpec pocketpal = base("pocketpal-ai", "PocketPal AI（支持远程 OpenAI 模型）",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.LOCAL_AND_REMOTE,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        pocketpal.packageNames = new String[]{"com.pocketpalai"};
        pocketpal.supportedVersions = "v1.25.1（核实官方 v1.25.1 Release 与 main 源码）";
        pocketpal.sourceUrl = "https://github.com/a-ghorbani/pocketpal-ai";
        pocketpal.evidence = "android/app/build.gradle applicationId=\"com.pocketpalai\"；src/store/ServerStore.ts（ServerConfig{name,url} + Keychain API Key）；"
                + "src/api/http.ts normalizeUrl（剥离末尾 / 和 /v1）+ openai.ts（拼 /v1/models 与 /v1/chat/completions）";
        pocketpal.protocolNote = "服务器 URL 填 http://<host>:<port>（不带 /v1 或带 /v1 均可，normalizeUrl 会剥离 /v1 再统一拼 /v1/chat/completions）";
        pocketpal.summary = "引导配置：在「添加远端模型」（Add Remote Model）里添加 Magpie 为远端服务器并勾选模型";
        pocketpal.limitations = "PocketPal 以端侧本地 GGUF 模型为主，但 v1.25 已支持添加远程 OpenAI 兼容服务器（界面叫「添加远端模型」）。"
                + "PocketPal 的 Agent 工具调用依赖其内置 PACT Talents 功能，普通对话模式以聊天为主；支持流式工具块解析。"
                + "已核实官方 v1.25.1 APK 的 networkSecurityConfig 明确设置 cleartextTrafficPermitted=true，允许 HTTP 连接本机网关。【实测记录】已在 MuMu 模拟器（Android 15 x86_64 + Houdini ARM 翻译层）安装官方 v1.25.1 实测：启动后 JS 进程在运行但 React Native 界面持续白屏，未能完成界面内配置（模拟器 ARM 翻译层兼容性问题，非明文策略拦截；真实 ARM 手机未实测，提供源码核实后的手动路径）。";
        pocketpal.multiModel = false;
        pocketpal.manualStepsTemplate = new String[]{
                "打开 PocketPal AI → 在模型列表页（Model List / 模型）点「添加远端模型」（Add Remote Model）",
                "如果界面支持搜索远端地址，在 URL 输入框填「{origin}」（不带 /v1；若已填 /v1 程序也会自动处理）",
                "服务器名称（Server Name）填「{label}」",
                "API Key（可选/鉴权密钥）填「{key}」",
                "点「测试连接 / Probe」确认能拉到模型列表 → 在可用模型列表中勾选模型「{model}」",
                "点「添加 / Add」保存，回到模型列表选中刚添加的远程模型开始对话（服务器类型如可选手动指定，选 OpenAI 或 unknown）"
        };
        list.add(pocketpal);

        // 补充核实：NextChat / LobeChat 在 Android 上主要是 PWA/网页套壳，不作为原生安装适配冒充；列出说明
        AgentSpec nextchatPwa = base("nextchat-pwa-note", "NextChat / LobeChat 等网页客户端（PWA/浏览器）",
                AgentSpec.Category.CHAT_CLIENT, AgentSpec.Capability.CLIENT_CHAT,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        nextchatPwa.packageNames = new String[0];
        nextchatPwa.supportedVersions = "网页版 / PWA（无统一官方独立 Android APK 适配协议）";
        nextchatPwa.sourceUrl = "https://github.com/ChatGPTNextWeb/NextChat";
        nextchatPwa.evidence = "NextChat / LobeChat 官方 Android 分发多为网页套壳或 PWA；其 OpenAI 接口与自定义 Base URL 走标准浏览器请求";
        nextchatPwa.protocolNote = "标准 OpenAI 兼容接口地址 {baseUrl}";
        nextchatPwa.summary = "若你使用网页/PWA 版客户端，用「通用 OpenAI 兼容配置卡」手动填入接口地址、密钥与模型名即可";
        nextchatPwa.limitations = "浏览器安全策略注意：网页在 https 下直接 fetch http://127.0.0.1 可能被浏览器 Mixed Content 拦截（Chrome 对回环地址有局部豁免但机型浏览器策略不同）；"
                + "遇到拦截时优先使用原生客户端，或开启允许不安全本地连接。";
        list.add(nextchatPwa);

        // ==============================================================
        // 三、手机终端与编程 Agent（区分同机沙箱、Termux 与远端）
        // ==============================================================

        AgentSpec codex = base("codex-cli", "Codex CLI（OpenAI 编程 Agent）",
                AgentSpec.Category.TERMINAL, AgentSpec.Capability.CODING_AGENT,
                AgentModels.Location.LOCAL_SANDBOX, AgentModels.ImportMethod.SAVE_IMPORT);
        codex.packageNames = new String[0];
        codex.supportedVersions = "Codex CLI（支持 model_providers 自定义提供商与 wire_api=responses 的版本；上游 magpie 原生适配同款格式）";
        codex.sourceUrl = "https://github.com/openai/codex";
        codex.evidence = "上游 yetone/magpie internal/agent/codex_profile.go（codexProviderTable：model_provider=\"magpie\"、[model_providers.magpie]、wire_api=\"responses\"、base_url=<gw>/v1）；【手机内实测通过】Codex CLI 0.180.0（npm @openai/codex）在模拟器手机内 Termux 的 PRoot Debian 12 中直接运行 Rust 二进制，以隔离 CODEX_HOME 通过 codex -p magpie exec 加载本适配生成的 magpie.config.toml，直连手机本机 http://127.0.0.1:3425/v1（不经电脑 adb forward）：Responses 流式回复与 shell 工具（echo MAGPIE_CODEX_TOOL_OK）执行及回传均通过，记录 docs/verification/codex-termux-e2e-output.txt。另保留早期电脑端 Codex 0.179.0-alpha.5.1 经 adb forward 的实测记录 docs/verification/codex-cli-e2e-output.txt（电脑端请求发起端在 PC，已单独区分）。";
        codex.protocolNote = "Responses API：base_url 填 http://<host>:<port>/v1，wire_api = \"responses\"（Magpie 网关原生提供 /v1/responses）";
        codex.summary = "生成独立 profile 文件 ~/.codex/magpie.config.toml（用 codex -p magpie 启动，不改你的默认 config.toml）";
        codex.limitations = "Codex CLI 是 Rust/Node 程序，运行在 Termux、PRoot/Chroot Linux 或手机 Linux 容器中："
                + "Termux 与多数共享 loopback 的 PRoot 沙箱可直接用 127.0.0.1；"
                + "但 Minis 沙箱等独立命名空间若隔离了 loopback，127.0.0.1 会指向沙箱自身！"
                + "远端电脑/服务器上运行 Codex 时，127.0.0.1 更不可用——必须改用手机的局域网 IP 并开启局域网访问。"
                + "Magpie 不依赖终端，也不需要你为了 Magpie 安装 Termux。";
        codex.fileExtension = ".toml";
        codex.fileMime = "text/plain";
        codex.fileNamePrefix = "magpie-profile";
        codex.configBuilder = (ctx, label) -> AgentFormats.codexProfileToml(ctx);
        codex.fileBuilder = (ctx, label) -> AgentFormats.codexProfileToml(ctx);
        codex.manualStepsTemplate = new String[]{
                "确认 Codex CLI 的运行环境：同机 Termux / 共享网络的 Linux 容器里 127.0.0.1 可用；若 Codex 在远端电脑或独立网络命名空间，请先在上方切换到「跨设备/局域网地址」",
                "推荐零侵入方式（默认）：把上方生成的内容保存为 ~/.codex/magpie.config.toml（注意不是 config.toml！上游 magpie 默认就是这种 profile 模式），并执行 chmod 600 ~/.codex/magpie.config.toml 保护其中的密钥",
                "用 codex -p magpie 启动 Codex：只会临时加载这个 profile，完全不会修改你 ~/.codex/config.toml 里的原有默认 model_provider 和 model",
                "备选（需要粘贴现有 config.toml 合并）：在下方粘贴现有 config.toml 并开启「合并时保留原有默认模型」，工具只会向文件追加 [model_providers.magpie] 表而不改顶层默认项；用 codex -c model_provider=magpie -c model=\"{model}\" 调用",
                "进入后让它执行一个无副作用的小任务（如解释当前目录文件）测试流式与工具调用"
        };
        list.add(codex);

        AgentSpec claude = base("claude-code", "Claude Code（Anthropic 编程 Agent）",
                AgentSpec.Category.TERMINAL, AgentSpec.Capability.CODING_AGENT,
                AgentModels.Location.LOCAL_SANDBOX, AgentModels.ImportMethod.SAVE_IMPORT);
        claude.packageNames = new String[0];
        claude.supportedVersions = "Claude Code（支持 ANTHROPIC_BASE_URL 网关接入的版本）";
        claude.sourceUrl = "https://docs.anthropic.com/en/docs/claude-code";
        claude.evidence = "上游 yetone/magpie internal/agent/claude.go（env.ANTHROPIC_BASE_URL = 不带 /v1 的网关地址，env.ANTHROPIC_AUTH_TOKEN = 密钥，~/.claude/settings.json）；"
                + "【手机内实测通过】Claude Code 2.1.358 在 MuMu 模拟器（Android 15）手机内 Termux 0.118.3 的 PRoot Debian 12（glibc，Node v22.24.0）中运行，直连手机本机 http://127.0.0.1:3425（不经电脑 adb forward）：流式回复（stream-json 实测 ttft_stream_ms≈93ms）与 Bash 工具执行 echo 并回传结果（num_turns=2，返回 TOOL_RESULT_ECHO）均通过；记录 docs/verification/claude-termux-e2e-output.txt。注意：Termux 的 termux-exec 会注入 LD_PRELOAD 改写 PRoot 内路径，进 proot 前须 unset LD_PRELOAD；root 身份下不可用 --dangerously-skip-permissions，用 --allowedTools 或交互确认即可。";
        claude.protocolNote = "Anthropic Messages 协议：ANTHROPIC_BASE_URL = http://<host>:<port>（不带 /v1，Claude Code 自己拼 /v1/messages）";
        claude.summary = "生成 ~/.claude/settings.json 合并片段（env 字段），粘贴现有 settings.json 深合并并默认保留你的 /model 默认模型";
        claude.limitations = claudeIdNote();
        claude.fileExtension = ".json";
        claude.fileMime = "application/json";
        claude.fileNamePrefix = "claude-settings-fragment";
        claude.configBuilder = (ctx, label) -> AgentFormats.claudeSettingsJson(ctx);
        claude.fileBuilder = (ctx, label) -> AgentFormats.claudeSettingsJson(ctx);
        claude.manualStepsTemplate = new String[]{
                "确认 Claude Code 运行位置的网络可达性：同机 Termux 直连 PRoot Debian（glibc）最稳——实测 Termux bionic 原生 node 跑 npm 包会被 os=android 平台检查或 linker 拦截，推荐 proot-distro 或 debootstrap 建 Debian 12 后装 Node 22；远端电脑须改用局域网 IP",
                "打开 ~/.claude/settings.json（没有就新建），将片段中的 \"env\" 块合并进去——包含 ANTHROPIC_BASE_URL、ANTHROPIC_AUTH_TOKEN 与 CLAUDE_CODE_MAX_CONTEXT_TOKENS（避免 Claude Code 对非官方模型 ID 默认按 1M 窗口处理）；本页支持粘贴现有 settings.json 深合并",
                "【PRoot 必做】在 Termux 里启动 proot 前执行 unset LD_PRELOAD（否则会报 execve /bin/bash 或 /usr/bin/env No such file or directory，因为 termux-exec 会把 Termux 路径前缀拼进容器路径）",
                "合并后保存 settings.json（完全退出并重启 Claude Code 使其读取新的环境变量），进入工作目录运行 claude，输入 /status 或 /model 确认模型指向（{model}）后发消息测试",
                "权限提示：Claude Code 拒绝在 root 身份下使用 --dangerously-skip-permissions（安全限制）；请用普通用户或在非交互测试时用 --allowedTools \"Bash(echo:*)\" 精确放行，日常使用按提示确认工具权限。切回官方账号只需删掉片段中的 ANTHROPIC_* 与 CLAUDE_CODE_* 环境变量"
        };
        list.add(claude);

        AgentSpec opencode = base("opencode-cli", "OpenCode（终端编程 Agent）",
                AgentSpec.Category.TERMINAL, AgentSpec.Capability.CODING_AGENT,
                AgentModels.Location.LOCAL_SANDBOX, AgentModels.ImportMethod.SAVE_IMPORT);
        opencode.packageNames = new String[0];
        opencode.supportedVersions = "OpenCode 1.x / 2.x（上游 magpie 原生适配格式）";
        opencode.sourceUrl = "https://opencode.ai/docs/providers/";
        opencode.evidence = "上游 yetone/magpie internal/agent/agents.go magpieProviderJSONOn(\"opencode\")：npm=\"@ai-sdk/openai-compatible\"，options.baseURL=<gw>/v1，options.apiKey；"
                + "【手机内实测通过】OpenCode 1.19.6（npm opencode-ai）在模拟器手机内 Termux 的 PRoot Debian 12（Node v22.24.0）中运行，用本适配生成的 ~/.config/opencode/opencode.json（provider.magpie、options.baseURL=http://127.0.0.1:3425/v1）执行 opencode run -m magpie/synthetic-e2e/mock-alpha --format json 直连手机回环：流式文本与内置 bash 工具执行 echo 并回传（state.status=completed → 模型收到 TOOL_RESULT_ECHO）均通过；记录 docs/verification/opencode-termux-e2e-output.txt。注意 npm 包声明 os=linux/darwin/win32，在 Termux 原生 bionic node 下 npm 报 EBADPLATFORM（os=android），须在 PRoot/Chroot Linux 内安装。";
        opencode.protocolNote = "OpenAI Chat Completions：options.baseURL = http://<host>:<port>/v1，provider 名 magpie，模型引用 magpie/<modelId>";
        opencode.summary = "生成标准 opencode.json provider 块（含所选模型列表），支持粘贴现有 opencode.json 深合并（保留原有 MCP、主题等配置）";
        opencode.limitations = "写入路径：~/.config/opencode/opencode.json（或 $XDG_CONFIG_HOME/opencode/opencode.json）。同机回环与跨设备说明同其他终端 Agent。"
                + "OpenCode 模型 ID 在引用时需写成 magpie/<模型ID>。";
        opencode.fileExtension = ".json";
        opencode.fileMime = "application/json";
        opencode.fileNamePrefix = "opencode";
        opencode.configBuilder = (ctx, label) -> AgentFormats.openCodeJson(ctx);
        opencode.fileBuilder = (ctx, label) -> AgentFormats.openCodeJson(ctx);
        opencode.manualStepsTemplate = new String[]{
                "确认 OpenCode 运行环境能访问 {baseUrl}（若 OpenCode 在远端电脑，请改用局域网地址）",
                "编辑 ~/.config/opencode/opencode.json：推荐在下方粘贴现有 opencode.json 点「合并预览」，工具只合并 provider.magpie，保留你的 MCP、主题和其他 provider",
                "默认开启「合并时保留原有默认模型」：若你的原文件已有顶层 \"model\"，合并后保持不变；只有你主动关闭该选项（或原文件没有 model）时才写入 \"model\": \"magpie/{model}\"",
                "若已有同名 \"magpie\" provider 块，合并后会用本次选择的模型列表更新 magpie 这一项，其他 provider 原样保留",
                "保存后重启 OpenCode，执行 /models 找到「{label}」分组下的「{model}」手动选用并发送测试消息"
        };
        list.add(opencode);

        AgentSpec gemini = base("gemini-cli", "Gemini CLI（Google 终端 Agent）",
                AgentSpec.Category.TERMINAL, AgentSpec.Capability.CODING_AGENT,
                AgentModels.Location.LOCAL_SANDBOX, AgentModels.ImportMethod.SAVE_IMPORT);
        gemini.packageNames = new String[0];
        gemini.supportedVersions = "Gemini CLI（支持 GOOGLE_GEMINI_BASE_URL 的版本）";
        gemini.sourceUrl = "https://github.com/google-gemini/gemini-cli";
        gemini.evidence = "上游 yetone/magpie internal/agent/gemini.go：~/.gemini/.env 写 GOOGLE_GEMINI_BASE_URL（不带 /v1）、GEMINI_API_KEY；"
                + "~/.gemini/settings.json 写 security.auth.selectedType=\"gemini-api-key\" 与 model.name；【手机内实测通过】Gemini CLI 0.74.1 在模拟器手机内 Termux 的 PRoot Debian 12（Node v22.24.0）中运行，加载上述 .env 与 settings.json 直连 http://127.0.0.1:3425：Gemini 原生流式接口（-o stream-json 实测 6 个流式 delta 分块）与 run_shell_command 工具（执行 echo 回传 MAGPIE_GEMINI_SHELL_OK，模型二次回复包含 TOOL_RESULT_ECHO，tool_calls=1）均通过（网关内核负责 Gemini ↔ OpenAI 协议转换）；记录 docs/verification/gemini-cli-termux-e2e-output.txt。注意同样需在 PRoot 内 unset LD_PRELOAD 并保证网络可达。";
        gemini.protocolNote = "Google Gemini API 协议：GOOGLE_GEMINI_BASE_URL = http://<host>:<port>（网关自动处理 /v1beta/models/...），settings.json selectedType 必须为 gemini-api-key";
        gemini.summary = "分别生成 ~/.gemini/.env 与 settings.json 片段（严格区分两个文件，不混写）";
        gemini.limitations = "Gemini CLI 会读取两个文件：环境变量在 ~/.gemini/.env，认证方式选择器在 ~/.gemini/settings.json。"
                + "如果你把 selectedType 留成 oauth-personal，CLI 会尝试走 Google OAuth 而不是用 GEMINI_API_KEY！所以两个文件都要按说明放好。"
                + "Magpie 网关原生兼容 Gemini /v1beta/models/{model}:generateContent 与 streamGenerateContent。";
        gemini.fileExtension = ".env";
        gemini.fileMime = "text/plain";
        gemini.fileNamePrefix = "gemini-cli-env";
        gemini.configBuilder = (ctx, label) -> "# === 文件 1：~/.gemini/.env ===\n" + AgentFormats.geminiCliEnv(ctx)
                + "\n# === 文件 2：~/.gemini/settings.json（合并到现有 JSON） ===\n" + AgentFormats.geminiCliSettingsJson(ctx);
        gemini.fileBuilder = (ctx, label) -> AgentFormats.geminiCliEnv(ctx);
        gemini.manualStepsTemplate = new String[]{
                "确认网络可达性（同机沙箱用 127.0.0.1，远端电脑用局域网 IP）",
                "把上方复制的内容分成两部分：以 GOOGLE_GEMINI_BASE_URL= 开头的两行保存/追加到 ~/.gemini/.env（已有同名行请替换而不是追加第二份）",
                "把下方 settings.json 片段合并进 ~/.gemini/settings.json（确保 security.auth.selectedType 是 \"gemini-api-key\"，model.name 是你选的模型）",
                "执行 chmod 600 ~/.gemini/.env 保护密钥，然后重新启动 gemini",
                "在 Gemini CLI 内执行 /model 确认当前模型为「{model}」，发送测试消息"
        };
        list.add(gemini);

        AgentSpec openClawCli = base("openclaw-cli", "OpenClaw CLI（Termux / 手机 Linux / 远端 Gateway）",
                AgentSpec.Category.TERMINAL, AgentSpec.Capability.AGENT_TOOLS,
                AgentModels.Location.LOCAL_SANDBOX, AgentModels.ImportMethod.SAVE_IMPORT);
        openClawCli.packageNames = new String[0];
        openClawCli.supportedVersions = "OpenClaw Gateway CLI（models.providers.* 配置 schema）";
        openClawCli.sourceUrl = "https://docs.openclaw.ai/";
        openClawCli.evidence = "上游 yetone/magpie internal/agent/openclaw.go（openClawProviderAt：baseUrl=<gw>/v1, apiKey, api=\"openai-completions\", models[]）；"
                + "OpenClaw 官方文档（Linux 上运行 Gateway，手机 App 只是节点）";
        openClawCli.protocolNote = "openai-completions 协议：models.providers.magpie.baseUrl = http://<host>:<port>/v1，api = \"openai-completions\"";
        openClawCli.summary = "生成 models.providers.magpie 合并片段，合并进 openclaw.json（不擅自改默认模型，或按需选择）";
        openClawCli.limitations = "路径默认 ~/.openclaw/openclaw.json（受 OPENCLAW_STATE_DIR / OPENCLAW_PROFILE / OPENCLAW_CONFIG_PATH 影响）。"
                + "请求发起端是运行 OpenClaw Gateway 的机器：若 Gateway 跑在远端电脑/NAS，必须填手机局域网 IP（并开启 magpie 局域网共享），绝不能填 127.0.0.1。"
                + "在 Termux 里若用 npm 安装 Node OpenClaw 受 bionic 兼容影响，建议参考各 Android 打包方案或 proot-distro Ubuntu 环境。";
        openClawCli.fileExtension = ".json";
        openClawCli.fileMime = "application/json";
        openClawCli.fileNamePrefix = "openclaw-magpie-fragment";
        openClawCli.configBuilder = (ctx, label) -> AgentFormats.openClawJsonFragment(ctx);
        openClawCli.fileBuilder = (ctx, label) -> AgentFormats.openClawJsonFragment(ctx);
        openClawCli.manualStepsTemplate = new String[]{
                "确认 OpenClaw Gateway 进程实际运行在哪台机器（手机本机沙箱 vs 远端 Linux/电脑）——远端机器必须把上方地址改成手机局域网 IP",
                "备份 ~/.openclaw/openclaw.json，然后在下方粘贴现有 openclaw.json 点「合并预览」，或直接手动把片段里的 \"magpie\" 项合并到 models.providers 下",
                "保存后在终端执行 openclaw gateway restart（或在运行 Gateway 的服务里重启进程）",
                "本适配不擅自修改你的 agents.defaults.model。如需把默认模型切到 Magpie，可执行：openclaw models set \"magpie/{model}\"（或在 openclaw.json 里改 agents.defaults.model）",
                "用 openclaw models list 确认能看到 magpie/{model} 并发消息测试"
        };
        list.add(openClawCli);

        // 补充：Hermes Agent / Aider 在 Termux 常见 CLI 兼容（源码协议通用 OpenAI 兼容，列明为通用 CLI 片段）
        AgentSpec hermesCli = base("hermes-agent-cli", "Hermes Agent CLI（开源终端 Agent）",
                AgentSpec.Category.TERMINAL, AgentSpec.Capability.CODING_AGENT,
                AgentModels.Location.LOCAL_SANDBOX, AgentModels.ImportMethod.GUIDED);
        hermesCli.packageNames = new String[0];
        hermesCli.supportedVersions = "Nous Hermes Agent CLI（支持 OPENAI_BASE_URL / 自定义 provider 配置）";
        hermesCli.sourceUrl = "https://github.com/NousResearch/hermes-agent";
        hermesCli.evidence = "OpenAI 兼容 /v1/chat/completions 标准接口（magpie 网关原生兼容）；未在本机安装 Hermes 实测";
        hermesCli.protocolNote = "OpenAI 兼容：Base URL = {baseUrl}";
        hermesCli.summary = "在 Termux / Linux 环境中通过 Hermes 的自定义 OpenAI provider 配置接入（待核实对应版本配置文件键名）";
        hermesCli.limitations = "Hermes Agent 版本迭代快，不同版本配置文件位置/环境变量名不同；提供标准 OpenAI 端点与逐项复制，具体键名以本机 hermes --help 输出为准（未实测状态）。远程发起时须用局域网地址。";
        list.add(hermesCli);

        // ==============================================================
        // 四、通用兜底配置卡（仅作兜底，不冒充具体 App 适配）
        // ==============================================================
        AgentSpec generic = base("generic-openai-card", "通用 OpenAI 兼容配置卡（兜底）",
                AgentSpec.Category.FALLBACK, AgentSpec.Capability.CLIENT_CHAT,
                AgentModels.Location.LOCAL_APP, AgentModels.ImportMethod.GUIDED);
        generic.packageNames = new String[0];
        generic.supportedVersions = "任意支持 OpenAI /v1/chat/completions（或 /v1/responses）的客户端";
        generic.sourceUrl = "https://github.com/yetone/magpie";
        generic.evidence = "上游 magpie docs/integrating.md：OpenAI base URL = http://<host>:<port>/v1；Anthropic base URL = http://<host>:<port>；支持 /v1/models、SSE 流式与工具调用透传";
        generic.protocolNote = "OpenAI base = {baseUrl}；Anthropic 根地址（若客户端要 root URL）= {origin}（不带 /v1）；模型目录 = {modelsUrl}";
        generic.summary = "未在上面列表中的客户端用这个通用卡：读取真实网关端口、密钥和模型目录，支持逐项复制/导出 JSON/连接测试";
        generic.limitations = "通用卡不是对任何特定 App 的一键导入承诺。目标客户端如限制明文 HTTP（Android 9+ usesCleartextTraffic=false），"
                + "需在该客户端设置里允许局域网/本地明文请求；跨设备使用时 127.0.0.1 不适用，必须改用局域网地址并开启网关局域网共享、设置专用密钥。";
        generic.configBuilder = (ctx, label) -> {
            try {
                return AgentFormats.genericOpenAiJson(ctx);
            } catch (Exception e) {
                return ctx.openaiBase;
            }
        };
        list.add(generic);

        return list;
    }

    private static String claudeIdNote() {
        return "请求发起端是运行 Claude Code 进程的环境：同机 Termux / 共享网络沙箱用 127.0.0.1；"
                + "远端电脑/服务器必须用手机局域网 IP 并开启局域网共享。"
                + "Magpie 网关支持 Anthropic /v1/messages 流式与工具调用，工具由 Claude Code 客户端执行。";
    }
}
