package com.magpie.android;

import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 单个目标客户端的适配器描述（由 {@link AgentRegistry} 注册，不可变配置 + 生成策略接口）。
 *
 * <p>每个适配器独立维护：包名与查询别名、分类、运行位置、适用版本、协议与端点规则、
 * 导入方式、字段映射、深链构造（仅限经源码验证的）、文件生成、手动引导步骤与限制说明。
 */
public final class AgentSpec {

    public enum Category {
        NATIVE_AGENT("原生 Agent"),
        CHAT_CLIENT("聊天客户端"),
        TERMINAL("手机终端"),
        CLOSED_OFFICIAL("官方封闭应用"),
        FALLBACK("通用兜底");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    /** 工具/模型调用能力分类说明（区分真正 Agent 与纯聊天或仅本地模型）。 */
    public enum Capability {
        AGENT_TOOLS("原生 Agent（支持工具调用）"),
        CLIENT_TOOLS("多模型客户端（支持工具/函数调用）"),
        CLIENT_CHAT("多模型客户端（以对话为主，部分工具能力因模型而异）"),
        LOCAL_AND_REMOTE("客户端（本地模型为主，可接入远程 OpenAI 服务）"),
        CODING_AGENT("终端编程 Agent（完整工具调用循环）"),
        NODE_ONLY("配套节点/遥控器（不是独立模型客户端）"),
        CLOSED_CLOUD("闭源云服务客户端（不开放自定义网关）");

        public final String label;

        Capability(String label) {
            this.label = label;
        }
    }

    /** 生成文件负载的回调：文本 String 或字节数组 byte[]（zip）。 */
    public interface FileBuilder {
        Object build(AgentModels.Context ctx, String uniqueLabel) throws Exception;
    }

    /** 构建结果预览或说明。 */
    public interface TextBuilder {
        String build(AgentModels.Context ctx, String uniqueLabel) throws Exception;
    }

    public String id;
    public String name;
    public String[] packageNames;
    public Category category;
    public Capability capability;
    public AgentModels.Location defaultLocation;
    public AgentModels.ImportMethod importMethod;
    public String supportedVersions;
    public String sourceUrl;
    public String evidence;
    public String protocolNote;
    public String summary;
    public String limitations;
    public boolean multiModel = true;
    public boolean openaiProtocol = true;
    public boolean anthropicProtocol = false;
    public String fileExtension = ".json";
    public String fileMime = "application/json";
    public String fileNamePrefix = "magpie";
    public String openDeepLinkTemplate;
    public String marketUrl;
    /** 若目标客户端是内嵌 WebView（如 Capacitor），调用网关时携带的 Origin；需加入网关 CORS 白名单。 */
    public String webViewOrigin;
    /** 本机检测到的已安装包名（不入库，由界面在后台填充）。 */
    public transient String installedPackage;

    public void setInstalledPackage(String pkg) {
        this.installedPackage = pkg;
    }
    public TextBuilder configBuilder;
    public FileBuilder fileBuilder;
    public String[] manualStepsTemplate;

    /** 按占位符渲染引导步骤。 */
    public List<String> renderSteps(AgentModels.Context ctx, String uniqueLabel) {
        List<String> out = new ArrayList<>();
        if (manualStepsTemplate == null) {
            return out;
        }
        String openai = AgentModels.normalizeOpenAiBase(ctx.openaiBase);
        String origin = AgentModels.stripApiVersionSuffix(ctx.gatewayBase);
        String modelsJoined = joinStrings(ctx.selectedModels, ", ");
        for (String raw : manualStepsTemplate) {
            String s = raw
                    .replace("{label}", uniqueLabel == null ? ctx.providerLabel : uniqueLabel)
                    .replace("{baseUrl}", openai)
                    .replace("{openaiBase}", openai)
                    .replace("{origin}", origin)
                    .replace("{chatUrl}", openai + "/chat/completions")
                    .replace("{modelsUrl}", openai + "/models")
                    .replace("{key}", AgentFormats.nonEmptyKey(ctx.apiKey))
                    .replace("{model}", ctx.primaryModelOrFirst())
                    .replace("{models}", modelsJoined.isEmpty() ? ctx.primaryModelOrFirst() : modelsJoined)
                    .replace("{apiPort}", String.valueOf(ctx.apiPort))
                    .replace("{webPort}", String.valueOf(ctx.webPort));
            out.add(s);
        }
        return out;
    }

    /** 生成「逐项复制」字段行（标签 + 值），供引导配置页展示。 */
    public List<String[]> fieldRows(AgentModels.Context ctx, String uniqueLabel) {
        List<String[]> rows = new ArrayList<>();
        String openai = AgentModels.normalizeOpenAiBase(ctx.openaiBase);
        String origin = AgentModels.stripApiVersionSuffix(ctx.gatewayBase);
        rows.add(new String[]{"服务商名称 / 标签", uniqueLabel});
        if (openaiProtocol) {
            rows.add(new String[]{"服务商类型 / 协议", "OpenAI 兼容（OpenAI Compatible / Custom OpenAI）"});
            rows.add(new String[]{"Base URL（OpenAI 接口地址）", openai});
            rows.add(new String[]{"完整对话端点（需要完整 URL 时填）", openai + "/chat/completions"});
        }
        if (anthropicProtocol) {
            rows.add(new String[]{"服务商类型 / 协议（Anthropic 时选）", "Anthropic / Claude 兼容"});
            rows.add(new String[]{"Anthropic Base URL（不带 /v1）", origin});
            rows.add(new String[]{"Anthropic 消息端点", origin + "/v1/messages"});
        }
        rows.add(new String[]{"网关密钥 / API Key", AgentFormats.nonEmptyKey(ctx.apiKey)});
        rows.add(new String[]{"首选模型 ID", ctx.primaryModelOrFirst()});
        if (ctx.selectedModels.size() > 1) {
            rows.add(new String[]{"全部已选模型 ID（逗号分隔）", joinStrings(ctx.selectedModels, ",")});
        }
        return rows;
    }

    static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        if (list == null) {
            return "";
        }
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    /** 占位深链（仅作为「打开目标设置页」使用，绝不在 UI 标为导入成功）。 */
    public String buildOpenLink(AgentModels.Context mctx) {
        if (openDeepLinkTemplate == null || openDeepLinkTemplate.isEmpty()) {
            return null;
        }
        return openDeepLinkTemplate
                .replace("{openaiBase}", urlEncode(AgentModels.normalizeOpenAiBase(mctx.openaiBase)))
                .replace("{origin}", urlEncode(AgentModels.stripApiVersionSuffix(mctx.gatewayBase)))
                // 安全红线：密钥绝不放进 URL（.replace("{key}", ...) 固定置空）
                .replace("{key}", "")
                .replace("{model}", urlEncode(mctx.primaryModelOrFirst()))
                .replace("{label}", urlEncode(mctx.providerLabel == null ? "Magpie" : mctx.providerLabel));
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8.name())
                    .replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }
}
