package com.magpie.android;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 免 root 定时自检（默认关闭，用户在「后台保活中心 → 保活策略实验室」主动开启）。
 *
 * <p>原则：
 * <ul>
 *   <li>用户主动停止（gateway.off）或开关关闭时：撤销调度，绝不重排、绝不拉起。</li>
 *   <li>判断「假死」看 HTTP 鉴权探活而不是 TCP LISTEN：连续两次 HTTP 探测失败且在冷启动
 *       宽限期（90s）外，即使 TCP 端口还在监听也判定假死；TCP 监听不再是「不重启」的挡箭牌。</li>
 *   <li>所有恢复动作统一交给 {@link GatewayService#requestAutoRecovery} /
 *       {@link GatewayService#requestHungRecovery}，受 10 分钟窗口最多 5 次、15 分钟熔断约束，
 *       不会在 Receiver 里直接硬杀硬拉。</li>
 * </ul>
 */
final class AutoRevive {
    static final int JOB_ID = 9301;
    static final int ALARM_REQ = 9302;
    private static final long PERIOD = 15 * 60 * 1000L;
    /** 内核冷启动/预热宽限期：90 秒内不因 HTTP 探测超时判假死。 */
    private static final long BOOT_GRACE = 90 * 1000L;
    private static volatile long lastHttpFailAt;

    private AutoRevive() {
    }

    private static boolean inBootGrace() {
        if (GatewayService.isStartingKernel()) {
            return true;
        }
        long b = GatewayService.lastBootStartedAt();
        long dt = System.currentTimeMillis() - b;
        return b > 0 && dt >= 0 && dt < BOOT_GRACE;
    }

    static boolean stoppedByUser(Context ctx) {
        try {
            return GatewayService.isUserStopped(ctx);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isAlarmEnabledAndAllowed(Context ctx) {
        return Prefs.autoReviveAlarm(ctx) && !stoppedByUser(ctx) && !Prefs.dashboardActive(ctx);
    }

    static void cancelAlarmPublic(Context ctx) {
        cancelAlarm(ctx);
    }

    /** 闹钟响过一次后：只有开关仍开且用户没主动停才排下一次。 */
    static void rescheduleAfterFire(Context ctx) {
        if (isAlarmEnabledAndAllowed(ctx)) {
            scheduleAlarmNext(ctx);
        } else {
            cancelAlarm(ctx);
        }
    }

    /** 用户主动停止网关时调用：撤销 Job 与 Alarm 待执行项（保留用户的开关偏好，下次启动再排）。 */
    static void cancelAll(Context ctx) {
        cancelJob(ctx);
        cancelAlarm(ctx);
    }

    /** 按当前 prefs 开关与 gateway.off，调度或取消两种定时器。开关变化或用户启动时调它。 */
    static void apply(Context ctx) {
        if (Prefs.dashboardActive(ctx) || stoppedByUser(ctx)) {
            cancelJob(ctx);
            cancelAlarm(ctx);
            return;
        }
        try {
            if (Prefs.autoReviveJob(ctx)) {
                scheduleJob(ctx);
            } else {
                cancelJob(ctx);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] Job 调度失败：" + t);
        }
        try {
            if (Prefs.autoReviveAlarm(ctx)) {
                scheduleAlarmNext(ctx);
            } else {
                cancelAlarm(ctx);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] Alarm 调度失败：" + t);
        }
    }

    /**
     * 健康检查 + 必要时恢复（JobScheduler 通道，后台线程调用）。
     *
     * @return true = 网关健康（或已提交恢复）；false = 不健康且本次未能提交恢复
     */
    static boolean checkAndRevive(Context ctx) {
        return checkAndRevive(ctx, 20);
    }

    /**
     * 闹钟通道专用：单次快速 HTTP 探活，异常时交给前台服务退避恢复，绝不在 Receiver 内 sleep 等重启。
     *
     * @return true = 探测时是健康的
     */
    static boolean quickCheckAndTrigger(Context ctx) {
        if (Prefs.dashboardActive(ctx)) {
            return false;
        }
        if (stoppedByUser(ctx)) {
            return false;
        }
        if (probe(ctx)) {
            lastHttpFailAt = 0L;
            return true;
        }
        if (inBootGrace()) {
            GatewayService.appendLog("[自动恢复] 内核启动/预热宽限期内，闹钟自检不重启");
            return false;
        }
        // 连续两次失败（与上一次失败间隔在 20 分钟内）才认定 HTTP 假死，降低偶发抖动误判
        long now = System.currentTimeMillis();
        boolean secondConsecutive = lastHttpFailAt > 0 && now - lastHttpFailAt < 20 * 60_000L;
        lastHttpFailAt = now;
        boolean tcpUp = GatewayService.portOpen("127.0.0.1", GatewayService.webPort(ctx));
        GatewayService.appendLog("[自动恢复] 闹钟 HTTP 探测未通过（TCP 监听=" + tcpUp
                + "，原因=" + GatewayService.lastProbeWhy() + "，连续失败确认=" + secondConsecutive + "）");
        if (secondConsecutive || !GatewayService.isAlive()) {
            lastHttpFailAt = 0L;
            triggerServiceRecovery(ctx, tcpUp);
        }
        return false;
    }

    static boolean checkAndRevive(Context ctx, int waitSeconds) {
        if (Prefs.dashboardActive(ctx)) {
            return true;
        }
        if (stoppedByUser(ctx)) {
            return false;
        }
        if (probe(ctx)) {
            lastHttpFailAt = 0L;
            return true;
        }
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (probe(ctx)) {
            GatewayService.appendLog("[自动恢复] 首次探测超时但复测通过，不重启");
            return true;
        }
        if (inBootGrace()) {
            GatewayService.appendLog("[自动恢复] 内核仍在启动/预热宽限期，不重启");
            return true;
        }
        boolean tcpUp = GatewayService.portOpen("127.0.0.1", GatewayService.webPort(ctx));
        GatewayService.appendLog("[自动恢复] 连续两次 HTTP 探测未通过（"
                + GatewayService.lastProbeWhy() + "，TCP 仍在监听=" + tcpUp + "）");

        lastHttpFailAt = 0L;
        boolean submitted = triggerServiceRecovery(ctx, tcpUp);
        if (!submitted) {
            return false;
        }

        // 后台 JobService 可等待一段时间观察是否恢复（闹钟通道不走这里，不会 ANR）
        int budget = Math.min(Math.max(waitSeconds, 0), 20);
        for (int i = 0; i < budget; i++) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (stoppedByUser(ctx)) {
                return false;
            }
            if (probe(ctx)) {
                GatewayService.appendLog("[自动恢复] 已恢复（用时 " + (i + 1) + " 秒）");
                return true;
            }
        }
        GatewayService.appendLog("[自动恢复] 本轮观察窗口内尚未恢复，交由退避/熔断策略继续处理");
        return false;
    }

    private static boolean triggerServiceRecovery(Context ctx, boolean tcpUp) {
        String why = (tcpUp ? "TCP 端口仍在监听但 HTTP 无响应（假死）" : "HTTP 与端口均无响应")
                + "：" + GatewayService.lastProbeWhy();
        boolean ok = GatewayService.requestHungRecovery(ctx, why);
        if (!ok) {
            notifyUser(ctx, "网关未响应", "自动恢复未执行（可能处于熔断冷却或已手动停止）。可打开应用手动启动。");
        }
        return ok;
    }

    /** 打一次带 webKey 鉴权的轻量 HTTP 探活；绝不只看 TCP LISTEN。 */
    private static boolean probe(Context ctx) {
        try {
            return GatewayService.quickHttpOk(ctx);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 自愈失败时的可见提示：静默失败会让用户以为软件坏了。 */
    private static void notifyUser(Context ctx, String title, String text) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new android.app.Notification.Builder(ctx, GatewayService.channelId())
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(I18n.t(title))
                    .setContentText(I18n.t(text))
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(I18n.t(text)))
                    .setAutoCancel(true);
            nm.notify(9303, b.build());
        } catch (Throwable ignored) {
        }
    }

    private static void scheduleJob(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && js.getPendingJob(JOB_ID) != null) {
            return;  // 已登记，避免重复 schedule 刷新系统计时
        }
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID,
                new ComponentName(ctx, ReviveJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .setPersisted(true)
                .setPeriodic(PERIOD);
        int result = js.schedule(b.build());
        if (result == JobScheduler.RESULT_SUCCESS) {
            GatewayService.appendLog("[自动恢复] JobScheduler 已登记（周期约 15 分钟，系统可延迟执行）");
        } else {
            GatewayService.appendLog("[自动恢复] JobScheduler 登记失败，result=" + result);
        }
    }

    private static void cancelJob(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) {
            js.cancel(JOB_ID);
        }
    }

    /** 排下一次精确唤醒；内部自守卫：开关关、看板模式或 gateway.off 存在时一律取消不重排。 */
    static void scheduleAlarmNext(Context ctx) {
        if (!isAlarmEnabledAndAllowed(ctx)) {
            cancelAlarm(ctx);
            return;
        }
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = alarmPi(ctx);
        long at = System.currentTimeMillis() + PERIOD;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
            }
            GatewayService.appendLog("[自动恢复] Alarm 已登记下一次（约 15 分钟；系统仍可能合并或延迟）");
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] Alarm 排程失败：" + t);
        }
    }

    private static void cancelAlarm(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = alarmPi(ctx);
        am.cancel(pi);
        pi.cancel();
    }

    private static PendingIntent alarmPi(Context ctx) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(ctx, ALARM_REQ,
                new Intent(ctx, ReviveAlarmReceiver.class), flags);
    }

    /** 供后台保活中心和诊断包展示；只说明登记状态，不代表系统一定按时执行。 */
    static String scheduleSummary(Context ctx) {
        StringBuilder out = new StringBuilder();
        out.append("JobScheduler=");
        if (!Prefs.autoReviveJob(ctx) || stoppedByUser(ctx)) {
            out.append("关");
        } else {
            try {
                JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
                out.append(js != null && js.getPendingJob(JOB_ID) != null ? "已登记" : "未登记");
            } catch (Throwable t) {
                out.append("查询失败");
            }
        }

        out.append("；Alarm=");
        if (!Prefs.autoReviveAlarm(ctx) || stoppedByUser(ctx)) {
            out.append("关");
        } else {
            if (Build.VERSION.SDK_INT >= 31 && !KeepAliveCenter.canScheduleExact(ctx)) {
                out.append("精确闹钟权限未授权");
            } else {
                try {
                    int flags = PendingIntent.FLAG_NO_CREATE;
                    if (Build.VERSION.SDK_INT >= 23) {
                        flags |= PendingIntent.FLAG_IMMUTABLE;
                    }
                    PendingIntent pi = PendingIntent.getBroadcast(ctx, ALARM_REQ,
                            new Intent(ctx, ReviveAlarmReceiver.class), flags);
                    out.append(pi != null ? "请求已登记" : "未登记");
                } catch (Throwable t) {
                    out.append("查询失败");
                }
            }
        }
        out.append("（默认关闭，开启后仍可能被系统延迟；不是存活保证）");
        return out.toString();
    }
}
