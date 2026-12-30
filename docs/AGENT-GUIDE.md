# Magpie 纯净版 · 逐款导入到手机 Agent 操作指南

> 配套兼容矩阵见 [`COMPATIBILITY.md`](../COMPATIBILITY.md)。

## 通用前置（所有客户端通用）

1. 打开 **Magpie 纯净版**，确认网关已启动（默认 API 端口 `3425`、Web 控制台端口 `3430`；若与原版 Magpie 并存且同时运行，请把纯净版 API 端口改为 `3525`（控制台 `3530`）或在原版停止后使用 `3425`）。
2. 进入底部「接入」，搜索目标应用并进入详情。
3. **密钥选择**：
   - 同机原生 App 默认回环 `http://127.0.0.1:3425` 免鉴权，可用回环占位 `magpie`；
   - **例外**：Chatbox 等 WebView 客户端请求携带 `Origin` 头，一旦加入网关 CORS 白名单，内核强制要求 `sk-magpie-key-…` 专用网关密钥（占位 `magpie` 会返回 `401`）；
   - 跨设备 / 局域网 / 远端发起请求时不能使用 `127.0.0.1` 和占位 `magpie`，必须开启局域网访问、填手机真实局域网 IP 和专用密钥；
   - 建议点「新建专用密钥」为每个客户端建一把可单独撤销的密钥。
4. **终端 CLI（Codex CLI / Claude Code / OpenCode / Gemini CLI）**：手机端实测环境为手机内 Termux（`com.termux`）里的 PRoot Debian 12（glibc，Node v22.24.0），直连手机本机回环 `http://127.0.0.1:3425`（不经电脑 adb forward）。实测注意三点：① npm 上 `opencode-ai` 等平台包声明 `os=linux`，在 Termux 原生 bionic Node（`os=android`）下安装会报 `EBADPLATFORM`，建议在 PRoot/Chroot Linux 内安装；② Termux 的 `termux-exec` 会注入 `LD_PRELOAD` 把 Termux 前缀拼进容器内路径（报 execve No such file or directory），进 proot 前须先 `unset LD_PRELOAD`；③ Claude Code 拒绝在 root 下使用 `--dangerously-skip-permissions`，请用普通用户或 `--allowedTools` 精确放行。若远端电脑或隔离沙箱运行 CLI，`127.0.0.1` 指向其自身，必须改填手机局域网 IP + 专用密钥。
5. **数据安全红线**：Magpie 只向目标传递网关地址与网关密钥，绝不导出上游供应商 API Key / OAuth Token / Cookie。导出文件默认不含真实密钥（写入占位 `magpie`）；含密钥导出需二次确认并写入私有缓存目录的临时 `content://` URI（只读授权，2 小时自动清理）。Magpie 不会写目标应用私有目录，也不会伪造「已导入成功」。

## 目录

- [Minis（OpenMinis）](#minis) — 原生 Agent · 文件导入（分享确认）
- [2Agent（基于 OpenMinis）](#twoagent) — 原生 Agent · 文件导入（分享确认）
- [Operit AI（安卓原生 Agent）](#operit) — 原生 Agent · 文件导入（保存后导入）
- [Operit 2（RC 跨平台版）](#operit2) — 原生 Agent · 引导配置（手动填写）
- [MobileAgent-Android（GiggleWang）](#mobileagent-android) — 原生 Agent · 引导配置（手动填写）
- [ZeroClaw-Android](#zeroclaw-android) — 原生 Agent · 引导配置（手动填写）
- [OpenClaw 助手 App（HTTP 直连 / WakeHermesClaw）](#openclaw-assistant-http) — 原生 Agent · 引导配置（手动填写）
- [OpenClaw Termux 客户端（PRoot 内置 OpenClaw）](#openclaw-termux-app) — 原生 Agent · 引导配置（手动填写）
- [OpenPhoneUse（手机操作 Agent）](#openphoneuse) — 原生 Agent · 引导配置（手动填写）
- [AiCode（编程 / 终端 Agent）](#aicode) — 原生 Agent · 引导配置（手动填写）
- [Zafiro（BYOK Phone-Use / Shell Agent）](#zafiro) — 原生 Agent · 引导配置（手动填写）
- [AndCode（内置 OpenCode 编程 Agent）](#andcode) — 原生 Agent · 引导配置（手动填写）
- [DeepSeek Harness Local（DSH Mobile）](#dsh-mobile) — 原生 Agent · 引导配置（手动填写）
- [RikkaHub（支持工具调用与 MCP）](#rikkahub) — 聊天客户端 · 文件导入（保存后导入）
- [Cherry Studio 移动版](#cherry-studio-mobile) — 聊天客户端 · 引导配置（手动填写）
- [Chatbox（Chatbox AI 移动版）](#chatbox-mobile) — 聊天客户端 · 引导配置（手动填写）
- [Kelivo（多模型客户端 + 工具调用）](#kelivo) — 聊天客户端 · 引导配置（手动填写）
- [ChatterUI](#chatterui) — 聊天客户端 · 引导配置（手动填写）
- [GPTMobile（gpt_mobile）](#gptmobile) — 聊天客户端 · 引导配置（手动填写）
- [PocketPal AI（支持远程 OpenAI 模型）](#pocketpal-ai) — 聊天客户端 · 引导配置（手动填写）
- [NextChat / LobeChat 等网页客户端（PWA/浏览器）](#nextchat-pwa-note) — 聊天客户端 · 引导配置（手动填写）
- [Codex CLI（OpenAI 编程 Agent）](#codex-cli) — 手机终端 · 文件导入（保存后导入）
- [Claude Code（Anthropic 编程 Agent）](#claude-code) — 手机终端 · 文件导入（保存后导入）
- [OpenCode（终端编程 Agent）](#opencode-cli) — 手机终端 · 文件导入（保存后导入）
- [Gemini CLI（Google 终端 Agent）](#gemini-cli) — 手机终端 · 文件导入（保存后导入）
- [OpenClaw CLI（Termux / 手机 Linux / 远端 Gateway）](#openclaw-cli) — 手机终端 · 文件导入（保存后导入）
- [Hermes Agent CLI（开源终端 Agent）](#hermes-agent-cli) — 手机终端 · 引导配置（手动填写）
- [通用 OpenAI 兼容配置卡（兜底）](#generic-openai-card) — 通用兜底 · 引导配置（手动填写）

## Minis（OpenMinis）
<a id="minis"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.openminis.app` · LOCAL_APP
- **适用版本**：OpenMinis Android 1.13+（源码含 T-android-json-open-provider-import-prompt 分享导入；实测官方 1.16 build49）
- **导入方式**：**文件导入（分享确认）**（分享官方 JSON 给 Minis，弹出确认框点「导入服务商」即可（首选推荐））
- **协议说明**：OpenAI 兼容：customBaseURL 填 http://<host>:<port>/v1，appendV1Suffix=true（不会重复拼 /v1）
- **来源 / 官方渠道**：https://github.com/OpenMinis/OpenMinis
- **实测状态**：已实测通过（流式+工具闭环）
- **实测结果与限制**：文件分享导入、确认弹窗、重复导入自动加后缀（不覆盖、不改默认模型）、取消导入不写入均实测通过；流式回复通过；memory_get 原生工具执行并回传结果（TOOL_RESULT_ECHO）闭环通过。补充：Minis 内置 shell_execute 走其私有 Alpine PRoot 沙箱（libproot），在 MuMu Houdini ARM 翻译层下 ptrace 子进程进入 trace-stop 卡死（环境兼容问题，非网关链路问题）。apiKey 在导出 JSON 中为标准 Base64，含密钥文件勿二次转发。

**操作步骤**：

1. 首选方式：点上方「分享给 Minis」，由本机直接拉起 Minis 的分享接收页（或在系统分享面板选「Minis」）
2. Minis 弹出「检测到服务商配置」提示框（实测官方 1.16 文案）时，点右侧「导入为服务商」按钮
3. 若从文件手动导入：在 Minis 进入 设置 → AI 服务商（Providers）→ 右上角「+」→「导入服务商」，选择刚保存的 .json 文件
4. 导入后点顶栏「返回」即可看到服务商列表中的「Magpie」；点进该服务商滑到「模型」处点「刷新模型列表」，确认已获取模型（同名会自动加 (2) 后缀，不覆盖原配置、不改动你原先的默认模型组）
5. 备选（对话内命令）：普通 Android App 不能跨进程执行 Minis 私有 minis-config，可点下方「复制 minis-config 指令」粘贴到 Minis 对话框由 Minis 执行（每次写入 Minis 都会向你弹窗确认）

**本适配生成的文件格式**：`*.json`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：明文 HTTP 可用（本机回环）；同名自动加 (2) 后缀不覆盖、不改默认模型。apiKey 在导出 JSON 中为标准 Base64（目标源码如此解码），因此含密钥文件请勿二次转发给不可信的人。也可跳到 minis://settings/providers 在右上角「+ → 导入服务商」选文件。
>
> 核实依据：src/android/.../share/ShareReceiverActivity.kt（识别 providerType+credentialType+models 的 .json 并弹「导入服务商」确认框）、ProviderRepository.importInstanceJSON、ProviderImportZip、DeepLinkHandler.kt、manual/config/providers.md

## 2Agent（基于 OpenMinis）
<a id="twoagent"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.ktwo.a2agent` · LOCAL_APP
- **适用版本**：2Agent 1.16.x（main 分支核实）
- **导入方式**：**文件导入（分享确认）**（分享官方 JSON 给 2Agent，弹窗确认导入（与 OpenMinis 同源格式））
- **协议说明**：
- **来源 / 官方渠道**：https://github.com/kktwo2923-creator/2Agent
- **实测状态**：未实测（仅源码核实；未安装目标行为已验证）
- **实测结果与限制**：未安装该目标客户端，未做配置写入与对话实测。注册表保留同源分享 JSON 适配；「目标未安装」防护已实测：点击「打开目标应用」仅提示 toast 不跳转浏览器、不报错。

**操作步骤**：

- **服务商类型**：`OpenAI 兼容（OpenAI Compatible）`
- **API Base URL**：`http://127.0.0.1:3425/v1（以 App 内「1. 网关连接地址」实际端口为准）`
- **API Key**：`专用网关密钥（同机免鉴权时可填 magpie）`
- **模型 ID**：`从网关「拉取模型」获取，或在 App 内模型区手动输入`

**本适配生成的文件格式**：`*.json`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。
>
> 核实依据：源码同 OpenMinis：ShareReceiverActivity.kt、ProviderRepository.importInstanceJSON、ProviderListScreen.kt；applicationId=com.ktwo.a2agent，深链 scheme 沿用 minis://

## Operit AI（安卓原生 Agent）
<a id="operit"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.ai.assistance.operit` · LOCAL_APP
- **适用版本**：Operit 1.x（核实 v1.12.2 及 main 分支）
- **导入方式**：**文件导入（保存后导入）**（生成真实「模型配置 JSON」，在 Operit 备份页「模型配置 → 导入」一键合并（可一次导入多模型配置））
- **协议说明**：OPENAI_GENERIC 类型：apiEndpoint 填 http://<host>:<port>/v1，Operit EndpointCompleter 自动补 /chat/completions（不会重复 /v1）
- **来源 / 官方渠道**：https://github.com/AAswordman/Operit
- **实测状态**：已实测通过（流式+工具闭环）
- **实测结果与限制**：模型配置 JSON 导入通过、不覆盖原「默认配置」；需在「设置 → 功能模型配置 → 对话功能」手动绑定导入的配置（或角色卡高级选项指定），并在模型参数页开启「模型支持 ToolCall」。实测 list_files 读取 /sdcard/Download 返回真实目录并回传闭环。

**操作步骤**：

1. 点上方「保存后导入」把模型配置 JSON 保存到手机 Download 目录（文件名 operit-models-*.json）
2. 打开 Operit（首次使用按提示完成初始化，可选「标准权限」即可）→ 展开左上角侧边栏 → 点底部「设置」（或窄栏齿轮图标）
3. 在设置页向下滑到「数据和权限」分组 → 点「数据备份与恢复」
4. 继续向下滑找到「模型配置」卡片（说明文字：备份与恢复所有模型设置，包括API密钥和参数）→ 点它下面的「导入」（注意别点成上方「聊天记录」的导入）
5. 在系统文件选择器中选中刚保存的 operit-models-*.json → 弹出「成功导入模型配置：新增配置：1个」（每次生成全新 UUID，绝不覆盖已有配置）
6. 返回设置主页 → 点「功能模型配置」→ 点第一项「对话功能」下方的「当前配置：默认配置」→ 在下拉列表中选择刚导入的「Magpie - …」
7. 回到「AI 对话」即可在底部看到已选用「<首选模型ID>」，发送消息测试；如需原生函数调用工具，先到「设置 → 模型与参数配置」开启「模型支持ToolCall」

**本适配生成的文件格式**：`*.json`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：Operit 不支持 provider 导入深链（ACTION_SEND 文件会作为聊天附件处理，不会自动导入配置），因此走「保存后导入」；实测官方 v1.12.2：导入后「默认配置」本身不会被覆盖，聊天「对话功能」默认仍指向「默认配置」，需在「设置 → 功能模型配置 → 对话功能」或角色卡「高级选项 → 指定固定配置」手动选用导入的配置。若需 OpenAI 原生 tools 工具调用，请在「模型与参数配置」页开启「模型支持ToolCall」开关（开启前 Operit 使用内置文本标记机制也能调工具）。
>
> 核实依据：ModelConfigData.kt（apiKey/apiEndpoint/modelName/apiProviderType=OPENAI_GENERIC）、ModelConfigManager.importConfigs()、ChatBackupSettingsScreen.kt（OpenDocument type=application/json 导入模型配置）、EndpointCompleter.kt

## Operit 2（RC 跨平台版）
<a id="operit2"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`app.operit` · LOCAL_APP
- **适用版本**：Operit 2 RC（核实 main 分支 applicationId=app.operit，包名与 1.x 不同）
- **导入方式**：**引导配置（手动填写）**（引导配置：添加自定义 OpenAI 兼容服务商并填入网关地址与密钥（RC 期未核实固定文件导入 schema））
- **协议说明**：OpenAI 兼容接口：http://127.0.0.1:3425/v1（模型由客户端从网关拉取或手动添加）
- **来源 / 官方渠道**：https://github.com/AAswordman/Operit2
- **实测状态**：未实测（仅源码核实）
- **实测结果与限制**：Operit 2 处于 RC 阶段，数据库 schema 变动较快、无稳定公开导入深链，为避免生成不兼容文件覆盖数据仅提供引导配置；未安装实测对话。

**操作步骤**：

1. 打开 Operit 2 → 进入 设置 / 模型与服务商（Settings → Providers / Models）
2. 点「添加服务商 / Add Provider」或「自定义 / Custom」，接口类型选 OpenAI 兼容（OpenAI Compatible）
3. 名称填「Magpie」，Base URL 填「http://127.0.0.1:3425/v1」，API Key 填「<你的网关密钥或magpie>」
4. 保存后点击「拉取模型 / Refresh Models」或在模型列表添加「<首选模型ID>」，返回对话选择该模型测试

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：Operit 2 处于 RC 迭代期，其内部数据库 schema 变动较快且未提供稳定的公开导入 deeplink；为避免生成不兼容文件或覆盖数据，首版提供经核实的菜单引导与逐项复制。
>
> 核实依据：apps/flutter/app/android/app/build.gradle.kts（applicationId = "app.operit"）；官网 https://operit.app/

## MobileAgent-Android（GiggleWang）
<a id="mobileagent-android"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.mobileagent.app` · LOCAL_APP
- **适用版本**：官方 Release tag v1.1.0（包内 versionName 实际为 1.0.0，已下载官方 APK 实测）
- **导入方式**：**引导配置（手动填写）**（引导配置：在设置页选 OpenAI 兼容，粘贴 Base URL、网关密钥和视觉模型 ID）
- **协议说明**：provider 选 openai（默认）：endpoint 填 http://<host>:<port>/v1，自动拼 /chat/completions
- **来源 / 官方渠道**：https://github.com/GiggleWang/MobileAgent-Android
- **实测状态**：阻塞：明文 HTTP 被官方 APK 策略拦截
- **实测结果与限制**：官方 APK 未声明 usesCleartextTraffic=true 也无 networkSecurityConfig，填 http://127.0.0.1:3425/v1 点「测试延迟」实测被 Android 拒绝：CLEARTEXT communication to 127.0.0.1 not permitted by network security policy。需自行开启明文编译，或配置 HTTPS 隧道/反代；此外它是视觉 GUI Agent，需图像理解模型。

**操作步骤**：

1. 打开 MobileAgent-Android → 底部「设置」（Settings）
2. 服务商（Provider）选择「OpenAI」/「openai」（不要选 local 本地模型或 anthropic）
3. API 地址 / Endpoint 填「http://127.0.0.1:3425/v1」（程序会自动拼 /chat/completions）
4. API Key 填「<你的网关密钥或magpie>」
5. 模型（Model）填支持视觉的模型 ID，例如「<首选模型ID>」（请确保它在 magpie 中支持图片输入）
6. 点保存后回到首页授权无障碍/截屏权限，先用简单无副作用指令测试

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：【重要实测阻塞】已在模拟器安装官方 v1.1.0 Release APK（包内版本号 1.0.0）实测点击「测试延迟」：官方 APK 的 AndroidManifest 未设置 usesCleartextTraffic=true 也无 networkSecurityConfig，直接填 http://127.0.0.1:3425/v1 会被 Android 系统明文策略拒绝，界面报：「测试失败: CLEARTEXT communication to 127.0.0.1 not permitted by network security policy」！因此官方 APK 目前不能直连本机明文 HTTP Magpie（除非自行编译开启明文配置，或通过 HTTPS 隧道/反代）。本适配诚实标为引导配置并明确提示该限制，不承诺官方包一键直连。另外它是视觉操控手机的 GUI Agent，需要具备图像理解（Vision）的模型才能看懂屏幕。
>
> 核实依据：app/build.gradle.kts applicationId="com.mobileagent.app"；data/PreferencesManager.kt（provider/endpoint/api_key/model）；api/OpenAiCompatibleClient.kt（endpoint 若不以 /chat/completions 结尾则自动追加 /chat/completions）

## ZeroClaw-Android
<a id="zeroclaw-android"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.zeroclaw.android` · LOCAL_APP
- **适用版本**：官方 GitHub v0.0.37 Release（已安装官方 APK 实测）；main 分支源码同步核查
- **导入方式**：**引导配置（手动填写）**（引导配置：先在 Settings → API Keys 添加 Custom OpenAI-compatible 凭据（填 Base URL/密钥），再到左栏 Connections 创建连接选用模型）
- **协议说明**：自定义 OpenAI 兼容：baseUrl 填 http://<host>:<port>/v1，客户端拼 /models 和 /chat/completions
- **来源 / 官方渠道**：https://github.com/Natfii/ZeroClaw-Android
- **实测状态**：部分实测（APK 安装与设置菜单定位通过，未完成对话）
- **实测结果与限制**：已安装官方 v0.0.37 APK，核实 networkSecurityConfig 允许明文 HTTP，并实机核实了添加自定义供应商菜单路径；未走完模型保存与流式对话闭环，故不计入实测通过数。另注意个人项目发布版（2026-03）较旧，主分支更新活跃。

**操作步骤**：

1. 先完成首次启动向导（9 步向导：API Provider 步可直接点 Next 跳过，最后的「Complete Setup」后进入 Dashboard；实测 v0.0.37 主界面已设置 FLAG_SECURE 防截屏）
2. 在左侧栏点「Settings」→ 点「API Keys」（说明文字：Manage provider credentials）→ 点右下角「+ / Add API key」按钮
3. 在「Add API Key」弹窗的 Provider 下拉列表中选择「Custom OpenAI-compatible」（id: custom-openai），Base URL 填「http://127.0.0.1:3425/v1」，API Key 填「<你的网关密钥或magpie>」，点 Validate 测试通过后 Save
4. 回到左侧栏点「Connections」→ 点右下角「+」（提示 Add new connection）
5. 在 New Connection 弹窗中填写昵称，选择刚添加的 Provider 凭据，Model 填「<首选模型ID>」（可先在 API Keys 校验成功后从模型建议中选取），点「Create Connection」
6. 确认连接状态启用后即可通过聊天/频道使用该连接；如需把模型设为默认，在 Settings 或终端配置里核对 default model 设置

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：个人项目（README 声明非 ZeroClaw Labs 官方团队），最后 GitHub Release v0.0.37 发布于 2026-03；主仓库 pushed 更新活跃，需在对应版本界面核对字段。已核实官方 v0.0.37 APK 的 networkSecurityConfig 明确 cleartextTrafficPermitted=true（允许 HTTP）。注意新增 custom-openai 的 baseUrl 填带 /v1 的地址。
>
> 核实依据：ProviderRegistry.kt（custom-openai / custom-anthropic 自定义供应商）、ModelFetcher.kt（baseUrl.trimEnd('/') + "/models"）、README.MD

## OpenClaw 助手 App（HTTP 直连 / WakeHermesClaw）
<a id="openclaw-assistant-http"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.openclaw.assistant` · LOCAL_APP
- **适用版本**：OpenClaw Assistant / WakeHermesClaw 新版（核实 main 分支）
- **导入方式**：**引导配置（手动填写）**（引导配置：把后端模式切到 HTTP（OpenAI 兼容）直连 magpie，不走 OpenClaw Gateway）
- **协议说明**：HTTP 后端地址填 http://<host>:<port> 或 http://<host>:<port>/v1 均可（含 /v1/ 时不重复补）
- **来源 / 官方渠道**：https://github.com/yuga-hashimoto/openclaw-assistant
- **实测状态**：未实测（仅源码核实）
- **实测结果与限制**：仅源码核实 SettingsRepository#getChatCompletionsUrl 拼接规则。默认是 OpenClaw 语音/节点助手，需手动把连接类型切为「HTTP」才会以 OpenAI 兼容直连模型服务；以语音问答为主，不提供完整注入任意工具 schema 的自主循环保证。

**操作步骤**：

1. 打开 OpenClaw 助手（com.openclaw.assistant）→ 进入设置或首次配置向导（Setup Guide）
2. 连接类型（Connection Type）选择「HTTP」（不要选 Gateway WebSocket）
3. HTTP 地址 / httpUrl 填「http://127.0.0.1:3425」（也可填 http://127.0.0.1:3425/v1，程序检测到 /v1 不会重复拼接）
4. 如界面有 Token / API Key 项，填「<你的网关密钥或magpie>」；模型名填「<首选模型ID>」（若该版本固定用网关模型列表则无需手填）
5. 点「测试连接 / Verify」通过后保存并设为当前后端

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：它默认是 OpenClaw Gateway 语音/节点助手，必须手动把连接类型切为「HTTP」才会以 OpenAI 兼容方式直连模型服务；不支持注入任意工具调用循环的完整 Agent 自主循环时以语音问答为主。
>
> 核实依据：README（支持 OpenClaw HTTP = OpenAI-compatible chat 后端）、SettingsRepository.kt#getChatCompletionsUrl（含 /v1/ 原样用，否则补 /v1/chat/completions）

## OpenClaw Termux 客户端（PRoot 内置 OpenClaw）
<a id="openclaw-termux-app"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.nxg.openclawproot` · LOCAL_APP
- **适用版本**：openclaw-termux v2026.11+（第三方 PRoot 打包项目，非官方 OpenClaw 发布）
- **导入方式**：**引导配置（手动填写）**（引导配置：修改内置 OpenClaw 配置文件添加 magpie provider（或进入其终端执行配置命令））
- **协议说明**：在 PRoot Ubuntu 内运行 OpenClaw，openclaw.json 使用 models.providers.<id>.{baseUrl, apiKey, api:'openai-completions'}
- **来源 / 官方渠道**：https://github.com/mithun50/openclaw-termux
- **实测状态**：未实测（仅源码核实 GUI 限制与配置路径）
- **实测结果与限制**：第三方社区项目（非 OpenClaw 官方）。GUI「AI Providers」页固定 7 家预设且 openai.editableBaseUrl=false，不可在界面改自定义 Base URL；需在其内置终端合并 /root/.openclaw/openclaw.json。其 PRoot 共享主 loopback，理论上 127.0.0.1 可达 Magpie，但未在本 App 内实测对话。

**操作步骤**：

1. 先在 App 内完成初始化和 OpenClaw 安装，进入底部「终端 / Terminal」
2. 用 App 内的「设置 → 维护 → 导出快照」先备份 openclaw.json（防止改坏配置）
3. 编辑 /root/.openclaw/openclaw.json（或使用内置编辑器），把下方「生成的 JSON 片段」中 models.providers.magpie 合并进 models.providers 下（不删除原有供应商）
4. 确认 gateway.mode 为 "local"（该 App 默认已设为 local），保存后在 App 仪表盘点「重启 Gateway」
5. 到模型选择里选用 magpie/<模型ID>（如需默认模型为 magpie 模型，在配置里把 agents.defaults.model 设为 "magpie/<首选模型ID>"，也可后续自行切换）

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：该 App 图形界面的「AI Providers」页目前只提供 7 家固定预设，不支持自定义 baseUrl（openai.editableBaseUrl=false）；但 PRoot 环境共享 Android 主 loopback，127.0.0.1 可直接访问本机 Magpie。可通过其内置终端编辑 /root/.openclaw/openclaw.json 或运行下方 JSON 合并命令。它是第三方社区项目，非 OpenClaw 官方。
>
> 核实依据：flutter_app/lib/models/ai_provider.dart（固定 7 家预设，openai.editableBaseUrl=false）、CHANGELOG（AI Providers 页写入 PRoot 内 /root/.openclaw/openclaw.json）、installer.js

## OpenPhoneUse（手机操作 Agent）
<a id="openphoneuse"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.phoneuse` · LOCAL_APP
- **适用版本**：OpenPhoneUse v0.0.10（官方 GitHub Release APK 实测）
- **导入方式**：**引导配置（手动填写）**（引导配置：Settings → Other → OpenAI-compatible API 填 Base URL 与密钥，保存后点顶部模型胶囊选用模型（工具执行需开启无障碍））
- **协议说明**：OpenAI 兼容 Base URL：填 http://127.0.0.1:3425/v1（带 /v1/ 尾斜杠亦可）；需开启无障碍服务才能执行手机工具
- **来源 / 官方渠道**：https://github.com/joungminsung/OpenPhoneUse
- **实测状态**：已实测通过（流式+工具闭环）
- **实测结果与限制**：手动填 http://127.0.0.1:3425/v1/ 与密钥后自动拉取模型、流式回复通过。Agent 操控需开启系统无障碍服务；开启后只读工具 next_alarm 调用与结果回传通过（未开启无障碍前客户端回传权限提示错误）。

**操作步骤**：

1. 打开 OpenPhoneUse → 点底部导航「Settings」
2. 在 Settings 顶部一排胶囊标签中点「Other」
3. 找到「OpenAI-compatible API」区域：Base URL 填「http://127.0.0.1:3425/v1」，API Key 填「<你的网关密钥或magpie>」，点「Save」（保存后它会自动向网关请求模型列表）
4. 返回聊天/主界面，点顶部的模型胶囊按钮（未选模型时显示「Change」或默认模型名），在列表里勾选刚拉取到的模型「<首选模型ID>」并确认
5. 发送普通消息即可测试流式回复；若要执行手机操作工具（如查询闹钟 next_alarm），按系统设置 → 无障碍 → 开启 OpenPhoneUse 无障碍服务后再下指令

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：无公开配置导入深链，走引导配置。实测 v0.0.10：填写回环 Base URL 与密钥保存后会自动拉取 /v1/models，点顶部模型胶囊即可选用；流式对话已通过；Agent 运行强制要求开启系统「无障碍服务」（否则界面提示 Please turn on the accessibility service），开启后只读工具 next_alarm 调用与结果回传已实测通过。请只在可信场景下开启无障碍权限。
>
> 核实依据：官方 APK（包名 com.phoneuse，versionName 0.0.10）AndroidManifest 与 network_security_config（允许 127.0.0.1 / localhost / 10.0.2.2 明文 HTTP）；实测设置路径 Settings → Other → OpenAI-compatible API

## AiCode（编程 / 终端 Agent）
<a id="aicode"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.aicode` · LOCAL_APP
- **适用版本**：v1.14.1（官方 Release APK 已实测）及 main 分支
- **导入方式**：**引导配置（手动填写）**（引导配置：设置 → AI 供应商 → + → 自定义供应商，填名称/密钥/Base URL 后在「模型」页「拉取模型 → 全部添加」保存并选用）
- **协议说明**：上游格式选 OpenAI（默认）：Base URL 填 http://127.0.0.1:3425/v1（joinUrl 自动去重 /v1 并拼 chat/completions）；保持「Response API」关闭即为 Chat Completions
- **来源 / 官方渠道**：https://github.com/jieapi/AiCode
- **实测状态**：已实测通过流式；工具回传链路通（沙箱错误结果闭环）
- **实测结果与限制**：自定义供应商拉取模型、全部添加通过（同名自动加 (2) 不覆盖）；流式对话通过。工具调用触发了 readFile 并将客户端真实错误（缺 path / 文件不存在 FILE_NOT_FOUND）回传给模型闭环；因测试路径不在其允许 workspace 内，未验证真实文件内容读取成功。编辑页返回会自动保存草稿，多余条目可左滑删除。

**操作步骤**：

1. 打开 AiCode（首次出现「欢迎使用 AiCode」点「同意并继续」，新手引导可点「跳过」，通知权限弹窗可允许或拒绝）→ 点左上角菜单图标（或侧边栏手势）
2. 点侧边栏底部「设置」→ 在「AI 配置」分组点「AI 供应商」→ 点右上角「+（添加供应商）」
3. 在预设列表最上方点「自定义供应商」（openai）
4. 「名称」填「Magpie」；「API Key」填「<你的网关密钥或magpie>」；「Base URL」填「http://127.0.0.1:3425/v1」；「上游格式」保持「OpenAI」，「完整 URL」与「Response API (新版)」保持关闭
5. 点底部「模型」标签 → 点右上角「拉取模型」→ 在弹窗右上角点「全部添加」→ 在二次确认弹窗「添加全部模型」中再点「全部添加」（也可用列表右侧单个 + 只加需要的模型）
6. 连按左上角「返回」两次回到 AI 供应商列表（确认「Magpie」显示已启用），再返回聊天主页 → 点底部「模型图标」或顶部模型名 → 选中「<首选模型ID>」发送测试消息

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：无公开 provider 文件/深链导入（ACTION_SEND 非供应商导入），走引导配置。实测 v1.14.1：同名添加时自动命名为「名称 (2)」（不覆盖已有同名供应商）；「拉取模型」能识别网关 /v1/models 中的 Tools 能力标签；流式对话通过；工具调用（readFile）与工具结果回传链路已通过。注意：编辑页返回会自动保存当前内容（源码 saveAndNavigateBack），所以中途退出也会留下草稿供应商，可在列表左滑删除不需要的条目。
>
> 核实依据：官方 Release v1.14.1 APK（com.aicode）实测；network_security_config.xml 明确 cleartextTrafficPermitted=true；ProviderEditorScreen.kt（预设「自定义供应商」、OpenAI/Anthropic/Gemini 上游格式、useFullUrl/useResponseApi 开关、「拉取模型」与二次确认「全部添加」）、AIProvider.kt joinUrl

## Zafiro（BYOK Phone-Use / Shell Agent）
<a id="zafiro"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.niki914.zafiro` · LOCAL_APP
- **适用版本**：v23-2.2.1（包内 versionName 2.2.1，官方 GitHub Release APK 已实测）
- **导入方式**：**引导配置（手动填写）**（引导配置：首次引导选 OpenAI → 填 API Key、模型代号、开启「自定义接口」填完整端点（在设置中也可随时修改））
- **协议说明**：OpenAI Responses 模式接口地址填 http://127.0.0.1:3425/v1/responses（不带 /v1 重复），协议选 openai-responses；或协议选 openai-chat-completions、接口地址填 http://127.0.0.1:3425/v1/chat/completions
- **来源 / 官方渠道**：https://github.com/niki914/zafiro
- **实测状态**：已实测通过（流式+工具闭环）
- **实测结果与限制**：必须填完整端点 /v1/responses（协议选 openai-responses），只填 /v1 会失败。实测流式回复与 codemode 工具真实计算 391 并回传（#!tool-result #!status: success 391）完整闭环。内置 Shell/Python/操控能力强，按需授权。

**操作步骤**：

1. 首次打开 Zafiro 在引导「外观与语言」页直接点「下一步」，到「选择提供商」页点「OpenAI」；若已完成引导：点右上角「More Button（⋮）」→「设置」→「模型配置」→ 右上角「+」新建或点现有 OpenAI 右侧「编辑」
2. 点「API Key」展开输入框，粘贴网关密钥「<你的网关密钥或magpie>」，点页面顶部空白标题栏区域收起该输入行
3. 点「模型代号」输入「<首选模型ID>」，点顶部空白处收起（模型代号内若含 / 不会被修改，可正常保存）
4. 确认「自定义接口」开关为开启状态（副标题显示「将使用自定义端点」），点「接口地址」输入完整地址：「http://127.0.0.1:3425/v1/responses」，点顶部空白处收起
5. 确认「协议」显示为 openai-responses（若用 Chat Completions 则改为 openai-chat-completions 且接口地址填 http://127.0.0.1:3425/v1/chat/completions），点底部「下一步 / 保存配置」
6. 进入聊天页底部输入消息发送测试流式回复；工具调用默认可用 codemode，其它 Shell/屏幕工具可在「设置 → 工具」里按需开启

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：无公开配置导入深链（备份 .zafiro 为整库恢复且默认剥离密钥，不适合单供应商导入），走引导配置。实测 v23-2.2.1：接口地址需要填**完整端点路径**（如 http://127.0.0.1:3425/v1/responses），只填到 /v1 会请求失败；实测流式对话通过，codemode 工具（沙箱内执行 JS 计算 17*23=391）调用与结果回传已完整闭环通过。内置 Shell / Python / 手机操控能力较强，请按需授权工具权限。
>
> 核实依据：官方 Release v23-2.2.1 zafiro-release.apk（applicationId=com.niki914.zafiro）；AndroidManifest usesCleartextTraffic=true；agent-runtime LlmProtocol.kt（OpenAiChatCompletions=openai-chat-completions，OpenAiResponses=openai-responses）与 OkiaSessionAssembler.kt（endpoint 为完整端点 URL，如 /v1/responses、/v1/chat/completions）

## AndCode（内置 OpenCode 编程 Agent）
<a id="andcode"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`com.yugahashimoto.andcode` · LOCAL_APP
- **适用版本**：v1.2.95（官方 Release APK 已安装实测）及 main 分支
- **导入方式**：**引导配置（手动填写）**（引导配置：完成运行环境初始化后，设置 → Providers → 添加自定义提供方（Custom Provider）填 Base URL 并拉取模型）
- **协议说明**：OpenAI 兼容（@ai-sdk/openai-compatible）：Base URL 填 http://127.0.0.1:3425/v1，模型 ID 不带 magpie/ 前缀（provider 名前缀由运行时拼接）
- **来源 / 官方渠道**：https://github.com/yuga-hashimoto/and-code
- **实测状态**：阻塞：内置运行时安装 DNS 失败
- **实测结果与限制**：源码 LocalRuntimeInstaller.kt:878 硬编码 nameserver 1.1.1.1 / 8.8.8.8；实测环境 UDP 53 到这两个公共 DNS 不通，导致内置 Alpine rootfs 执行 apk add 解析失败，初始化卡在「未安装」无法进入对话。改用手机局域网可用 DNS 自建网络或连接远端 OpenCode Server 可绕过。

**操作步骤**：

1. 打开 AndCode → 处理首次弹窗（允许通知可选、GitHub Star 弹窗可点「稍后」）
2. 若内置本地运行时已完成安装：进入应用后点底部「Settings（设置）」→「Providers（提供商）」；若停在初始化向导，可在首页选「连接到电脑或 Mac」接入已启动的远程 OpenCode Server 后再进入 Settings → Providers
3. 在 Providers 页点「Add custom provider」（添加自定义提供方 / +）
4. 填写：Provider ID = magpie（小写字母或连字符，用于配置键名）；Name = Magpie；Base URL = http://127.0.0.1:3425/v1；API Key = <你的网关密钥或magpie>
5. 点「Fetch models」从网关 GET http://127.0.0.1:3425/v1/models 拉取模型（或在「Model IDs」手动输入 <模型ID列表>，多个用英文逗号分隔），然后点右下角「Continue（继续）」
6. 按提示确认 API Key 并保存/重启本地 OpenCode 运行时 → 回到对话页在模型选择器中选择 magpie/<首选模型ID> 测试对话

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：走引导配置（无公开导入深链）。注意它有两种运行目标：本地模式（内置 Alpine PRoot + OpenCode 二进制，首次需下载 Linux rootfs 和 ~80MB OpenCode，源码 LocalRuntimeInstaller 硬编码 nameserver 1.1.1.1 / 8.8.8.8，实测在部分网络下 UDP 53 不通导致 Alpine apk 仓库 DNS 解析失败、运行环境安装停在「未安装」）与远程 OpenCode Server 模式。远程/已就绪环境下其「Custom Provider」对话框明确允许 http://127.0.0.1 回环地址并支持拉取 /models，请确保网关运行在同一网络命名空间（远程连电脑时不能用手机的 127.0.0.1）。当前状态：源码已核实、APK 已安装，端到端对话未实测通过（受本地运行时安装网络阻塞）。
>
> 核实依据：app/build.gradle.kts（applicationId=com.yugahashimoto.andcode）；CustomProviderDialog.kt（Provider ID / Name / Base URL / API Key / Fetch models / Model IDs）、CustomProviderStore.kt toProviderConfig（npm=@ai-sdk/openai-compatible，options.baseURL，models{}）与 SettingsViewModel.fetchCustomProviderModels（GET <baseURL>/models）

## DeepSeek Harness Local（DSH Mobile）
<a id="dsh-mobile"></a>

- **分类 / 能力**：原生 Agent · AGENT_TOOLS
- **包名 / 运行位置**：`app.dsh.mobile` · LOCAL_APP
- **适用版本**：v1.5.0（官方 GitHub Release APK 已安装实测）及 main 分支
- **导入方式**：**引导配置（手动填写）**（引导配置：左侧边栏底部「… 更多 / 账号菜单」→ 设置 → 模型 → 添加模型提供商 → 自定义模型 API）
- **协议说明**：自定义模型 API 填「API 地址 = http://127.0.0.1:3425/v1」、协议选「OpenAI Chat Completions」（openai-completions，内置 llm-pi-ai 自动拼接 /chat/completions）；回环地址允许 HTTP 携带密钥
- **来源 / 官方渠道**：https://github.com/Soodok/Deepseek-Harness-Local-Android
- **实测状态**：已实测通过（流式+工具闭环，x86_64 包）
- **实测结果与限制**：在 MuMu（x86_64 宿主）上官方 arm64-v8a 包提示「内置运行环境与 CPU 架构不匹配」，换官方 x86_64 APK 后引擎正常启动，自定义提供商发现 2 个模型、流式与 bash 工具执行回传全部通过。注意：左上角齿轮进的是安卓壳外观页，模型设置入口在左下「… 更多 → 设置 → 模型」。真机 ARM64 请装 arm64-v8a 包。

**操作步骤**：

1. 安装与你手机 CPU 匹配的官方包（ARM64 真机选 arm64-v8a；x86_64 模拟器必须选 x86_64 包）→ 首次启动等引擎显示「引擎已就绪」，完成欢迎引导并建一个本机工作区（如默认 dsh-home）
2. 确保 Magpie 纯净版网关在本机运行，并在上方选择一把有效的专用网关密钥（不要用回环占位 magpie）
3. 在 DSH 主界面点左上角侧边栏按钮，点左下角「… 更多 / 账号菜单」→ 弹出菜单选「设置」→ 顶部切到「模型」Tab
4. 点页面下方「添加模型提供商」→ 切到「自定义模型 API」Tab（不要选第三方模型提供商预设 Tab）
5. 填写：Provider ID = magpie（小写字母开头，仅用 a-z/0-9/-）；显示名称 = Magpie；API 地址 = http://127.0.0.1:3425/v1；API 协议 = OpenAI Chat Completions；API 密钥 = <你的网关密钥或magpie>
6. 点「获取可用模型」，在弹窗勾选 <模型ID列表> 后点「更新列表」，确认模型已出现在模型目录列表中（也可点「添加模型」手输模型 ID），滑到底部点「创建提供商」
7. 关闭设置回到会话，点输入框旁模型选择器选「Magpie」下的「<首选模型ID>」，发送消息测试对话与工具调用

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：注意：左上角齿轮「设置」打开的是安卓壳外观/权限设置页（没有模型入口）；模型配置在左侧边栏底部「… 更多（账号菜单）→ 设置 → 模型」内。「第三方模型提供商」目录页只走内置预设；选右侧「自定义模型 API」Tab 才支持自定义 API 地址与协议（回环 HTTP 带密钥实测可用）。【架构注意】在 MuMu（x86_64 宿主）安装官方 arm64-v8a 包时内置引擎自检报「安装包内置的运行环境与设备 CPU 架构不匹配」无法启动；改用官方 x86_64 包 v1.5.0 后引擎原生启动，实测添加 magpie 提供商、自动发现 2 个模型、流式回复与 bash 工具执行回传全部通过（模型回复内容由本机临时合成测试上游生成，非商业模型）。真机 ARM64 请安装 arm64-v8a 包。
>
> 核实依据：官方 Release v1.5.0（arm64-v8a 与 x86_64 两种 APK）；内置引擎 Web 设置源码字符串「连接中转站、自部署服务或其他兼容 OpenAI / Anthropic 协议的接口，需填写 API 地址、协议和模型」；@deepseek-ai/dsh-tool-bash schema（command/description 必填）；AndroidManifest network_security_config 放行 127.0.0.1/localhost cleartext。MuMu 模拟器（x86_64）实测官方 x86_64 包 v1.5.0：自定义模型 API（OpenAI Chat Completions）模型发现、流式回复与 bash 工具执行结果回传全部通过

## RikkaHub（支持工具调用与 MCP）
<a id="rikkahub"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_TOOLS
- **包名 / 运行位置**：`me.rerere.rikkahub` · LOCAL_APP
- **适用版本**：RikkaHub 3.x（核实源码 master 与官方 v3.4.1 Release）
- **导入方式**：**文件导入（保存后导入）**（生成专用迁移 zip：在 RikkaHub「设置 → 数据备份 → 本地 → 从 Cherry Studio 导入」选择该 zip，即可一次性导入供应商与所选模型）
- **协议说明**：OpenAI 兼容：baseUrl = http://<host>:<port>/v1，chatCompletionsPath 默认 /chat/completions
- **来源 / 官方渠道**：https://github.com/rikkahub/rikkahub
- **实测状态**：已实测通过（流式+工具闭环）
- **实测结果与限制**：官方 Cherry Studio 迁移导入实测通过：只追加 provider，不覆盖现有配置、不改全局默认模型。eval_javascript 工具执行 391 回传闭环。注意未知模型 ID 需在「编辑模型 → 能力」手动勾选工具；GitHub 版含 Phone Use，Play 版受商店限制不含无障碍。

**操作步骤**：

1. 点上方「保存后导入」（实测 zip 会保存到系统「下载 / Download」目录，文件名 rikkahub-magpie-import-*.zip）
2. 打开 RikkaHub → 左上角「对话列表」→ 抽屉底部齿轮图标进入「设置」
3. 向下滑到「数据设置」→ 点「数据备份」→ 保持默认「本地」标签 → 在「从其他APP导入」卡片中点「从Cherry Studio导入」（3.4.1 已直接展开，无需再找折叠按钮）
4. 在系统文件选择器（SAF）中选中刚保存的 rikkahub-magpie-import-*.zip 文件
5. 导入成功后 RikkaHub 会弹出「重启应用：应用需要重启以使设置生效」对话框 → 点击右侧蓝色「重启应用」按钮
6. 重启后进入「设置 → 提供商」确认「Magpie」已在列表顶部且「启用」；回聊天页手动点模型图标选择「<首选模型ID>」发送测试消息（导入过程不会更改全局默认模型）

**本适配生成的文件格式**：`*.zip`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：这是 RikkaHub 官方支持的「Cherry Studio 供应商迁移导入」，只提取其中的 providers（供应商+密钥+模型列表）追加到现有列表前，不会覆盖你原有的聊天记录、其他供应商或全局默认模型（已在官方 3.4.1 实测验证）。仅支持单次导入 1 个 Magpie 供应商（里面可含多个已选模型）。注意：RikkaHub 对未知模型 ID 会按 models.dev 匹配结果推断「工具调用」能力，若你的模型未被识别，请在「编辑模型 → 能力」里手动勾选「工具」。RikkaHub 3.x 的 GitHub 版支持 MCP/工具调用、内置终端沙箱与 Phone Use；Play 版受商店政策限制不含无障碍 Phone Use。明文 HTTP 已默认允许。
>
> 核实依据：官方源码 CherryStudioProviderImporter.kt + BackupVM.restoreFromCherryStudio() + ImportExportTab.kt（「从 Cherry Studio 导入」入口，导入后 providers = importProviders + existingProviders，不覆盖已有项）；ProviderSetting.OpenAI（baseUrl 以 /v1 结尾）

## Cherry Studio 移动版
<a id="cherry-studio-mobile"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_TOOLS
- **包名 / 运行位置**：`com.cherryai.cherrystudio_app` · LOCAL_APP
- **适用版本**：v0.7.3（核实官方 v0.7.3 APK 与 main 源码）
- **导入方式**：**引导配置（手动填写）**（引导配置：在移动版「添加服务商」中填名称、API Key、Base URL（桌面版 cherrystudio://providers 深链在移动版未实现））
- **协议说明**：OpenAI Chat Completions：Base URL 填 http://<host>:<port>/v1（含 /v1 时不会重复补）；Anthropic 端点自动补 /v1/messages
- **来源 / 官方渠道**：https://github.com/CherryHQ/cherry-studio-app
- **实测状态**：已实测通过流式；桌面深链导入不支持（已标引导）
- **实测结果与限制**：桌面版 cherrystudio://providers 深链在移动版 v0.7.3 未实现（实测不导入），但 Expo Router 路径 cherrystudio:///settings/provider/new 可直达新建服务商页。手动添加后流式通过。普通聊天页发 TOOL_CALL_TEST 无工具挂载（客户端行为），故工具列如实记「未挂载」，不宣称工具回传通过。

**操作步骤**：

1. 点上方「打开目标应用」：适配中心会自动发送已实测直达的深链 cherrystudio:
                
2. ,
                
3. ,
                
4. ,
                
5. ,
                
6. 回到服务商列表确认「Magpie」已启用；返回聊天页点顶部助手名 →「模型」下拉 → 搜索并选中刚导入的模型，发送消息即可收到流式回复

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：重要：桌面版 Cherry Studio 的 cherrystudio://providers/api-keys 配置导入深链在 Android 移动版 v0.7.3 中未实现，因此本适配标为「引导配置」，不虚报一键导入配置。好消息是：官方 v0.7.3 实测「打开目标应用」按钮发送 Expo Router 链接 cherrystudio:///settings/provider/new 能直达「新建服务商」页！官方 v0.7.3 的新建服务商页按协议分块填写 Base URL（OpenAI Chat / Anthropic / OpenAI Responses / Gemini 各自独立填地址），且已核实 usesCleartextTraffic=true。工具调用说明：普通对话页不会默认挂载工具 schema；需要工具/MCP 时在智能体编辑页添加 MCP 或启用技能，并选用支持工具调用的模型。
>
> 核实依据：官方 v0.7.3 APK aapt2 dump AndroidManifest.xml（仅 scheme=cherrystudio 用于 auth 回调，无 providers/api-keys 深链）；src/app/(drawer)/settings/provider/new.tsx、url.ts formatApiHost（hasApiVersion 时不再重复拼 /v1）

## Chatbox（Chatbox AI 移动版）
<a id="chatbox-mobile"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_TOOLS
- **包名 / 运行位置**：`xyz.chatboxapp.chatbox` · LOCAL_APP
- **适用版本**：Android 官方 v1.25.2（已下载官网直链 APK 在模拟器实测）
- **导入方式**：**引导配置（手动填写）**（引导配置：设置 → 模型供應商 → 新增 → 新增自訂供應商（相容 OpenAI API）；内置 WebView 调用需允许网页来源 http://localhost（可点上方按钮一键加入网关白名单））
- **协议说明**：自定义 OpenAI 兼容：API 主機填 http://<host>:<port>/v1，API 路徑留空（自动拼 /chat/completions）
- **来源 / 官方渠道**：https://chatboxai.app/zh/download
- **实测状态**：已实测通过流式；工具回传链路通（参数校验错误回传）
- **实测结果与限制**：Chatbox 是内嵌 WebView，Origin=http://localhost 默认被网关 CORS 拦截；详情页提供「一键允许 http://localhost」按钮。加入白名单后网页来源强制要求有效 sk-magpie-key-…（magpie 占位返回 401），无 Origin 的本机回环请求仍免鉴权。官方 chatbox://provider/import?config= 深链实测被路由吞参数不弹框（已标引导）。手动添加后流式通过；工具 save_memory 因空参数被客户端拦截并回传校验错误闭环。

**操作步骤**：

1. 【必做前置 1：允许 WebView 来源】点本页上方「允许本机网页来源 http:
                
2. ,
                
3. ,
                
4. ,
                
5. ,
                
6. ,
                
7. ,
                

**本适配生成的辅助格式**：官方 `CustomProviderConfig` JSON（含 `isCustom:true` / `apiHost` / `apiPath` / `models[].capabilities`），详情页提供「复制 Chatbox 导入 JSON」与「一键允许 `http://localhost` 调用网关」按钮。因官方 v1.25.2 移动版导入弹窗深链丢参数，默认按引导手动添加。

> **限制与核实依据补充**：实测要点（官方 v1.25.2）：① 它是内嵌 WebView（Origin: http://localhost）发请求，Magpie 内核默认拦截未列入白名单的网页 Origin，需先在本页点「允许本机网页来源 http://localhost 调用网关」（调用内核官方接口，无需重启）或去网页控制台「设置 → 网络与共享」手动添加 http://localhost；② 加入白名单后网页来源强制要求携带有效网关密钥（sk-magpie-key-…），仅填占位 magpie 会返回 401，请先「新建专用密钥」或选用已有专用密钥；③ 官方包内含 chatbox://provider/import?config= 深链处理代码，但实测在 v1.25.2 中发送深链未弹出导入确认框（路由参数被 navigateToSettings 吞掉），故本适配如实标为「引导配置」，同时提供「复制 Chatbox 官方导入 JSON」作为备份资料。实测：手动添加后流式对话通过、工具调用回传链路通过（客户端拦截非法空参数写入，无副作用）。明文 HTTP 已允许。
>
> 核实依据：官网 install_chatbox/android_apk 302 下载官方 v1.25.2 APK（versionName=1.25.2）；AndroidManifest 含 chatbox scheme 与 usesCleartextTraffic=true、capacitor.config.json androidScheme=http；内嵌 bundle handleDeepLink / CustomProviderConfigSchema / AddProviderModal（新增自訂供應商 → 相容 OpenAI API，含独立 API 主機与 API 路徑）

## Kelivo（多模型客户端 + 工具调用）
<a id="kelivo"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_TOOLS
- **包名 / 运行位置**：`com.psyche.kelivo` · LOCAL_APP
- **适用版本**：v1.3.10+（核实官方 v1.3.10 Release 与 master 源码）
- **导入方式**：**引导配置（手动填写）**（官方「导入供应商」支持粘贴分享字符串一键导入：复制下方生成的 Kelivo 分享串，在 Kelivo「供应商」右上角导入图标里粘贴并点「导入」即可自动添加 OpenAI 服务商）
- **协议说明**：OpenAI 类型 baseUrl 填 http://<host>:<port>/v1，请求拼 /chat/completions；Claude 类型 baseUrl 填不带 /v1 的 origin，拼 /messages
- **来源 / 官方渠道**：https://github.com/Chevey339/kelivo
- **实测状态**：已实测通过流式；工具回传链路通（沙箱错误结果闭环）
- **实测结果与限制**：ai-provider:v1: 分享串在「导入供应商」弹窗导入实测通过，自动去重命名（重名加 (2)）、不改默认模型；流式对话通过。工具触发 read_file，因 Kelivo 沙箱限制只能访问 workspace 目录，/etc/hosts 返回 path_outside_skills 错误并完整回传给模型闭环（链路验证通过，非文件读取成功）。

**操作步骤**：

1. 点击下方「复制 Kelivo 官方导入分享串」按钮，复制生成的 `ai-provider:v1:…` 字符串（默认不含真实密钥，写入占位 magpie）
2. 打开 Kelivo → 左上角菜单 → 底部「设置」→「供应商」（供应商列表页）
3. 点右上角的「云下载/导入」图标（不是旁边的「+」号）→ 打开「导入供应商」弹窗
4. 在文本框内长按粘贴刚才复制的 `ai-provider:v1:…` 字符串 → 点击右下角「导入」按钮
5. 看到成功提示后，在服务商列表顶部找到新添加的「Magpie」（若同名会自动带 - 1 / (2) 后缀，不会覆盖你原有的服务商）
6. 点进该服务商 → 模型列表 → 点「拉取模型」从网关获取模型（导入器默认 models 为空），勾选模型「<首选模型ID>」后回聊天页选用测试

**本适配生成的导入格式**：`ai-provider:v1:` 官方分享串。详情页点「复制 Kelivo 导入分享串」，粘贴到 Kelivo 的「导入供应商」弹窗点「导入」。

> **限制与核实依据补充**：导入方式为「引导配置（粘贴官方分享串，在目标内确认导入）」，不标为自动文件导入：Kelivo 无文件/深链接收声明，需你复制分享串后手动粘贴进它的「导入供应商」弹窗点「导入」。官方导入器自动去重命名（重名加 (2)）、置于列表首位、不改动默认模型；导入后需在「模型」页拉取一次模型列表（models 默认为空）。官方 v1.3.10 APK 已核实允许明文 HTTP。
>
> 核实依据：build.gradle.kts applicationId="com.psyche.kelivo"；lib/core/utils/provider_url.dart；经官方 v1.3.10 真机与源码双重核实：供应商列表右上角「云下载导入」按钮打开的是 import_provider_sheet.dart「导入供应商」（支持粘贴 `ai-provider:v1:<Base64(JSON)>` 分享串或 ChatBox JSON），_decodeSingle 解析 type/openai/name/apiKey/baseUrl

## ChatterUI
<a id="chatterui"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_CHAT
- **包名 / 运行位置**：`com.Vali98.ChatterUI` · LOCAL_APP
- **适用版本**：ChatterUI v0.10.1（已在官方 v0.10.1 APK 实测）；兼容 v0.10.x / v0.11.x 远程连接格式
- **导入方式**：**引导配置（手动填写）**（引导配置：选择「Chat Completions」远程模板，粘贴完整对话地址、模型列表地址、Key 和模型 ID）
- **协议说明**：Chat Completions 模板要求完整端点路径：endpoint=http://127.0.0.1:3425/v1/chat/completions，modelEndpoint=http://127.0.0.1:3425/v1/models
- **来源 / 官方渠道**：https://github.com/Vali-98/ChatterUI
- **实测状态**：已实测通过流式
- **实测结果与限制**：必须选「Chat Completions」模板（内置「OpenAI」模板锁死官方 URL），填完整 http://127.0.0.1:3425/v1/chat/completions 与模型 URL 后模型下拉可选，流式对话实测通过。定位为角色扮演/聊天客户端，不作工具调用 Agent 承诺。切勿恢复完整备份 zip（会覆盖聊天记录与数据库）。

**操作步骤**：

1. 打开 ChatterUI → 点左上角图标打开侧边栏 → 点「本地/远程」切换按钮切到「远程」→ 点侧边栏出现的「API」菜单项进入「连接」页
2. 点底部「添加连接」→ 在列表最下方点选「Chat Completions」模板（Generic Chat Completions format，不要选最上面的 OpenAI 模板，它锁死官方地址）→ 点底部紫色「创造」按钮
3. 在「编辑连接」弹窗中：「友好名称」填「Magpie」；「完成 URL」（注意提示：使用完整 URL 路径）填「http://127.0.0.1:3425/v1/chat/completions」
4. 「API 密钥」填「<你的网关密钥或magpie>」；「模型 URL」填「http://127.0.0.1:3425/v1/models」（右侧按钮变「已连接」说明模型列表地址已打通）
5. 点「模型」下拉框「选择项目」，在下拉里点选网关返回的模型「<首选模型ID>」，然后点右下角「保存」
6. 回到「连接」列表页，点击该「Magpie」卡片最左侧的开关圆圈将其启用（卡片右侧图标是编辑，不是开关）→ 点左上角返回
7. 进入任意会话（如 AI Bot）→ 底部出现「信息...」输入框即代表远程连接已就绪，发送消息测试流式回复（ChatterUI 是对话客户端，自身不执行模型工具调用）

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：ChatterUI 主要定位角色扮演/对话客户端（含 llama.cpp 本地模型和远程 API），无公开单 API 配置导入深链；注意：内置「OpenAI」预设锁死了接口地址（editableCompletionPath=false），必须选「Chat Completions」模板才能改地址。不要恢复完整备份 zip（那会整体覆盖你的聊天记录与数据库），请用下方逐项复制手动添加。官方 v0.10.1 APK 已允许明文 HTTP。
>
> 核实依据：app.config.js package="com.Vali98.ChatterUI"；DefaultAPI.ts「Chat Completions」模板（endpoint 为完整 /v1/chat/completions 路径，modelEndpoint 为 /v1/models）；connectionStore.ts（用户 API 配置存于 MMKV，无公开单配置导入 deeplink，备份 zip 含 SQLite 不宜部分合并）

## GPTMobile（gpt_mobile）
<a id="gptmobile"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_TOOLS
- **包名 / 运行位置**：`dev.chungjungsoo.gptmobile` · LOCAL_APP
- **适用版本**：v0.10.0（官方 GitHub Release APK 已实测）及含 Custom 平台的新版
- **导入方式**：**引导配置（手动填写）**（引导配置：添加「自定义提供商」，填名称、API 网址（带尾斜杠）、网关密钥和模型 ID（首次发送需补填上下文窗口））
- **协议说明**：自定义 OpenAI 兼容（界面叫「自定义提供商」）：API 网址填 http://<host>:<port>/v1/（末尾带 /）
- **来源 / 官方渠道**：https://github.com/Taewan-P/gpt_mobile
- **实测状态**：已实测通过（流式+工具闭环）
- **实测结果与限制**：自定义提供商 API 网址以 / 结尾、手输模型 ID，首次发送弹上下文窗口填 32768 后流式对话通过；内置只读工具 current_date 调用并回传真实日期时间（2026-12-28 18:19 Asia/Shanghai）闭环。注意勿装应用商店同名仿冒包。

**操作步骤**：

1. 打开 GPTMobile（首次进入点「开始使用」，在「你的提供商」页点「添加提供商」；已初始化则进设置 → 平台/提供商 → 添加提供商）
2. 在「选择提供商类型」列表滑到底部点「自定义提供商（连接到任意兼容 OpenAI 格式的 API 端点）」
3. 第 1 步「基本设置」：提供商名称填「Magpie」，API 网址填「http://127.0.0.1:3425/v1/」（末尾必须有一个 /），点「继续」
4. 第 2 步「API 密钥」：填入网关密钥「<你的网关密钥或magpie>」，点「继续」
5. 第 3 步「模型」：严格按模型 ID 填「<首选模型ID>」，点「完成」→ 回到「你的提供商」页点「继续」→ 点「Start chatting」
6. 点「Start a chat」进入会话，在输入框输入消息并点右下角纸飞机发送；首次会弹出「Context window (tokens)」输入框，填入 32768 点「保存」即可自动发出并收到流式回复

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：实测 v0.10.0：① API 网址要求以 / 结尾；② 模型 ID 需手动输入（无自动拉取按钮），首次点发送会弹「Conversation context / 请输入上下文容量」，填 32768 保存后即自动发送；③ 发消息时会申请通知权限（可拒绝，不影响对话）；④ 内置 current_date 只读工具，实测模型调用与结果回传完整闭环通过。官方 v0.10.0 允许明文 HTTP。注意开源包名是 dev.chungjungsoo.gptmobile，勿装应用商店同名仿冒 App。
>
> 核实依据：官方 Release v0.10.0 GPTMobile-v0.10.0.apk（applicationId=dev.chungjungsoo.gptmobile）实测引导流程与聊天；源码 ModelConstants.kt / OpenAIAPIImpl.kt（apiUrl 末尾需带 / 时自动拼 chat/completions）；内置 current_date 只读工具

## PocketPal AI（支持远程 OpenAI 模型）
<a id="pocketpal-ai"></a>

- **分类 / 能力**：聊天客户端 · LOCAL_AND_REMOTE
- **包名 / 运行位置**：`com.pocketpalai` · LOCAL_APP
- **适用版本**：v1.25.1（核实官方 v1.25.1 Release 与 main 源码）
- **导入方式**：**引导配置（手动填写）**（引导配置：在「添加远端模型」（Add Remote Model）里添加 Magpie 为远端服务器并勾选模型）
- **协议说明**：服务器 URL 填 http://<host>:<port>（不带 /v1 或带 /v1 均可，normalizeUrl 会剥离 /v1 再统一拼 /v1/chat/completions）
- **来源 / 官方渠道**：https://github.com/a-ghorbani/pocketpal-ai
- **实测状态**：阻塞：模拟器 Houdini 环境下 RN 界面白屏
- **实测结果与限制**：官方 v1.25.1 APK 已核实允许明文 HTTP，但在 MuMu（x86_64 + Houdini）启动后 JS 进程运行、React Native 界面持续白屏，未能完成界面内配置与对话验收。真机 ARM64 未实测，App 内提供源码核实的「远端模型」手动步骤。

**操作步骤**：

1. 打开 PocketPal AI → 在模型列表页（Model List / 模型）点「添加远端模型」（Add Remote Model）
2. 如果界面支持搜索远端地址，在 URL 输入框填「http://127.0.0.1:3425」（不带 /v1；若已填 /v1 程序也会自动处理）
3. 服务器名称（Server Name）填「Magpie」
4. API Key（可选/鉴权密钥）填「<你的网关密钥或magpie>」
5. 点「测试连接 / Probe」确认能拉到模型列表 → 在可用模型列表中勾选模型「<首选模型ID>」
6. 点「添加 / Add」保存，回到模型列表选中刚添加的远程模型开始对话（服务器类型如可选手动指定，选 OpenAI 或 unknown）

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：PocketPal 以端侧本地 GGUF 模型为主，但 v1.25 已支持添加远程 OpenAI 兼容服务器（界面叫「添加远端模型」）。PocketPal 的 Agent 工具调用依赖其内置 PACT Talents 功能，普通对话模式以聊天为主；支持流式工具块解析。已核实官方 v1.25.1 APK 的 networkSecurityConfig 明确设置 cleartextTrafficPermitted=true，允许 HTTP 连接本机网关。【实测记录】已在 MuMu 模拟器（Android 15 x86_64 + Houdini ARM 翻译层）安装官方 v1.25.1 实测：启动后 JS 进程在运行但 React Native 界面持续白屏，未能完成界面内配置（模拟器 ARM 翻译层兼容性问题，非明文策略拦截；真实 ARM 手机未实测，提供源码核实后的手动路径）。
>
> 核实依据：android/app/build.gradle applicationId="com.pocketpalai"；src/store/ServerStore.ts（ServerConfig{name,url} + Keychain API Key）；src/api/http.ts normalizeUrl（剥离末尾 / 和 /v1）+ openai.ts（拼 /v1/models 与 /v1/chat/completions）

## NextChat / LobeChat 等网页客户端（PWA/浏览器）
<a id="nextchat-pwa-note"></a>

- **分类 / 能力**：聊天客户端 · CLIENT_CHAT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_APP
- **适用版本**：网页版 / PWA（无统一官方独立 Android APK 适配协议）
- **导入方式**：**引导配置（手动填写）**（若你使用网页/PWA 版客户端，用「通用 OpenAI 兼容配置卡」手动填入接口地址、密钥与模型名即可）
- **协议说明**：标准 OpenAI 兼容接口地址 http://127.0.0.1:3425/v1
- **来源 / 官方渠道**：https://github.com/ChatGPTNextWeb/NextChat
- **实测状态**：未实测（浏览器混合内容与 CORS 限制说明）
- **实测结果与限制**：无统一官方 Android APK，未指定具体 PWA 实例实测。HTTPS 网页直接 fetch http://127.0.0.1 可能遇浏览器 Mixed Content 拦截，且 Origin 需加入网关 CORS 白名单并携带专用密钥；建议优先使用原生客户端。

**操作步骤**：

- **服务商类型**：`OpenAI 兼容（OpenAI Compatible）`
- **API Base URL**：`http://127.0.0.1:3425/v1（以 App 内「1. 网关连接地址」实际端口为准）`
- **API Key**：`专用网关密钥（同机免鉴权时可填 magpie）`
- **模型 ID**：`从网关「拉取模型」获取，或在 App 内模型区手动输入`

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：浏览器安全策略注意：网页在 https 下直接 fetch http://127.0.0.1 可能被浏览器 Mixed Content 拦截（Chrome 对回环地址有局部豁免但机型浏览器策略不同）；遇到拦截时优先使用原生客户端，或开启允许不安全本地连接。
>
> 核实依据：NextChat / LobeChat 官方 Android 分发多为网页套壳或 PWA；其 OpenAI 接口与自定义 Base URL 走标准浏览器请求

## Codex CLI（OpenAI 编程 Agent）
<a id="codex-cli"></a>

- **分类 / 能力**：手机终端 · CODING_AGENT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_SANDBOX
- **适用版本**：Codex CLI（支持 model_providers 自定义提供商与 wire_api=responses 的版本；上游 magpie 原生适配同款格式）
- **导入方式**：**文件导入（保存后导入）**（生成独立 profile 文件 ~/.codex/magpie.config.toml（用 codex -p magpie 启动，不改你的默认 config.toml））
- **协议说明**：Responses API：base_url 填 http://<host>:<port>/v1，wire_api = "responses"（Magpie 网关原生提供 /v1/responses）
- **来源 / 官方渠道**：https://github.com/openai/codex
- **实测状态**：已实测通过（手机内 Termux PRoot 流式+工具闭环）
- **实测结果与限制**：手机内 PRoot Debian 12 中运行官方 Rust 二进制 codex-cli 0.180.0，以隔离 CODEX_HOME 执行 codex -p magpie exec 直连 http://127.0.0.1:3425/v1（不经电脑 adb forward）：流式回复与 shell 工具执行 echo MAGPIE_CODEX_TOOL_OK 并回传均通过。补充：另一次电脑端 0.179.0-alpha.5.1 经 adb forward 连接也通过（电脑端发起，单独标注）。未识别模型 ID 有 fallback 元数据警告提示，不影响请求。

**操作步骤**：

1. 确认 Codex CLI 的运行环境：同机 Termux / 共享网络的 Linux 容器里 127.0.0.1 可用；若 Codex 在远端电脑或独立网络命名空间，请先在上方切换到「跨设备/局域网地址」
2. 推荐零侵入方式（默认）：把上方生成的内容保存为 ~/.codex/magpie.config.toml（注意不是 config.toml！上游 magpie 默认就是这种 profile 模式），并执行 chmod 600 ~/.codex/magpie.config.toml 保护其中的密钥
3. 用 codex -p magpie 启动 Codex：只会临时加载这个 profile，完全不会修改你 ~/.codex/config.toml 里的原有默认 model_provider 和 model
4. 备选（需要粘贴现有 config.toml 合并）：在下方粘贴现有 config.toml 并开启「合并时保留原有默认模型」，工具只会向文件追加 [model_providers.magpie] 表而不改顶层默认项；用 codex -c model_provider=magpie -c model="<首选模型ID>" 调用
5. 进入后让它执行一个无副作用的小任务（如解释当前目录文件）测试流式与工具调用

**本适配生成的文件格式**：`*.toml`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：Codex CLI 是 Rust/Node 程序，运行在 Termux、PRoot/Chroot Linux 或手机 Linux 容器中：Termux 与多数共享 loopback 的 PRoot 沙箱可直接用 127.0.0.1；但 Minis 沙箱等独立命名空间若隔离了 loopback，127.0.0.1 会指向沙箱自身！远端电脑/服务器上运行 Codex 时，127.0.0.1 更不可用——必须改用手机的局域网 IP 并开启局域网访问。Magpie 不依赖终端，也不需要你为了 Magpie 安装 Termux。
>
> 核实依据：上游 yetone/magpie internal/agent/codex_profile.go（codexProviderTable：model_provider="magpie"、[model_providers.magpie]、wire_api="responses"、base_url=<gw>/v1）；【手机内实测通过】Codex CLI 0.180.0（npm @openai/codex）在模拟器手机内 Termux 的 PRoot Debian 12 中直接运行 Rust 二进制，以隔离 CODEX_HOME 通过 codex -p magpie exec 加载本适配生成的 magpie.config.toml，直连手机本机 http://127.0.0.1:3425/v1（不经电脑 adb forward）：Responses 流式回复与 shell 工具（echo MAGPIE_CODEX_TOOL_OK）执行及回传均通过。

## Claude Code（Anthropic 编程 Agent）
<a id="claude-code"></a>

- **分类 / 能力**：手机终端 · CODING_AGENT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_SANDBOX
- **适用版本**：Claude Code（支持 ANTHROPIC_BASE_URL 网关接入的版本）
- **导入方式**：**文件导入（保存后导入）**（生成 ~/.claude/settings.json 合并片段（env 字段），粘贴现有 settings.json 深合并并默认保留你的 /model 默认模型）
- **协议说明**：Anthropic Messages 协议：ANTHROPIC_BASE_URL = http://<host>:<port>（不带 /v1，Claude Code 自己拼 /v1/messages）
- **来源 / 官方渠道**：https://docs.anthropic.com/en/docs/claude-code
- **实测状态**：已实测通过（手机内 Termux PRoot 流式+工具闭环）
- **实测结果与限制**：在手机内 PRoot Debian 直连 http://127.0.0.1:3425 实测：流式回复与 Bash 工具执行 echo 回传（num_turns=2，模型收到 MAGPIE_CLAUDE_BASH_OK）均通过。本批适配新增 CLAUDE_CODE_MAX_CONTEXT_TOKENS（按模型上下文窗口写入，实测 contextWindow 由 1,000,000 变为 32768）。注意：① 进 proot 前须 unset LD_PRELOAD（termux-exec 会拼错容器路径）；② root 身份禁用 --dangerously-skip-permissions，用 --allowedTools；③ npm 平台包需在 PRoot Linux（非 bionic os=android）安装。

**操作步骤**：

1. 确认 Claude Code 运行位置的网络可达性：同机 Termux 直连 PRoot Debian（glibc）最稳——实测 Termux bionic 原生 node 跑 npm 包会被 os=android 平台检查或 linker 拦截，推荐 proot-distro 或 debootstrap 建 Debian 12 后装 Node 22；远端电脑须改用局域网 IP
2. 打开 ~/.claude/settings.json（没有就新建），将片段中的 "env" 块合并进去——包含 ANTHROPIC_BASE_URL、ANTHROPIC_AUTH_TOKEN 与 CLAUDE_CODE_MAX_CONTEXT_TOKENS（避免 Claude Code 对非官方模型 ID 默认按 1M 窗口处理）；本页支持粘贴现有 settings.json 深合并
3. 【PRoot 必做】在 Termux 里启动 proot 前执行 unset LD_PRELOAD（否则会报 execve /bin/bash 或 /usr/bin/env No such file or directory，因为 termux-exec 会把 Termux 路径前缀拼进容器路径）
4. 合并后保存 settings.json（完全退出并重启 Claude Code 使其读取新的环境变量），进入工作目录运行 claude，输入 /status 或 /model 确认模型指向（<首选模型ID>）后发消息测试
5. 权限提示：Claude Code 拒绝在 root 身份下使用 --dangerously-skip-permissions（安全限制）；请用普通用户或在非交互测试时用 --allowedTools "Bash(echo:*)" 精确放行，日常使用按提示确认工具权限。切回官方账号只需删掉片段中的 ANTHROPIC_* 与 CLAUDE_CODE_* 环境变量

**本适配生成的文件格式**：`*.json`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：请求发起端是运行 Claude Code 进程的环境：同机 Termux / 共享网络沙箱用 127.0.0.1；远端电脑/服务器必须用手机局域网 IP 并开启局域网共享。Magpie 网关支持 Anthropic /v1/messages 流式与工具调用，工具由 Claude Code 客户端执行。
>
> 核实依据：上游 yetone/magpie internal/agent/claude.go（env.ANTHROPIC_BASE_URL = 不带 /v1 的网关地址，env.ANTHROPIC_AUTH_TOKEN = 密钥，~/.claude/settings.json）；【手机内实测通过】Claude Code 2.1.358 在 MuMu 模拟器（Android 15）手机内 Termux 0.118.3 的 PRoot Debian 12（glibc，Node v22.24.0）中运行，直连手机本机 http://127.0.0.1:3425（不经电脑 adb forward）：流式回复（stream-json 实测 ttft_stream_ms≈93ms）与 Bash 工具执行 echo 并回传结果（num_turns=2，返回 TOOL_RESULT_ECHO）均通过。注意：Termux 的 termux-exec 会注入 LD_PRELOAD 改写 PRoot 内路径，进 proot 前须 unset LD_PRELOAD；root 身份下不可用 --dangerously-skip-permissions，用 --allowedTools 或交互确认即可。

## OpenCode（终端编程 Agent）
<a id="opencode-cli"></a>

- **分类 / 能力**：手机终端 · CODING_AGENT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_SANDBOX
- **适用版本**：OpenCode 1.x / 2.x（上游 magpie 原生适配格式）
- **导入方式**：**文件导入（保存后导入）**（生成标准 opencode.json provider 块（含所选模型列表），支持粘贴现有 opencode.json 深合并（保留原有 MCP、主题等配置））
- **协议说明**：OpenAI Chat Completions：options.baseURL = http://<host>:<port>/v1，provider 名 magpie，模型引用 magpie/<modelId>
- **来源 / 官方渠道**：https://opencode.ai/docs/providers/
- **实测状态**：已实测通过（手机内 Termux PRoot 流式+工具闭环）
- **实测结果与限制**：在手机内 PRoot Debian 12 用 AgentFormats.openCodeJson 结构配置（额外在隔离测试目录设置 permission.bash=allow 免交互确认）执行 opencode run -m magpie/synthetic-e2e/mock-alpha：流式文本与 bash 工具执行（state.status=completed、exit=0）并回传闭环均通过，中文无乱码。Termux 原生 bionic node 下 npm 报 EBADPLATFORM（os=android），须在 PRoot Linux 安装；进 proot 前 unset LD_PRELOAD。

**操作步骤**：

1. 确认 OpenCode 运行环境能访问 http://127.0.0.1:3425/v1（若 OpenCode 在远端电脑，请改用局域网地址）
2. 编辑 ~/.config/opencode/opencode.json：推荐在下方粘贴现有 opencode.json 点「合并预览」，工具只合并 provider.magpie，保留你的 MCP、主题和其他 provider
3. 默认开启「合并时保留原有默认模型」：若你的原文件已有顶层 "model"，合并后保持不变；只有你主动关闭该选项（或原文件没有 model）时才写入 "model": "magpie/<首选模型ID>"
4. 若已有同名 "magpie" provider 块，合并后会用本次选择的模型列表更新 magpie 这一项，其他 provider 原样保留
5. 保存后重启 OpenCode，执行 /models 找到「Magpie」分组下的「<首选模型ID>」手动选用并发送测试消息

**本适配生成的文件格式**：`*.json`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：写入路径：~/.config/opencode/opencode.json（或 $XDG_CONFIG_HOME/opencode/opencode.json）。同机回环与跨设备说明同其他终端 Agent。OpenCode 模型 ID 在引用时需写成 magpie/<模型ID>。
>
> 核实依据：上游 yetone/magpie internal/agent/agents.go magpieProviderJSONOn("opencode")：npm="@ai-sdk/openai-compatible"，options.baseURL=<gw>/v1，options.apiKey；【手机内实测通过】OpenCode 1.19.6（npm opencode-ai）在模拟器手机内 Termux 的 PRoot Debian 12（Node v22.24.0）中运行，用本适配生成的 ~/.config/opencode/opencode.json（provider.magpie、options.baseURL=http://127.0.0.1:3425/v1）执行 opencode run -m magpie/synthetic-e2e/mock-alpha --format json 直连手机回环：流式文本与内置 bash 工具执行 echo 并回传（state.status=completed → 模型收到 TOOL_RESULT_ECHO）均通过。注意 npm 包声明 os=linux/darwin/win32，在 Termux 原生 bionic node 下 npm 报 EBADPLATFORM（os=android），须在 PRoot/Chroot Linux 内安装。

## Gemini CLI（Google 终端 Agent）
<a id="gemini-cli"></a>

- **分类 / 能力**：手机终端 · CODING_AGENT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_SANDBOX
- **适用版本**：Gemini CLI（支持 GOOGLE_GEMINI_BASE_URL 的版本）
- **导入方式**：**文件导入（保存后导入）**（分别生成 ~/.gemini/.env 与 settings.json 片段（严格区分两个文件，不混写））
- **协议说明**：Google Gemini API 协议：GOOGLE_GEMINI_BASE_URL = http://<host>:<port>（网关自动处理 /v1beta/models/...），settings.json selectedType 必须为 gemini-api-key
- **来源 / 官方渠道**：https://github.com/google-gemini/gemini-cli
- **实测状态**：已实测通过（手机内 Termux PRoot 流式+工具闭环）
- **实测结果与限制**：在 PRoot Debian 12 加载生成的 .env 与 settings.json（selectedType=gemini-api-key）直连 http://127.0.0.1:3425：Gemini 原生流式接口与 run_shell_command 工具执行回传均通过（由网关内核负责 Gemini ↔ OpenAI 协议转换）。注意 settings.json 的 selectedType 若残留 oauth-personal 会走 Google OAuth；测试仅在隔离目录对无副作用 echo 用 --yolo，日常使用请走默认确认。进 proot 前 unset LD_PRELOAD。

**操作步骤**：

1. 确认网络可达性（同机沙箱用 127.0.0.1，远端电脑用局域网 IP）
2. 把上方复制的内容分成两部分：以 GOOGLE_GEMINI_BASE_URL= 开头的两行保存/追加到 ~/.gemini/.env（已有同名行请替换而不是追加第二份）
3. 把下方 settings.json 片段合并进 ~/.gemini/settings.json（确保 security.auth.selectedType 是 "gemini-api-key"，model.name 是你选的模型）
4. 执行 chmod 600 ~/.gemini/.env 保护密钥，然后重新启动 gemini
5. 在 Gemini CLI 内执行 /model 确认当前模型为「<首选模型ID>」，发送测试消息

**本适配生成的文件格式**：`*.env`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：Gemini CLI 会读取两个文件：环境变量在 ~/.gemini/.env，认证方式选择器在 ~/.gemini/settings.json。如果你把 selectedType 留成 oauth-personal，CLI 会尝试走 Google OAuth 而不是用 GEMINI_API_KEY！所以两个文件都要按说明放好。Magpie 网关原生兼容 Gemini /v1beta/models/{model}:generateContent 与 streamGenerateContent。
>
> 核实依据：上游 yetone/magpie internal/agent/gemini.go：~/.gemini/.env 写 GOOGLE_GEMINI_BASE_URL（不带 /v1）、GEMINI_API_KEY；~/.gemini/settings.json 写 security.auth.selectedType="gemini-api-key" 与 model.name；【手机内实测通过】Gemini CLI 0.74.1 在模拟器手机内 Termux 的 PRoot Debian 12（Node v22.24.0）中运行，加载上述 .env 与 settings.json 直连 http://127.0.0.1:3425：Gemini 原生流式接口（-o stream-json 实测 6 个流式 delta 分块）与 run_shell_command 工具（执行 echo 回传 MAGPIE_GEMINI_SHELL_OK，模型二次回复包含 TOOL_RESULT_ECHO，tool_calls=1）均通过（网关内核负责 Gemini ↔ OpenAI 协议转换）。注意同样需在 PRoot 内 unset LD_PRELOAD 并保证网络可达。

## OpenClaw CLI（Termux / 手机 Linux / 远端 Gateway）
<a id="openclaw-cli"></a>

- **分类 / 能力**：手机终端 · AGENT_TOOLS
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_SANDBOX
- **适用版本**：OpenClaw Gateway CLI（models.providers.* 配置 schema）
- **导入方式**：**文件导入（保存后导入）**（生成 models.providers.magpie 合并片段，合并进 openclaw.json（不擅自改默认模型，或按需选择））
- **协议说明**：openai-completions 协议：models.providers.magpie.baseUrl = http://<host>:<port>/v1，api = "openai-completions"
- **来源 / 官方渠道**：https://docs.openclaw.ai/
- **实测状态**：未实测（仅上游适配源码核实格式）
- **实测结果与限制**：配置格式与上游 yetone/magpie openclaw.go 一致（baseUrl/apiKey/api="openai-completions"/models），但未在本机安装 OpenClaw Gateway 实测对话。若 Gateway 跑在电脑/NAS 上，绝不能填 127.0.0.1，须填手机局域网 IP 并开局域网共享与专用密钥。

**操作步骤**：

1. 确认 OpenClaw Gateway 进程实际运行在哪台机器（手机本机沙箱 vs 远端 Linux/电脑）——远端机器必须把上方地址改成手机局域网 IP
2. 备份 ~/.openclaw/openclaw.json，然后在下方粘贴现有 openclaw.json 点「合并预览」，或直接手动把片段里的 "magpie" 项合并到 models.providers 下
3. 保存后在终端执行 openclaw gateway restart（或在运行 Gateway 的服务里重启进程）
4. 本适配不擅自修改你的 agents.defaults.model。如需把默认模型切到 Magpie，可执行：openclaw models set "magpie/<首选模型ID>"（或在 openclaw.json 里改 agents.defaults.model）
5. 用 openclaw models list 确认能看到 magpie/<首选模型ID> 并发消息测试

**本适配生成的文件格式**：`*.json`（详情页支持「分享给目标应用」「保存后导入」与「含密钥导出」）。可在详情页第 4 区「脱敏配置预览」查看格式。

> **限制与核实依据补充**：路径默认 ~/.openclaw/openclaw.json（受 OPENCLAW_STATE_DIR / OPENCLAW_PROFILE / OPENCLAW_CONFIG_PATH 影响）。请求发起端是运行 OpenClaw Gateway 的机器：若 Gateway 跑在远端电脑/NAS，必须填手机局域网 IP（并开启 magpie 局域网共享），绝不能填 127.0.0.1。在 Termux 里若用 npm 安装 Node OpenClaw 受 bionic 兼容影响，建议参考各 Android 打包方案或 proot-distro Ubuntu 环境。
>
> 核实依据：上游 yetone/magpie internal/agent/openclaw.go（openClawProviderAt：baseUrl=<gw>/v1, apiKey, api="openai-completions", models[]）；OpenClaw 官方文档（Linux 上运行 Gateway，手机 App 只是节点）

## Hermes Agent CLI（开源终端 Agent）
<a id="hermes-agent-cli"></a>

- **分类 / 能力**：手机终端 · CODING_AGENT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_SANDBOX
- **适用版本**：Nous Hermes Agent CLI（支持 OPENAI_BASE_URL / 自定义 provider 配置）
- **导入方式**：**引导配置（手动填写）**（在 Termux / Linux 环境中通过 Hermes 的自定义 OpenAI provider 配置接入（待核实对应版本配置文件键名））
- **协议说明**：OpenAI 兼容：Base URL = http://127.0.0.1:3425/v1
- **来源 / 官方渠道**：https://github.com/NousResearch/hermes-agent
- **实测状态**：未实测（提供通用 OpenAI 引导）
- **实测结果与限制**：Hermes 版本迭代快、配置键名变动频繁，仅提供标准 OpenAI 端点与逐项复制，未安装实测。远程发起须用局域网 IP。

**操作步骤**：

- **服务商类型**：`OpenAI 兼容（OpenAI Compatible）`
- **API Base URL**：`http://127.0.0.1:3425/v1（以 App 内「1. 网关连接地址」实际端口为准）`
- **API Key**：`专用网关密钥（同机免鉴权时可填 magpie）`
- **模型 ID**：`从网关「拉取模型」获取，或在 App 内模型区手动输入`

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：Hermes Agent 版本迭代快，不同版本配置文件位置/环境变量名不同；提供标准 OpenAI 端点与逐项复制，具体键名以本机 hermes --help 输出为准（未实测状态）。远程发起时须用局域网地址。
>
> 核实依据：OpenAI 兼容 /v1/chat/completions 标准接口（magpie 网关原生兼容）；未在本机安装 Hermes 实测

## 通用 OpenAI 兼容配置卡（兜底）
<a id="generic-openai-card"></a>

- **分类 / 能力**：通用兜底 · CLIENT_CHAT
- **包名 / 运行位置**：非独立 APK（Termux / PRoot / 网页） · LOCAL_APP
- **适用版本**：任意支持 OpenAI /v1/chat/completions（或 /v1/responses）的客户端
- **导入方式**：**引导配置（手动填写）**（未在上面列表中的客户端用这个通用卡：读取真实网关端口、密钥和模型目录，支持逐项复制/导出 JSON/连接测试）
- **协议说明**：OpenAI base = http://127.0.0.1:3425/v1；Anthropic 根地址（若客户端要 root URL）= http://127.0.0.1:3425（不带 /v1）；模型目录 = http://127.0.0.1:3425/v1/models
- **来源 / 官方渠道**：https://github.com/yetone/magpie
- **实测状态**：兜底配置卡（已在模拟器验证读取模型/端口/边界提示，不计特定 App 通过率）
- **实测结果与限制**：仅作未收录客户端兜底，不冒充对某款 App 的一键适配。实测：网关未运行/无模型/401（网页 Origin 场景）/端口冲突/目标未安装均有明确提示与下一步；错误密钥在带白名单 Origin 时返回 401，普通无 Origin 的回环请求默认免鉴权。

**操作步骤**：

- **服务商类型**：`OpenAI 兼容（OpenAI Compatible）`
- **API Base URL**：`http://127.0.0.1:3425/v1（以 App 内「1. 网关连接地址」实际端口为准）`
- **API Key**：`专用网关密钥（同机免鉴权时可填 magpie）`
- **模型 ID**：`从网关「拉取模型」获取，或在 App 内模型区手动输入`

**格式与片段**：详情页第 4 区提供「复制脱敏预览」「复制完整片段（默认不含真实密钥）」以及各应用官方 JSON / TOML / .env 片段；支持合并的条目（Claude Code、OpenCode、OpenClaw、Gemini CLI）可粘贴现有配置文件进行**保留默认模型的深合并**。

> **限制与核实依据补充**：通用卡不是对任何特定 App 的一键导入承诺。目标客户端如限制明文 HTTP（Android 9+ usesCleartextTraffic=false），需在该客户端设置里允许局域网/本地明文请求；跨设备使用时 127.0.0.1 不适用，必须改用局域网地址并开启网关局域网共享、设置专用密钥。
>
> 核实依据：上游 magpie docs/integrating.md：OpenAI base URL = http://<host>:<port>/v1；Anthropic base URL = http://<host>:<port>；支持 /v1/models、SSE 流式与工具调用透传
