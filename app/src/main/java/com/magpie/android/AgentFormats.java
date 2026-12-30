package com.magpie.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 各目标客户端的兼容配置片段生成器（纯函数，可 JVM 测试）。
 *
 * <p>字段名、枚举值、URL 拼接规则均对照官方文档、真实源码或上游 yetone/magpie 的适配器核实（2026-12-28）：
 * OpenMinis ProviderRepository.importInstanceJSON / ProvidersCollection；
 * RikkaHub CherryStudioProviderImporter；Operit ModelConfigData / EndpointCompleter；
 * ChatterUI DefaultAPI「Chat Completions」；PocketPal ServerConfig；上游 internal/agent（Codex/Claude/OpenCode/Gemini/OpenClaw）。
 */
public final class AgentFormats {

    private AgentFormats() {
    }

    /** 纯 Java 标准 Base64 编码（无换行），兼容 minSdk 24 与纯 JVM 单元测试。 */
    static String base64EncodeNoWrap(String s) {
        byte[] data = s.getBytes(StandardCharsets.UTF_8);
        char[] table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
        StringBuilder sb = new StringBuilder((data.length + 2) / 3 * 4);
        int i = 0;
        while (i + 2 < data.length) {
            int v = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8) | (data[i + 2] & 0xff);
            sb.append(table[(v >>> 18) & 63]).append(table[(v >>> 12) & 63])
                    .append(table[(v >>> 6) & 63]).append(table[v & 63]);
            i += 3;
        }
        if (i < data.length) {
            int v = (data[i] & 0xff) << 16;
            if (i + 1 < data.length) {
                v |= (data[i + 1] & 0xff) << 8;
                sb.append(table[(v >>> 18) & 63]).append(table[(v >>> 12) & 63])
                        .append(table[(v >>> 6) & 63]).append('=');
            } else {
                sb.append(table[(v >>> 18) & 63]).append(table[(v >>> 12) & 63]).append("==");
            }
        }
        return sb.toString();
    }

    /**
     * OpenMinis 官方 provider 导入 JSON（同时满足 ShareReceiverActivity 识别三要素
     * providerType + credentialType + models[]）。
     *
     * <p>注意：importInstanceJSON 对 apiKey 先尝试 Base64 解码，失败才用原文，而 sk- 字符集
     * 恰好落在 Base64 字符集内（会被误解码成乱码）！因此 apiKey 必须标准 Base64 编码后写入，
     * 目标端 importInstanceJSON 用 Base64.decode(..., NO_WRAP) 可精确还原原始密钥。
     */
    public static String openMinisProviderJson(AgentModels.Context ctx, String label) throws Exception {
        JSONObject o = new JSONObject();
        o.put("providerType", "openAI");
        o.put("label", label);
        o.put("credentialType", "apiKey");
        String openai = ctx.openaiBase != null ? ctx.openaiBase : AgentModels.normalizeOpenAiBase(ctx.gatewayBase);
        o.put("customBaseURL", openai);
        o.put("appendV1Suffix", true);
        o.put("useResponsesAPI", false);
        String sec = nonEmptyKey(ctx.apiKey);
        o.put("apiKey", base64EncodeNoWrap(sec));
        o.put("isCustom", true);
        JSONArray models = new JSONArray();
        for (String mid : ctx.selectedModels) {
            if (mid == null || mid.isEmpty()) {
                continue;
            }
            JSONObject m = new JSONObject();
            m.put("modelId", mid);
            m.put("displayName", mid);
            m.put("isCustom", true);
            m.put("isHidden", false);
            m.put("inputModalities", new JSONArray().put("text"));
            m.put("outputModalities", new JSONArray().put("text"));
            models.put(m);
        }
        o.put("models", models);
        return o.toString(2);
    }

    /**
     * 给用户粘贴到 Minis 沙箱对话里让 Minis Agent 执行的 minis-config 指令文本。
     * 普通 Android App 不能跨进程执行 Minis 沙箱私有命令，由用户在 Minis 内确认弹窗。
     */
    public static String minisConfigCommand(AgentModels.Context ctx, String label) {
        try {
            JSONObject p = new JSONObject();
            p.put("providerType", "openAI");
            p.put("label", label);
            p.put("credentialType", "apiKey");
            String base = AgentModels.stripApiVersionSuffix(ctx.gatewayBase != null ? ctx.gatewayBase : ctx.openaiBase);
            p.put("customBaseURL", base);
            p.put("appendV1Suffix", true);
            p.put("useResponsesAPI", false);
            p.put("apiKey", nonEmptyKey(ctx.apiKey));
            String cmd = "minis-config add providers " + shellSingleQuote(p.toString());
            StringBuilder sb = new StringBuilder();
            sb.append("请用 minis-config 添加一个 OpenAI 兼容服务商（我会在弹窗里逐条确认）。请直接执行下面这条命令：\n\n");
            sb.append(cmd).append("\n\n");
            sb.append("添加成功后请：\n");
            sb.append("1. 用 minis-config get providers 查这个新服务商的 id；\n");
            sb.append("2. 执行 minis-config set providers.<id>.refreshModels true 拉取模型列表；\n");
            sb.append("3. 如果同名 label 冲突，请自动加后缀 -2 重试，不要覆盖已有同名服务商。");
            return sb.toString();
        } catch (Exception e) {
            return "minis-config add providers '{\"providerType\":\"openAI\",\"label\":\""
                    + escapeJson(label) + "\",\"apiKey\":\"magpie\"}'";
        }
    }

    private static String shellSingleQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /**
     * 生成 RikkaHub 官方「从 Cherry Studio 导入」（CherryStudioProviderImporter）可解析的备份 zip。
     * RikkaHub 侧执行 providers = importProviders + existingProviders，不覆盖已有项、不改默认模型。
     */
    public static byte[] rikkaHubCherryZip(AgentModels.Context ctx, String label) throws Exception {
        JSONArray providers = new JSONArray();
        JSONObject p = new JSONObject();
        p.put("id", "magpie-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        p.put("name", label);
        p.put("type", "openai");
        p.put("apiKey", nonEmptyKey(ctx.apiKey));
        p.put("apiHost", AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase));
        p.put("enabled", true);
        JSONArray models = new JSONArray();
        for (String mid : ctx.selectedModels) {
            if (mid == null || mid.isEmpty()) {
                continue;
            }
            JSONObject m = new JSONObject();
            m.put("id", mid);
            m.put("name", mid);
            m.put("provider", p.getString("id"));
            m.put("group", label);
            models.put(m);
        }
        p.put("models", models);
        providers.put(p);
        JSONObject llm = new JSONObject().put("providers", providers);
        JSONObject persist = new JSONObject().put("llm", llm.toString());
        JSONObject localStorage = new JSONObject().put("persist:cherry-studio", persist.toString());
        JSONObject dataJson = new JSONObject().put("localStorage", localStorage);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry("data.json"));
            zos.write(dataJson.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return bos.toByteArray();
    }

    /** Operit「模型配置」导入的 ModelConfigData 数组（随机唯一 id，绝不覆盖已有配置）。 */
    public static String operitModelConfigsJson(AgentModels.Context ctx, String namePrefix) throws Exception {
        JSONArray arr = new JSONArray();
        List<String> models = ctx.selectedModels.isEmpty()
                ? java.util.Collections.singletonList(ctx.primaryModelOrFirst()) : ctx.selectedModels;
        for (String mid : models) {
            JSONObject o = new JSONObject();
            o.put("id", "magpie_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
            o.put("name", namePrefix + " - " + shortModelName(mid));
            o.put("apiKey", ctx.apiKey == null ? "magpie" : ctx.apiKey);
            o.put("apiEndpoint", AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase));
            o.put("modelName", mid);
            o.put("apiProviderType", "OPENAI_GENERIC");
            o.put("apiProviderTypeId", "OPENAI_GENERIC");
            o.put("useMultipleApiKeys", false);
            o.put("customParameters", "[]");
            o.put("thinkingConfigurations", "[]");
            o.put("thinkingOptionId", "");
            o.put("customHeaders", "{}");
            arr.put(o);
        }
        return arr.toString(2);
    }

    public static String shortModelName(String id) {
        if (id == null) {
            return "";
        }
        int slash = id.lastIndexOf('/');
        String t = slash >= 0 && slash < id.length() - 1 ? id.substring(slash + 1) : id;
        return t.length() > 24 ? t.substring(0, 24) : t;
    }

    /** ChatterUI Connection（Chat Completions 模板，configName 固定为模板名，friendlyName 为显示名）。 */
    public static String chatterUiValuesJson(AgentModels.Context ctx, String label) throws Exception {
        String v1 = AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase);
        JSONObject o = new JSONObject();
        o.put("configName", "Chat Completions");
        o.put("friendlyName", label == null || label.isEmpty() ? "Magpie" : label);
        o.put("endpoint", v1 + "/chat/completions");
        o.put("modelEndpoint", v1 + "/models");
        o.put("key", nonEmptyKey(ctx.apiKey));
        o.put("model", ctx.primaryModelOrFirst());
        o.put("prefill", "");
        o.put("firstMessage", "");
        return o.toString(2);
    }

    /**
     * Codex CLI 独立 profile 文件 ~/.codex/magpie.config.toml（上游 magpie 默认方式，
     * 用 `codex -p magpie` 启动；绝不改动用户原 ~/.codex/config.toml 的默认 model_provider/model）。
     */
    public static String codexProfileToml(AgentModels.Context ctx) {
        String v1 = AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase);
        String model = ctx.primaryModelOrFirst();
        String key = nonEmptyKey(ctx.apiKey);
        StringBuilder sb = new StringBuilder();
        sb.append("# 保存为 ~/.codex/magpie.config.toml（独立 profile，不修改你的 config.toml）\n");
        sb.append("model_provider = \"magpie\"\n");
        sb.append("model = \"").append(escapeToml(model)).append("\"\n\n");
        sb.append("[model_providers.magpie]\n");
        sb.append("name = \"Magpie\"\n");
        sb.append("base_url = \"").append(escapeToml(v1)).append("\"\n");
        sb.append("wire_api = \"responses\"\n");
        sb.append("experimental_bearer_token = \"").append(escapeToml(key)).append("\"\n");
        sb.append("http_headers = { \"x-openai-actor-authorization\" = \"magpie\" }\n\n");
        sb.append("# 启动方式（仅本次使用 Magpie，不影响原默认配置）：\n");
        sb.append("# codex -p magpie\n");
        return sb.toString();
    }

    /** Codex CLI 合并进 ~/.codex/config.toml 的片段。 */
    public static String codexConfigToml(AgentModels.Context ctx) {
        String v1 = AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase);
        String model = ctx.primaryModelOrFirst();
        String key = nonEmptyKey(ctx.apiKey);
        StringBuilder sb = new StringBuilder();
        sb.append("# 合并到 ~/.codex/config.toml（保留你原有的其他表，不重复写同名表）\n");
        if (!ctx.preserveDefaultModel) {
            sb.append("model_provider = \"magpie\"\n");
            sb.append("model = \"").append(escapeToml(model)).append("\"\n\n");
        }
        sb.append("[model_providers.magpie]\n");
        sb.append("name = \"Magpie\"\n");
        sb.append("base_url = \"").append(escapeToml(v1)).append("\"\n");
        sb.append("wire_api = \"responses\"\n");
        sb.append("experimental_bearer_token = \"").append(escapeToml(key)).append("\"\n");
        sb.append("http_headers = { \"x-openai-actor-authorization\" = \"magpie\" }\n");
        return sb.toString();
    }

    /** Claude Code ~/.claude/settings.json 合并片段（ANTHROPIC_BASE_URL 不带 /v1）。 */
    public static String claudeSettingsJson(AgentModels.Context ctx) throws Exception {
        String origin = AgentModels.stripApiVersionSuffix(ctx.gatewayBase != null ? ctx.gatewayBase : ctx.openaiBase);
        String m = ctx.primaryModelOrFirst();
        JSONObject env = new JSONObject();
        env.put("ANTHROPIC_BASE_URL", origin);
        env.put("ANTHROPIC_AUTH_TOKEN", nonEmptyKey(ctx.apiKey));
        env.put("ANTHROPIC_SMALL_FAST_MODEL", m);
        long ctxWin = ctx.primaryContextWindow > 0 ? ctx.primaryContextWindow : 32768L;
        env.put("CLAUDE_CODE_MAX_CONTEXT_TOKENS", String.valueOf(ctxWin));
        if (!ctx.preserveDefaultModel || ctx.existingConfig == null || ctx.existingConfig.trim().isEmpty()) {
            env.put("ANTHROPIC_DEFAULT_SONNET_MODEL", m);
            env.put("ANTHROPIC_DEFAULT_OPUS_MODEL", m);
            env.put("ANTHROPIC_DEFAULT_HAIKU_MODEL", m);
        }
        JSONObject root = new JSONObject();
        root.put("env", env);
        if (!ctx.preserveDefaultModel || ctx.existingConfig == null || ctx.existingConfig.trim().isEmpty()) {
            root.put("model", m);
        }
        return root.toString(2);
    }

    /** Gemini CLI：~/.gemini/.env。 */
    public static String geminiCliEnv(AgentModels.Context ctx) {
        String origin = AgentModels.stripApiVersionSuffix(ctx.gatewayBase != null ? ctx.gatewayBase : ctx.openaiBase);
        String key = nonEmptyKey(ctx.apiKey);
        return "# 追加/合并到 ~/.gemini/.env（若已有同名项请替换值而非重复行）\n"
                + "GOOGLE_GEMINI_BASE_URL=" + origin + "\n"
                + "GEMINI_API_KEY=" + key + "\n\n"
                + "# 也可在 shell 启动前 export：\n"
                + "export GOOGLE_GEMINI_BASE_URL=\"" + origin + "\"\n"
                + "export GEMINI_API_KEY=\"" + escapeShellDouble(key) + "\"\n";
    }

    public static String geminiCliSettingsJson(AgentModels.Context ctx) throws Exception {
        JSONObject root = new JSONObject();
        root.put("model", new JSONObject().put("name", ctx.primaryModelOrFirst()));
        root.put("security", new JSONObject().put("auth", new JSONObject().put("selectedType", "gemini-api-key")));
        return root.toString(2);
    }

    /** OpenCode ~/.config/opencode/opencode.json 片段（与上游 magpie 适配器一致）。 */
    public static String openCodeJson(AgentModels.Context ctx) throws Exception {
        String v1 = AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase);
        JSONObject models = new JSONObject();
        List<String> ids = ctx.selectedModels.isEmpty()
                ? java.util.Collections.singletonList(ctx.primaryModelOrFirst()) : ctx.selectedModels;
        for (String mid : ids) {
            models.put(mid, new JSONObject().put("name", mid).put("reasoning", true));
        }
        JSONObject provider = new JSONObject();
        provider.put("npm", "@ai-sdk/openai-compatible");
        provider.put("name", ctx.providerLabel);
        provider.put("options", new JSONObject()
                .put("baseURL", v1)
                .put("apiKey", nonEmptyKey(ctx.apiKey))
                .put("setCacheKey", true));
        provider.put("models", models);
        JSONObject root = new JSONObject();
        root.put("$schema", "https://opencode.ai/config.json");
        if (!ctx.preserveDefaultModel || ctx.existingConfig == null || ctx.existingConfig.trim().isEmpty()) {
            root.put("model", "magpie/" + ctx.primaryModelOrFirst());
        }
        root.put("provider", new JSONObject().put("magpie", provider));
        return root.toString(2);
    }

    /** OpenClaw openclaw.json 片段（只写 models.providers.magpie，不擅自修改 agents.defaults.model）。 */
    public static String openClawJsonFragment(AgentModels.Context ctx) throws Exception {
        String v1 = AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase);
        JSONArray models = new JSONArray();
        List<String> ids = ctx.selectedModels.isEmpty()
                ? java.util.Collections.singletonList(ctx.primaryModelOrFirst()) : ctx.selectedModels;
        for (String mid : ids) {
            JSONObject m = new JSONObject();
            m.put("id", mid);
            m.put("name", mid);
            m.put("input", new JSONArray().put("text"));
            m.put("contextWindow", 128000);
            models.put(m);
        }
        JSONObject entry = new JSONObject();
        entry.put("baseUrl", v1);
        entry.put("apiKey", nonEmptyKey(ctx.apiKey));
        entry.put("api", "openai-completions");
        entry.put("models", models);
        JSONObject full = new JSONObject();
        full.put("models", new JSONObject().put("providers", new JSONObject().put("magpie", entry)));
        return full.toString(2);
    }

    /** 通用 OpenAI 兼容配置卡。 */
    public static String genericOpenAiJson(AgentModels.Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("protocol", "openai");
        o.put("baseUrl", AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase));
        o.put("apiKey", nonEmptyKey(ctx.apiKey));
        o.put("models", new JSONArray(ctx.selectedModels));
        o.put("primaryModel", ctx.primaryModelOrFirst());
        o.put("anthropicBaseUrl", AgentModels.stripApiVersionSuffix(ctx.gatewayBase));
        return o.toString(2);
    }

    /**
     * Kelivo v1.3.10 官方「导入供应商」分享字符串格式：`ai-provider:v1:` + Base64(UTF-8 JSON)。
     * 源码依据：lib/features/provider/widgets/import_provider_sheet.dart 的 _decodeSingle：
     * type="openai" 时读取 name / apiKey / baseUrl（apiKey 允许空串，目标客户端回退为本地无密钥连接；
     * 默认写公开回环占位 "magpie"，更安全）。导入后自动去重命名、放列表首位、不改动默认模型。
     */
    public static String kelivoShareString(AgentModels.Context ctx, String label) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", "openai");
        o.put("name", label == null || label.isEmpty() ? "Magpie" : label);
        o.put("apiKey", nonEmptyKey(ctx.apiKey));
        o.put("baseUrl", AgentModels.normalizeOpenAiBase(ctx.openaiBase != null ? ctx.openaiBase : ctx.gatewayBase));
        return "ai-provider:v1:" + base64EncodeNoWrap(o.toString());
    }

    /** 深合并两个 JSON 对象：保留 base 中 patch 未提及的其他键，同名键以 patch 为准。 */
    public static String geminiCliSettingsJsonForMerge(AgentModels.Context ctx) throws Exception {
        JSONObject root = new JSONObject();
        if (!ctx.preserveDefaultModel || ctx.existingConfig == null || ctx.existingConfig.trim().isEmpty()) {
            root.put("model", new JSONObject().put("name", ctx.primaryModelOrFirst()));
        }
        root.put("security", new JSONObject().put("auth", new JSONObject().put("selectedType", "gemini-api-key")));
        return root.toString(2);
    }

    /**
     * 面向「粘贴现有配置合并」的统一入口（用于 Claude / OpenCode / OpenClaw / Gemini CLI）。
     * preserveDefaultModel=true 时绝不覆盖原 JSON 中的默认模型键；原 JSON 为空时按全新配置生成。
     */
    public static String mergeExistingJson(String specId, String existingText,
                                           AgentModels.Context ctx, boolean preserveDefaultModel) throws Exception {
        AgentModels.Context work = ctx.copy();
        work.existingConfig = existingText == null ? "" : existingText;
        work.preserveDefaultModel = preserveDefaultModel;
        String patchText = buildPatchForSpec(specId, work);
        String trimmed = existingText == null ? "" : existingText.trim();
        if (trimmed.isEmpty()) {
            return new JSONObject(patchText).toString(2);
        }
        JSONObject base = new JSONObject(trimmed);
        JSONObject patch = new JSONObject(patchText);
        JSONObject merged = mergeJson(base, patch);
        if (preserveDefaultModel) {
            if (base.has("model")) {
                merged.put("model", base.get("model"));
            }
            if ("openclaw-cli".equals(specId) || "openclaw-termux-app".equals(specId)) {
                JSONObject baseAgents = base.optJSONObject("agents");
                JSONObject baseDefaults = baseAgents != null ? baseAgents.optJSONObject("defaults") : null;
                if (baseDefaults != null && baseDefaults.has("model")) {
                    JSONObject ag = merged.optJSONObject("agents");
                    if (ag == null) {
                        ag = new JSONObject();
                        merged.put("agents", ag);
                    }
                    JSONObject def = ag.optJSONObject("defaults");
                    if (def == null) {
                        def = new JSONObject();
                        ag.put("defaults", def);
                    }
                    def.put("model", baseDefaults.get("model"));
                }
            }
            if ("claude-code".equals(specId)) {
                JSONObject baseEnv = base.optJSONObject("env");
                JSONObject env = merged.optJSONObject("env");
                if (baseEnv != null && env != null) {
                    String[] tierKeys = {"ANTHROPIC_DEFAULT_OPUS_MODEL", "ANTHROPIC_DEFAULT_SONNET_MODEL",
                            "ANTHROPIC_DEFAULT_HAIKU_MODEL", "ANTHROPIC_SMALL_FAST_MODEL"};
                    for (String k : tierKeys) {
                        if (baseEnv.has(k)) {
                            env.put(k, baseEnv.get(k));
                        }
                    }
                    merged.put("env", env);
                }
            }
        }
        return merged.toString(2);
    }

    private static String buildPatchForSpec(String specId, AgentModels.Context work) throws Exception {
        if ("claude-code".equals(specId)) {
            return AgentFormats.claudeSettingsJson(work);
        }
        if ("gemini-cli".equals(specId)) {
            return geminiCliSettingsJsonForMerge(work);
        }
        if ("openclaw-cli".equals(specId) || "openclaw-termux-app".equals(specId)) {
            return AgentFormats.openClawJsonFragment(work);
        }
        return AgentFormats.openCodeJson(work);
    }

    /** 格式要求非空 apiKey 时，未导出真实密钥统一回退到公开的回环占位 "magpie"（不是秘密）。 */
    public static String nonEmptyKey(String key) {
        return (key == null || key.trim().isEmpty()) ? "magpie" : key;
    }

    public static JSONObject mergeJson(JSONObject base, JSONObject patch) throws Exception {
        JSONObject out = base != null ? new JSONObject(base.toString()) : new JSONObject();
        if (patch == null) {
            return out;
        }
        JSONArray names = patch.names();
        if (names == null) {
            return out;
        }
        for (int i = 0; i < names.length(); i++) {
            String k = names.getString(i);
            Object pv = patch.get(k);
            Object bv = out.opt(k);
            if (pv instanceof JSONObject && bv instanceof JSONObject) {
                out.put(k, mergeJson((JSONObject) bv, (JSONObject) pv));
            } else {
                out.put(k, pv);
            }
        }
        return out;
    }

    /**
     * Chatbox 官方导入配置 JSON（对应 CustomProviderConfigSchema，已在官方 v1.25.2 APK 内嵌
     * bundle 中逐字段核实：isCustom / id / name / type(openai|openai-responses|anthropic) /
     * settings.{apiHost, apiPath, apiKey, models[].modelId}）。
     */
    public static String chatboxProviderJson(AgentModels.Context ctx, String label) throws Exception {
        JSONObject root = new JSONObject();
        root.put("isCustom", true);
        root.put("id", chatboxProviderId(label));
        root.put("name", label == null || label.trim().isEmpty() ? "Magpie" : label.trim());
        root.put("type", "openai");
        JSONObject urls = new JSONObject();
        urls.put("website", "https://github.com/yetone/magpie");
        root.put("urls", urls);

        JSONObject settings = new JSONObject();
        String host = ctx.openaiBase != null
                ? AgentModels.normalizeOpenAiBase(ctx.openaiBase)
                : AgentModels.normalizeOpenAiBase(ctx.gatewayBase);
        settings.put("apiHost", host);
        settings.put("apiPath", "/chat/completions");
        settings.put("apiKey", nonEmptyKey(ctx.apiKey));
        JSONArray models = new JSONArray();
        for (String mid : ctx.selectedModels) {
            if (mid == null || mid.isEmpty()) {
                continue;
            }
            JSONObject m = new JSONObject();
            m.put("modelId", mid);
            m.put("type", "chat");
            m.put("capabilities", new JSONArray().put("tool_use"));
            models.put(m);
        }
        if (models.length() == 0) {
            JSONObject m = new JSONObject();
            m.put("modelId", ctx.primaryModelOrFirst());
            m.put("type", "chat");
            m.put("capabilities", new JSONArray().put("tool_use"));
            models.put(m);
        }
        settings.put("models", models);
        root.put("settings", settings);
        return root.toString(2);
    }

    /** Chatbox 官方深链：chatbox://provider/import?config=<URL 编码的标准 Base64 JSON>。 */
    public static String chatboxImportDeepLink(AgentModels.Context ctx, String label) throws Exception {
        String b64 = base64EncodeNoWrap(chatboxProviderJson(ctx, label));
        String enc = java.net.URLEncoder.encode(b64, StandardCharsets.UTF_8.name());
        return "chatbox://provider/import?config=" + enc;
    }

    /** Chatbox 自定义 provider id 不能是内置 provider id（如 openai），也不能含特殊字符。 */
    static String chatboxProviderId(String label) {
        String s = label == null ? "" : label.trim().toLowerCase(java.util.Locale.US);
        final String prefix = "magpie-";
        StringBuilder sb = new StringBuilder(prefix);
        for (int i = 0; i < s.length() && sb.length() < 44; i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            } else if (sb.charAt(sb.length() - 1) != '-') {
                sb.append('-');
            }
        }
        while (sb.length() > prefix.length() && sb.charAt(sb.length() - 1) == '-') {
            sb.setLength(sb.length() - 1);
        }
        if (sb.length() == prefix.length()) {
            sb.append("gw");
        }
        return sb.toString();
    }

    static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static String escapeToml(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String escapeShellDouble(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$");
    }
}
