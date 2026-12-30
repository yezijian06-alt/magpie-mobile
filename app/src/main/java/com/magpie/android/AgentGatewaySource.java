package com.magpie.android;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入中心的网关数据源与密钥管理。
 *
 * <p>安全约束：
 * <ul>
 *   <li>只读取网关自身端口、模型目录与网关密钥（caller-keys.json 的 secret 字段），
 *       绝不读取或导出上游供应商 API Key、OAuth token、Cookie 或签名私钥。</li>
 *   <li>优先使用可通过内核 API 单独撤销的客户端专用网关密钥（magpie gateway-key）。</li>
 *   <li>密钥不写日志、不进 URL、不打分析数据。</li>
 * </ul>
 */
public final class AgentGatewaySource {

    private AgentGatewaySource() {
    }

    public static String browserHost(Context ctx) {
        return Prefs.browserHost(ctx);
    }

    public static AgentModels.Context buildBaseContext(Context ctx, String hostOverride, int portOverride) {
        AgentModels.Context c = new AgentModels.Context();
        String host = (hostOverride == null || hostOverride.trim().isEmpty())
                ? "127.0.0.1" : hostOverride.trim();
        int port = portOverride > 0 ? portOverride : GatewayService.gatewayPort(ctx);
        c.host = host;
        c.apiPort = port;
        c.webPort = GatewayService.webPort(ctx);
        c.scheme = "http";
        c.gatewayBase = "http://" + host + ":" + port;
        c.openaiBase = "http://" + host + ":" + port + "/v1";
        c.keyOption = new AgentModels.KeyOption("", "本机回环默认（免鉴权）",
                "magpie", "magpie（回环占位）", false, "仅同机回环免鉴权时可用");
        c.apiKey = "magpie";
        return c;
    }

    public static boolean isGatewayRunning(Context ctx) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            // 主线程绝不发起同步 HTTP（会抛 NetworkOnMainThreadException）：读 /proc/net/tcp 监听标志
            int port = GatewayService.gatewayPort(ctx);
            return portReachableQuick(port) || portReachableQuick(GatewayService.webPort(ctx));
        }
        if (Prefs.dashboardActive(ctx)) {
            return true;
        }
        try {
            return GatewayService.gatewayIsOursPublic(ctx, GatewayService.webPort(ctx))
                    || AgentGatewaySource.portReachable(browserHost(ctx), GatewayService.gatewayPort(ctx), 600);
        } catch (Throwable t) {
            try {
                return portReachable(browserHost(ctx), GatewayService.webPort(ctx), 800);
            } catch (Throwable e) {
                return false;
            }
        }
    }

    private static boolean portReachableQuick(int port) {
        // Go 在 Android 上常把 127.0.0.1 监听放进 IPv4-mapped IPv6 双栈 socket（出现在 /proc/net/tcp6 而非 tcp），
        // 因此两张表都要按 st=0A 精确匹配 local_port 末列，不能只做字符串包含匹配。
        String suffix = String.format(java.util.Locale.US, ":%04X", port);
        for (String f : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            java.io.BufferedReader r = null;
            try {
                r = new java.io.BufferedReader(new java.io.FileReader(f));
                String line;
                while ((line = r.readLine()) != null) {
                    String t = line.trim();
                    if (!t.contains("0A")) {
                        continue;
                    }
                    String[] cols = t.split("\\s+");
                    if (cols.length >= 4 && cols[3].equals("0A")
                            && cols[1].toUpperCase(java.util.Locale.US).endsWith(suffix)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (r != null) {
                    try { r.close(); } catch (Throwable ignored) {}
                }
            }
        }
        return false;
    }

    public static boolean portReachable(String host, int port, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (s != null) {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }
    }

    /** 拉取网关密钥列表（合并内核 API 的名字/停用状态与本地 caller-keys.json 的 secret）。 */
    public static List<AgentModels.KeyOption> listGatewayKeys(Context ctx) {
        Map<String, AgentModels.KeyOption> byId = new LinkedHashMap<>();
        File f = GatewayService.callerKeysFile(ctx);
        if (f.isFile()) {
            try {
                String txt = readAll(new FileInputStream(f));
                JSONArray arr = new JSONArray(txt);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject k = arr.optJSONObject(i);
                    if (k == null) {
                        continue;
                    }
                    String id = k.optString("id", "");
                    String secret = k.optString("secret", "");
                    boolean off = k.optBoolean("off", false) || secret.startsWith("sk-magpie-revoked-");
                    if (id.isEmpty() || off || secret.isEmpty()) {
                        continue;
                    }
                    String name = k.optString("name", "网关密钥");
                    boolean isLan = k.optBoolean("lan", false);
                    String scope = isLan ? "局域网共享默认密钥（会随共享密钥轮换）" : "网关密钥 · 可单独撤销";
                    byId.put(id, new AgentModels.KeyOption(id, name, secret,
                            AgentModels.maskSecret(secret), true, scope));
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            MagpieApi.Result r = MagpieApi.get(ctx, "/api/caller-keys", 2000, 5000);
            JSONObject j = r != null && r.ok() ? r.json() : null;
            JSONArray keys = j != null ? j.optJSONArray("keys") : null;
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    JSONObject k = keys.optJSONObject(i);
                    if (k == null || k.optBoolean("off", false)) {
                        continue;
                    }
                    String id = k.optString("id", "");
                    String masked = k.optString("masked", "");
                    String name = k.optString("name", "网关密钥");
                    AgentModels.KeyOption existing = byId.get(id);
                    if (existing != null) {
                        byId.put(id, new AgentModels.KeyOption(id, name, existing.secret,
                                existing.masked, true, existing.scopeLabel));
                    } else if (!masked.isEmpty()) {
                        byId.put(id, new AgentModels.KeyOption(id, name, "", masked,
                                true, "明文不可读，需重新生成/轮换后才能自动填充"));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        List<AgentModels.KeyOption> out = new ArrayList<>();
        List<AgentModels.KeyOption> dedicated = new ArrayList<>();
        List<AgentModels.KeyOption> lanKeys = new ArrayList<>();
        for (AgentModels.KeyOption o : byId.values()) {
            if (o.scopeLabel.startsWith("局域网")) {
                lanKeys.add(o);
            } else {
                dedicated.add(o);
            }
        }
        out.addAll(dedicated);
        out.addAll(lanKeys);
        out.add(new AgentModels.KeyOption("", "本机回环占位（magpie）", "magpie",
                "magpie（本机回环免鉴权）", false,
                "适用于 127.0.0.1 且网关免鉴权时；若开启 LAN/鉴权或跨设备请用上方专用密钥"));
        return out;
    }

    /** 通过内核官方 API 为某目标创建独立的客户端专用网关密钥，可按需限制可用模型范围。 */
    public static AgentModels.KeyOption createDedicatedKey(Context ctx, String name,
                                                           List<String> restrictModels) throws Exception {
        JSONObject body = new JSONObject().put("name", name);
        MagpieApi.Result r = MagpieApi.post(ctx, "/api/caller-keys/add-key", body.toString(), 15000);
        if (r == null || !r.ok()) {
            throw new Exception(r != null ? r.why() : "无法连接网关内核 API");
        }
        JSONObject j = r.json();
        String secret = j != null ? j.optString("secret", "") : "";
        String id = "";
        JSONArray keys = j != null ? j.optJSONArray("keys") : null;
        if (keys != null) {
            for (int i = keys.length() - 1; i >= 0; i--) {
                JSONObject k = keys.optJSONObject(i);
                if (k != null && name.equals(k.optString("name"))) {
                    id = k.optString("id");
                    break;
                }
            }
        }
        if (secret.isEmpty()) {
            throw new Exception("内核未返回新密钥明文");
        }
        if (restrictModels != null && !restrictModels.isEmpty() && !id.isEmpty()) {
            boolean allRef = true;
            for (String m : restrictModels) {
                if (m == null || !m.contains("/")) {
                    allRef = false;
                    break;
                }
            }
            if (allRef) {
                try {
                    JSONObject mb = new JSONObject().put("key", id).put("models", new JSONArray(restrictModels));
                    MagpieApi.post(ctx, "/api/caller-keys/models-key", mb.toString(), 10000);
                } catch (Throwable ignored) {
                }
            }
        }
        return new AgentModels.KeyOption(id, name, secret, AgentModels.maskSecret(secret),
                true, "客户端专用密钥 · 可随时单独撤销");
    }

    public static void revokeDedicatedKey(Context ctx, String id) throws Exception {
        if (id == null || id.isEmpty()) {
            throw new Exception("内置回环占位密钥不可撤销（它不是独立密钥）");
        }
        JSONObject body = new JSONObject().put("key", id);
        MagpieApi.Result r = MagpieApi.post(ctx, "/api/caller-keys/remove-key", body.toString(), 10000);
        if (r == null || !r.ok()) {
            throw new Exception(r != null ? r.why() : "撤销失败");
        }
    }

    /**
     * 读取网关当前允许的网页 CORS 来源列表（settings.corsOrigins）。
     * 必须在后台线程调用。
     */
    public static List<String> listCorsOrigins(Context ctx) throws Exception {
        MagpieApi.Result r = MagpieApi.get(ctx, "/api/settings?last=1", 4000, 10000);
        if (r == null || !r.ok()) {
            throw new Exception(r != null ? r.why() : "无法读取网关设置（请确认网关正在运行）");
        }
        JSONObject root = r.json();
        JSONObject settings = root != null ? root.optJSONObject("settings") : null;
        if (settings == null && root != null && root.has("corsOrigins")) {
            settings = root;
        }
        List<String> out = new ArrayList<>();
        JSONArray arr = settings != null ? settings.optJSONArray("corsOrigins") : null;
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty() && !out.contains(s)) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    /**
     * 把指定网页 Origin（如 http://localhost）加入网关白名单（保留已有白名单条目）。
     * 使用内核官方 POST /api/settings/cors 接口，保存后热生效，无需重启网关。
     */
    public static String allowCorsOrigin(Context ctx, String origin) throws Exception {
        List<String> existing = listCorsOrigins(ctx);
        boolean found = false;
        for (String e : existing) {
            if (e.equalsIgnoreCase(origin)) {
                found = true;
                break;
            }
        }
        if (found) {
            return "来源 " + origin + " 已在网关网页白名单中，无需重复添加（当前共 " + existing.size() + " 个来源）。";
        }
        JSONArray arr = new JSONArray();
        for (String e : existing) {
            arr.put(e);
        }
        arr.put(origin);
        JSONObject body = new JSONObject().put("origins", arr);
        MagpieApi.Result r = MagpieApi.post(ctx, "/api/settings/cors", body.toString(), 15000);
        if (r == null || !r.ok()) {
            throw new Exception(r != null ? r.why() : "写入网关 CORS 白名单失败");
        }
        return "已将 " + origin + " 加入网关「允许调用网页」白名单（已保留原有 " + existing.size()
                + " 个来源，立即生效无需重启网关）。\n注意：白名单网页调用网关时必须携带有效的专用网关密钥（sk-magpie-key-…）。";
    }

    public static final class ProbeResult {
        public boolean portOk;
        public boolean authOk;
        public boolean modelsOk;
        public int httpCode = -1;
        public String detail = "";
        public List<AgentModels.ModelInfo> models = new ArrayList<>();

        public String summary() {
            if (modelsOk && authOk) {
                return "连接正常：网关可达、密钥有效，共发现 " + models.size() + " 个可用模型";
            }
            return detail;
        }
    }

    /** 用指定密钥探测网关：验证端口、鉴权与模型发现（只调 GET /v1/models，不触发计费推理）。 */
    public static ProbeResult probe(Context ctx, String host, int port, String key) {
        ProbeResult pr = new ProbeResult();
        try {
            int conflict = GatewayService.portConflict;
            if (conflict != 0 && conflict == port) {
                pr.detail = "检测到端口冲突：端口 " + port + " 正被其他实例/应用占用（可能与原版 Magpie 并存同时开启导致）。"
                        + "请先停止另一实例，或在「修改端口」中改用其它端口（如 3426），不要在错误服务上测试。";
                return pr;
            }
        } catch (Throwable ignored) {
        }
        pr.portOk = portReachable(host, port, 2500);
        if (!pr.portOk) {
            boolean localHost = AgentModels.isLoopbackHost(host);
            pr.detail = "无法连接 " + host + ":" + port + "（端口未通）。"
                    + (localHost ? "请先在上方点击「启动网关」，或检查端口是否被占用。"
                    : "跨设备/局域网地址不可达：请确认网关已开启「允许局域网访问」、目标设备与手机在同一 Wi-Fi，且已输入正确的局域网 IP。");
            return pr;
        }
        if (key != null && key.startsWith("sk-magpie-")) {
            String localState = checkLocalKeyState(ctx, key);
            if ("revoked".equals(localState)) {
                pr.httpCode = 401;
                pr.detail = "密钥校验失败（本地密钥库核对）：这把网关密钥已被撤销、停用或删除。"
                        + "注意：本机回环免鉴权模式下内核会忽略已撤销的 sk-magpie 前缀密钥，但跨设备/LAN 调用会返回 401，请务必重新选择有效密钥。";
                return pr;
            }
        }
        if (!AgentModels.isLoopbackHost(host) && (key == null || key.trim().isEmpty() || "magpie".equals(key))) {
            pr.detail = "跨设备/局域网地址不能使用回环占位密钥 magpie：请改用上方有效的专用网关密钥（sk-magpie-key-…）。";
            return pr;
        }
        HttpURLConnection c = null;
        try {
            URL u = new URL("http://" + host + ":" + port + "/v1/models");
            c = MagpieApi.openMaybeLocal(u);
            c.setRequestMethod("GET");
            c.setConnectTimeout(3500);
            c.setReadTimeout(8000);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Authorization", "Bearer " + (key == null ? "magpie" : key));
            pr.httpCode = c.getResponseCode();
            if (pr.httpCode == 401 || pr.httpCode == 403) {
                pr.authOk = false;
                String errBody = "";
                try {
                    InputStream es = c.getErrorStream();
                    if (es != null) {
                        errBody = readAll(es);
                    }
                } catch (Throwable ignored) {
                }
                errBody = AgentModels.redactSecrets(errBody, key);
                pr.detail = "网关鉴权失败（HTTP " + pr.httpCode + "）：当前密钥无效、已撤销、过期或权限不足，请换用有效的专用网关密钥。"
                        + (errBody.isEmpty() ? "" : "\n网关说明：" + errBody.substring(0, Math.min(160, errBody.length())));
                return pr;
            }
            pr.authOk = (pr.httpCode == 200);
            if (pr.httpCode != 200) {
                pr.detail = "网关返回 HTTP " + pr.httpCode + "（" + host + ":" + port + " 可能不是 magpie 网关端口）。";
                return pr;
            }
            String body = readAll(c.getInputStream());
            JSONObject obj = new JSONObject(body);
            JSONArray data = obj.optJSONArray("data");
            pr.modelsOk = (data != null);
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject m = data.optJSONObject(i);
                    if (m == null) {
                        continue;
                    }
                    String id = m.optString("id", "").trim();
                    if (id.isEmpty()) {
                        continue;
                    }
                    String name = m.optString("display_name", m.optString("name", id));
                    String owner = m.optString("owned_by", "");
                    long ctxWin = m.optLong("context_window", 0);
                    long maxOut = m.optLong("max_output_tokens", 0);
                    boolean reasoning = m.optBoolean("reasoning", false);
                    pr.models.add(new AgentModels.ModelInfo(id, name, owner, ctxWin, maxOut, reasoning));
                }
            }
            if (pr.models.isEmpty()) {
                pr.detail = "连接已通且密钥可用，但模型列表为空。可能原因：① 尚未在 Magpie「账号」中添加/开启任何供应商；"
                        + "② 所选专用密钥在「高级 → 可用模型」中被限制了模型白名单且当前无匹配。请前往账号页检查或调整密钥模型范围。";
            } else {
                pr.detail = "连接正常，密钥有效，发现 " + pr.models.size() + " 个模型。";
                if (AgentModels.isLoopbackHost(host) && pr.httpCode == 200) {
                    pr.detail += "\n提示：127.0.0.1 回环默认免鉴权，真实鉴权强度以「跨设备访问」或开启网关密钥限制时为准。";
                }
            }
            return pr;
        } catch (Throwable t) {
            String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            msg = AgentModels.redactSecrets(msg, key);
            pr.detail = "连接测试异常：" + msg + "（若目标客户端提示明文 HTTP 受限/Cleartext not permitted，请检查目标客户端是否允许 HTTP 流量）";
            return pr;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private static String checkLocalKeyState(Context ctx, String secret) {
        try {
            File f = GatewayService.callerKeysFile(ctx);
            if (!f.isFile()) {
                return "unknown";
            }
            String txt = readAll(new FileInputStream(f));
            JSONArray arr = new JSONArray(txt);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject k = arr.optJSONObject(i);
                if (k == null) {
                    continue;
                }
                String s = k.optString("secret", "");
                if (secret.equals(s)) {
                    boolean off = k.optBoolean("off", false) || s.startsWith("sk-magpie-revoked-");
                    return off ? "revoked" : "active";
                }
            }
            return "revoked";
        } catch (Throwable t) {
            return "unknown";
        }
    }

    /** 真实流式推理测试（会消耗少量模型额度，必须由用户主动确认后调用）。 */
    public static String streamInferenceTest(String host, int port, String key, String modelId) throws Exception {
        String openai = "http://" + host + ":" + port + "/v1/chat/completions";
        URL u = new URL(openai);
        HttpURLConnection c = MagpieApi.openMaybeLocal(u);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(5000);
            c.setReadTimeout(25000);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Authorization", "Bearer " + (key == null ? "magpie" : key));
            String prompt = "请只回复四个字：网关正常。不要调用任何工具。";
            JSONObject body = new JSONObject();
            body.put("model", modelId);
            body.put("stream", true);
            body.put("max_tokens", 32);
            body.put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", prompt)));
            java.io.OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            os.close();
            int code = c.getResponseCode();
            if (code != 200) {
                InputStream es = c.getErrorStream();
                String err = es == null ? "" : readAll(es);
                throw new Exception("推理请求失败 HTTP " + code + "：" + err.substring(0, Math.min(200, err.length())));
            }
            StringBuilder text = new StringBuilder();
            int chunks = 0;
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            try {
                String line;
                long t0 = System.currentTimeMillis();
                while ((line = br.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String payload = line.substring(5).trim();
                    if ("[DONE]".equals(payload)) {
                        break;
                    }
                    try {
                        JSONObject j = new JSONObject(payload);
                        JSONArray choices = j.optJSONArray("choices");
                        if (choices != null && choices.length() > 0) {
                            JSONObject c0 = choices.optJSONObject(0);
                            JSONObject delta = c0 != null ? c0.optJSONObject("delta") : null;
                            if (delta != null) {
                                String content = delta.optString("content", "");
                                if (!content.isEmpty() && !"null".equals(content)) {
                                    text.append(content);
                                    chunks++;
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    if (System.currentTimeMillis() - t0 > 20000) {
                        break;
                    }
                }
            } finally {
                br.close();
            }
            if (chunks == 0) {
                return "已收到 200 流式响应，但未解析到文本增量块（模型可能只返回了推理内容）。连接与密钥正常。";
            }
            return "流式推理成功（收到 " + chunks + " 个增量块），模型输出：" + text.toString().trim();
        } finally {
            c.disconnect();
        }
    }

    static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > (16 << 20)) {
                    break;
                }
            }
        } finally {
            in.close();
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
