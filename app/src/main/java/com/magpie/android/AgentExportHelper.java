package com.magpie.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 导入配置文件的临时生成、分享与保存工具。
 *
 * <p>数据保护：
 * <ul>
 *   <li>临时文件写入本 App 私有 {@code cacheDir/export/}（权限由系统沙箱隔离），
 *       通过 {@link ExportFileProvider} 生成临时 {@code content://} URI，仅附带
 *       {@code FLAG_GRANT_READ_URI_PERMISSION} 最小只读权限。</li>
 *   <li>临时文件在下次进入导出页超过 2 小时时自动清理，用户也可随时手动清理。</li>
 *   <li>导出默认不含密钥：containsKey=false 时生成器收到的 {@code ctx.apiKey} 为空串，
 *       仅当用户显式勾选「在导出文件中包含密钥」并完成单独确认后才写入真实密钥。</li>
 * </ul>
 */
public final class AgentExportHelper {

    private AgentExportHelper() {
    }

    /** 清理 cacheDir/export 中超过 maxAgeMs 的临时导出文件。 */
    public static void cleanOld(Context ctx, long maxAgeMs) {
        try {
            File dir = new File(ctx.getCacheDir(), "export");
            File[] files = dir.listFiles();
            if (files == null) {
                return;
            }
            long now = System.currentTimeMillis();
            for (File f : files) {
                if (f.isFile() && now - f.lastModified() > maxAgeMs) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 立即清空 cacheDir/export 下所有临时导出文件（用户在界面点「清理临时文件」时调用）。 */
    public static int cleanAll(Context ctx) {
        int removed = 0;
        try {
            File dir = new File(ctx.getCacheDir(), "export");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && f.delete()) {
                        removed++;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return removed;
    }

    /** 检查目标包名是否声明了接收指定 MIME 的 ACTION_SEND。 */
    public static boolean canReceiveDirectly(Activity act, String targetPackage, String mime) {
        if (targetPackage == null || targetPackage.isEmpty()) {
            return false;
        }
        try {
            Intent probe = new Intent(Intent.ACTION_SEND);
            probe.setType(mime == null || mime.isEmpty() ? "*/*" : mime);
            probe.setPackage(targetPackage);
            return !act.getPackageManager().queryIntentActivities(probe, 0).isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    public static File writeTempFile(Context ctx, String displayName, Object payload) throws IOException {
        cleanOld(ctx, 2 * 60 * 60 * 1000L);
        File dir = new File(ctx.getCacheDir(), "export");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建临时导出目录");
        }
        String safe = displayName == null ? "config.json" : displayName.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]", "_");
        if (safe.isEmpty() || safe.startsWith(".")) {
            safe = "magpie-export.json";
        }
        File out = new File(dir, System.currentTimeMillis() + "-" + safe);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            if (payload instanceof byte[]) {
                fos.write((byte[]) payload);
            } else if (payload != null) {
                fos.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            fos.getFD().sync();
        }
        return out;
    }

    /** 直接定向发送给指定包名的目标 App（若目标支持 ACTION_SEND 文件接收），否则降级到系统分享面板。 */
    public static void shareFile(Activity act, File file, String mime, String targetPackage, boolean directToPackage) {
        Uri uri = ExportFileProvider.uriFor(act, file);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime == null || mime.isEmpty() ? "*/*" : mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        // Android 7.1+ 必须通过 ClipData 或 data 携带 content:// URI，FLAG_GRANT_READ_URI_PERMISSION 才会对目标进程生效
        send.setClipData(android.content.ClipData.newRawUri("magpie-export", uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            if (targetPackage != null && !targetPackage.isEmpty()) {
                act.grantUriPermission(targetPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (directToPackage && targetPackage != null && !targetPackage.isEmpty()) {
                Intent probe = new Intent(send);
                probe.setPackage(targetPackage);
                java.util.List<android.content.pm.ResolveInfo> list =
                        act.getPackageManager().queryIntentActivities(probe, 0);
                if (!list.isEmpty()) {
                    send.setPackage(targetPackage);
                    act.startActivity(send);
                    I18n.toast(act, "已发送至目标应用，请在目标内确认是否完成导入（也可随时按返回取消）",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                I18n.toast(act, "目标应用未声明接收此类文件，已打开系统分享面板", Toast.LENGTH_LONG).show();
            }
            Intent chooser = Intent.createChooser(send, "发送配置到目标应用");
            chooser.setClipData(android.content.ClipData.newRawUri("magpie-export", uri));
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            act.startActivity(chooser);
            // 用户尚未在系统分享面板中选择目标，此刻并未发送给任何 App，绝不能提示「已发送」。
            I18n.toast(act, "已打开系统分享面板（未选择目标则不会发送任何数据）", Toast.LENGTH_SHORT).show();
        } catch (ActivityNotFoundException e) {
            I18n.toast(act, "没有可接收该文件的应用，可改用「保存后导入」", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            I18n.toast(act, "无法拉起分享：" + t.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    /** 保存到系统「下载」目录（用户随后可在目标 App 的文件选择器中找到）。 */
    public static File saveToDownloads(Activity act, File src, String displayName, String mime) throws IOException {
        return ExportUtil.saveToDownload(act, src, displayName, mime);
    }
}
