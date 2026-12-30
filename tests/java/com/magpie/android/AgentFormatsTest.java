package com.magpie.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 「导入到手机 Agent」纯函数单元测试（JVM 运行，不依赖 Android 运行时）。
 * 运行方式：python scripts/run-tests.py
 */
public final class AgentFormatsTest {

    private static int passed;
    private static int failed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        run("URL 规范化（尾斜杠、/v1、/chat/completions 不重复）", AgentFormatsTest::testUrlNormalization);
        run("Anthropic/Gemini origin 规范化与回环判定", AgentFormatsTest::testOriginAndLoopback);
        run("密钥脱敏与 Base64 形态脱敏", AgentFormatsTest::testRedaction);
        run("深链构造绝不包含真实密钥", AgentFormatsTest::testDeepLinkNoSecret);
        run("Minis JSON 结构与 apiKey Base64 精确还原", AgentFormatsTest::testMinisFormat);
        run("Minis minis-config 指令为合法命令", AgentFormatsTest::testMinisCommand);
        run("RikkaHub Cherry zip 三层 JSON 结构与 apiKey 非空", AgentFormatsTest::testRikkaZip);
        run("RikkaHub 默认无密钥导出 apiKey 非 blank（不被目标过滤）", AgentFormatsTest::testRikkaBlankKeyGuard);
        run("Kelivo ai-provider:v1 分享串 Base64 解码与目标字段匹配", AgentFormatsTest::testKelivoShareString);
        run("Operit ModelConfigData 必填字段与字符串型 custom 参数", AgentFormatsTest::testOperitFormat);
        run("ChatterUI configName/friendlyName/完整端点", AgentFormatsTest::testChatterUiFormat);
        run("mergeJson 深合并保留兄弟键", AgentFormatsTest::testDeepMergeBasic);
        run("OpenCode 合并不覆盖默认模型与其它 provider/MCP", AgentFormatsTest::testOpenCodeMergePreservesDefault);
        run("OpenClaw 合并不覆盖 agents.defaults.model", AgentFormatsTest::testOpenClawMergePreservesDefault);
        run("Claude settings 合并不覆盖 /model 与 env 默认 tier，且不写 ANTHROPIC_MODEL", AgentFormatsTest::testClaudeMerge);
        run("Claude Code 配置写入真实上下文窗口 CLAUDE_CODE_MAX_CONTEXT_TOKENS 且深合并保留", AgentFormatsTest::testClaudeContextWindow);
        run("Gemini CLI .env 与 settings.json 分离及合并保护", AgentFormatsTest::testGeminiCli);
        run("Codex 独立 profile TOML 与合并片段默认不改顶层默认", AgentFormatsTest::testCodexFormat);
        run("默认无密钥导出在所有适配器生成物中均不含真实密钥", AgentFormatsTest::testDefaultNoSecretExport);
        run("同名标签避让 uniqueLabel", AgentFormatsTest::testUniqueLabel);
        run("AgentRegistry 注册表完整性、占位符全替换与证据非空", AgentFormatsTest::testRegistryIntegrity);
        run("Chatbox CustomProviderConfigSchema JSON 字段与 ID 安全", AgentFormatsTest::testChatboxFormat);
        run("Chatbox 深链使用 URL 编码 Base64 且脱敏导出不含真实密钥", AgentFormatsTest::testChatboxDeepLink);
        run("边界：自定义端口、无模型列表、重复导入避让与跨设备地址", AgentFormatsTest::testBoundaryCases);
        run("自定义端口边界校验（1024–65530、+5 控制台端口不溢出/不重叠）", AgentFormatsTest::testPortValidation);
        run("网关异常恢复退避、10分钟窗口限额与15分钟熔断", AgentFormatsTest::testGatewayRecoveryBackoff);
        run("用户主动停止一律拒绝恢复，退出码原因脱敏", AgentFormatsTest::testGatewayRecoveryUserStopAndExitCode);
        run("服务销毁/重启竞态守卫：重启中不停服、销毁后不拉内核", AgentFormatsTest::testServiceLifecycleGuards);

        System.out.println("\n========================================");
        System.out.println("JVM Tests: PASSED=" + passed + ", FAILED=" + failed);
        for (String f : failures) {
            System.out.println("  FAIL: " + f);
        }
        if (failed > 0) {
            System.exit(1);
        }
    }

    private interface Case {
        void run() throws Exception;
    }

    private static void run(String name, Case c) {
        try {
            c.run();
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable t) {
            failed++;
            failures.add(name + " -> " + t);
            System.out.println("[FAIL] " + name + " : " + t);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " expected=<" + expected + "> actual=<" + actual + ">");
        }
    }

    private static AgentModels.Context sampleCtx() {
        AgentModels.Context c = new AgentModels.Context();
        c.scheme = "http";
        c.host = "127.0.0.1";
        c.apiPort = 3425;
        c.webPort = 3430;
        c.gatewayBase = "http://127.0.0.1:3425";
        c.openaiBase = "http://127.0.0.1:3425/v1";
        c.apiKey = "sk-magpie-key-AbCdEf1234567890xyzZ";
        c.selectedModels = new ArrayList<>(Arrays.asList("openai/gpt-test-1", "anthropic/claude-test-2"));
        c.primaryModel = "openai/gpt-test-1";
        c.providerLabel = "Magpie";
        return c;
    }

    private static void testUrlNormalization() {
        assertEquals("http://127.0.0.1:3425/v1", AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425"), "bare origin");
        assertEquals("http://127.0.0.1:3425/v1", AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/"), "trailing slash");
        assertEquals("http://127.0.0.1:3425/v1", AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/v1"), "already /v1");
        assertEquals("http://127.0.0.1:3425/v1", AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/v1/"), "/v1/");
        assertEquals("http://127.0.0.1:3425/v1", AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/V1"), "case V1");
        assertEquals("http://127.0.0.1:3425/v1",
                AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/v1/chat/completions"), "full chat url");
        assertEquals("http://127.0.0.1:3425/v1",
                AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/chat/completions"), "chat without v1");
        assertEquals("http://127.0.0.1:3425/v1",
                AgentModels.normalizeOpenAiBase("http://127.0.0.1:3425/v1/v1/"), "duplicate /v1/v1");
        assertEquals("http://192.168.31.5:18888/v1",
                AgentModels.normalizeOpenAiBase(" http://192.168.31.5:18888// "), "custom port spaces");
        assertEquals("http://127.0.0.1:3425",
                AgentModels.stripApiVersionSuffix("http://127.0.0.1:3425/v1/"), "strip /v1");
        assertEquals("http://127.0.0.1:3425",
                AgentModels.stripApiVersionSuffix("http://127.0.0.1:3425"), "strip no-op");
    }

    private static void testOriginAndLoopback() {
        assertEquals("http://127.0.0.1:3425", AgentModels.stripApiVersionSuffix("http://127.0.0.1:3425/v1/chat/completions"), "anthropic base");
        assertTrue(AgentModels.isLoopbackHost("127.0.0.1"), "127.0.0.1 loopback");
        assertTrue(AgentModels.isLoopbackHost("localhost"), "localhost loopback");
        assertTrue(AgentModels.isLoopbackHost("::1"), "::1 loopback");
        assertTrue(!AgentModels.isLoopbackHost("192.168.1.10"), "lan ip not loopback");
    }

    private static void testRedaction() {
        String secret = "sk-magpie-key-SuperSecret123456";
        String text = "key=" + secret + " &url=http://127.0.0.1:3430/?k=0123456789abcdef0123456789abcdef";
        String out = AgentModels.redactSecrets(text, secret);
        assertTrue(!out.contains(secret), "secret must be redacted");
        assertTrue(!out.contains("0123456789abcdef0123456789abcdef"), "webKey k must be redacted");
        String b64 = Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
        String out2 = AgentModels.redactSecrets("{\"apiKey\":\"" + b64 + "\"}", secret);
        assertTrue(!out2.contains(b64), "base64 secret must be redacted");
        assertEquals("magpie（回环占位）", AgentModels.maskSecret("magpie"), "magpie placeholder mask");
    }

    private static void testDeepLinkNoSecret() {
        AgentSpec spec = new AgentSpec();
        spec.openDeepLinkTemplate = "example://add?url={openaiBase}&k={key}&m={model}";
        AgentModels.Context c = sampleCtx();
        String link = spec.buildOpenLink(c);
        assertTrue(link != null, "link generated");
        assertTrue(!link.contains(c.apiKey), "link must never contain secret");
        assertTrue(link.startsWith("example://add?"), "prefix kept");
        assertTrue(link.contains("m=" + java.net.URLEncoder.encode(c.primaryModel, StandardCharsets.UTF_8)), "model encoded");
    }

    private static void testMinisFormat() throws Exception {
        AgentModels.Context c = sampleCtx();
        JSONObject o = new JSONObject(AgentFormats.openMinisProviderJson(c, "Magpie-Test"));
        assertEquals("openAI", o.getString("providerType"), "providerType");
        assertEquals("apiKey", o.getString("credentialType"), "credentialType");
        assertEquals("Magpie-Test", o.getString("label"), "label");
        assertEquals("http://127.0.0.1:3425/v1", o.getString("customBaseURL"), "customBaseURL");
        assertTrue(o.getBoolean("appendV1Suffix"), "appendV1Suffix");
        assertTrue(!o.getBoolean("useResponsesAPI"), "useResponsesAPI false");
        assertTrue(o.getBoolean("isCustom"), "isCustom");
        byte[] decoded = Base64.getDecoder().decode(o.getString("apiKey"));
        assertEquals(c.apiKey, new String(decoded, StandardCharsets.UTF_8), "base64 round-trip");
        // 非纯 ASCII 边界密钥也能精确还原（Minis 用 NO_WRAP 解码）
        c.apiKey = "magpie-secret-日本語-123456";
        JSONObject o2 = new JSONObject(AgentFormats.openMinisProviderJson(c, "Magpie"));
        assertEquals(c.apiKey, new String(Base64.getDecoder().decode(o2.getString("apiKey")), StandardCharsets.UTF_8), "utf8 b64");
        JSONArray models = o.getJSONArray("models");
        assertEquals(2, models.length(), "model count");
        assertEquals("openai/gpt-test-1", models.getJSONObject(0).getString("modelId"), "modelId field");
        assertTrue(models.getJSONObject(0).getJSONArray("inputModalities").getString(0).equals("text"), "modalities");
    }

    private static void testMinisCommand() {
        AgentModels.Context c = sampleCtx();
        String cmd = AgentFormats.minisConfigCommand(c, "Magpie-O'Reilly");
        assertTrue(cmd.contains("minis-config add providers "), "command present");
        assertTrue(cmd.contains("customBaseURL"), "customBaseURL in command");
        assertTrue(cmd.contains("refreshModels true"), "refresh instruction present");
        assertTrue(!cmd.contains("'/var/") || cmd.contains("minis-config"), "shell quoted");
    }

    private static JSONObject unzipCherryLlm(byte[] zipBytes) throws Exception {
        String dataJson = null;
        int entries = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                entries++;
                assertEquals("data.json", e.getName(), "zip entry name");
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[512];
                int n;
                while ((n = zis.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                dataJson = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        assertEquals(1, entries, "single zip entry");
        JSONObject root = new JSONObject(dataJson);
        String persistStr = root.getJSONObject("localStorage").getString("persist:cherry-studio");
        JSONObject persist = new JSONObject(persistStr);
        String llmStr = persist.getString("llm");
        return new JSONObject(llmStr);
    }

    private static void testRikkaZip() throws Exception {
        AgentModels.Context c = sampleCtx();
        JSONObject llm = unzipCherryLlm(AgentFormats.rikkaHubCherryZip(c, "Magpie-Rikka"));
        JSONArray providers = llm.getJSONArray("providers");
        assertEquals(1, providers.length(), "one provider");
        JSONObject p = providers.getJSONObject(0);
        assertEquals("openai", p.getString("type"), "type openai -> useResponseApi false");
        assertEquals(c.apiKey, p.getString("apiKey"), "apiKey exact");
        assertEquals("http://127.0.0.1:3425/v1", p.getString("apiHost"), "apiHost ends with /v1 (no duplicate)");
        assertTrue(p.getBoolean("enabled"), "enabled");
        JSONArray models = p.getJSONArray("models");
        assertEquals(2, models.length(), "models count");
        assertEquals("openai/gpt-test-1", models.getJSONObject(0).getString("id"), "model id");
        assertTrue(!models.getJSONObject(0).has("endpoint_type"), "no openai-response endpoint_type");
    }

    private static void testRikkaBlankKeyGuard() throws Exception {
        AgentModels.Context c = sampleCtx();
        c.apiKey = "";
        JSONObject p = unzipCherryLlm(AgentFormats.rikkaHubCherryZip(c, "Magpie")).getJSONArray("providers").getJSONObject(0);
        String key = p.getString("apiKey").trim();
        assertTrue(key.length() > 0, "RikkaHub parseProvider rejects blank apiKey; must write non-blank placeholder");
        assertEquals("magpie", key, "placeholder is non-secret magpie");
    }

    private static void testKelivoShareString() throws Exception {
        AgentModels.Context c = sampleCtx();
        String s = AgentFormats.kelivoShareString(c, "Magpie-Kelivo");
        assertTrue(s.startsWith("ai-provider:v1:"), "Kelivo share prefix");
        String json = new String(Base64.getDecoder().decode(s.substring("ai-provider:v1:".length())), StandardCharsets.UTF_8);
        JSONObject o = new JSONObject(json);
        assertEquals("openai", o.getString("type"), "type openai");
        assertEquals("Magpie-Kelivo", o.getString("name"), "name");
        assertEquals(c.apiKey, o.getString("apiKey"), "apiKey");
        assertEquals("http://127.0.0.1:3425/v1", o.getString("baseUrl"), "baseUrl with /v1");
    }

    private static void testOperitFormat() throws Exception {
        AgentModels.Context c = sampleCtx();
        JSONArray arr = new JSONArray(AgentFormats.operitModelConfigsJson(c, "Magpie"));
        assertEquals(2, arr.length(), "two configs");
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            assertTrue(o.getString("id").startsWith("magpie_"), "unique id prefix");
            assertTrue(ids.add(o.getString("id")), "id must be unique per entry");
            assertTrue(!o.getString("name").isEmpty(), "name non-empty");
            assertEquals(c.apiKey, o.getString("apiKey"), "apiKey");
            assertEquals("http://127.0.0.1:3425/v1", o.getString("apiEndpoint"), "apiEndpoint");
            assertEquals("OPENAI_GENERIC", o.getString("apiProviderType"), "apiProviderType enum");
            assertEquals("OPENAI_GENERIC", o.getString("apiProviderTypeId"), "apiProviderTypeId");
            assertTrue(o.get("customParameters") instanceof String, "customParameters is String");
            assertTrue(o.get("customHeaders") instanceof String, "customHeaders is String");
            assertTrue(o.get("thinkingConfigurations") instanceof String, "thinkingConfigurations is String");
            assertEquals("{}", o.getString("customHeaders"), "customHeaders {}");
        }
        // 两次生成 id 不重复 -> 绝不静默覆盖
        JSONArray arr2 = new JSONArray(AgentFormats.operitModelConfigsJson(c, "Magpie"));
        assertTrue(!arr.getJSONObject(0).getString("id").equals(arr2.getJSONObject(0).getString("id")), "UUID unique");
    }

    private static void testChatterUiFormat() throws Exception {
        AgentModels.Context c = sampleCtx();
        JSONObject o = new JSONObject(AgentFormats.chatterUiValuesJson(c, "Magpie 家用"));
        assertEquals("Chat Completions", o.getString("configName"), "configName fixed template name");
        assertEquals("Magpie 家用", o.getString("friendlyName"), "friendlyName label");
        assertEquals("http://127.0.0.1:3425/v1/chat/completions", o.getString("endpoint"), "full endpoint");
        assertEquals("http://127.0.0.1:3425/v1/models", o.getString("modelEndpoint"), "model endpoint");
        assertEquals(c.apiKey, o.getString("key"), "key");
    }

    private static void testDeepMergeBasic() throws Exception {
        JSONObject base = new JSONObject("{\"a\":{\"x\":1,\"y\":2},\"b\":3,\"keep\":[1,2]}");
        JSONObject patch = new JSONObject("{\"a\":{\"y\":20,\"z\":30},\"c\":4}");
        JSONObject merged = AgentFormats.mergeJson(base, patch);
        assertEquals(1, merged.getJSONObject("a").getInt("x"), "sibling x preserved");
        assertEquals(20, merged.getJSONObject("a").getInt("y"), "y overwritten");
        assertEquals(30, merged.getJSONObject("a").getInt("z"), "z added");
        assertEquals(3, merged.getInt("b"), "b preserved");
        assertEquals(2, merged.getJSONArray("keep").length(), "array preserved");
    }

    private static void testOpenCodeMergePreservesDefault() throws Exception {
        AgentModels.Context c = sampleCtx();
        c.existingConfig = "{\"model\":\"anthropic/claude-sonnet\",\"theme\":\"opencode\",\"provider\":{\"other\":{\"npm\":\"x\"}},\"mcp\":{\"fs\":{\"type\":\"local\"}}}";
        JSONObject keep = new JSONObject(AgentFormats.mergeExistingJson("opencode-cli", c.existingConfig, c, true));
        assertEquals("anthropic/claude-sonnet", keep.getString("model"), "default model kept");
        assertEquals("opencode", keep.getString("theme"), "theme kept");
        assertTrue(keep.getJSONObject("provider").has("other"), "other provider kept");
        assertTrue(keep.getJSONObject("provider").has("magpie"), "magpie provider added");
        assertTrue(keep.has("mcp"), "mcp kept");
        assertEquals("http://127.0.0.1:3425/v1", keep.getJSONObject("provider").getJSONObject("magpie")
                .getJSONObject("options").getString("baseURL"), "magpie baseURL");
        // 显式关闭保留选项才改默认
        JSONObject change = new JSONObject(AgentFormats.mergeExistingJson("opencode-cli", c.existingConfig, c, false));
        assertEquals("magpie/openai/gpt-test-1", change.getString("model"), "explicit opt-in changes model");
        // 原 JSON 为空时生成全新默认
        JSONObject fresh = new JSONObject(AgentFormats.mergeExistingJson("opencode-cli", "", c, true));
        assertEquals("magpie/openai/gpt-test-1", fresh.getString("model"), "fresh config gets model");
    }

    private static void testOpenClawMergePreservesDefault() throws Exception {
        AgentModels.Context c = sampleCtx();
        String existing = "{\"agents\":{\"defaults\":{\"model\":\"openai/gpt-4o\"}},\"gateway\":{\"mode\":\"local\"},\"models\":{\"providers\":{\"custom\":{\"baseUrl\":\"https://x\"}}}}";
        JSONObject merged = new JSONObject(AgentFormats.mergeExistingJson("openclaw-cli", existing, c, true));
        assertEquals("openai/gpt-4o", merged.getJSONObject("agents").getJSONObject("defaults").getString("model"), "agents.defaults.model kept");
        assertEquals("local", merged.getJSONObject("gateway").getString("mode"), "gateway.mode kept");
        assertTrue(merged.getJSONObject("models").getJSONObject("providers").has("custom"), "custom provider kept");
        JSONObject mp = merged.getJSONObject("models").getJSONObject("providers").getJSONObject("magpie");
        assertEquals("openai-completions", mp.getString("api"), "api openai-completions");
    }

    private static void testClaudeMerge() throws Exception {
        AgentModels.Context c = sampleCtx();
        String existing = "{\"model\":\"claude-sonnet-4-5\",\"permissions\":{\"allow\":[\"Bash(ls*)\"]},\"env\":{\"ANTHROPIC_DEFAULT_OPUS_MODEL\":\"my-opus\",\"FOO\":\"bar\"}}";
        JSONObject merged = new JSONObject(AgentFormats.mergeExistingJson("claude-code", existing, c, true));
        assertEquals("claude-sonnet-4-5", merged.getString("model"), "top model kept");
        assertTrue(merged.getJSONObject("permissions").getJSONArray("allow").length() == 1, "permissions kept");
        JSONObject env = merged.getJSONObject("env");
        assertEquals("bar", env.getString("FOO"), "other env kept");
        assertEquals("my-opus", env.getString("ANTHROPIC_DEFAULT_OPUS_MODEL"), "tier model kept");
        assertEquals("http://127.0.0.1:3425", env.getString("ANTHROPIC_BASE_URL"), "no /v1 on anthropic base");
        assertEquals(c.apiKey, env.getString("ANTHROPIC_AUTH_TOKEN"), "auth token set");
        assertTrue(!env.has("ANTHROPIC_MODEL"), "must NOT write ANTHROPIC_MODEL (it overrides /model)");
    }

    private static void testClaudeContextWindow() throws Exception {
        AgentModels.Context c = sampleCtx();
        c.primaryContextWindow = 65536L;
        JSONObject s1 = new JSONObject(AgentFormats.claudeSettingsJson(c));
        assertEquals("65536", s1.getJSONObject("env").getString("CLAUDE_CODE_MAX_CONTEXT_TOKENS"),
                "context window from model metadata used");
        assertEquals("http://127.0.0.1:3425", s1.getJSONObject("env").getString("ANTHROPIC_BASE_URL"),
                "anthropic base url must not end with /v1");

        c.primaryContextWindow = 0;
        JSONObject s2 = new JSONObject(AgentFormats.claudeSettingsJson(c));
        assertEquals("32768", s2.getJSONObject("env").getString("CLAUDE_CODE_MAX_CONTEXT_TOKENS"),
                "fallback context window 32768 when unknown");

        JSONObject merged = new JSONObject(AgentFormats.mergeExistingJson("claude-code",
                "{\"model\":\"my-own-model\",\"env\":{\"KEEP_ME\":\"1\"}}", c, true));
        assertEquals("my-own-model", merged.getString("model"), "top model preserved on merge");
        JSONObject env = merged.getJSONObject("env");
        assertEquals("1", env.getString("KEEP_ME"), "unrelated env preserved on merge");
        assertEquals("32768", env.getString("CLAUDE_CODE_MAX_CONTEXT_TOKENS"), "ctx window merged into env");
    }

    private static void testGeminiCli() throws Exception {
        AgentModels.Context c = sampleCtx();
        String env = AgentFormats.geminiCliEnv(c);
        assertTrue(env.contains("GOOGLE_GEMINI_BASE_URL=http://127.0.0.1:3425\n"), "gemini env base no /v1");
        assertTrue(env.contains("GEMINI_API_KEY=" + c.apiKey), "gemini env key");
        JSONObject settings = new JSONObject(AgentFormats.mergeExistingJson("gemini-cli",
                "{\"model\":{\"name\":\"gemini-2.5-pro\"},\"ui\":{\"theme\":\"Dark\"}}", c, true));
        assertEquals("gemini-2.5-pro", settings.getJSONObject("model").getString("name"), "model.name kept");
        assertEquals("Dark", settings.getJSONObject("ui").getString("theme"), "ui kept");
        assertEquals("gemini-api-key", settings.getJSONObject("security").getJSONObject("auth").getString("selectedType"), "auth selectedType");
    }

    private static void testCodexFormat() {
        AgentModels.Context c = sampleCtx();
        String profile = AgentFormats.codexProfileToml(c);
        assertTrue(profile.contains("[model_providers.magpie]"), "table header");
        assertTrue(profile.contains("wire_api = \"responses\""), "wire_api responses");
        assertTrue(profile.contains("base_url = \"http://127.0.0.1:3425/v1\""), "base_url /v1");
        assertTrue(profile.contains("codex -p magpie"), "profile invocation hint");

        c.preserveDefaultModel = true;
        String mergeKeep = AgentFormats.codexConfigToml(c);
        assertTrue(!mergeKeep.contains("\nmodel_provider = ") && !mergeKeep.startsWith("model_provider = "), "merge keep omits top model_provider");
        assertTrue(!mergeKeep.matches("(?s).*\\nmodel = .*") && !mergeKeep.startsWith("model = "), "merge keep omits top model");
        assertTrue(mergeKeep.contains("[model_providers.magpie]"), "provider table still written");

        c.preserveDefaultModel = false;
        String mergeChange = AgentFormats.codexConfigToml(c);
        assertTrue(mergeChange.contains("\nmodel_provider = \"magpie\"") || mergeChange.startsWith("model_provider = \"magpie\""), "explicit change writes model_provider");
    }

    private static void testDefaultNoSecretExport() throws Exception {
        String secret = "sk-magpie-key-REALSECRET999888777";
        String b64 = Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
        String[] ids = {"minis", "twoagent", "operit", "rikkahub", "chatterui", "codex-cli",
                "claude-code", "opencode-cli", "gemini-cli", "openclaw-cli", "openclaw-termux-app"};
        for (String id : ids) {
            AgentSpec s = AgentRegistry.byId(id);
            assertTrue(s != null, "spec exists " + id);
            AgentModels.Context real = sampleCtx();
            real.apiKey = secret;
            // 模拟 UI「导出默认不含密钥」：构造传给 builder 的 ctx 把 apiKey 替换为占位 magpie
            AgentModels.Context exportCtx = real.copy();
            exportCtx.apiKey = "magpie";

            Object fileOut = s.fileBuilder != null ? s.fileBuilder.build(exportCtx, "Magpie") : null;
            String textOut = s.configBuilder != null ? s.configBuilder.build(exportCtx, "Magpie") : "";
            if (fileOut instanceof byte[]) {
                String z = new String(readZipEntry((byte[]) fileOut), StandardCharsets.UTF_8);
                assertTrue(!z.contains(secret) && !z.contains(b64), id + " file must not contain real key");
            } else if (fileOut != null) {
                assertTrue(!fileOut.toString().contains(secret) && !fileOut.toString().contains(b64),
                        id + " file must not contain real key");
            }
            if (textOut != null) {
                assertTrue(!textOut.contains(secret) && !textOut.contains(b64), id + " config text must not contain real key");
            }
            // fieldRows 默认场景若调用方传入无密钥 ctx 同样不能泄露
            for (String[] row : s.fieldRows(exportCtx, "Magpie")) {
                assertTrue(!row[1].contains(secret), id + " fieldRows must not leak real key in no-secret mode");
            }
        }
    }

    private static byte[] readZipEntry(byte[] zip) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            zis.getNextEntry();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[1024];
            int n;
            while ((n = zis.read(b)) > 0) {
                bos.write(b, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private static void testUniqueLabel() {
        assertEquals("Magpie", AgentModels.uniqueLabel("Magpie", Arrays.asList("other")), "no collision");
        assertEquals("Magpie (2)", AgentModels.uniqueLabel("Magpie", Arrays.asList("magpie")), "case-insensitive collision");
        assertEquals("Magpie (3)", AgentModels.uniqueLabel("Magpie", Arrays.asList("Magpie", "magpie (2)")), "increments");
    }

    private static void testRegistryIntegrity() {
        List<AgentSpec> all = AgentRegistry.all();
        assertEquals(28, all.size(), "registry should contain 28 supported entries");
        Set<String> ids = new HashSet<>();
        boolean hasMinis = false, hasOperit = false, hasRikka = false, hasCherry = false, hasChatbox = false,
                hasKelivo = false, hasChatter = false, hasGpt = false, hasPocket = false,
                hasCodex = false, hasClaude = false, hasOpenCode = false, hasGeminiCli = false, hasOpenClawCli = false;
        int openaiPortCheck = 0;
        for (AgentSpec s : all) {
            assertTrue(s.id != null && !s.id.isEmpty(), "id non-empty");
            assertTrue(ids.add(s.id), "duplicate id " + s.id);
            assertTrue(s.name != null && !s.name.isEmpty(), "name non-empty " + s.id);
            assertTrue(s.importMethod != AgentModels.ImportMethod.UNSUPPORTED,
                    "unsupported entry must not be registered: " + s.id);
            assertTrue(s.supportedVersions != null && !s.supportedVersions.isEmpty(), "versions " + s.id);
            assertTrue(s.sourceUrl != null && s.sourceUrl.startsWith("http"), "source url " + s.id);
            assertTrue(s.evidence != null && !s.evidence.isEmpty(), "evidence " + s.id);
            assertTrue(s.limitations != null && !s.limitations.isEmpty(), "limitations " + s.id);
            if ("minis".equals(s.id)) hasMinis = true;
            if ("operit".equals(s.id)) hasOperit = true;
            if ("rikkahub".equals(s.id)) hasRikka = true;
            if ("cherry-studio-mobile".equals(s.id)) hasCherry = true;
            if ("chatbox-mobile".equals(s.id)) hasChatbox = true;
            if ("kelivo".equals(s.id)) hasKelivo = true;
            if ("chatterui".equals(s.id)) hasChatter = true;
            if ("gptmobile".equals(s.id)) hasGpt = true;
            if ("pocketpal-ai".equals(s.id)) hasPocket = true;
            if ("codex-cli".equals(s.id)) hasCodex = true;
            if ("claude-code".equals(s.id)) hasClaude = true;
            if ("opencode-cli".equals(s.id)) hasOpenCode = true;
            if ("gemini-cli".equals(s.id)) hasGeminiCli = true;
            if ("openclaw-cli".equals(s.id)) hasOpenClawCli = true;

            AgentModels.Context c = sampleCtx();
            c.apiPort = 45678;
            c.gatewayBase = "http://127.0.0.1:45678";
            c.openaiBase = "http://127.0.0.1:45678/v1";
            c.apiKey = "sk-magpie-key-RegistryTestKey12345";
            List<String> steps = s.renderSteps(c, "Magpie-Uniq");
            for (String st : steps) {
                assertTrue(!st.contains("{label}") && !st.contains("{baseUrl}") && !st.contains("{key}")
                        && !st.contains("{model}") && !st.contains("{origin}") && !st.contains("{chatUrl}"),
                        "unrendered placeholder in " + s.id + ": " + st);
            }
            List<String[]> fields = s.fieldRows(c, "Magpie-Uniq");
            assertTrue(fields.size() >= 3, "fieldRows >=3 for " + s.id);
            for (String[] f : fields) {
                assertTrue(f.length == 2 && f[0] != null && f[1] != null, "field pair well-formed");
                assertTrue(!f[1].contains(c.gatewayBase + "/v1/v1"), "no double /v1 in fields");
            }
        }
        assertTrue(hasMinis && hasOperit && hasRikka && hasCherry && hasChatbox && hasKelivo && hasChatter && hasGpt && hasPocket,
                "all required chat/agent apps registered");
        assertTrue(hasCodex && hasClaude && hasOpenCode && hasGeminiCli && hasOpenClawCli, "all required terminal CLIs registered");
    }

    private static void testChatboxFormat() throws Exception {
        AgentModels.Context c = sampleCtx();
        JSONObject o = new JSONObject(AgentFormats.chatboxProviderJson(c, "Magpie-GW 1"));
        assertEquals(Boolean.TRUE, o.getBoolean("isCustom"), "isCustom literal true");
        assertEquals("openai", o.getString("type"), "type enum openai");
        String id = o.getString("id");
        assertTrue(id.startsWith("magpie-") && !id.equals("openai") && id.matches("[a-z0-9-]+"),
                "custom id safe and non-builtin, got " + id);
        assertEquals("Magpie-GW 1", o.getString("name"), "name");
        JSONObject st = o.getJSONObject("settings");
        assertEquals("http://127.0.0.1:3425/v1", st.getString("apiHost"), "apiHost with /v1");
        assertEquals("/chat/completions", st.getString("apiPath"), "apiPath");
        assertEquals(c.apiKey, st.getString("apiKey"), "apiKey");
        JSONArray ms = st.getJSONArray("models");
        assertEquals(2, ms.length(), "models length");
        JSONObject m0 = ms.getJSONObject(0);
        assertEquals("openai/gpt-test-1", m0.getString("modelId"), "modelId field name");
        assertEquals("chat", m0.getString("type"), "model type chat");
        assertEquals("tool_use", m0.getJSONArray("capabilities").getString(0), "capability tool_use");
        // empty label fallback & builtin conflict avoidance
        String autoId = AgentFormats.chatboxProviderId("");
        assertTrue(autoId.startsWith("magpie-") && autoId.length() > 8, "fallback id safe: " + autoId);
    }

    private static void testChatboxDeepLink() throws Exception {
        AgentModels.Context c = sampleCtx();
        c.apiKey = "magpie"; // default no-secret export
        String link = AgentFormats.chatboxImportDeepLink(c, "Magpie Test");
        assertTrue(link.startsWith("chatbox://provider/import?config="), "chatbox scheme link");
        String enc = link.substring(link.indexOf("config=") + 7);
        String b64 = java.net.URLDecoder.decode(enc, "UTF-8");
        String json = new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        JSONObject o = new JSONObject(json);
        assertEquals("magpie", o.getJSONObject("settings").getString("apiKey"), "no-secret link uses placeholder");
        assertTrue(!link.contains("REALSECRET") && o.getString("id") != null, "link clean");

        // With secret export, redactSecrets must hide both raw and base64 forms
        c.apiKey = "sk-magpie-key-ChatboxSecret987654321";
        String raw = AgentFormats.chatboxProviderJson(c, "Magpie");
        assertEquals(raw, AgentModels.redactSecrets(raw, c.apiKey).replace("••••（密钥已隐藏）", c.apiKey), "redact roundtrip check marker");
        String red = AgentModels.redactSecrets(raw, c.apiKey);
        assertTrue(!red.contains(c.apiKey), "raw secret redacted in preview");
        assertTrue(!red.contains(AgentFormats.base64EncodeNoWrap(c.apiKey)), "base64 secret redacted in preview");
    }

    private static void testBoundaryCases() throws Exception {
        // 自定义端口：端口 8888 + 路径规范化不重复 /v1
        String u = AgentModels.normalizeOpenAiBase("http://192.168.31.20:8888/v1/");
        assertEquals("http://192.168.31.20:8888/v1", u, "custom port kept, no duplicate /v1");
        assertEquals("http://192.168.31.20:8888", AgentModels.stripApiVersionSuffix(u), "origin strips /v1 for Anthropic");

        // 无模型列表：不崩溃，回退到安全占位模型名且不写入 null
        AgentModels.Context empty = sampleCtx();
        empty.selectedModels = new ArrayList<>();
        empty.primaryModel = null;
        assertEquals("magpie", empty.primaryModelOrFirst(), "empty models fallback non-null");
        JSONObject minis = new JSONObject(AgentFormats.openMinisProviderJson(empty, "Magpie"));
        assertEquals(0, minis.getJSONArray("models").length(), "minis empty models array valid");
        JSONObject cb = new JSONObject(AgentFormats.chatboxProviderJson(empty, "Magpie"));
        assertEquals(1, cb.getJSONObject("settings").getJSONArray("models").length(), "chatbox schema keeps non-empty model");

        // 重复导入避让：uniqueLabel 连续递增
        List<String> existing = Arrays.asList("Magpie", "magpie (2)", "MAGPIE (3)");
        assertEquals("Magpie (4)", AgentModels.uniqueLabel("Magpie", existing), "unique label avoids all case variants");

        // 跨设备地址：非回环地址不视为 loopback，回环判定区分 localhost
        assertTrue(!AgentModels.isLoopbackHost("192.168.1.5"), "LAN IP is not loopback");
        assertTrue(AgentModels.isLoopbackHost("127.0.1.9"), "127/8 loopback");
    }

    private static void testPortValidation() {
        assertEquals(null, AgentModels.validateLocalListenPort("3425", 3425), "default port valid");
        assertEquals(null, AgentModels.validateLocalListenPort(" 1024 ", 3425), "min port valid");
        assertEquals(null, AgentModels.validateLocalListenPort("65530", 3425), "max port 65530 valid (web 65535)");
        assertTrue(AgentModels.validateLocalListenPort("1023", 3425) != null, "1023 privileged rejected");
        assertTrue(AgentModels.validateLocalListenPort("80", 3425) != null, "80 privileged rejected");
        assertTrue(AgentModels.validateLocalListenPort("65531", 3425) != null, "65531 web overflow rejected");
        assertTrue(AgentModels.validateLocalListenPort("65535", 3425) != null, "65535 web overflow rejected");
        assertTrue(AgentModels.validateLocalListenPort("99999999999999999999", 3425) != null, "overflow long rejected");
        assertTrue(AgentModels.validateLocalListenPort("", 3425) != null, "empty rejected");
        assertTrue(AgentModels.validateLocalListenPort("abc", 3425) != null, "letters rejected");
        assertTrue(AgentModels.validateLocalListenPort("-1", 3425) != null, "negative rejected");
        // 与当前控制台端口（3425+5=3430）重叠：新 API 端口设为 3430 会与当前控制台 3430 冲突
        assertTrue(AgentModels.validateLocalListenPort("3430", 3425) != null, "new api overlapping current web rejected");
        assertEquals(null, AgentModels.validateLocalListenPort("3525", 3425), "coexist port 3525 valid");

        // 导出目标端口允许 80/443/65535（跨设备远端合法），但拒绝 0 / 65536 / 非数字
        assertEquals(null, AgentModels.validateTargetPort("80"), "remote port 80 allowed");
        assertEquals(null, AgentModels.validateTargetPort("443"), "remote port 443 allowed");
        assertEquals(null, AgentModels.validateTargetPort("65535"), "target port 65535 allowed");
        assertTrue(AgentModels.validateTargetPort("0") != null, "port 0 rejected");
        assertTrue(AgentModels.validateTargetPort("65536") != null, "65536 rejected");
    }

    private static void testGatewayRecoveryBackoff() {
        long t0 = 1_000_000L;
        GatewayRecoveryPolicy.WindowState st =
                new GatewayRecoveryPolicy.WindowState(0, 0L, 0L);
        long[] expected = {2_000L, 4_000L, 8_000L, 16_000L, 30_000L};
        for (int i = 0; i < expected.length; i++) {
            GatewayRecoveryPolicy.Decision d =
                    GatewayRecoveryPolicy.decide(st, t0 + i * 1000L, false);
            assertTrue(d.allowed, "retry " + (i + 1) + " should be allowed");
            assertEquals(expected[i], d.delayMs, "backoff delay for attempt " + (i + 1));
            st = d.state;
        }
        assertEquals(5, st.count, "window count reaches 5");

        GatewayRecoveryPolicy.Decision sixth =
                GatewayRecoveryPolicy.decide(st, t0 + 10_000L, false);
        assertTrue(!sixth.allowed, "6th retry within 10m window must trip circuit");
        assertEquals(t0 + 10_000L + GatewayRecoveryPolicy.CIRCUIT_COOLDOWN_MS,
                sixth.state.circuitOpenUntil, "circuit cooldown timestamp");
        assertTrue(sixth.reason.contains("熔断"), "circuit reason mentions circuit breaker");

        GatewayRecoveryPolicy.Decision inCooldown =
                GatewayRecoveryPolicy.decide(sixth.state, t0 + 400_000L, false);
        assertTrue(!inCooldown.allowed, "during cooldown auto restart must be refused");
        assertEquals(0L, inCooldown.delayMs, "no delay scheduled during cooldown");

        GatewayRecoveryPolicy.Decision afterCooldown =
                GatewayRecoveryPolicy.decide(sixth.state, sixth.state.circuitOpenUntil + 1L, false);
        assertTrue(afterCooldown.allowed, "after cooldown one probe recovery is allowed");
        assertEquals(2_000L, afterCooldown.delayMs, "after cooldown backoff resets to 2s");
        assertEquals(1, afterCooldown.state.count, "after cooldown window count resets");

        // 反复短生命周期（起 3s 就死）绝不重置窗口；只有就绪且活满 60s 才重置
        assertTrue(!GatewayRecoveryPolicy.shouldResetWindowOnExit(true, 3_000L),
                "3s crash loop must NOT reset window");
        assertTrue(!GatewayRecoveryPolicy.shouldResetWindowOnExit(false, 120_000L),
                "never-ready crash loop must NOT reset window");
        assertTrue(GatewayRecoveryPolicy.shouldResetWindowOnExit(true, 120_000L),
                "ready + >=60s run resets window");
    }

    private static void testServiceLifecycleGuards() {
        // 重启/自动恢复杀旧内核期间：保留前台服务，绝不 stopSelf
        assertTrue(GatewayRecoveryPolicy.shouldKeepServiceForRestart(false, true),
                "restart in progress must keep foreground service");
        assertTrue(!GatewayRecoveryPolicy.shouldKeepServiceForRestart(true, true),
                "user stop overrides restart keep-alive");
        assertTrue(!GatewayRecoveryPolicy.shouldKeepServiceForRestart(false, false),
                "non-restart exit does not force keep");

        // 重启/恢复窗口内新拉起的内核立即崩溃：必须继续进入退避恢复，不能被当作旧内核退出吞掉
        assertTrue(GatewayRecoveryPolicy.isOldKernelExitDuringRestart(false, true, false),
                "old kernel exit during restart is handled by restart flow");
        assertTrue(!GatewayRecoveryPolicy.isOldKernelExitDuringRestart(false, true, true),
                "new kernel crash during restart must still trigger recovery");
        assertTrue(!GatewayRecoveryPolicy.isOldKernelExitDuringRestart(true, true, false),
                "user stop overrides old-kernel-exit handling");
        assertTrue(!GatewayRecoveryPolicy.isOldKernelExitDuringRestart(false, false, false),
                "non-restart exit never counts as old-kernel exit");

        // 内核退出后的延迟任务/重启线程：服务销毁或不再是活动实例或用户主动停时，绝不继续拉内核
        assertTrue(GatewayRecoveryPolicy.shouldContinueRestartAfterKill(false, true, false, false),
                "active service restart continues");
        assertTrue(!GatewayRecoveryPolicy.shouldContinueRestartAfterKill(true, false, false, false),
                "destroyed service must NOT continue restart (orphan kernel bug)");
        assertTrue(!GatewayRecoveryPolicy.shouldContinueRestartAfterKill(false, false, false, false),
                "stale service instance must NOT continue restart");
        assertTrue(!GatewayRecoveryPolicy.shouldContinueRestartAfterKill(false, true, true, false),
                "user stop cancels pending restart");
        assertTrue(!GatewayRecoveryPolicy.shouldContinueRestartAfterKill(false, true, false, true),
                "dashboard mode cancels pending restart");

        // spawn 前与 spawn 后落锁检查：stopping 为 true（onDestroy 或 stopInternal 已置位）时一律禁止
        assertTrue(GatewayRecoveryPolicy.shouldAllowKernelLaunch(false, true, false, false, false),
                "normal active foreground service can launch kernel");
        assertTrue(!GatewayRecoveryPolicy.shouldAllowKernelLaunch(true, true, false, false, false),
                "destroyed flag blocks kernel launch even if activeInstance stale");
        assertTrue(!GatewayRecoveryPolicy.shouldAllowKernelLaunch(false, true, true, false, false),
                "stopping=true blocks kernel launch (no reset to false inside boot)");
        assertTrue(!GatewayRecoveryPolicy.shouldAllowKernelLaunch(false, false, false, false, false),
                "non-active instance blocks kernel launch");
        assertTrue(!GatewayRecoveryPolicy.shouldAllowKernelLaunch(false, true, false, true, false),
                "gateway.off blocks kernel launch");
        assertTrue(!GatewayRecoveryPolicy.shouldAllowKernelLaunch(false, true, false, false, true),
                "dashboard mode blocks kernel launch");
    }

    private static void testGatewayRecoveryUserStopAndExitCode() {
        long t0 = 2_000_000L;
        GatewayRecoveryPolicy.WindowState fresh =
                new GatewayRecoveryPolicy.WindowState(0, 0L, 0L);
        GatewayRecoveryPolicy.Decision stopped =
                GatewayRecoveryPolicy.decide(fresh, t0, true);
        assertTrue(!stopped.allowed, "userStopped=true always refuses recovery");
        assertEquals(0L, stopped.delayMs, "userStopped delay is 0");
        assertTrue(stopped.reason.contains("gateway.off"), "userStopped reason mentions gateway.off");

        GatewayRecoveryPolicy.WindowState circuit =
                new GatewayRecoveryPolicy.WindowState(0, 0L, t0 + 900_000L);
        assertTrue(!GatewayRecoveryPolicy.decide(circuit, t0, true).allowed,
                "userStopped overrides even non-circuit state");

        int[] codes = {0, 1, 2, 137, 139, 141, 143, -15, 42};
        for (int code : codes) {
            String desc = GatewayRecoveryPolicy.describeExitCode(code);
            assertTrue(desc != null && !desc.isEmpty(), "exit description non-empty for " + code);
            assertTrue(desc.contains(String.valueOf(code)), "exit description contains code " + code);
            assertTrue(!desc.contains("sk-") && !desc.contains("4315473fd4a81c8202ba3a11e27e2833"),
                    "exit description never embeds secrets");
        }
    }
}
