package com.magpie.android;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 纯净版的客户端版本与镜像测速工具（不再查询或下载原版 APK Release）。
 *
 * <p>保留常量与镜像列表是为了兼容 {@link UpdateMirror}（内核下载镜像测速）；
 * 所有检查 App 更新 / 下载原版 APK 的逻辑均已移除。
 */
public final class ShellUpdater {
    public static final String[] MIRROR_PREFIXES = {
            "",
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
    };
    public static final String[] MIRROR_NAMES = {
            "GitHub 官方",
            "gh-proxy.com",
            "ghproxy.net",
    };
    public static final String CUSTOM_MIRROR_HINT = "例如 https://gh-proxy.com/ 或自建反代前缀";

    private ShellUpdater() {
    }

    public static String localVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    public static String testMirror(String prefix) {
        String p = prefix == null ? "" : prefix.trim();
        if (!p.isEmpty() && !p.endsWith("/")) {
            p = p + "/";
        }
        if (!p.isEmpty() && !p.toLowerCase(java.util.Locale.US).startsWith("https://")) {
            return "镜像前缀需为 https";
        }
        String url = p.isEmpty() ? "https://usemagpie.ai/api/latest"
                : p + "https://usemagpie.ai/api/latest";
        return test(url);
    }

    public static String mirrored(String prefix, String url) {
        if (prefix == null || prefix.trim().isEmpty() || url == null) {
            return url;
        }
        String p = prefix.trim();
        if (!p.toLowerCase(java.util.Locale.US).startsWith("https://")) {
            return url;
        }
        if (!p.endsWith("/")) {
            p = p + "/";
        }
        return p + url;
    }

    public static String test(String url) {
        if (url == null || url.trim().isEmpty()) {
            return "地址为空";
        }
        long t0 = System.nanoTime();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", "magpie-pure-version");
            int code = c.getResponseCode();
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            return "HTTP " + code + " · " + String.format(java.util.Locale.US, "%.1fs", ms / 1000.0);
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "连接失败：" + (m.length() > 40 ? m.substring(0, 40) : m);
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }
}
