package com.magpie.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 开机自启广播接收器（仅 BOOT_COMPLETED / QUICKBOOT_POWERON）。
 *
 * <p>三条硬约束：
 * <ul>
 *   <li>{@code Prefs.autostart} 必须由用户主动开启（默认 false）；</li>
 *   <li>此前未主动停止过网关（无 {@code gateway.off}，关机前主动停过则开机不拉起）；</li>
 *   <li>覆盖安装 APK（MY_PACKAGE_REPLACED）不在这里拉起网关，绝不绕过用户停止标记。</li>
 * </ul>
 * Android 12+ 后台启动前台服务受限时，说明原因并发通知引导手动启动。
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);

        try {
            AutoRevive.apply(ctx);
        } catch (Throwable ignored) {
        }

        if (!boot) {
            return;
        }

        try {
            if (Prefs.dashboardActive(ctx)) {
                GatewayService.appendLog("开机广播：看板模式不启动本机网关");
                return;
            }
            if (!Prefs.autostart(ctx)) {
                GatewayService.appendLog("开机广播：开机自启已关闭（默认关），不拉起网关");
                return;
            }
            if (GatewayService.isUserStopped(ctx)) {
                GatewayService.appendLog("开机广播：用户上次已主动停止网关（gateway.off 存在），本次开机不拉起");
                return;
            }
            GatewayService.appendLog("开机广播：用户已开启开机自启且此前未主动停止，拉起网关");
            Intent svc = new Intent(ctx, GatewayService.class)
                    .setAction(GatewayService.actionBoot(ctx));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(svc);
            } else {
                ctx.startService(svc);
            }
        } catch (Throwable t) {
            String cls = t.getClass().getSimpleName();
            GatewayService.appendLog("开机广播拉起网关被系统限制（" + cls + "）");
            GatewayService.postNotice(ctx, "开机自启被系统限制",
                    "系统（" + cls + "）阻止后台启动前台服务。请打开 Magpie 纯净版手动点「启动」，"
                            + "并在系统设置中允许自启动与后台运行。");
        }
    }
}