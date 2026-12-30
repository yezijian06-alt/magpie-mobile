package com.magpie.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 「导入到手机 Agent」的数据模型与纯函数工具（不依赖 Android View，方便 JVM 单元测试）。
 *
 * <p>设计原则：
 * <ul>
 *   <li>协议 Base URL 按上游 magpie 官方规则：OpenAI 为 {@code http://<host>:<port>/v1}，
 *       Anthropic / Gemini 为不带 {@code /v1} 的 {@code http://<host>:<port>}；不重复拼 {@code /v1}。</li>
 *   <li>API 端口与控制台（Web UI）端口严格区分。</li>
 *   <li>密钥默认不出现在日志和预览里；只有用户主动点击才复制或导出。</li>
 * </ul>
 */
public final class AgentModels {

    /** 运行位置：同机 Android App / 同机终端沙箱（PRoot/Chroot）/ 跨设备或远端。 */
    public enum Location {
        LOCAL_APP("同机应用"),
        LOCAL_SANDBOX("同机终端/沙箱"),
        REMOTE("跨设备/远端");

        public final String label;

        Location(String label) {
            this.label = label;
        }
    }

    /** 导入方式分类。 */
    public enum ImportMethod {
        DEEPLINK("一键导入（深链确认）"),
        SHARE_FILE("文件导入（分享/打开确认）"),
        SAVE_IMPORT("文件导入（保存后手动导入）"),
        GUIDED("引导配置（手动填写）"),
        UNSUPPORTED("不支持自定义网关");

        public final String label;

        ImportMethod(String label) {
            this.label = label;
        }
    }

    public static final class ModelInfo {
        public final String id;
        public final String displayName;
        public final String provider;
        public final long contextWindow;
        public final long maxOutputTokens;
        public final boolean reasoning;

        public ModelInfo(String id, String displayName, String provider) {
            this(id, displayName, provider, 0, 0, false);
        }

        public ModelInfo(String id, String displayName, String provider,
                         long contextWindow, long maxOutputTokens, boolean reasoning) {
            this.id = id == null ? "" : id;
            this.displayName = (displayName == null || displayName.isEmpty()) ? this.id : displayName;
            this.provider = provider == null ? "" : provider;
            this.contextWindow = contextWindow;
            this.maxOutputTokens = maxOutputTokens;
            this.reasoning = reasoning;
        }
    }

    public static final class KeyOption {
        public final String id;          // 空串表示内置回环任意 key（magpie）或非内置回环通用密钥
        public final String name;
        public final String secret;      // 仅在内存持有，绝不打印日志
        public final String masked;      // 掩码展示
        public final boolean revocable;  // 专用网关密钥，可单独撤销
        public final String scopeLabel;  // 权限范围说明

        public KeyOption(String id, String name, String secret, String masked,
                         boolean revocable, String scopeLabel) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.secret = secret == null ? "" : secret;
            this.masked = masked != null && !masked.isEmpty()
                    ? masked : maskSecret(this.secret);
            this.revocable = revocable;
            this.scopeLabel = scopeLabel == null ? "" : scopeLabel;
        }
    }

    /**
     * 一次导入请求的上下文：网关连接参数、选中的密钥与模型、运行位置。
     */
    public static final class Context {
        public String scheme = "http";
        public String host = "127.0.0.1";
        public int apiPort = 3425;
        public int webPort = 3430;
        public String gatewayBase;       // http://127.0.0.1:3425 （不带 /v1）
        public String openaiBase;        // http://127.0.0.1:3425/v1
        public KeyOption keyOption;
        public String apiKey;            // 当前要写入目标配置的网关密钥（可能为 magpie 占位）
        public List<String> selectedModels = new ArrayList<>();
        public String primaryModel;      // 首选模型 ID（不擅自修改目标默认模型，除非格式要求）
        public long primaryContextWindow; // 首选模型上下文窗口（网关 /v1/models 提供时带入，0=未知）
        public Location location = Location.LOCAL_APP;
        public String providerLabel = "Magpie";
        public String existingConfig = "";
        public boolean preserveDefaultModel = true;

        public Context copy() {
            Context c = new Context();
            c.scheme = scheme;
            c.host = host;
            c.apiPort = apiPort;
            c.webPort = webPort;
            c.gatewayBase = gatewayBase;
            c.openaiBase = openaiBase;
            c.keyOption = keyOption;
            c.apiKey = apiKey;
            c.selectedModels = new ArrayList<>(selectedModels);
            c.primaryModel = primaryModel;
            c.primaryContextWindow = primaryContextWindow;
            c.location = location;
            c.providerLabel = providerLabel;
            c.existingConfig = existingConfig;
            c.preserveDefaultModel = preserveDefaultModel;
            return c;
        }

        public String primaryModelOrFirst() {
            if (primaryModel != null && !primaryModel.isEmpty()) {
                return primaryModel;
            }
            return selectedModels.isEmpty() ? "magpie" : selectedModels.get(0);
        }
    }

    private AgentModels() {
    }

    /**
     * 规范化 OpenAI 兼容 Base URL：去尾斜杠、去重复的 /v1、去误填的 /chat/completions，
     * 再按目标需要补 /v1。返回形如 {@code http://host:port/v1}。
     */
    public static String normalizeOpenAiBase(String raw) {
        String s = stripTrailingSlash(raw);
        s = stripSuffixIgnoreCase(s, "/chat/completions");
        s = stripTrailingSlash(s);
        while (s.toLowerCase(Locale.US).endsWith("/v1/v1")) {
            s = stripTrailingSlash(s.substring(0, s.length() - 3));
        }
        if (s.toLowerCase(Locale.US).endsWith("/v1")) {
            return s.substring(0, s.length() - 3) + "/v1";
        }
        return s + "/v1";
    }

    public static boolean isLoopbackHost(String host) {
        if (host == null) {
            return false;
        }
        String h = host.trim().toLowerCase(Locale.US);
        return "127.0.0.1".equals(h) || "localhost".equals(h) || "::1".equals(h)
                || h.startsWith("127.");
    }

    /** 规范化非版本前缀 Base URL（用于 Anthropic / Gemini 等由客户端自行拼版本路径的场景）。 */
    public static String normalizeOrigin(String raw) {
        String s = stripTrailingSlash(raw);
        s = stripSuffixIgnoreCase(s, "/chat/completions");
        s = stripTrailingSlash(s);
        return s;
    }

    /** 去掉 URL 末尾的 /v1（或 /v1beta），避免客户端自己拼 /v1/messages 时变成 /v1/v1/messages。 */
    public static String stripApiVersionSuffix(String raw) {
        String s = stripTrailingSlash(raw);
        s = stripSuffixIgnoreCase(s, "/chat/completions");
        s = stripTrailingSlash(s);
        String lower = s.toLowerCase(Locale.US);
        if (lower.endsWith("/v1") || lower.endsWith("/v1beta")) {
            s = s.substring(0, s.length() - 3);
        }
        return stripTrailingSlash(s);
    }

    private static String stripTrailingSlash(String s) {
        String r = s == null ? "" : s.trim();
        while (r.endsWith("/")) {
            r = r.substring(0, r.length() - 1);
        }
        return r;
    }

    private static String stripSuffixIgnoreCase(String s, String suffix) {
        if (s.toLowerCase(Locale.US).endsWith(suffix.toLowerCase(Locale.US))) {
            return s.substring(0, s.length() - suffix.length());
        }
        return s;
    }

    public static String maskSecret(String secret) {
        if (secret == null || secret.isEmpty()) {
            return "";
        }
        String s = secret.trim();
        if ("magpie".equals(s)) {
            return "magpie（回环占位）";
        }
        String prefix = s.startsWith("sk-magpie-key-") ? "sk-magpie-key-"
                : s.startsWith("sk-") ? "sk-" : "";
        if (s.length() <= 8) {
            return (prefix.isEmpty() ? "" : prefix) + "••••";
        }
        return (prefix.isEmpty() ? s.substring(0, 3) + "…" : prefix) + "••••••" + s.substring(s.length() - 4);
    }

    /** 把文本中的网关密钥、webKey 替换为掩码占位，用于预览和诊断。 */
    public static String redactSecrets(String text, String... secrets) {
        if (text == null) {
            return "";
        }
        String out = text;
        if (secrets != null) {
            for (String sec : secrets) {
                if (sec != null && !sec.isEmpty() && !"magpie".equals(sec)) {
                    out = out.replace(sec, "••••（密钥已隐藏）");
                    if (sec.length() >= 4) {
                        String b64 = AgentFormats.base64EncodeNoWrap(sec);
                        if (!b64.isEmpty()) {
                            out = out.replace(b64, "••••（Base64密钥已隐藏）");
                        }
                    }
                }
            }
        }
        // 通用兜底：sk-magpie-key- 长串与 ?k=32hex
        out = out.replaceAll("sk-magpie-key-[A-Za-z0-9_-]{8,}", "sk-magpie-key-••••");
        out = out.replaceAll("([?&]k=)[0-9a-fA-F]{16,}", "$1••••");
        return out;
    }

    /** 在已有同名 key 后缀递增，避免重复导入覆盖目标已有同名配置。 */
    public static String uniqueLabel(String base, Iterable<String> existingLowerNames) {
        String b = (base == null || base.trim().isEmpty()) ? "Magpie" : base.trim();
        java.util.Set<String> used = new java.util.HashSet<>();
        if (existingLowerNames != null) {
            for (String s : existingLowerNames) {
                if (s != null) {
                    used.add(s.toLowerCase(Locale.US));
                }
            }
        }
        if (!used.contains(b.toLowerCase(Locale.US))) {
            return b;
        }
        int i = 2;
        while (used.contains((b + " (" + i + ")").toLowerCase(Locale.US))) {
            i++;
        }
        return b + " (" + i + ")";
    }

    /** API 端口合法下限（小于 1024 需要 root 特权，普通 App bind 会 EACCES）。 */
    public static final int MIN_API_PORT = 1024;
    /** 控制台端口为 gatewayPort + 5，故 API 端口最大只能到 65530，否则控制台端口溢出。 */
    public static final int MAX_API_PORT = 65530;
    public static final int WEB_PORT_OFFSET = 5;

    /** 校验导出给目标客户端的网关端口（跨设备远端服务可合法使用 80/443 等端口，范围 1–65535）。 */
    public static String validateTargetPort(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "请输入端口（1–65535）";
        }
        String s = raw.trim();
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return "端口只能包含数字（1–65535）";
            }
        }
        long v;
        try {
            v = Long.parseLong(s);
        } catch (NumberFormatException e) {
            return "端口号超出范围（1–65535）";
        }
        if (v < 1 || v > 65535) {
            return "端口需在 1–65535 之间";
        }
        return null;
    }

    /**
     * 校验用户输入的「本机 Magpie 监听 API 端口」（非特权端口，且 +5 控制台端口不溢出/不与当前冲突）。
     * 返回 {@code null} 表示合法；否则返回可直接展示给用户的中文原因（不修改任何配置）。
     */
    public static String validateLocalListenPort(String raw, int currentApiPort) {
        if (raw == null || raw.trim().isEmpty()) {
            return "请输入端口号（" + MIN_API_PORT + "–" + MAX_API_PORT + "）";
        }
        String s = raw.trim();
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return "端口只能包含数字（" + MIN_API_PORT + "–" + MAX_API_PORT + "）";
            }
        }
        long v;
        try {
            v = Long.parseLong(s);
        } catch (NumberFormatException e) {
            return "端口号超出范围";
        }
        if (v < MIN_API_PORT) {
            return "端口 " + v + " 低于 " + MIN_API_PORT + "：特权端口普通应用无法绑定";
        }
        if (v > MAX_API_PORT) {
            return "端口 " + v + " 过大：控制台端口为 API 端口 + 5（上限 65535），API 端口最大 " + MAX_API_PORT;
        }
        int p = (int) v;
        int web = p + WEB_PORT_OFFSET;
        if (currentApiPort >= MIN_API_PORT && currentApiPort <= MAX_API_PORT) {
            int curWeb = currentApiPort + WEB_PORT_OFFSET;
            if (p != currentApiPort && (p == curWeb || web == currentApiPort)) {
                return "新 API 端口 " + p + "（或控制台端口 " + web + "）与当前控制台端口 " + curWeb
                        + " 重叠，请换用不重叠的端口";
            }
        }
        return null;
    }
}
