package com.magpie.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs magpie.

 * The Go binary is packed into the APK as {@code assets/bin/magpie.bin}. On
 * first run it is extracted to {@code filesDir}/magpie/magpie, beside a
 * {@code .portable} marker — that one marker is what makes magpie keep
 * everything it owns (settings.json, providers.json, the cache, the logs)
 * inside {@code filesDir}/magpie/data instead of a desktop home folder, and
 * it is how the wrapper needs no root and no symlinks.

 * magpie is then started as

 *     MAGPIE_ADDR=127.0.0.1:P magpie serve --web=127.0.0.1:W

 * one process, two ports: P is the gateway (OpenAI/Anthropic/… for the
 * agents), W is the Web UI the Activity puts in a WebView. They have to be
 * different ports — magpie dials its own gateway address to ask whether the
 * port is taken, and with one port it would be asking itself.

 * Android 10 and newer refuse exec() on files inside an app's home directory
 * to apps that target SDK 29+ (W^X). This app targets 28 for exactly that
 * reason; if the system still refuses, the service falls back to
 * /system/bin/linker64, which Android lets load an app-data ELF.
 */
public class GatewayService extends Service {

    private static final String TAG = "MagpieGateway";
    private static final int NOTIF_ID = 9101;
    /** 只有用户明确停止服务时才移除；运行/重试状态均保持前台通知常驻。 */
    private static final int FOREGROUND_FLAGS = Notification.FLAG_ONGOING_EVENT;
    /** 前台通知上一次真正展示的状态；用于去重，也用于自愈对账。 */
    private static final int ST_UNKNOWN = 0, ST_STARTING = 1, ST_RUNNING = 2, ST_DOWN = 3;
    private static volatile int lastPostedState = ST_UNKNOWN;
    /** 上次真正发出的通知文案签名（状态+网关地址+今日摘要）：变了才重发，避免 7 秒一次空 notify。 */
    private static volatile String lastPostedKey = "";
    /** 后台「通知对账」线程：每几秒按真实端口状态校正通知，兜住各种卡在「正在启动」。 */
    private Thread notifThread;
    /** 对账线程的存活标志：与 stopping 解耦，restart（stopping 会短暂 true→false）
     *  期间不会把线程误杀；只有 onDestroy 才置 false。 */
    private volatile boolean notifTickerRunning;
    private static final String CHANNEL_ID = "magpie_gateway";

    /** 通知通道 id（其他类发通知时复用，避免各写一份字符串）。 */
    static String channelId() {
        return CHANNEL_ID;
    }
    public static String actionRestart(Context ctx) {
        return ctx.getPackageName() + ".action.RESTART";
    }

    public static String actionWatcher(Context ctx) {
        return ctx.getPackageName() + ".action.WATCHER";
    }

    /** 用户主动点「启动」（首页/导入中心/磁贴）：清除 gateway.off 并拉起网关。 */
    public static String actionUserStart(Context ctx) {
        return ctx.getPackageName() + ".action.USER_START";
    }

    /** 通知栏「停止网关」按钮：写入 gateway.off 并停止服务。 */
    public static String actionStop(Context ctx) {
        return ctx.getPackageName() + ".action.STOP";
    }

    /** 开机自启专用（BootReceiver）：受 Prefs.autostart 与 gateway.off 双重约束。 */
    public static String actionBoot(Context ctx) {
        return ctx.getPackageName() + ".action.BOOT";
    }

    public static final String EXTRA_FORCE = "force";
    private static final String EXTRA_USER_RESTART = "magpie_user_restart";
    private static final long BOOT_GRACE_MS = 90_000L;

    /** Ports above this are the gateway's own range; the Web UI sits P+5
     *  away from it (3425 → 3430, as upstream's Dockerfile exposes). */
    private static final int WEB_PORT_OFFSET = 5;

    private static final Object LOCK = new Object();
    private static Process process;
    private static volatile boolean ready;
    /** 最近一次内核启动流程开始的时间戳（供自动恢复做冷启动宽限判断）。 */
    private static volatile long lastBootStartedAt = 0L;
    /** 上一次探活 HTTP 返回的状态码/异常摘要（诊断用，不存密钥）。 */
    private static volatile String lastProbeWhy = "";
    /** 启动被挡下时置位：当前这轮结束后再跑一次（不丢请求、也不并发）。 */
    private static volatile boolean pendingRestart;

    /**
     * 正在启动的守卫。
     *
     * <p>用 AtomicBoolean 而不是普通 boolean：restart() 和自动重试会从
     * 不同线程同时进来，普通 boolean 的「读-判断-写」不是原子的，
     * 两边都判 false 就各自 fork 一个内核 —— 双内核抢同一个端口。
     */
    private static final java.util.concurrent.atomic.AtomicBoolean starting =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static int exitCode = -1;
    private static String bootError = "";
    /** 已经为「旧内核占网关」自愈过几次；只允许一次，防重启死循环。 */
    private static int staleGatewayHeals;

    /** boot 路径上接管网关端口的尝试次数；最多两次，防无限重启。 */
    private static int gatewayTakeoverTries;

    /** 检测到的端口冲突（0 = 没冲突）。只用于提示，不改端口。 */
    static volatile int portConflict = 0;
    /** 端口占用者的显示名（空 = 我们自己的残留 或 未知）。 */
    static volatile String portConflictOwner = "";
    private static final StringBuilder tail = new StringBuilder();

    private static volatile PowerManager.WakeLock wakeLock;
    /** 最近一次网关活动（有日志输出）的时间戳，休眠守夜用它判断「多久没动静」。 */
    private static volatile long lastActivityAt = System.currentTimeMillis();
    /** 休眠守夜线程在跑（避免重复起）。 */
    private static volatile boolean sleeperRunning;
    /** 息屏状态（壳自己维护，避免读 PowerManager 在不同 ROM 上的坑）。 */
    private static volatile boolean screenOff;
    /** 休眠守夜监测的注册器，Service 停止时取消。 */
    private static android.content.BroadcastReceiver screenReceiver;
    /** 休眠守夜线程引用：stop 时 interrupt + join，避免快速 stop→start 叠出两个。 */
    private static volatile Thread wakeSleeperThread;
    /** 定时缓存清理线程是否已在跑：避免每次 boot/自动重启都叠一条线程。 */
    private static volatile boolean autocleanRunning;

    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private volatile boolean destroyed;
    private final java.util.concurrent.atomic.AtomicInteger lastStartId =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** 重启一次只跑一条线：以前两次 restart 挨着来，两个进程会抢同一个端口。 */
    private static final Object RESTART_LOCK = new Object();
    private static volatile boolean restarting;
    /** 每次重启/恢复流程递增；进程记录所属代际，用于区分旧内核退出与重启窗口内新内核崩溃。 */
    private static final java.util.concurrent.atomic.AtomicLong restartGeneration =
            new java.util.concurrent.atomic.AtomicLong(0);

    // ---- 用户期望状态 vs 服务状态 vs 核心真实可用状态 ----
    private static volatile GatewayService activeInstance;
    private static volatile boolean userStopRequested;
    private static final java.util.concurrent.atomic.AtomicInteger recoveryGeneration =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final Object RECOVERY_LOCK = new Object();
    private static android.os.Handler recoveryHandler;
    private static Runnable pendingRecoveryRunnable;
    private static volatile String nextRecoverySummary = "";
    private static volatile long lastPassiveBlockLogAt = 0L;
    private static volatile long lastCircuitNoticeAt = 0L;
    private static volatile int consecutiveHttpFails = 0;
    private static volatile long lastHttpHealthCheckAt = 0L;
    /** 跟踪每个已启动子进程的 [启动时刻ms, 是否曾HTTP就绪(1/0)]，用于退出时判定是否「稳定运行后偶发退出」。 */
    private static final java.util.Map<Process, long[]> procLifecycle =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Process, long[]>());

    static File offMarker(Context ctx) {
        return new java.io.File(ctx.getFilesDir(), "gateway.off");
    }

    /** 用户是否已主动停止网关（内存标记 + 持久化 gateway.off 双保险）。 */
    public static boolean isUserStopped(Context ctx) {
        return userStopRequested || offMarker(ctx).exists();
    }

    /** 是否处于异常恢复熔断冷却期（只挡被动拉起，不挡用户在界面/磁贴显式点启动）。 */
    public static boolean isCircuitCooling(Context ctx) {
        return GatewayRecoveryPolicy.isCircuitCooling(loadRecoveryState(ctx), System.currentTimeMillis());
    }

    private static long circuitRemainingMinutes(Context ctx) {
        long until = loadRecoveryState(ctx).circuitOpenUntil;
        return Math.max(1L, (until - System.currentTimeMillis() + 59_999L) / 60_000L);
    }

    public static String lastExitReason(Context ctx) {
        return Prefs.shared(ctx).getString("gw_last_exit_reason", "");
    }

    public static String recoveryHistory(Context ctx) {
        return Prefs.shared(ctx).getString("gw_recovery_history", "");
    }

    /** 把异常摘要脱敏：去掉可能的 k= 参数、密钥/长 hex，限制长度，绝不落密钥。 */
    static String sanitizeReason(String s) {
        if (s == null) {
            return "";
        }
        String out = s.replace('\n', ' ').replace('\r', ' ');
        out = out.replaceAll("(?i)([?&](?:k|key|api_key|token)=)[^&\\s]+", "$1***");
        out = out.replaceAll("sk-[A-Za-z0-9_\\-]{8,}", "sk-***");
        out = out.replaceAll("[0-9a-fA-F]{24,}", "***hex***");
        out = out.trim();
        return out.length() > 140 ? out.substring(0, 140) : out;
    }

    private static synchronized void recordRecoveryEvent(Context ctx, String line) {
        String clean = sanitizeReason(line);
        String ts = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        String entry = ts + " " + clean;
        String old = recoveryHistory(ctx);
        String merged = old.isEmpty() ? entry : (entry + "\n" + old);
        String[] parts = merged.split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length && i < 20; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(parts[i]);
        }
        Prefs.shared(ctx).edit().putString("gw_recovery_history", sb.toString()).apply();
    }

    private static GatewayRecoveryPolicy.WindowState loadRecoveryState(Context ctx) {
        android.content.SharedPreferences sp = Prefs.shared(ctx);
        return new GatewayRecoveryPolicy.WindowState(
                sp.getInt("gw_rc_count", 0),
                sp.getLong("gw_rc_window_start", 0L),
                sp.getLong("gw_rc_circuit_until", 0L));
    }

    private static void saveRecoveryState(Context ctx, GatewayRecoveryPolicy.WindowState st) {
        Prefs.shared(ctx).edit()
                .putInt("gw_rc_count", st.count)
                .putLong("gw_rc_window_start", st.windowStartAt)
                .putLong("gw_rc_circuit_until", st.circuitOpenUntil)
                .apply();
    }

    private static void resetRecoveryWindow(Context ctx) {
        synchronized (RECOVERY_LOCK) {
            saveRecoveryState(ctx, new GatewayRecoveryPolicy.WindowState(0, 0L, 0L));
            nextRecoverySummary = "";
        }
    }

    private static void cancelPendingRecovery(String why) {
        recoveryGeneration.incrementAndGet();
        synchronized (RECOVERY_LOCK) {
            if (recoveryHandler != null && pendingRecoveryRunnable != null) {
                recoveryHandler.removeCallbacks(pendingRecoveryRunnable);
            }
            pendingRecoveryRunnable = null;
            nextRecoverySummary = "";
        }
    }

    /** 供保活中心/诊断包展示的脱敏状态与恢复摘要。 */
    public static String recoverySummary(Context ctx) {
        StringBuilder sb = new StringBuilder();
        boolean off = isUserStopped(ctx);
        sb.append("期望状态：").append(off ? "用户已主动停止（不会自动拉起）"
                : Prefs.dashboardActive(ctx) ? "看板模式（本机网关停用）" : "保持网关运行");
        sb.append("\n核心进程：").append(isAlive() ? "存活（pid=" + ourKernelPid() + "）" : "未运行");
        sb.append(" · HTTP 就绪：").append(isReady() ? "是" : "否");
        String last = lastExitReason(ctx);
        if (!last.isEmpty()) {
            sb.append("\n最近退出：").append(sanitizeReason(last));
        }
        if (nextRecoverySummary != null && !nextRecoverySummary.isEmpty()) {
            sb.append("\n待执行恢复：").append(nextRecoverySummary);
        }
        String hist = recoveryHistory(ctx);
        if (!hist.isEmpty()) {
            sb.append("\n最近恢复记录：");
            String[] lines = hist.split("\n");
            for (int i = 0; i < Math.min(5, lines.length); i++) {
                sb.append("\n  ").append(lines[i]);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // paths
    // ------------------------------------------------------------------

    /** filesDir/magpie — the portable root: binary + .portable + data/. */
    static File rootDir(Context ctx) {
        return new File(ctx.getFilesDir(), "magpie");
    }

    static File binary(Context ctx) {
        return new File(rootDir(ctx), "magpie");
    }

    /**
     * 是不是「内置 bun 版」：APK 自带 {@code lib/arm64-v8a/libmagpiebun.so}。
     *
     * <p>这个变体的内核也打包在 {@code libmagpie.so} 里，走 nativeLibraryDir，
     * 用户再手动替换 {@code files/magpie/magpie} 反而会退回 app 私有目录、
     * 撞上 Android 10+ 的 W^X 限制。所以内置版干脆不支持用户自己升级内核。
     */
    static boolean isBundledBun(Context ctx) {
        try {
            String dir = ctx.getApplicationInfo().nativeLibraryDir;
            if (dir == null || dir.isEmpty()) {
                return false;
            }
            File f = new File(dir, "libmagpiebun.so");
            return f.isFile() && f.length() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 这个文件在当前系统上能不能真的 exec？
     *
     * <p>Android 10+ 对 app 私有目录有 W^X：文件明明在、权限也对，exec 仍会被拒。
     * 光看「文件存在 + 是 ELF」判断不出来，只能真跑一次。用 {@code --version}，
     * 1.5 秒超时，失败就返回 false。
     */
    static boolean canExec(File f) {
        if (f == null || !f.isFile()) {
            return false;
        }
        Process p = null;
        try {
            p = new ProcessBuilder(f.getAbsolutePath(), "--version")
                    .redirectErrorStream(true).start();
            final Process proc = p;
            final boolean[] done = {false};
            Thread t = new Thread(() -> {
                try {
                    proc.waitFor();
                } catch (Throwable ignored) {
                } finally {
                    done[0] = true;
                }
            }, "magpie-exec-probe");
            t.setDaemon(true);
            t.start();
            long end = System.currentTimeMillis() + 1500;
            while (System.currentTimeMillis() < end && !done[0]) {
                Thread.sleep(50);
            }
            if (!done[0]) {
                return false;
            }
            return p.exitValue() == 0;
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * 从 {@code nativeLibraryDir} 取一个可执行文件（没有/不是 ELF 返回 null）。
     * 仅「内置 bun」变体用：APK 里带 {@code lib/arm64-v8a/libmagpiebun.so} 且清单
     * {@code extractNativeLibs=true} 时，系统安装会把它解到这个目录，运行时把路径作
     * {@code MAGPIE_BUN} 传给内核，免去运行时下载 108M bun（国内常 403）。
     */
    static File nativeLib(Context ctx, String name) {
        try {
            String dir = ctx.getApplicationInfo().nativeLibraryDir;
            if (dir == null || dir.length() == 0) {
                return null;
            }
            File f = new File(dir, name);
            if (f.isFile() && f.length() >= 4 && looksLikeElf(f)) {
                return f;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 已经装了可用内核？（ELF 存在且是合法 ELF）
     *
     * <p>壳更新用它决定下载哪种包：老用户（有内核）默认下「壳子包」-shell.apk（792K，
     * 不带内核，不重复下 99M）；全新/清空（没内核）才下完整包。
     */
    static boolean kernelInstalled(Context ctx) {
        File bin = binary(ctx);
        return bin.exists() && bin.length() >= 4 && looksLikeElf(bin);
    }

    /**
     * 轻量包（SKIP_KERNEL=1）首次安装：APK 里没有内核资产，手机上也还没有已装内核。
     * 需要引导用户下载内核和 bun 运行时。
     */
    static boolean needsKernelDownload(Context ctx) {
        if (isBundledBun(ctx)) {
            return false;
        }
        if (kernelInstalled(ctx)) {
            return false;
        }
        try (java.io.InputStream in = ctx.getAssets().open(ASSET)) {
            return false; // 完整包自带内核，首次启动会自动释放
        } catch (Throwable t) {
            return true;
        }
    }

    static File dataDir(Context ctx) {
        return new File(rootDir(ctx), "data");
    }

    /** The $HOME magpie gives the agents (~/.claude, ~/.codex, …). */
    static File homeDir(Context ctx) {
        return new File(ctx.getFilesDir(), "home");
    }

    static File logDir(Context ctx) {
        return new File(ctx.getFilesDir(), "logs");
    }

    static File logFile(Context ctx) {
        return new File(logDir(ctx), "magpie.log");
    }

    static File callerKeysFile(Context ctx) {
        return new File(dataDir(ctx), "caller-keys.json");
    }

    // ------------------------------------------------------------------
    // ports
    // ------------------------------------------------------------------

    static int gatewayPort(Context ctx) {
        int p = Prefs.port(ctx);
        // 端口下限校验：<1024 是特权端口，普通 App 绑定会 EACCES 空转；回退默认端口。
        return p < 1024 ? Prefs.DEFAULT_PORT : p;
    }

    static int webPort(Context ctx) {
        int p = gatewayPort(ctx) + WEB_PORT_OFFSET;
        if (p > 65535) {
            p = 3430;
        }
        return p;
    }

    /** The address magpie binds for the gateway; 0.0.0.0 in LAN mode. */
    static String bindHost(Context ctx) {
        return Prefs.lan(ctx) ? "0.0.0.0" : Prefs.DEFAULT_HOST;
    }

    /** The Web UI is always reached over loopback by the WebView, but in
     *  LAN mode it is also bound on every interface so a computer on the
     *  same Wi-Fi can open it in its own browser. */
    static String webBind(Context ctx) {
        return Prefs.lan(ctx) ? "0.0.0.0" : Prefs.DEFAULT_HOST;
    }

    static String webUiUrl(Context ctx) {
        String locale = I18n.isEnglish() ? "en" : "zh";
        return "http://" + Prefs.browserHost(ctx) + ":" + webPort(ctx)
                + "/?locale=" + locale;
    }

    static String webUrl(Context ctx) {
        return webUiUrl(ctx) + "&k=" + Prefs.webKey(ctx);
    }

    // ------------------------------------------------------------------
    // service lifecycle
    // ------------------------------------------------------------------

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        destroyed = false;
        activeInstance = this;
        createChannel(this);
        // 静音音频保活（用户开启时才起；默认关）
        try {
            if (Prefs.silentAudio(this)) {
                SilentAudio.start(this);
            }
        } catch (Throwable t) {
            appendLog("静音音频保活启动失败：" + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId.set(startId);
        destroyed = false;
        activeInstance = this;
        // Android 12+ 要求 startForegroundService 后必须先调 startForeground，
        // 后续拒绝分支再 stopForeground/stopSelf 才不会触发未按时前台化异常。
        startForegroundCompat(stateNotification(this, startState()));
        String act = intent == null ? null : intent.getAction();
        // 看板模式：不启动本机网关（哪怕被开机广播 / 定时自检 / 误触 restart 拉起）
        if (Prefs.dashboardActive(this)) {
            appendLog("网关处于看板模式，忽略启动请求（action=" + act + "）");
            stopForeground(true);
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }

        // 通知栏「停止网关」：用户主动停止，最高优先级
        if (actionStop(this).equals(act)) {
            stop(this);
            return START_NOT_STICKY;
        }

        boolean userStart = actionUserStart(this).equals(act);
        boolean restartCmd = actionRestart(this).equals(act);
        boolean userRestart = restartCmd && intent != null
                && intent.getBooleanExtra(EXTRA_USER_RESTART, false);

        if (userStart || userRestart) {
            clearUserStopMarker(this, true);
            resetRecoveryWindow(this);
            cancelPendingRecovery("用户主动启动");
            NativeHome.notifyGatewayStartRequestedFromOutside();
        } else if (isUserStopped(this)) {
            // 被动路径（闹钟/守护/开机/Sticky null/打开界面/后台自检）一律不得清除 gateway.off
            long now = System.currentTimeMillis();
            if (now - lastPassiveBlockLogAt > 60_000L) {
                lastPassiveBlockLogAt = now;
                appendLog("用户已主动停止网关（gateway.off），拒绝被动拉起（action=" + act + "）");
            }
            stopForeground(true);
            stopSelfResult(startId);
            return START_NOT_STICKY;
        } else if (actionBoot(this).equals(act) && !Prefs.autostart(this)) {
            appendLog("开机自启开关已关闭，拒绝开机拉起");
            stopForeground(true);
            stopSelfResult(startId);
            return START_NOT_STICKY;
        } else if (!restartCmd && isCircuitCooling(this)) {
            // 熔断冷却期：闹钟/守护/开机/Sticky/被动 WATCHER 一律不得绕过熔断拉起；通知里提示手动启动
            appendLog("异常恢复熔断冷却中（剩余约 " + circuitRemainingMinutes(this)
                    + " 分钟），拒绝被动拉起（action=" + act + "）");
            startForegroundCompat(notification(this, "Magpie 自动恢复已暂停",
                    "熔断冷却剩余约 " + circuitRemainingMinutes(this)
                            + " 分钟；点本通知或打开 App 点「启动网关」手动恢复",
                    FOREGROUND_FLAGS));
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }

        int st = startState();
        startForegroundCompat(stateNotification(this, st));
        lastPostedState = st;
        lastPostedKey = notifKey(this, st);
        startNotifTicker();

        synchronized (RESTART_LOCK) {
            if (restarting && !restartCmd) {
                appendLog("已有重启流程在执行，本次启动请求并入当前重启（action=" + act + "）");
                return START_STICKY;
            }
            if (stopping.get() && !restartCmd && !userStart) {
                // stopInternal / stop 正在进行（stopping=true 且尚未销毁）：被动请求不得清除停止标志抢跑内核。
                appendLog("服务正在停止中，忽略本次非主动启动请求（action=" + act + "）");
                stopForeground(true);
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            if (!restarting) {
                stopping.set(false);
            }
        }

        if (restartCmd) {
            restart();
            return START_STICKY;
        }
        synchronized (LOCK) {
            if (process != null && process.isAlive()) {
                if (gatewayHttpState(this, webPort(this)) == GW_PROBE_OK) {
                    ready = true;
                    postState(this, ST_RUNNING);
                } else {
                    postState(this, ST_STARTING);
                }
                return START_STICKY;
            }
            if (!starting.compareAndSet(false, true)) {
                pendingRestart = true;
                return START_STICKY;
            }
            ready = false;
            lastBootStartedAt = System.currentTimeMillis();
            bootError = "";
            exitCode = -1;
        }
        Thread t = new Thread(this::bootIfAllowed, "magpie-boot");
        t.setDaemon(true);
        t.start();
        return START_STICKY;
    }

    private void bootIfAllowed() {
        if (!canRunKernelNow()) {
            appendLog("启动前服务已销毁/停止或处于看板模式，取消本次启动");
            synchronized (LOCK) {
                starting.set(false);
            }
            if (!destroyed) {
                stopForeground(true);
                stopSelfResult(lastStartId.get());
            }
            return;
        }
        boot();
    }

    private void clearUserStopMarker(Context ctx, boolean resumeGuard) {
        userStopRequested = false;
        stopping.set(false);
        try {
            offMarker(ctx).delete();
        } catch (Throwable ignored) {
        }
        if (resumeGuard) {
            try {
                ShizukuKeepAlive.clearOffMarker(ctx);
                ShizukuKeepAlive.resumeGuardAsync(ctx);
            } catch (Throwable ignored) {
            }
            try {
                AutoRevive.apply(ctx);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 用户主动启动网关：清除 gateway.off 并拉起（首页启动按钮、磁贴启动、导入中心启动）。 */
    public static void startUser(Context ctx) {
        Context app = ctx.getApplicationContext();
        userStopRequested = false;
        cancelPendingRecovery("用户主动启动");
        resetRecoveryWindow(app);
        try {
            offMarker(app).delete();
        } catch (Throwable ignored) {
        }
        try {
            ShizukuKeepAlive.clearOffMarker(app);
            ShizukuKeepAlive.resumeGuardAsync(app);
        } catch (Throwable ignored) {
        }
        try {
            AutoRevive.apply(app);
        } catch (Throwable ignored) {
        }
        Intent i = new Intent(app, GatewayService.class).setAction(actionUserStart(app));
        launchServiceSafely(app, i, true);
    }

    /**
     * 被动确保网关运行（打开主界面、从设置返回等）：
     * 若用户主动停过（gateway.off）则什么都不做，绝不替用户做决定。
     */
    public static boolean startIfAllowed(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (isUserStopped(app) || Prefs.dashboardActive(app) || isCircuitCooling(app)) {
            return false;
        }
        Intent i = new Intent(app, GatewayService.class).setAction(actionWatcher(app));
        launchServiceSafely(app, i, false);
        return true;
    }

    private static void launchServiceSafely(Context ctx, Intent i, boolean explicitUserAction) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            String cls = t.getClass().getSimpleName();
            appendLog("启动前台服务被系统拦截（" + cls + "）："
                    + (explicitUserAction ? "用户主动操作" : "被动请求"));
            if (explicitUserAction) {
                postNotice(ctx, "系统限制了后台启动网关",
                        "Android " + Build.VERSION.RELEASE
                                + " 阻止从后台启动前台服务（" + cls + "）。请打开 Magpie 纯净版后手动点启动。");
            }
        }
    }

    /**
     * 用户主动停止：写 gateway.off、取消一切待执行恢复、撤销闹钟/Job 恢复、杀内核并停前台服务。
     * 之后闹钟、开机、Shizuku/Root 守护、打开 App 都不会再拉起，直到用户显式启动。
     */
    public static void stop(Context ctx) {
        Context app = ctx.getApplicationContext();
        userStopRequested = true;
        cancelPendingRecovery("用户主动停止");
        try {
            offMarker(app).createNewFile();
        } catch (Throwable ignored) {
        }
        try {
            AutoRevive.cancelAll(app);
        } catch (Throwable ignored) {
        }
        try {
            if (Prefs.shizukuGuardOn(app)) {
                ShizukuKeepAlive.onGatewayStopped(app);
            }
        } catch (Throwable ignored) {
        }
        stopProcessAndService(app);
        appendLog("用户主动停止网关：已写入 gateway.off 并取消所有恢复任务");
        postNoticeDismiss(app);
        NativeHome.notifyGatewayStoppedFromOutside();
    }

    /**
     * 内部临时停服（改端口后重启 App、备份恢复、清缓存、切看板模式等）：
     * 不写 gateway.off，不置用户停止标记，停完是否重启由调用方决定。
     */
    public static void stopInternal(Context ctx) {
        Context app = ctx.getApplicationContext();
        cancelPendingRecovery("内部临时停服");
        GatewayService inst = activeInstance;
        if (inst != null) {
            inst.stopping.set(true);
        }
        stopProcessAndService(app);
        appendLog("内部临时停止网关（未写 gateway.off）");
    }

    private static void stopProcessAndService(Context app) {
        Process p;
        synchronized (LOCK) {
            p = process;
            process = null;
            kernelPid = -1;
            ready = false;
            starting.set(false);
            pendingRestart = false;
        }
        GatewayService inst = activeInstance;
        if (inst != null) {
            inst.stopping.set(true);
            inst.notifTickerRunning = false;
            Thread nt = inst.notifThread;
            if (nt != null) {
                nt.interrupt();
            }
            try {
                inst.stopForeground(true);
            } catch (Throwable ignored) {
            }
        }
        try {
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_ID);
            }
        } catch (Throwable ignored) {
        }
        final Process toKill = p;
        Thread killer = new Thread(() -> {
            if (toKill != null && toKill.isAlive()) {
                try {
                    toKill.destroy();
                    if (!toKill.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                        toKill.destroyForcibly();
                        toKill.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "magpie-stop-kill");
        killer.setDaemon(true);
        killer.start();
        DiagServer.stop();
        LocalProxy.stop();
        SilentAudio.stop(app);
        releaseWakeLock();
        try {
            app.stopService(new Intent(app, GatewayService.class));
        } catch (Exception ignored) {
        }
        MagpieWidgetProvider.refresh(app);
    }

    private static void postNoticeDismiss(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_ID + 7);
                nm.cancel(9303);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 通用重启：若用户已主动停止则拒绝执行（防 401 自愈、账号续期等后台逻辑复活网关）。 */
    public static void restart(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (isUserStopped(app)) {
            appendLog("用户已主动停止网关，忽略非用户发起的 restart");
            return;
        }
        // 端口被别的应用（例如并存的原版 Magpie）占用时，401 自愈 / 后台 restart 绝不能反复重启自己：
        // 重启本进程永远拿不回属于其它 uid 的端口，只会造成「401 → 自杀重启 → 还是 401」循环。
        try {
            int gw = gatewayPort(app);
            if (portBusy(gw)) {
                int uid = listeningUid(gw);
                if (uid > 0 && uid != android.os.Process.myUid()) {
                    portConflict = gw;
                    portConflictOwner = appNameForUid(app, uid);
                    appendLog("网关端口 " + gw + " 由其他应用（"
                            + (portConflictOwner.isEmpty() ? "uid=" + uid : portConflictOwner)
                            + "）占用，忽略非用户主动的重启请求（请修改本机端口或先停止对方）");
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        doRestartIntent(app, false);
    }

    /** 用户在界面上明确点「重启网关」：清 gateway.off 并立即重启。 */
    public static void restartUser(Context ctx) {
        Context app = ctx.getApplicationContext();
        userStopRequested = false;
        cancelPendingRecovery("用户主动重启");
        resetRecoveryWindow(app);
        try {
            offMarker(app).delete();
            ShizukuKeepAlive.clearOffMarker(app);
        } catch (Throwable ignored) {
        }
        doRestartIntent(app, true);
    }

    private static void doRestartIntent(Context app, boolean userInitiated) {
        try {
            Prefs.bumpKaRestart(app);
        } catch (Throwable ignored) {
        }
        Intent i = new Intent(app, GatewayService.class).setAction(actionRestart(app));
        if (userInitiated) {
            i.putExtra(EXTRA_USER_RESTART, true);
        }
        launchServiceSafely(app, i, userInitiated);
    }

    private boolean canRunKernelNow() {
        return GatewayRecoveryPolicy.shouldAllowKernelLaunch(
                destroyed, activeInstance == this, stopping.get(),
                isUserStopped(this), Prefs.dashboardActive(this));
    }

    private void boot() {
        if (!canRunKernelNow()) {
            synchronized (LOCK) {
                starting.set(false);
            }
            appendLog("boot 取消：服务已销毁/停止、用户主动停止或看板模式");
            return;
        }
        try {
            // ===== 1. 更新后首次启动：无条件清扫 =====
            //
            // 为什么在启动前做、而且不管有没有旧进程都做：
            // 「旧内核还占着端口」这件事的判据不该是猜名字，而应该是端口归属。
            // 每次升级都先扫一遍，能修的一定修好，修不了的（被别人占）也会被下面
            // 的校验明确报出来 —— 不会再出现「以为好了其实还坏着」。
            String key = sweepKey(this);
            boolean firstAfterUpdate = !key.equals(Prefs.lastSweepKey(this));
            if (firstAfterUpdate) {
                appendLog("版本或内核已变更，启动前清扫旧内核");
                int n = sweepKernels(this);
                appendLog("清扫完成，清理 " + n + " 个进程");
                // 先落盘再继续：万一后面崩了，也不会每次都重新扫（避免反复中断）
                Prefs.setLastSweepKey(this, key);
            }

            // ===== 1.5 数据目录统一（清扫旧内核之后、读配置之前）=====
            //
            // 为什么必须排在清扫之后：迁移会对 B 目录做「改名 → 建软链 → 删暂存」，
            // 旧内核若还活着并正在读写 B，改名会失败、写到一半的文件会丢。
            // 清扫（sweepKernels）先把所有旧内核干掉，这里才是安全的落点。
            //
            // 1.8.302 起内核改从 nativeLibraryDir 启动，那里没有 .portable 标记，
            // 内核于是把配置目录从 files/magpie/data 换成了 files/home/.config/magpie。
            // 老用户升级上来，WorkBuddy 账号和插件授权看起来"全没了"——其实还在老目录。
            try {
                DataDirMigration.Result mr = DataDirMigration.ensureLinked(this);
                if (mr != DataDirMigration.Result.NOTHING) {
                    appendLog("数据目录迁移：" + mr);
                }
            } catch (Throwable t) {
                appendLog("数据目录迁移失败（不影响启动）：" + t);
            }

            // ===== 2. 已有内核在服务？判断能不能直接复用 =====
            if (portOpen(Prefs.browserHost(this), webPort(this))
                    && gatewayIsOurs(this, webPort(this))) {
                int webHolder = listeningPid(webPort(this));
                int gwHolder = listeningPid(gatewayPort(this));
                // 健康的判据：网页端口用我们的 key 应答，且网关端口要么空着（内核
                // 正在绑），要么就是同一个进程在处理。两个端口不是同一个进程，
                // 就说明有个旧内核只占着网关 —— 正是「0 个模型 / 404」那种情况。
                if (gwHolder <= 0 || gwHolder == webHolder) {
                    synchronized (LOCK) {
                        ready = true;
                        starting.set(false);
                    }
                    postState(this, ST_RUNNING);
                    portConflict = 0;
                    portConflictOwner = "";
                    appendLog("网关已在运行（两个端口同一个内核），跳过重复启动");
                    TimezoneFix.ensureAsync(this);
                    // 复用已在运行的内核时，挂一个 watch 盯它的存活（current process 为 null 时也能监控）
                    if (process == null || !process.isAlive()) {
                        startWatchForExternalOwner(this, webHolder);
                    }
                    return;
                }
                appendLog("网关端口 " + gatewayPort(this) + " 由另一个内核（pid=" + gwHolder
                        + "）占用，清扫后重新启动");
                sweepKernels(this);
                // 清扫把网页端口那个内核也清掉了，往下走正常启动流程
            }

            // ===== 3. 端口被占但不是我们的 key：分清是我们残留还是别的应用 =====
            int gw = gatewayPort(this);
            if (portBusy(gw) || portBusy(webPort(this))) {
                int port = portBusy(gw) ? gw : webPort(this);
                int ownerUid = listeningUid(port);
                if (ownerUid == android.os.Process.myUid()) {
                    appendLog("端口 " + port + " 被上次残留的内核占用，自动清理");
                    int n = sweepKernels(this);
                    appendLog("已清理 " + n + " 个残留进程，等待端口释放");
                    for (int i = 0; i < 40 && portBusy(port); i++) {
                        sleep(150);
                    }
                    if (portBusy(port)) {
                        portConflict = port;
                        portConflictOwner = "";
                        appendLog("端口 " + port + " 仍未释放");
                    }
                } else if (ownerUid > 0) {
                    portConflict = port;
                    portConflictOwner = appNameForUid(this, ownerUid);
                    appendLog("端口 " + port + " 被其他应用占用："
                            + (portConflictOwner.isEmpty() ? "未知" : portConflictOwner)
                            + "（uid=" + ownerUid + "）；没有 root 权限，无法自动清理");
                } else {
                    // ownerUid < 0：读不到 /proc/net/tcp（Android 10+ 常见，hidepid/SELinux 限制）。
                    // 以前这里什么都不做，于是「旧内核还占着端口、新内核绑不上」会一直卡住，
                    // 表现为内核自己报「由更旧的 magpie 提供」，而按钮点了也关不掉。
                    // 兜底：不看端口归属，直接按 cmdline 扫同 uid 的 magpie 进程并清掉。
                    appendLog("读不到端口归属（/proc/net/tcp 不可读），按进程名兜底清理");
                    int n = sweepKernels(this);
                    appendLog("按名字清理 " + n + " 个旧内核进程");
                    for (int i = 0; i < 30 && portBusy(port); i++) {
                        sleep(150);
                    }
                    if (portBusy(port)) {
                        portConflict = port;
                        portConflictOwner = "";
                        appendLog("端口 " + port + " 仍被占用（旧内核可能属于别的应用）");
                    }
                }
            }

            if (!canRunKernelNow()) {
                appendLog("boot 在清扫/准备阶段被取消（服务已销毁或主动停止）");
                synchronized (LOCK) {
                    starting.set(false);
                }
                return;
            }
            patchPlugins(this);
            File bin = ensureBinary(this);
            if (!canRunKernelNow()) {
                synchronized (LOCK) {
                    starting.set(false);
                }
                appendLog("boot 在内核准备完成后取消（服务已销毁或主动停止）");
                return;
            }
            startProcess(this, bin);
            if (!canRunKernelNow()) {
                appendLog("startProcess 返回时服务已销毁或已停止，跳过端口校验与后续启动任务");
                return;
            }
            // ===== 4. 启动后校验：网关端口必须由「我刚拉起的那个进程」在服务 =====
            //
            // 这一步是防「假成功」的最后一道。1.8.259 就是没做这一步：日志写着
            // 「新内核已接管网关」，实际 3425 还在旧内核手里。
            if (canRunKernelNow()) {
                verifyGatewayOwnership();
            }
            // 关闭 magpie 自带更新后置到后台：两次 execQuiet 各可等 30s，别拖住首启（见 #48）。
            Thread q = new Thread(() -> quietOwnUpdater(bin), "magpie-quiet-updater");
            q.setDaemon(true);
            q.start();
        } catch (Exception e) {
            Log.e(TAG, "boot failed", e);
            String brief = sanitizeReason(e.getClass().getSimpleName() + ": " + e.getMessage());
            synchronized (LOCK) {
                starting.set(false);
                bootError = brief;
            }
            appendLog("Magpie 启动失败：" + brief);
            if (canRunKernelNow()) {
                requestAutoRecovery(this, "启动失败：" + brief, false);
            }
        }
    }

    /**
     * 让 magpie 自己的自动更新闭嘴。
     *
     * <p>它按 {@code runtime.GOOS} 算资产名：这个壳发的是 {@code GOOS=android}
     * 的二进制，算出来是对的（magpie-cli-android-arm64），但 Web UI 里那个「更新」
     * 按钮走的是 magpie 自己的替换逻辑，在手机沙箱里换完还得重启整个 App，体验不如下面
     * 壳里的更新页；而自建版（GOOS=linux）算出来的是桌面 GUI 版，换上就段错误。
     * 所以两边都只留壳的更新页这一条路。
     */
    private void quietOwnUpdater(File bin) {
        if (Prefs.updatesManaged(this)) {
            return;
        }
        try {
            execQuiet(bin, "settings", "set", "noAutoUpdate", "on");
            execQuiet(bin, "settings", "set", "noUpdatePill", "on");
            Prefs.setUpdatesManaged(this, true);
            appendLog("已关掉 magpie 自己的自动更新，更新走 App 的「⋮ → 检查更新」");
        } catch (Exception e) {
            appendLog("关 magpie 自带更新失败（不影响使用）：" + e.getMessage());
        }
    }

    private void execQuiet(File bin, String... args) throws IOException {
        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        for (String a : args) {
            cmd.add(a);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(rootDir(this));
        pb.redirectErrorStream(true);
        java.util.Map<String, String> env = pb.environment();
        env.put("HOME", homeDir(this).getAbsolutePath());
        Process p = pb.start();
        // 先把子进程输出读干再等退出：出错时 magpie 可能打印长堆栈，
        // 塞满 pipe 缓冲（~64KB）会让它卡在 write 上，waitFor 就白等 30 秒。
        // 输出丢弃（这本来就是 execQuiet）。
        Thread drain = new Thread(() -> {
            try (java.io.InputStream in = p.getInputStream()) {
                byte[] buf = new byte[4096];
                while (in.read(buf) != -1) {
                    // 丢
                }
            } catch (Exception ignored) {
            }
        }, "execQuiet-drain");
        drain.setDaemon(true);
        drain.start();
        boolean finished = false;
        try {
            finished = p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!finished) {
            p.destroy(); // 超时：强制收尾，避免首启被卡死的子进程拖住
        }
        // 等 drain 把剩余输出读完（否则线程泄漏），再看退出码
        try {
            drain.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            int code = p.exitValue();
            if (code != 0) {
                appendLog("execQuiet " + args[0] + " 退出码 " + code);
            }
        } catch (IllegalThreadStateException ignored) {
            // 还没退出（极少见），忽略
        }
    }

    private void startProcess(Context ctx, File bin) throws IOException {
        if (!canRunKernelNow()) {
            throw new IOException("启动前服务已销毁/停止、收到主动停止或看板模式，取消拉起内核");
        }
        String gwHost = bindHost(ctx);
        int gwPort = gatewayPort(ctx);
        int web = webPort(ctx);

        // 端口冲突检测（只提示，不改端口）：若 3425/3430 已被别的进程 listen，我们绑不上=被占。
        // 用户可能装了另一款 magpie 类应用在跑，占住端口 → 我们起不来但软件仍往别人端口发请求 → 401。
        portConflict = 0;
        try {
            if (portBusy(gwPort) || portBusy(web)) {
                portConflict = portBusy(gwPort) ? gwPort : web;
                appendLog("端口被占用：" + portConflict + "（可能装了另一款 magpie 类应用）");
            }
        } catch (Throwable ignored) {
        }

        // magpie 是 CGO 关掉的静态 Go：域名解析读 /etc/resolv.conf，读不到就去连
        // 127.0.0.1:53 / ::1:53（Android 上没人监听）。把它的出站 HTTP 交给本机
        // 代理，域名由 Java 走 netd 解析 —— 见 LocalProxy 的注释。
        String proxyUrl = "";
        try {
            proxyUrl = LocalProxy.ensure();
        } catch (IOException e) {
            appendLog("本地代理起不来（" + e.getMessage() + "），域名解析可能会失败");
        }

        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("serve");
        cmd.add("--web=" + webBind(ctx) + ":" + web);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(rootDir(ctx));
        pb.redirectErrorStream(true);

        Map<String, String> env = pb.environment();
        env.put("HOME", homeDir(ctx).getAbsolutePath());
        env.put("USERPROFILE", homeDir(ctx).getAbsolutePath());
        env.put("PATH", bin.getParentFile().getAbsolutePath() + ":" + safePath());
        env.put("MAGPIE_ADDR", gwHost + ":" + gwPort);
        env.put("MAGPIE_WEB_KEY", Prefs.webKey(ctx));
        // 纯净版：关闭上游内核的付费合作伙伴列表拉取、置顶展示、红点提醒与曝光统计。
        // MAGPIE_PARTNERS=off 是上游内核官方支持的关闭开关；已添加的供应商正常使用不受影响。
        env.put("MAGPIE_PARTNERS", "off");
        // Houdini/ARM 翻译层下 Go 运行时异步信号抢占（suspendG / casfrom_Gscanstatus）会触发 SIGSEGV(139)；
        // 关闭 asyncpreempt 后避免翻译层在信号栈上切栈崩溃（同步抢占仍保留）。
        if (!env.containsKey("GODEBUG") || env.get("GODEBUG").indexOf("asyncpreempt") < 0) {
            env.put("GODEBUG", "asyncpreemptoff=1");
        }
        appendLog("webkey 就绪：" + fp(Prefs.webKey(ctx))
                + "（已固定=" + Prefs.isWebKeyLocked(ctx) + "）");
        env.put("MAGPIE_UPDATE_FEED", Prefs.updateFeed(ctx));
        env.put("MAGPIE_TRUST_PROXY", "");
        if (proxyUrl.length() > 0) {
            // magpie 的 netproxy 在 Settings 没设 Proxy 时会读环境变量
            env.put("HTTP_PROXY", proxyUrl);
            env.put("HTTPS_PROXY", proxyUrl);
            env.put("http_proxy", proxyUrl);
            env.put("https_proxy", proxyUrl);
            env.put("NO_PROXY", "127.0.0.1,localhost,::1");
            env.put("no_proxy", "127.0.0.1,localhost,::1");
        }
        env.put("TERM", "xterm-256color");
        env.put("LANG", "C.UTF-8");
        env.put("LC_ALL", "C.UTF-8");
        env.put("TZ", java.util.TimeZone.getDefault().getID());
        // 内置 bun 变体：APK 带了 libmagpiebun.so，系统解到 nativeLibraryDir，直接给内核用。
        File bundledBun = nativeLib(ctx, "libmagpiebun.so");
        if (bundledBun != null) {
            env.put("MAGPIE_BUN", bundledBun.getAbsolutePath());
            appendLog("bun 来自 nativeLibraryDir：" + bundledBun);
        }

        Process p;
        try {
            p = pb.start();
            appendLog("以 targetSdk 28 直接 exec 启动");
        } catch (IOException direct) {
            // Android 10+ W^X: the system linker is allowed to load an
            // ELF out of app data even where exec() is refused.
            List<String> alt = new ArrayList<>();
            alt.add("/system/bin/linker64");
            alt.addAll(cmd);
            ProcessBuilder pb2 = new ProcessBuilder(alt);
            pb2.directory(rootDir(ctx));
            pb2.redirectErrorStream(true);
            pb2.environment().putAll(env);
            appendLog("直接 exec 被拒（" + direct.getMessage() + "），改用 /system/bin/linker64 启动");
            p = pb2.start();
        }

        synchronized (LOCK) {
            if (!canRunKernelNow()) {
                starting.set(false);
                try {
                    p.destroyForcibly();
                } catch (Throwable ignored) {
                }
                int orphanPid = pidOf(p);
                if (orphanPid > 0) {
                    try {
                        android.os.Process.sendSignal(orphanPid, 9);
                    } catch (Throwable ignored) {
                    }
                }
                appendLog("内核 spawn 完成时服务已销毁/停止，立即回收子进程，绝不留下孤儿内核");
                return;
            }
            process = p;
            starting.set(false);
            // 记录 pid：ourKernelPid 以它为准（不靠 exe 名，
            // bundled 版 exe 是 libmagpie.so、回退时是 linker64）
            int pid = pidOf(p);
            kernelPid = pid > 0 ? pid : -1;
            procLifecycle.put(p, new long[]{System.currentTimeMillis(), 0L, restartGeneration.get()});
        }

        // 启动期间被挡下的请求（restart / 自动重试）在这里补跑一次。
        // 放在 starting 放开之后、post 到主线程，避免和本次 boot 抢 LOCK。
        if (pendingRestart) {
            pendingRestart = false;
            appendLog("启动期间有排队请求，本轮结束后补跑一次");
            new Thread(() -> {
                try {
                    Thread.sleep(800);   // 让本次 boot 的善后（Diag/Proxy）先跑完
                } catch (InterruptedException ignored) {
                }
                if (canRunKernelNow()) {
                    GatewayService.restart(ctx);
                }
            }, "magpie-boot-queued").start();
        }

        // 诊断端口跟着内核走：内核在，端口就在（AI 排查用，见 DiagServer 注释）
        DiagServer.ensure(ctx);

        // 定时缓存清理：到点了静默清一轮（不弹 UI，日志里记一条）。加「已在跑」守卫 + daemon，
        // 避免每次 boot/自动重启都叠一条线程。
        if (!autocleanRunning) {
            autocleanRunning = true;
            Thread ac = new Thread(() -> {
                try {
                    CacheCleaner.autoCleanIfDue(ctx);
                } catch (Exception e) {
                    Log.w(TAG, "auto clean: " + e.getMessage());
                } finally {
                    autocleanRunning = false;
                }
            }, "magpie-autoclean");
            ac.setDaemon(true);
            ac.start();
        }

        acquireWakeLock(ctx);
        startWakeSleeper(ctx);

        final Process child = p;
        Thread lt = new Thread(() -> pumpLog(ctx, child), "magpie-log");
        lt.setDaemon(true);
        lt.start();

        Thread wt = new Thread(() -> watch(ctx, child, gwHost, gwPort, web), "magpie-watch");
        wt.setDaemon(true);
        wt.start();
    }

    private static String safePath() {
        String p = System.getenv("PATH");
        return p == null ? "/system/bin:/system/xbin:/vendor/bin" : p;
    }

    /** 从 magpie 启动横幅里抓真实 web key：● magpie web on http://127.0.0.1:3430/?k=&lt;32hex&gt; */
    private static final java.util.regex.Pattern KEY_LINE =
            java.util.regex.Pattern.compile("magpie web on\\s+http://[^\\s]*[?&]k=([0-9a-fA-F]{32})");

    /** 只打前 8 位，别把完整 key 写进日志。 */
    private static String fp(String k) {
        return (k == null || k.length() < 8) ? "?" : k.substring(0, 8) + "…";
    }

    /** Reads magpie's own output into the log ring and Logcat, then waits. */
    private void pumpLog(Context ctx, Process p) {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                lastActivityAt = System.currentTimeMillis();
                // 有新请求/活动时，若息屏省电把唤醒锁放了，这里补回（补齐原来只能等亮屏的死代码）
                ensureWakeLockForActivity(ctx);
                appendLog(line);
                Log.i(TAG, line);
                syncKeyFromLine(ctx, line); // magpie 启动横幅带真实 key：抓到就对齐本地
            }
        } catch (Exception ignored) {
        }
        appendLog("— magpie 的输出结束 —");
    }

    /**
     * magpie 打印「另一个 magpie 占着网关」时自愈。
     *
     * <p>原文：
     * <pre>gateway: magpie 0.1.4738 (serve, pid 18863) serves http://127.0.0.1:3425,
     * older than this one (0.1.5803); agents' requests go through it until it quits
     * ! another magpie serves the gateway there: this one serves it once that one stops</pre>
     *
     * <p>这句话的意思是「新内核没接管网关」：网页是我们这个进程，/v1 却打到旧内核上。
     * 用户侧表现就是「拉取到 0 个模型」「HTTP 404」，只有重启手机才能好。
     *
     * <p>处理：杀掉旧内核；端口释放后如果网关仍不是我们的，就重启一次服务
     * （有些内核版本看到端口被占就直接放弃，不会自己接管）。
     */
    private void handleStaleGatewayLine(Context ctx, String line) {
        if (line == null) {
            return;
        }
        if (line.indexOf("another magpie serves the gateway") < 0
                && line.indexOf("agents' requests go through it until it quits") < 0) {
            return;
        }
        // 只自愈一次：否则每次重启后新内核又打印同一句，会无限重启下去
        synchronized (GatewayService.class) {
            if (staleGatewayHeals >= 1) {
                appendLog("旧内核仍占着网关端口，已尝试接管过，不再自动重启");
                return;
            }
            staleGatewayHeals++;
        }
        appendLog("检测到旧内核仍占着网关端口，正在接管");
        portConflict = gatewayPort(ctx);
        portConflictOwner = "";
        new Thread(() -> {
            int n = sweepKernels(ctx);
            appendLog("已清理 " + n + " 个旧内核进程");
            int gw = gatewayPort(ctx);
            for (int i = 0; i < 40 && portBusy(gw); i++) {
                sleep(150);
            }
            // 给新内核几秒钟自己接管（多数版本会）
            //
            // 判定必须看**网关端口**：网页端口一直是我们的，用它判定会永远"成功"。
            // 实测 1.8.259 就踩了这个：日志写着「新内核已接管网关，端口冲突解除」，
            // 而 3425 仍在旧内核手里。
            for (int i = 0; i < 20; i++) {
                if (!gatewayHeldByOther(ctx)) {
                    appendLog("新内核已接管网关，端口冲突解除");
                    portConflict = 0;
                    portConflictOwner = "";
                    return;
                }
                sleep(300);
            }
            // 没接管：重启一次，让新内核重新绑定网关端口
            appendLog("新内核未自动接管网关，重启一次");
            restartSoon();
        }, "magpie-takeover").start();
    }

    /**
     * 前台服务启动。
     *
     * <p>targetSdk 34（Android 14）起，两参 {@code startForeground(id, notification)}
     * 会因为「没声明前台服务类型」直接抛 {@code MissingForegroundServiceTypeException}，
     * 网关当场起不来。所以 34+ 走三参并传 specialUse（manifest 里已声明）。
     * 31~33 三参 API 存在但 specialUse 常量是 34 才加的，用字面量传值。
     */
    private void startForegroundCompat(android.app.Notification n) {
        if (Build.VERSION.SDK_INT >= 29) {
            // FOREGROUND_SERVICE_TYPE_SPECIAL_USE = 0x40000000（API 34 常量，用字面量兼容低版本）
            final int specialUse = 0x40000000;
            try {
                startForeground(NOTIF_ID, n, specialUse);
                return;
            } catch (Throwable ignored) {
                // 个别 ROM 对 specialUse 不认，退回两参（仅 targetSdk<=33 时可行）
            }
        }
        startForeground(NOTIF_ID, n);
    }

    /** magpie 启动横幅带真实 key：抓到就对齐本地，避免 key 不同步导致全站 401。 */
    private void syncKeyFromLine(Context ctx, String line) {
        try {
            handleStaleGatewayLine(ctx, line);
            if (line == null || line.indexOf("magpie web on") < 0) {
                return;
            }
            java.util.regex.Matcher m = KEY_LINE.matcher(line);
            if (!m.find()) {
                return;
            }
            String real = m.group(1);
            String local = Prefs.webKey(ctx);
            if (real.equalsIgnoreCase(local)) {
                appendLog("webkey 校验通过：" + fp(real));
                return;
            }
            Prefs.setWebKey(ctx, real);
            appendLog("检测到 magpie 实际 key 与本地不一致，已自动对齐：" + fp(local) + " → " + fp(real));
            // 让 WebView 自动重载（复用 401 自愈那套：MainActivity.onResume 看 webHealAt）
            MagpieApi.webHealAt = System.currentTimeMillis();
            // 注意：**不能**在这里无条件清 portConflict。
            // 拿到网页 key 只说明「网页端口是我们的」，不代表网关端口（3425）也是。
            // 实测事故：旧内核占着 3425，网页端口是我们自己 → 这里把冲突清掉，
            // 横幅消失，用户以为正常，实际 /v1 全打到旧内核（0 模型 / 404）。
            if (!portBusy(gatewayPort(ctx))) {
                portConflict = 0;
                portConflictOwner = "";
            }
        } catch (Throwable t) {
            appendLog("解析 magpie key 失败：" + t);
        }
    }

    /**
     * 从日志尾巴里回读 magpie 真实 key 并对齐本地；有变化返回 true。
     *
     * <p>为什么需要它：{@link #syncKeyFromLine} 只在「日志行流进来」的那一刻生效。
     * 如果 WebView 已经用旧 key 加载过、用户又没切后台，就没有第二次机会对齐。
     * 页面自己认出「这是登录页」时调用这个方法，把最近一条横幅里的 key 取回来。
     */
    static synchronized boolean resyncKeyFromLog(Context ctx) {
        String all;
        synchronized (TAIL_LOCK) {
            all = tail.toString();
        }
        if (all.isEmpty()) {
            return false;
        }
        java.util.regex.Matcher m = KEY_LINE.matcher(all);
        String last = null;
        while (m.find()) {
            last = m.group(1);
        }
        if (last == null || last.length() < 8) {
            return false;
        }
        String local = Prefs.webKey(ctx);
        if (last.equalsIgnoreCase(local)) {
            return false;
        }
        Prefs.setWebKey(ctx, last);
        appendLog("页面报告密钥不同步，已从日志回读并对齐：" + fp(local) + " → " + fp(last));
        MagpieApi.webHealAt = System.currentTimeMillis();
        portConflict = 0;
        portConflictOwner = "";
        return true;
    }

    /** 等内核 HTTP 就绪（带 webKey 鉴权打 / 或 /api/state，不只看 TCP 端口），随后等进程退出。 */
    private void watch(Context ctx, Process p, String host, int gwPort, int webPort) {
        long[] spawnMeta = procLifecycle.get(p);
        final long spawnGeneration = (spawnMeta != null && spawnMeta.length > 2) ? spawnMeta[2] : 0L;
        boolean everHttpReady = false;
        for (int i = 0; i < 300 && p.isAlive(); i++) {
            if (isUserStopped(ctx) || stopping.get()) {
                break;
            }
            if (probeQuick(webPort) == GW_PROBE_OK) {
                boolean adoptedExisting;
                synchronized (LOCK) {
                    adoptedExisting = process != p;
                    ready = !adoptedExisting;
                }
                if (adoptedExisting) {
                    appendLog("旧 watch 在就绪前已被新进程接管，不再覆盖状态");
                    return;
                }
                lastBootStartedAt = System.currentTimeMillis() - BOOT_GRACE_MS - 1L;
                lastHttpHealthCheckAt = System.currentTimeMillis();
                consecutiveHttpFails = 0;
                everHttpReady = true;
                long[] meta = procLifecycle.get(p);
                if (meta != null) {
                    meta[1] = 1L;
                }
                notifyReady(ctx);
                if (portConflict != 0) {
                    if (gatewayIsOurs(ctx, webPort)) {
                        portConflict = 0;
                        portConflictOwner = "";
                        appendLog("端口冲突误报已清除（确认是我们自己的网关）");
                    } else {
                        appendLog("端口 " + portConflict
                                + " 上运行的不是本软件的网关（可能被其他应用占用）");
                    }
                }
                TimezoneFix.ensureAsync(ctx);
                break;
            }
            sleep(500);
        }
        int code = -1;
        try {
            code = p.waitFor();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        boolean stillMine;
        synchronized (LOCK) {
            stillMine = process == p;
            if (stillMine) {
                exitCode = code;
                ready = false;
                process = null;
                kernelPid = -1;
            }
        }
        if (!stillMine) {
            appendLog("旧 watch 退出（已被新流程接管），不改全局状态");
            return;
        }
        String reason = GatewayRecoveryPolicy.describeExitCode(code);
        Prefs.shared(ctx).edit()
                .putString("gw_last_exit_reason", reason)
                .putLong("gw_last_exit_at", System.currentTimeMillis())
                .apply();
        appendLog("magpie 退出，" + reason);

        boolean spawnedByCurrentRestart = spawnGeneration == restartGeneration.get();
        if (GatewayRecoveryPolicy.isOldKernelExitDuringRestart(
                isUserStopped(ctx), restarting, spawnedByCurrentRestart)) {
            appendLog("本次退出属于重启/恢复流程中的旧内核退出，保留前台服务托管后续启动");
            return;
        }
        if (isUserStopped(ctx) || stopping.get() || Prefs.dashboardActive(ctx) || destroyed) {
            appendLog("本次退出属于主动停止/内部停服/看板模式，不做自动恢复");
            postState(ctx, ST_DOWN);
            if (!destroyed) {
                stopForeground(true);
                stopSelfResult(lastStartId.get());
            }
            return;
        }
        long[] meta = procLifecycle.get(p);
        long procStartAt = meta != null ? meta[0] : lastBootStartedAt;
        long runDurationMs = Math.max(0L, System.currentTimeMillis() - procStartAt);
        boolean wasEverReady = everHttpReady || (meta != null && meta[1] == 1L);
        if (GatewayRecoveryPolicy.shouldResetWindowOnExit(wasEverReady, runDurationMs)) {
            appendLog("内核本轮已就绪且稳定运行了 " + (runDurationMs / 1000L)
                    + " 秒（>=60s），将本次视为孤立事件，退出重试计数清零");
            resetRecoveryWindow(ctx);
        }
        if (code == 0) {
            appendLog("内核以 code=0 自行退出，不进入异常重试（如需运行请手动启动）");
            recordRecoveryEvent(ctx, reason + "，非异常退出码，未自动拉起");
            postState(ctx, ST_DOWN);
            if (!restarting) {
                stopForeground(true);
                stopSelfResult(lastStartId.get());
            }
            return;
        }
        notifyDown(ctx, code);
        requestAutoRecovery(ctx, reason, false);
        // 仍在退避等待恢复时不 stopSelf：前台服务托管这次待执行的重试（低频 Handler 唤醒）。
    }

    /**
     * 复用已在运行的内核（process 引用为空但端口是本包的）时，用 30 秒低频检查盯它的 HTTP 健康。
     * 不反复扫 /proc，只在 HTTP 连续失败时交给带窗口/熔断的恢复策略。
     */
    private void startWatchForExternalOwner(Context ctx, int pid) {
        final int targetPid = pid;
        Thread t = new Thread(() -> {
            int fails = 0;
            while (!destroyed && !isUserStopped(ctx) && !stopping.get()) {
                sleep(30_000);
                if (destroyed || isUserStopped(ctx) || stopping.get() || Prefs.dashboardActive(ctx)) {
                    return;
                }
                boolean pidAlive = targetPid <= 0 || new File("/proc/" + targetPid).exists();
                int st = probeQuick(webPort(ctx));
                if (st == GW_PROBE_OK && pidAlive) {
                    fails = 0;
                    synchronized (LOCK) {
                        ready = true;
                    }
                    notifyReady(ctx);
                    continue;
                }
                if (st == GW_PROBE_BAD_KEY) {
                    continue;  // key 尚未同步：交给 resyncKeyFromLog，不当假死杀
                }
                fails++;
                appendLog("复用内核健康检查未通过（第 " + fails + " 次，pid 存活=" + pidAlive
                        + "，TCP 监听=" + portOpen("127.0.0.1", webPort(ctx)) + "）");
                if (fails >= 2 || !pidAlive) {
                    requestAutoRecovery(ctx,
                            pidAlive ? "HTTP 连续 2 次无响应（" + lastProbeWhy() + "）"
                                    : "复用的内核进程（pid=" + targetPid + "）已退出",
                            pidAlive);
                    return;
                }
            }
        }, "magpie-ext-watch");
        t.setDaemon(true);
        t.start();
    }

    private int probeQuick(int webPort) {
        return probeQuick(webPort, Prefs.webKey(this));
    }

    /** 给 AutoRevive 用的短超时 HTTP 探活（避免 Receiver goAsync 超 10 秒 ANR）。 */
    static boolean quickHttpOk(Context ctx) {
        return probeQuick(webPort(ctx), Prefs.webKey(ctx)) == GW_PROBE_OK;
    }

    private static int probeQuick(int webPort, String key) {
        int c1 = probeHttpOnce(webPort, "/", key, true, 1000, 2000);
        if (c1 == 200) {
            return GW_PROBE_OK;
        }
        int c2 = probeHttpOnce(webPort, "/api/state?last=1", key, false, 1000, 2000);
        if (c2 == 200) {
            return GW_PROBE_OK;
        }
        if (c1 == 401 || c1 == 403 || c2 == 401 || c2 == 403) {
            return GW_PROBE_BAD_KEY;
        }
        return GW_PROBE_FAIL;
    }

    /**
     * 统一的异常自动恢复入口（watch 进程退出、启动异常、HTTP 假死、AutoRevive 共用）。
     * 退避 2/4/8/16/30s，10 分钟窗口最多 5 次，第 6 次熔断冷却 15 分钟；全程受 gateway.off 约束。
     */
    static boolean requestAutoRecovery(Context ctx, String cause, boolean restartIfAlive) {
        final Context app = ctx.getApplicationContext();
        if (isUserStopped(app) || Prefs.dashboardActive(app)) {
            return false;
        }
        GatewayService instNow = activeInstance;
        if (instNow == null || instNow.destroyed) {
            // 服务未在前台运行：同样严格执行退避延迟，绝不绕过 backoff 立即拉起。
            final String cleanCause0 = sanitizeReason(cause);
            synchronized (RECOVERY_LOCK) {
                GatewayRecoveryPolicy.Decision d = GatewayRecoveryPolicy.decide(
                        loadRecoveryState(app), System.currentTimeMillis(), isUserStopped(app));
                saveRecoveryState(app, d.state);
                if (!d.allowed) {
                    nextRecoverySummary = "";
                    recordRecoveryEvent(app, cleanCause0 + " → " + d.reason);
                    appendLog("[自动恢复] " + cleanCause0 + " → " + d.reason);
                    if (GatewayRecoveryPolicy.isCircuitCooling(d.state, System.currentTimeMillis())) {
                        postNotice(app, "网关自动恢复已暂停", d.reason);
                    }
                    return false;
                }
                final int gen0 = recoveryGeneration.get();
                final long delay0 = d.delayMs;
                nextRecoverySummary = d.reason + "（" + cleanCause0 + "），约 " + (delay0 / 1000L) + " 秒后尝试";
                recordRecoveryEvent(app, cleanCause0 + " → " + d.reason + "，" + (delay0 / 1000L) + "s 后执行");
                appendLog("[自动恢复] " + nextRecoverySummary + "（服务未存活，延迟后拉起前台服务）");
                if (recoveryHandler == null) {
                    recoveryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
                }
                if (pendingRecoveryRunnable != null) {
                    recoveryHandler.removeCallbacks(pendingRecoveryRunnable);
                }
                Runnable r0 = new Runnable() {
                    @Override
                    public void run() {
                        synchronized (RECOVERY_LOCK) {
                            if (pendingRecoveryRunnable == this) {
                                pendingRecoveryRunnable = null;
                            }
                        }
                        if (gen0 != recoveryGeneration.get() || isUserStopped(app) || Prefs.dashboardActive(app)) {
                            appendLog("[自动恢复] 延迟任务到期时已取消（代际失效/用户停止/看板模式）");
                            return;
                        }
                        nextRecoverySummary = "";
                        GatewayService live = activeInstance;
                        if (live != null && !live.destroyed) {
                            live.recoverNow(app, restartIfAlive, cleanCause0);
                        } else {
                            Intent i = new Intent(app, GatewayService.class).setAction(actionWatcher(app));
                            launchServiceSafely(app, i, false);
                        }
                    }
                };
                pendingRecoveryRunnable = r0;
                recoveryHandler.postDelayed(r0, delay0);
                return true;
            }
        }
        final String cleanCause = sanitizeReason(cause);
        synchronized (RECOVERY_LOCK) {
            if (isUserStopped(app)) {
                return false;
            }
            GatewayRecoveryPolicy.Decision d = GatewayRecoveryPolicy.decide(
                    loadRecoveryState(app), System.currentTimeMillis(), false);
            saveRecoveryState(app, d.state);
            if (!d.allowed) {
                nextRecoverySummary = "";
                appendLog("[自动恢复] " + cleanCause + " → " + d.reason);
                recordRecoveryEvent(app, cleanCause + " → " + d.reason);
                postStateStatic(app, ST_DOWN);
                long now = System.currentTimeMillis();
                if (now - lastCircuitNoticeAt > 10L * 60 * 1000L) {
                    lastCircuitNoticeAt = now;
                    postNotice(app, "网关自动恢复已暂停", d.reason + "。可打开 Magpie 纯净版手动点「启动」。");
                }
                GatewayService inst0 = activeInstance;
                if (inst0 != null && !restarting) {
                    inst0.stopForeground(true);
                    inst0.stopSelfResult(inst0.lastStartId.get());
                }
                return false;
            }
            final int gen = recoveryGeneration.get();
            final long delay = d.delayMs;
            final String summary = d.reason + "（" + cleanCause + "），约 "
                    + (delay / 1000L) + " 秒后尝试";
            nextRecoverySummary = summary;
            appendLog("[自动恢复] " + summary);
            recordRecoveryEvent(app, cleanCause + " → " + d.reason + "，" + (delay / 1000L) + "s 后执行");
            postStateStatic(app, ST_DOWN);

            if (recoveryHandler == null) {
                recoveryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            }
            if (pendingRecoveryRunnable != null) {
                recoveryHandler.removeCallbacks(pendingRecoveryRunnable);
            }
            Runnable r = new Runnable() {
                @Override
                public void run() {
                    synchronized (RECOVERY_LOCK) {
                        if (pendingRecoveryRunnable == this) {
                            pendingRecoveryRunnable = null;
                        }
                    }
                    if (gen != recoveryGeneration.get() || isUserStopped(app)
                            || Prefs.dashboardActive(app)) {
                        appendLog("[自动恢复] 延迟任务到期时已取消（代际失效或用户已主动停止）");
                        return;
                    }
                    nextRecoverySummary = "";
                    GatewayService inst = activeInstance;
                    if (inst == null || inst.destroyed) {
                        Intent i = new Intent(app, GatewayService.class).setAction(actionWatcher(app));
                        launchServiceSafely(app, i, false);
                        return;
                    }
                    inst.recoverNow(app, restartIfAlive, cleanCause);
                }
            };
            pendingRecoveryRunnable = r;
            recoveryHandler.postDelayed(r, delay);
            return true;
        }
    }

    private void recoverNow(Context app, boolean restartIfAlive, String cause) {
        if (!canRunKernelNow()) {
            GatewayService live = activeInstance;
            if (restarting && live != null && !live.destroyed && !isUserStopped(app)
                    && !Prefs.dashboardActive(app)) {
                scheduleRecoverRetry(app, restartIfAlive, cause);
            }
            return;
        }
        synchronized (RESTART_LOCK) {
            if (restarting) {
                scheduleRecoverRetry(app, restartIfAlive, cause);
                return;
            }
            restarting = true;
            restartGeneration.incrementAndGet();
            stopping.set(true);
        }
        Thread t = new Thread(() -> {
            try {
                killProcess();
                sweepKernels(app);
                waitPortsFree();
                if (!GatewayRecoveryPolicy.shouldContinueRestartAfterKill(
                        destroyed, activeInstance == this, isUserStopped(app), Prefs.dashboardActive(app))) {
                    appendLog("[自动恢复] 重启前检测到服务已销毁/主动停止，终止恢复");
                    return;
                }
                lastBootStartedAt = System.currentTimeMillis();
                synchronized (LOCK) {
                    starting.set(true);
                    ready = false;
                    bootError = "";
                    exitCode = -1;
                }
                stopping.set(false);
                appendLog("[自动恢复] 开始重新拉起内核（" + cause + "）");
                boot();
            } finally {
                restarting = false;
            }
        }, "magpie-auto-recover");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 另一个重启/恢复流程仍在收尾（例如新内核在启动校验期间崩溃、校验循环尚未返回）时，
     * 约 1 秒后重试本次恢复，绝不把已登记的恢复重试静默丢掉。
     */
    private static void scheduleRecoverRetry(Context app, boolean restartIfAlive, String cause) {
        appendLog("[自动恢复] 当前有重启流程未结束，约 1 秒后重试本次恢复");
        if (recoveryHandler == null) {
            recoveryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        }
        recoveryHandler.postDelayed(() -> {
            GatewayService live = activeInstance;
            if (live != null && !live.destroyed && !isUserStopped(app) && !Prefs.dashboardActive(app)) {
                live.recoverNow(app, restartIfAlive, cause);
            }
        }, 1_000L);
    }

    /** AutoRevive / HTTP 健康检查发现「进程在但 HTTP 假死」时调用（受窗口退避与熔断约束）。 */
    static boolean requestHungRecovery(Context ctx, String why) {
        if (isUserStopped(ctx) || Prefs.dashboardActive(ctx)) {
            return false;
        }
        return requestAutoRecovery(ctx, "HTTP 假死：" + sanitizeReason(why), true);
    }

    /**
     * 重启网关：串行执行，并等旧进程真的退出、端口释放后再启动。
     */
    private void restart() {
        if (isUserStopped(this) || Prefs.dashboardActive(this) || destroyed || activeInstance != this) {
            appendLog("restart 取消：服务已销毁/用户已主动停止或看板模式");
            return;
        }
        synchronized (RESTART_LOCK) {
            if (restarting) {
                appendLog("已有一次重启在进行，忽略这次重复的重启请求");
                return;
            }
            restarting = true;
            restartGeneration.incrementAndGet();
            stopping.set(true);
        }
        Thread rt = new Thread(() -> {
            try {
                killProcess();
                sweepKernels(this);
                waitPortsFree();
                synchronized (LOCK) {
                    starting.set(false);
                }
                if (!GatewayRecoveryPolicy.shouldContinueRestartAfterKill(
                        destroyed, activeInstance == this, isUserStopped(this), Prefs.dashboardActive(this))) {
                    appendLog("重启中途收到服务销毁或主动停止，取消后续启动，绝不留下孤儿内核");
                    return;
                }
                lastBootStartedAt = System.currentTimeMillis();
                starting.set(true);
                stopping.set(false);
                boot();
            } finally {
                restarting = false;
            }
        }, "magpie-restart");
        rt.setDaemon(true);
        rt.start();
    }

    /**
     * 延迟一点再重启。
     *
     * <p>为什么不能直接调 {@link #restart()}：boot() 是在 restart 线程里执行的，
     * 那时 {@code restarting} 还是 true，直接调会被「已有一次重启在进行」挡掉，
     * 端口永远修不好。等 boot() 返回、finally 把标志清掉之后再调。
     */
    private void restartSoon() {
        Thread t = new Thread(() -> {
            sleep(1200);
            if (canRunKernelNow()) {
                restart();
            }
        }, "magpie-restart-soon");
        t.setDaemon(true);
        t.start();
    }

    /** 结束当前 magpie 进程，等它真的退出（最多 5s），不行就强行结束（destroForcibly 后二次确认）。 */
    private void killProcess() {
        Process p;
        synchronized (LOCK) {
            p = process;
            if (p != null) {
                // 先摘下 process 引用：watch() 醒来会因 process != p 直接退出，
                // 不会把「重启杀旧内核」误判成「服务该 stopSelf / 异常退出」。
                process = null;
                kernelPid = -1;
                ready = false;
            }
        }
        if (p != null && p.isAlive()) {
            p.destroy();
            try {
                if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            // 二次确认：destroyForcibly 之后还活着（Android 17 上可能出现），按 pid 强杀
            if (p.isAlive()) {
                int pid = pidOf(p);
                appendLog("旧内核进程仍在（pid=" + pid + "），强制 SIGKILL");
                if (pid > 0) {
                    try {
                        android.os.Process.killProcess(pid);
                    } catch (Throwable ignored) {
                    }
                    try {
                        android.os.Process.sendSignal(pid, 9);
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Throwable ignored) {
                }
            }
        }
        synchronized (LOCK) {
            process = null;
            kernelPid = -1;
            ready = false;
        }
        LocalProxy.stop();
    }

    /** 反射拿 java.lang.Process 的 pid（Android 没有公开 API）。拿不到返回 -1。 */
    private static int pidOf(Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return (Integer) f.get(p);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 等旧进程把 3425/3430 放开，别让新进程 bind 失败。 */
    private void waitPortsFree() {
        String host = Prefs.browserHost(this);
        int gw = gatewayPort(this);
        int web = webPort(this);
        for (int i = 0; i < 20; i++) {
            if (!portOpen(host, gw) && !portOpen(host, web)) {
                return;
            }
            sleep(150);
        }
        appendLog("旧进程的端口还没释放，仍然尝试启动");
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        cancelPendingRecovery("前台服务销毁");
        if (activeInstance == this) {
            activeInstance = null;
        }
        // 停掉通知对账线程：只有真正销毁服务才结束它，restart 不会走到这里。
        notifTickerRunning = false;
        Thread nt = notifThread;
        if (nt != null) {
            nt.interrupt();
        }
        Process p;
        synchronized (LOCK) {
            stopping.set(true);
            // 复位状态：服务被系统销毁再重建（同一个 App 进程内）时，别让旧的
            // starting/process 残留把新实例堵在「正在启动」的早退分支上。
            starting.set(false);
            pendingRestart = false;
            p = process;
            process = null;
            kernelPid = -1;
            ready = false;
        }
        final Process toKill = p;
        final Context app = getApplicationContext();
        Thread cleanup = new Thread(() -> {
            if (toKill != null && toKill.isAlive()) {
                try {
                    toKill.destroy();
                    if (!toKill.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        toKill.destroyForcibly();
                        int pid = pidOf(toKill);
                        if (pid > 0) {
                            try {
                                android.os.Process.sendSignal(pid, 9);
                            } catch (Throwable ignored) {
                            }
                        }
                        toKill.waitFor(1, java.util.concurrent.TimeUnit.SECONDS);
                    }
                } catch (Throwable ignored) {
                }
            }
            synchronized (LOCK) {
                if (activeInstance != null) {
                    return;
                }
            }
            int n = sweepOrphanKernelsStatic(app);
            if (n > 0) {
                appendLog("服务销毁后清扫了 " + n + " 个残留孤儿内核进程");
            }
        }, "magpie-destroy-cleanup");
        cleanup.setDaemon(true);
        cleanup.start();
        DiagServer.stop();
        LocalProxy.stop();
        SilentAudio.stop(this);
        stopWakeSleeper(this);
        MagpieWidgetProvider.refresh(this);
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 划掉最近任务时**不要**重启网关：以前这里发 ACTION_RESTART，
        // 会把正在处理请求的 magpie 杀掉重起（日志里的退出码 143 就是这么来的），
        // 后台的 AI 请求跟着断。任务被移除不影响前台服务，交给 START_STICKY 兜底。
        appendLog("最近任务被移除，网关保持运行");
        super.onTaskRemoved(rootIntent);
    }

    // ------------------------------------------------------------------
    // binary extraction
    // ------------------------------------------------------------------

    private static final String ASSET = "bin/magpie.bin";

    /**
     * 把 assets 里的内核释放到 filesDir/magpie/magpie。
     *
     * <p>**绝不覆盖已安装内核**：只要 files/magpie/magpie 存在且是有效 ELF，
     * 就直接用，不论 APK 是否升级过。这样用户在 App 里「检查更新」拉到的
     * 新版永远不会被旧壳重新覆盖（之前按 APK 的 lastUpdateTime 判断，装新版
     * APK 会把用户更新的内核退回旧版）。assets 只是首次安装/内核丢失或损坏时
     * 的种子。
     */
    static File ensureBinary(Context ctx) throws IOException {
        File root = rootDir(ctx);
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new IOException("无法创建目录 " + root);
        }
        File marker = new File(root, ".portable");
        if (!marker.exists()) {
            writeFile(marker, "magpie portable here\n");
        }
        File home = homeDir(ctx);
        if (!home.isDirectory() && !home.mkdirs()) {
            throw new IOException("无法创建目录 " + home);
        }
        File logs = logDir(ctx);
        if (!logs.isDirectory() && !logs.mkdirs()) {
            throw new IOException("无法创建目录 " + logs);
        }
        File data = dataDir(ctx);
        if (!data.isDirectory() && !data.mkdirs()) {
            throw new IOException("无法创建目录 " + data);
        }

        File dst = binary(ctx);

        // 内核来源按包类型分流（用户 2026-12-13 定的规则）：
        //
        //   · 内置 bun 版 → 只用包内 libmagpie.so，且禁止用户在 App 内替换内核
        //     （它的内核随安装包走 nativeLibraryDir，换到私有目录会 exec 不了）
        //
        //   · 完整版 / 轻量包 → 和以前完全一样：已装内核优先，用户点
        //     「检查更新」下的新内核立刻生效。这两个包 targetSdk 仍是 28，
        //     私有目录 exec 不受 Android 10+ W^X 限制。
        //
        // 之前的错误：把「一律优先 libmagpie.so」做成了对所有包生效，
        // 完整版用户更新内核后不会被采用，还会把旧内核顶回去 ——
        // 表现为「更新完供应商和插件都没了」（内核回退到包内旧版本的配置）。
        boolean bundled = isBundledBun(ctx);
        if (bundled) {
            File fromLib = nativeLib(ctx, "libmagpie.so");
            if (fromLib != null) {
                appendLog("内置 bun 版：使用包内内核 " + fromLib.getAbsolutePath());
                return fromLib;
            }
        }

        // ① 已安装内核（含用户自己更新的版本）优先 —— 完整版/轻量包的正常路径
        if (dst.exists() && dst.length() >= 4 && looksLikeElf(dst)) {
            return dst;
        }

        // ② 完整版 / 轻量包：**不再从 nativeLibraryDir 取内核**。
        //
        // 2026-12-15 定（用户要求回归 assets 老做法）：完整版的内核改成打在
        // assets/bin/magpie.bin，由下面的 assets 分支释放到 files/magpie/magpie。
        // 那里的 .portable 标记会让内核走便携模式，数据稳定在 files/magpie/data。
        //
        // 以前的错误：完整版首装时直接 return nativeLibraryDir/libmagpie.so，
        // 内核旁边没有 .portable → 数据落到 files/home/.config/magpie；
        // 用户手动更新内核后文件进私有目录 → 目录切回 data → 「账号用量全没了」。
        //
        // 内置 bun 版必须留在 nativeLibraryDir（targetSdk 34 下私有目录 exec 被拒），
        // 它在上面已经提前 return，走不到这里。

        // 壳子包（SKIP_KERNEL=1 构建产物）里没有 assets/bin/magpie.bin：
        // 手机上又没有已装内核 → 明确报错，而不是 AssetsNotFoundException 崩
        boolean hasAsset = true;
        try {
            ctx.getAssets().open(ASSET).close();
        } catch (java.io.FileNotFoundException e) {
            hasAsset = false;
        } catch (IOException e) {
            hasAsset = false;
        }
        if (!hasAsset) {
            throw new IOException(
                    "这个安装包是轻量包（不含内核），而手机上没有已安装的内核。"
                    + "请先安装完整版（内含内核），或在设置里完成内核更新后再使用。");
        }

        File tmp = new File(root, "magpie.tmp");
        long n = 0;
        try (InputStream in = new BufferedInputStream(ctx.getAssets().open(ASSET), 1 << 16);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
                n += read;
            }
            out.flush();
            ((FileOutputStream) out).getFD().sync();
        }
        if (n < 4 || !looksLikeElf(tmp)) {
            throw new IOException("解压出来的文件不是 ELF（" + n + " 字节）");
        }
        dst.delete();
        if (!tmp.renameTo(dst)) {
            throw new IOException("无法写出 " + dst);
        }
        dst.setReadable(true, false);
        dst.setWritable(true, false);
        dst.setExecutable(true, false);
        appendLog("已从 APK 释放 magpie 二进制（首次/丢失恢复）：" + dst + "（" + n + " 字节）");
        return dst;
    }


    private static boolean looksLikeElf(File f) {
        if (f == null || !f.exists() || f.length() < 4) {
            return false;
        }
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[4];
            return in.read(b) == 4
                    && (b[0] & 0xff) == 0x7f && b[1] == 'E' && b[2] == 'L' && b[3] == 'F';
        } catch (IOException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // log ring
    // ------------------------------------------------------------------

    private static final Object TAIL_LOCK = new Object();

    /** 磁盘日志上限：50 MB。超了就把 magpie.log 改成 magpie.log.1（只留一份旧的）。 */
    private static final long LOG_MAX = 50L * 1024 * 1024;
    /** 当前 magpie.log 的大致字节数。-1 表示还没 stat 过。 */
    private static volatile long logSize = -1;
    private static final Object LOG_LOCK = new Object();

    static void appendLog(String line) {
        synchronized (TAIL_LOCK) {
            if (tail.length() > 0) {
                tail.append('\n');
            }
            tail.append(line);
            if (tail.length() > 64 * 1024) {
                // 超限不是整段清零（那会让 lastLog(3000) 突然只剩几行），
                // 而是从中间最近的行界截掉头部，保留一半
                String all = tail.toString();
                int cut = all.indexOf('\n', all.length() / 2);
                if (cut >= 0) {
                    tail.setLength(0);
                    tail.append(all, cut + 1, all.length());
                } else {
                    tail.setLength(0);
                }
            }
        }
        try {
            File f = logFile(App.context());
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) {
                dir.mkdirs();
            }
            byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (LOG_LOCK) {
                if (logSize < 0) {
                    logSize = f.length();
                }
                // 写之前先看会不会超：超了就轮转，保证单文件不超过 LOG_MAX
                if (logSize + bytes.length > LOG_MAX) {
                    rotateLog(f);
                    logSize = 0;
                }
                try (OutputStream out = new FileOutputStream(f, true)) {
                    out.write(bytes);
                }
                logSize += bytes.length;
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 把当前的 magpie.log 改成 magpie.log.1，只留一份旧的。
     *
     * <p>以前这里只有 append，没有上限：日志从装 App 那天起只增不减。
     * 现在 50 MB 一轮，最坏占用 100 MB（当前 + 上一份）。
     * 旧的 .1 先删再改名，避免 renameTo 在目标已存在时失败。
     */
    private static void rotateLog(File f) {
        try {
            File old = new File(f.getParentFile(), f.getName() + ".1");
            if (old.exists()) {
                //noinspection ResultOfMethodCallIgnored
                old.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            f.renameTo(old);
        } catch (Exception ignored) {
        }
    }

    static String lastLog(int lines) {
        synchronized (TAIL_LOCK) {
            String all = tail.toString();
            if (lines <= 0) {
                return all;
            }
            int from = 0;
            int count = 0;
            for (int i = all.length() - 1; i >= 0 && count < lines; i--) {
                if (all.charAt(i) == '\n') {
                    count++;
                    from = i + 1;
                }
            }
            return all.substring(from);
        }
    }

    static void clearLog() {
        synchronized (TAIL_LOCK) {
            tail.setLength(0);
        }
        synchronized (LOG_LOCK) {
            File f = logFile(App.context());
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            File old = new File(f.getParentFile(), f.getName() + ".1");
            if (old.exists()) {
                //noinspection ResultOfMethodCallIgnored
                old.delete();
            }
            logSize = 0;
        }
    }

    // ------------------------------------------------------------------
    // state
    // ------------------------------------------------------------------

    static boolean isReady() {
        synchronized (LOCK) {
            return ready && process != null && process.isAlive();
        }
    }

    static boolean isStarting() {
        synchronized (LOCK) {
            return starting.get();
        }
    }

    static boolean isAlive() {
        synchronized (LOCK) {
            return process != null && process.isAlive();
        }
    }

    static String bootError() {
        synchronized (LOCK) {
            return bootError;
        }
    }

    static int exitCode() {
        synchronized (LOCK) {
            return exitCode;
        }
    }

    static void resetState() {
        synchronized (LOCK) {
            ready = false;
            starting.set(false);
            bootError = "";
            exitCode = -1;
        }
    }

    public static boolean portOpen(String host, int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(host, port), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 这个端口现在能不能被我们绑上？用 SO_REUSEADDR 避开 TIME_WAIT 的误判：
     * 另一个进程正在 listen 时仍然会失败，所以「绑不上」就等于「有别的进程在占用」。
     */
    /**
     * 端口上跑的到底是不是我们自己的 magpie？用我们自己的 web key 打一次轻量接口才知道。
     *
     * <p><b>绝不能用 MagpieApi</b>：它的 get() 带 401 自愈会调 restart()，会造成递归重启。
     * 这里用裸 HttpURLConnection，且无论结果如何都不 restart。
     */
    /** 包内可见包装：给 AutoRevive 免 root 自动恢复用。 */
    static boolean gatewayIsOursPublic(Context ctx, int webPort) {
        return gatewayIsOurs(ctx, webPort);
    }

    static final int GW_PROBE_OK = 1;
    static final int GW_PROBE_BAD_KEY = 2;
    static final int GW_PROBE_FAIL = 0;

    static long lastBootStartedAt() {
        return lastBootStartedAt;
    }

    static boolean isStartingKernel() {
        return starting.get();
    }

    /** 本机回环 HTTP 一律直连，绝不交给系统/VPN HTTP 代理（否则探测会打到代理自身）。 */
    static java.net.HttpURLConnection openLoopback(java.net.URL u) throws java.io.IOException {
        try {
            return (java.net.HttpURLConnection) u.openConnection(java.net.Proxy.NO_PROXY);
        } catch (Throwable t) {
            return (java.net.HttpURLConnection) u.openConnection();
        }
    }

    static String lastProbeWhy() {
        return lastProbeWhy;
    }

    private static boolean gatewayIsOurs(Context ctx, int webPort) {
        return gatewayHttpState(ctx, webPort) == GW_PROBE_OK;
    }

    /**
     * 探活并鉴权：先打轻量静态首页 {@code /}（内核本地直出，实测几毫秒），
     * 再打 {@code /api/state?last=1} 兜底。旧版只打重的 /api/state 且 2.5s 超时，
     * 内核冷启动/插件初始化繁忙时极易超时误判为「网关无响应」，进而触发自动恢复反复杀内核。
     *
     * <p>明确返回「密钥不对」与「连不上/超时」两种失败，供自动恢复决定是否重同步 key，
     * 绝不把超时当成死进程直接杀。
     */
    static int gatewayHttpState(Context ctx, int webPort) {
        String key = Prefs.webKey(ctx);
        int code = probeHttpOnce(webPort, "/", key, true);
        if (code == 200) {
            return GW_PROBE_OK;
        }
        if (code == 401 || code == 403) {
            lastProbeWhy = "HTTP " + code + " (cookie rejected)";
            // 继续用 /api/state 复核一次，避免中间页误判
        } else {
            lastProbeWhy = code > 0 ? "GET / HTTP " + code : lastProbeWhy;
        }
        int code2 = probeHttpOnce(webPort, "/api/state?last=1", key, false);
        if (code2 == 200) {
            return GW_PROBE_OK;
        }
        if (code2 == 401 || code2 == 403 || code == 401 || code == 403) {
            lastProbeWhy = "HTTP " + (code2 > 0 ? code2 : code);
            return GW_PROBE_BAD_KEY;
        }
        if (code2 > 0) {
            lastProbeWhy = "HTTP " + code2;
        }
        return GW_PROBE_FAIL;
    }

    private static int probeHttpOnce(int webPort, String path, String key, boolean html) {
        return probeHttpOnce(webPort, path, key, html, 1500, html ? 4000 : 5000);
    }

    private static int probeHttpOnce(int webPort, String path, String key, boolean html,
                                     int connectMs, int readMs) {
        java.net.HttpURLConnection c = null;
        try {
            java.net.URL url = new java.net.URL("http://127.0.0.1:" + webPort + path);
            c = openLoopback(url);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.setRequestProperty("Connection", "close");
            c.setRequestProperty("Accept", html ? "text/html" : "application/json");
            c.setRequestProperty("Cookie", "magpie_web_" + webPort + "=" + key);
            int code = c.getResponseCode();
            if (code != 200) {
                return code;
            }
            String body = readHeadQuick(c, 4096);
            if (body == null || body.isEmpty()) {
                lastProbeWhy = "HTTP 200 but empty body";
                return -1;
            }
            if (html) {
                String low = body.toLowerCase(java.util.Locale.ROOT);
                if (low.contains("<html") || low.contains("<!doctype html") || low.contains("<title>magpie")) {
                    return 200;
                }
            } else {
                String t = body.trim();
                if (t.startsWith("{") && (t.contains("\"agents\"") || t.contains("\"usage\"")
                        || t.contains("\"routes\"") || t.contains("\"accounts\"")
                        || t.contains("\"version\""))) {
                    return 200;
                }
            }
            lastProbeWhy = "HTTP 200 unexpected body head: " + body.substring(0, Math.min(40, body.length()))
                    .replace('\n', ' ').replace('\r', ' ');
            return -1;
        } catch (Throwable t) {
            lastProbeWhy = t.getClass().getSimpleName() + ": " + (t.getMessage() == null ? "" : t.getMessage());
            return -1;
        } finally {
            try {
                if (c != null) {
                    c.disconnect();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 读响应体前 n 字节（判特征用，不整包读）。 */
    private static String readHeadQuick(java.net.HttpURLConnection c, int n) {
        java.io.InputStream in = null;
        try {
            in = c.getInputStream();
            byte[] buf = new byte[n];
            int got = 0;
            // 读到首批字节即可判断，不死等凑满 n 字节（keep-alive/慢分片下避免额外阻塞）
            int first = in.read(buf, 0, n);
            if (first < 0) {
                return "";
            }
            got = first;
            int avail = in.available();
            while (got < n && avail > 0) {
                int r = in.read(buf, got, Math.min(avail, n - got));
                if (r <= 0) {
                    break;
                }
                got += r;
                avail = in.available();
            }
            return new String(buf, 0, got, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 缓存 /proc/net/tcp* 可读性：0=还没探过，1=可读，-1=不可读。 */
    private static volatile int procNetState = 0;

    /**
     * 当前进程能不能读 /proc/net/tcp*。
     *
     * <p>Android 10+ 部分机型 / 系统 WebView 环境（untrusted_app_27 域）的 SELinux
     * 明确拒绝 App 读 /proc/net/tcp、tcp6（logcat 里是 avc denied read tcp/tcp6），
     * 此时 listeningUid / listeningPid 永远查不到 —— 调用方要按「读不到」降级，
     * 不能把查不到当成「没人监听」。
     */
    static boolean procNetReadable() {
        int st = procNetState;
        if (st != 0) {
            return st > 0;
        }
        boolean ok;
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.FileReader("/proc/net/tcp"))) {
            ok = r.readLine() != null;
        } catch (Throwable t) {
            ok = false;
        }
        procNetState = ok ? 1 : -1;
        return ok;
    }

    /**
     * 谁在 listen 这个端口？返回 uid；查不到返回 -1。
     * 解析 /proc/net/tcp 与 /proc/net/tcp6（st=0A LISTEN，第 8 列是 uid）。
     */
    static int listeningUid(int port) {
        if (!procNetReadable()) {
            return -1;
        }
        String hexPort = I18n.format("%04X", port);
        for (String f : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            java.io.BufferedReader r = null;
            try {
                r = new java.io.BufferedReader(new java.io.FileReader(f));
                String line;
                while ((line = r.readLine()) != null) {
                    String[] t = line.trim().split("\\s+");
                    if (t.length < 8) {
                        continue;
                    }
                    if (!"0A".equals(t[3])) {
                        continue; // LISTEN
                    }
                    String local = t[1]; // 0100007F:0D61
                    int c = local.lastIndexOf(':');
                    if (c < 0) {
                        continue;
                    }
                    if (!hexPort.equalsIgnoreCase(local.substring(c + 1))) {
                        continue;
                    }
                    try {
                        return Integer.parseInt(t[7]);
                    } catch (Exception ignored) {
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    if (r != null) {
                        r.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }

    /** 我们自己的 magpie 可执行文件绝对路径（唯一标识，别的 App 不会有这个路径）。 */
    private static String ourMagpiePath(Context ctx) {
        return binary(ctx).getAbsolutePath();
    }

    /**
     * 杀掉所有 cmdline 指向我们 magpie 二进制的进程（同 uid 才有权限，hidepid=2 下也只看得见同 uid）。
     * 返回杀掉的个数。调用方必须已确认「端口监听者是我们自己」。
     */
    /**
     * 校验网关端口到底是谁在服务；不是我们刚拉起的那个内核就明确报出来。
     *
     * <p>只报不重启：重启要等 boot() 退出、restarting 标志清掉之后才允许，
     * 而这一层只是「别说谎」。真正需要重启的场景由日志里的接管逻辑处理。
     */
    private void verifyGatewayOwnership() {
        int gw = gatewayPort(this);
        if (!procNetReadable()) {
            // /proc/net/tcp* 读不到（Android 10+ SELinux 限制）：不能按 pid/inode 判归属，
            // 也不能据此报「没有监听者」—— 改用 HTTP 鉴权探测确认内核是否在服务。
            boolean up = false;
            for (int i = 0; i < 24; i++) {
                if (portOpen(Prefs.browserHost(this), webPort(this))
                        && gatewayIsOurs(this, webPort(this))) {
                    up = true;
                    break;
                }
                sleep(250);
            }
            if (up) {
                portConflict = 0;
                portConflictOwner = "";
                appendLog("网关已由我们的内核应答（/proc/net 不可读，改用 HTTP 校验）");
            } else {
                appendLog("启动校验：/proc/net 不可读，网页端口暂未应答（稍后以端口探测为准）");
            }
            return;
        }
        int mine = -1;
        int holder = -1;
        for (int i = 0; i < 24; i++) {
            Process cur;
            synchronized (LOCK) {
                cur = process;
            }
            if (cur == null || !cur.isAlive()) {
                appendLog("内核在启动校验期间已退出，跳过端口等待");
                return;
            }
            mine = ourKernelPid();
            holder = listeningPid(gw);
            if (mine > 0 && holder == mine) {
                appendLog("网关端口 " + gw + " 已由我们的内核（pid=" + mine + "）服务");
                portConflict = 0;
                portConflictOwner = "";
                return;
            }
            sleep(250);
        }
        if (holder > 0) {
            int uid = procUid(holder);
            portConflict = gw;
            portConflictOwner = uid == android.os.Process.myUid()
                    ? "" : appNameForUid(this, uid);
            appendLog("网关端口 " + gw + " 仍由 pid=" + holder + " 服务（我们的内核 pid="
                    + mine + "），请求会打到那个进程上");
        } else {
            int portUid = listeningUid(gw);
            if (portUid > 0 && portUid != android.os.Process.myUid()) {
                portConflict = gw;
                portConflictOwner = appNameForUid(this, portUid);
                appendLog("网关端口 " + gw + " 被其他应用占用："
                        + (portConflictOwner.isEmpty() ? "未知" : portConflictOwner)
                        + "（uid=" + portUid + "），没有 root 无法清理");
            } else {
                appendLog("网关端口 " + gw + " 迟迟没有监听者，内核可能启动失败");
            }
        }
    }

    /**
     * 清扫指纹：版本号 + 内核二进制的大小/修改时间。
     *
     * <p>任何一个变了，就认为「刚升级过」，启动前做一次无条件清扫。
     */
    private String sweepKey(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            sb.append(pi.versionCode).append(':').append(pi.versionName);
        } catch (Throwable ignored) {
            sb.append('?');
        }
        try {
            File bin = new File(ourMagpiePath(ctx));
            if (bin.isFile()) {
                sb.append(':').append(bin.length()).append(':').append(bin.lastModified());
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    /**
     * 清掉所有「我们自己的内核」进程，不看名字。
     *
     * <p>判据按可靠性排序：
     * <ol>
     *   <li><b>端口归属</b>：3425 / 3430 的监听者，uid 是我们的 → 杀。
     *       能破坏网关的进程必然占着端口，这条覆盖所有有破坏能力的情况，
     *       而且完全不依赖进程叫什么。</li>
     *   <li><b>数据目录</b>：exe 真实路径或 cmdline 落在我们自己的数据目录下 → 杀。
     *       覆盖 linker64 启动（exe 是 linker64、路径在 cmdline 里）、
     *       升级后被删的 "(deleted)"、以及任意改名的旧内核。</li>
     *   <li><b>名字兜底</b>：exe 名以 magpie 开头（magpie.bak / magpie-bun 都算）。</li>
     *   <li><b>子进程</b>：被清掉那些进程的直接子进程（插件宿主），避免变成孤儿。</li>
     * </ol>
     *
     * <p>永远不会碰：不是我们 uid 的进程（没 root 也碰不到）、以及当前正在用的
     * 内核和它的子进程。
     *
     * @return 清掉的进程数
     */
    private int sweepKernels(Context ctx) {
        int myUid = android.os.Process.myUid();
        int myPid = android.os.Process.myPid();
        java.util.Set<Integer> killed = new java.util.HashSet<>();

        // ① 端口归属
        for (int port : new int[]{gatewayPort(ctx), webPort(ctx)}) {
            int pid = listeningPid(port);
            if (pid > 0 && pid != myPid && procUid(pid) == myUid
                    && !killed.contains(pid) && killOne(pid)) {
                killed.add(pid);
            }
        }

        // ② 全量扫：数据目录 / 名字 / 子进程（两轮，第二轮清刚变成孤儿的子进程）
        int mine = ourKernelPid();
        for (int round = 0; round < 2; round++) {
            for (File d : allProcDirs()) {
                int pid = pidOf(d);
                if (pid <= 0 || pid == myPid || killed.contains(pid)) {
                    continue;
                }
                if (procUid(pid) != myUid) {
                    continue;
                }
                if (mine > 0 && (pid == mine || procPpid(pid) == mine)) {
                    continue;   // 正在用的内核和它的插件宿主
                }
                boolean ours;
                if (round == 0) {
                    String exe = procExe(pid);
                    String cmd = procCmdline(pid);
                    // 路径判据用包名做锚点：/data/data/<pkg> 与 /data/user/0/<pkg>
                    // 是同一个目录的两种写法（前者是符号链接），只比 dataDir
                    // 会漏掉另一种。uid 已经校验过，用包名做锚点是安全的。
                    ours = underOwnData(ctx, exe) || underOwnData(ctx, cmd);
                } else {
                    ours = killed.contains(procPpid(pid));
                }
                if (ours && killOne(pid)) {
                    killed.add(pid);
                }
            }
        }

        if (!killed.isEmpty()) {
            appendLog("已清理进程：" + killed.toString());
        }
        return killed.size();
    }

    private static File[] allProcDirs() {
        File[] all = new File("/proc").listFiles();
        return all == null ? new File[0] : all;
    }

    private static int pidOf(File dir) {
        String n = dir.getName();
        if (n.isEmpty() || !Character.isDigit(n.charAt(0))) {
            return -1;
        }
        try {
            return Integer.parseInt(n);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static String procCmdline(int pid) {
        // try-with：进程在扫描途中消失时 read() 会抛，旧写法 in.close() 走不到，FD 就漏了
        try (java.io.FileInputStream in = new java.io.FileInputStream(
                new File("/proc/" + pid + "/cmdline"))) {
            byte[] b = new byte[1024];
            int len = in.read(b);
            if (len <= 0) {
                return null;
            }
            return new String(b, 0, len, "UTF-8").replace('\0', ' ').trim();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 这个路径/命令行是不是「我们自己的东西」。
     *
     * <p>除了数据目录，还必须认安装目录：内核现在打包成
     * {@code lib/arm64-v8a/libmagpie.so}，从 {@code nativeLibraryDir} 启动时
     * exe 是 {@code /data/app/~~xxx==/<pkg>-yyy==/lib/arm64/libmagpie.so}，
     * 既不在 {@code /data/data/<pkg>} 下，basename 也不是 {@code magpie} 开头
     * ——以前两条规则都命中不了，于是**旧内核占着端口杀不掉**，
     * 新内核绑不上，界面上就显示「由更旧的 magpie 0.1.5916 提供」且按钮点了没反应。
     */
    static boolean underOwnData(Context ctx, String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        String pkg = ctx.getPackageName();
        return s.contains("/" + pkg + "/")
                || s.contains("/data/data/" + pkg)
                || s.contains("/data/user/0/" + pkg)
                // APK 安装目录：/data/app/~~hash==/<pkg>-hash==/lib/arm64/libmagpie.so
                || s.contains("/data/app/") && s.contains(pkg + "-")
                || s.contains("/data/app/" + pkg);
    }

    /**
     * 杀一个进程：先 SIGTERM 让它自己收尾（内核退出时会 flush usage.jsonl、
     * 保存 settings），等 300ms 还活着再 SIGKILL。
     *
     * <p>直接 SIGKILL 有极小的概率把正在写的 jsonl 截断，所以先礼后兵。
     */
    private boolean killOne(int pid) {
        return killOneStatic(pid);
    }

    /** 静态清理孤儿内核：不依赖 Service 实例，不碰新前台服务接管的进程，也不碰其他 uid。 */
    private static int sweepOrphanKernelsStatic(Context ctx) {
        Context app = ctx.getApplicationContext();
        int myUid = android.os.Process.myUid();
        int myPid = android.os.Process.myPid();
        java.util.Set<Integer> killed = new java.util.HashSet<>();
        for (int port : new int[]{gatewayPort(app), webPort(app)}) {
            if (activeInstance != null) {
                return killed.size();
            }
            int pid = listeningPid(port);
            if (pid > 0 && pid != myPid && procUid(pid) == myUid && killOneStatic(pid)) {
                killed.add(pid);
            }
        }
        for (int round = 0; round < 2; round++) {
            for (File d : allProcDirs()) {
                if (activeInstance != null) {
                    return killed.size();
                }
                int pid = pidOf(d);
                if (pid <= 0 || pid == myPid || killed.contains(pid) || procUid(pid) != myUid) {
                    continue;
                }
                boolean ours;
                if (round == 0) {
                    ours = underOwnData(app, procExe(pid)) || underOwnData(app, procCmdline(pid));
                } else {
                    ours = killed.contains(procPpid(pid));
                }
                if (ours && killOneStatic(pid)) {
                    killed.add(pid);
                }
            }
        }
        return killed.size();
    }

    private static boolean killOneStatic(int pid) {
        try {
            android.os.Process.sendSignal(pid, 15);   // SIGTERM
        } catch (Throwable ignored) {
            // 没权限就说明不是我们的进程，直接放弃
            return false;
        }
        for (int i = 0; i < 6; i++) {
            if (!new File("/proc/" + pid).exists()) {
                return true;
            }
            sleep(50);
        }
        try {
            android.os.Process.sendSignal(pid, 9);    // SIGKILL
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 找出监听某个端口的进程 pid；找不到返回 -1。
     *
     * <p>做法：{@code /proc/net/tcp} 里按本地端口过滤出 LISTEN 行的 socket inode，
     * 再扫 {@code /proc/<pid>/fd} 找指向 {@code socket:[inode]} 的那个进程。
     * 只在启动时调用一次，进程数量级可接受。
     */
    private static int listeningPid(int port) {
        if (!procNetReadable()) {
            return -1;
        }
        String hexPort = I18n.format("%04X", port);
        java.util.Set<String> inodes = new java.util.HashSet<>();
        for (String f : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            java.io.BufferedReader r = null;
            try {
                r = new java.io.BufferedReader(new java.io.FileReader(f));
                String line;
                while ((line = r.readLine()) != null) {
                    String[] t = line.trim().split("[ \\t]+");
                    if (t.length < 10) {
                        continue;
                    }
                    if (!"0A".equals(t[3])) {
                        continue;   // 0A = LISTEN
                    }
                    int c = t[1].lastIndexOf(':');
                    if (c < 0 || !hexPort.equalsIgnoreCase(t[1].substring(c + 1))) {
                        continue;
                    }
                    inodes.add(t[9]);
                }
            } catch (Throwable ignored) {
            } finally {
                if (r != null) {
                    try {
                        r.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        if (inodes.isEmpty()) {
            return -1;
        }
        File[] all = new File("/proc").listFiles();
        if (all == null) {
            return -1;
        }
        for (File d : all) {
            String n = d.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) {
                continue;
            }
            // 先按 uid 过滤：手机上几百个进程，全扫 /proc/*/fd 要几秒，
            // 而真正可能占我们端口的只可能是我们这个 uid 的进程。
            try {
                int pid = Integer.parseInt(n);
                if (procUid(pid) != android.os.Process.myUid()) {
                    continue;
                }
            } catch (Throwable ignored) {
                continue;
            }
            String[] fds = new File(d, "fd").list();
            if (fds == null) {
                continue;
            }
            for (String fd : fds) {
                try {
                    java.nio.file.Path target = java.nio.file.Files.readSymbolicLink(
                            java.nio.file.Paths.get("/proc/" + n + "/fd/" + fd));
                    String ts = target.toString();
                    if (!ts.startsWith("socket:[")) {
                        continue;
                    }
                    String ino = ts.substring(8, ts.length() - 1);
                    if (inodes.contains(ino)) {
                        try {
                            return Integer.parseInt(n);
                        } catch (Throwable ignored) {
                            return -1;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }

    /**
     * spawn 时记下的内核 pid（以它为准）。
     *
     * <p>为什么不再靠 exe 名扫描：内置 bun 变体 exe 是 libmagpie.so、
     * W^X 回退时 exe 是 linker64，name=="magpie" 恒不成立 → 返回 -1。
     * 后果是自杀式清理：sweepKernels 的「保护当前内核」条件不成立，
     * 连正在跑的新内核一起杀掉；verify 每轮空转 6 秒后把健康内核
     * 报成「仍由别人服务」；接管循环永远等不到「已接管」再重启一次。
     *
     * <p>反向误认也存在：execQuiet 调 `magpie settings set` 也是直接
     * 子进程、basename 同为 magpie，/proc 遍历无序，可能选中它而当
     * 成内核 pid，保护错对象、真内核被杀。
     */
    private static volatile int kernelPid = -1;

    /** 我们 exec 出来的那个内核进程的 pid；找不到返回 -1。 */
    private static int ourKernelPid() {
        // 首选 spawn 时记录的 pid（不依赖 exe 名，覆盖 bundled / linker64 两种）
        int recorded = kernelPid;
        if (recorded > 0) {
            if ("1".equals(String.valueOf(recorded)) || procExe(recorded) == null) {
                // 记的 pid 已经没了（进程退出，/proc 条目消失）
                kernelPid = -1;
            } else {
                return recorded;
            }
        }

        // 兜底：扫 /proc，但必须同时满足「PPID 是本 App」和「cmdline 含 serve」，
        // 避免把 execQuiet 的 `magpie settings set` 误认成 serve 内核。
        int myPid = android.os.Process.myPid();
        File[] all = new File("/proc").listFiles();
        if (all == null) {
            return -1;
        }
        for (File d : all) {
            String n = d.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) {
                continue;
            }
            int pid;
            try {
                pid = Integer.parseInt(n);
            } catch (Throwable e) {
                continue;
            }
            if (procPpid(pid) != myPid) {
                continue;
            }
            String exe = procExe(pid);
            String base = exe == null ? "" : new File(exe).getName();
            // Houdini ARM 翻译层下 /proc/<pid>/exe 指向 /system/bin/houdini64，
            // 必须允许按 cmdline 中本包内核路径识别，否则重启后认领不到自己 spawn 的内核。
            boolean likelyKernel = "magpie".equals(base)
                    || base.startsWith("libmagpie")
                    || "linker64".equals(base)
                    || base.startsWith("houdini")
                    || (exe == null && underOwnData(App.context(), procCmdline(pid)));
            if (!likelyKernel) {
                continue;
            }
            // 必须是 serve 子命令，排除 `magpie settings set` 这类工具调用
            if (!cmdlineHasServe(pid)) {
                continue;
            }
            if (("linker64".equals(base) || base.startsWith("houdini") || exe == null)
                    && !underOwnData(App.context(), procCmdline(pid))) {
                continue;
            }
            kernelPid = pid;
            return pid;
        }
        return -1;
    }

    /** 读 /proc/<pid>/cmdline，判断是否含 serve 子命令。 */
    private static boolean cmdlineHasServe(int pid) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("/proc/" + pid + "/cmdline"));
            if (b == null || b.length == 0) {
                return false;
            }
            String all = new String(b, "UTF-8");
            for (String part : all.split("\0")) {
                if ("serve".equals(part)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 读 /proc/<pid>/status 里的 PPid 行；读不到返回 -1。 */
    private static int procPpid(int pid) {
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader("/proc/" + pid + "/status"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("PPid:")) {
                    String[] t = line.trim().split("[ \\t]+");
                    if (t.length >= 2) {
                        return Integer.parseInt(t[1]);
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }

    /** 网关端口被「不是我们内核」的进程占着吗？（只判端口归属，不管是谁） */
    private static boolean gatewayHeldByOther(Context ctx) {
        int gw = gatewayPort(ctx);
        if (!portBusy(gw)) {
            return false;
        }
        int holder = listeningPid(gw);
        if (holder <= 0) {
            return false;   // 查不出持有者：不贸然动手
        }
        int ours = ourKernelPid();
        return ours <= 0 || holder != ours;
    }

    /**
     * 如果网关端口被别的 magpie（旧内核 / bun 变体）占着，杀掉它并等我们的内核接管。
     *
     * @return true = 确实处理过
     */
    private boolean takeOverGatewayIfForeign(Context ctx) {
        if (!gatewayHeldByOther(ctx)) {
            return false;
        }
        int gw = gatewayPort(ctx);
        int holder = listeningPid(gw);
        // 先看持有者是不是「我们自己这个 uid 的进程」。
        //
        // 如果是别的应用 —— 杀不掉，也绝不能重启：boot() 里每次重启都会重新
        // 走到这里，发现还被占着就再重启，会变成无限重启。这种情况只提示。
        int holderUid = procUid(holder);
        if (holderUid != android.os.Process.myUid()) {
            portConflict = gw;
            portConflictOwner = appNameForUid(this, holderUid);
            appendLog("网关端口 " + gw + " 被其他应用占用："
                    + (portConflictOwner.isEmpty() ? "未知" : portConflictOwner)
                    + "（uid=" + holderUid + "），无法自动清理");
            return false;
        }
        // 同一个 uid 的残留内核也最多接管两次，防止「杀了又来」的死循环
        if (gatewayTakeoverTries >= 2) {
            appendLog("网关端口 " + gw + " 已尝试接管 2 次仍未成功，不再自动重启");
            portConflict = gw;
            return false;
        }
        gatewayTakeoverTries++;
        appendLog("网关端口 " + gw + " 被另一个 magpie 进程占用（pid=" + holder + "），清理它");
        killStaleMagpie(ctx);
        for (int i = 0; i < 40 && portBusy(gw); i++) {
            sleep(150);
        }
        // 我们的内核看到端口空出来会自己接管（多数版本会）；等一小会儿确认
        for (int i = 0; i < 20; i++) {
            if (portBusy(gw) && !gatewayHeldByOther(ctx)) {
                appendLog("网关端口 " + gw + " 已由我们的内核接管");
                return true;
            }
            if (!portBusy(gw)) {
                break;
            }
            sleep(300);
        }
        return true;
    }

    /** 读 /proc/<pid>/status 里的 Uid 行；读不到返回 -1。 */
    private static int procUid(int pid) {
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader("/proc/" + pid + "/status"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("Uid:")) {
                    String[] t = line.trim().split("[ \\t]+");
                    if (t.length >= 2) {
                        return Integer.parseInt(t[1]);
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }

    /** 读 /proc/<pid>/exe 指向的真实路径；读不到返回 null。 */
    private static String procExe(int pid) {
        try {
            return java.nio.file.Files.readSymbolicLink(
                    java.nio.file.Paths.get("/proc/" + pid + "/exe")).toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    static int killStaleMagpie(Context ctx) {
        int killed = 0;
        String bin = ourMagpiePath(ctx);
        File[] all = new File("/proc").listFiles();
        if (all == null) {
            return 0;
        }
        int myPid = android.os.Process.myPid();
        for (File d : all) {
            String n = d.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) {
                continue;
            }
            int pid;
            try {
                pid = Integer.parseInt(n);
            } catch (Exception e) {
                continue;
            }
            if (pid == myPid) {
                continue;
            }
            String cmd;
            try {
                byte[] b = new byte[512];
                java.io.FileInputStream in = new java.io.FileInputStream(new File(d, "cmdline"));
                int len = in.read(b);
                in.close();
                if (len <= 0) {
                    continue;
                }
                cmd = new String(b, 0, len, "UTF-8").replace('\0', ' ').trim();
            } catch (Throwable ignored) {
                continue;
            }
            // 匹配放宽：以前只认「cmdline 含我们当前内核路径」，
            // 但旧版本内核、bun 变体都装在别的路径上，于是旧进程永远杀不掉
            // （实测 1.8.258 用户：0.1.4738 一直占着 3425，新版只能干等）。
            //
            // 现在的判定：可执行文件名叫 magpie / magpie-bun，或者 cmdline 含我们的路径。
            // 前提是「这个进程的 uid 是我们的」——绝不碰别的应用。
            if (procUid(pid) != android.os.Process.myUid()) {
                continue;
            }
            String exe = procExe(pid);
            String base = exe == null ? "" : new File(exe).getName();
            // 升级后旧内核的可执行文件已经被新包替换，exe 会读成
            // "magpie (deleted)"；备份/旧版本也可能叫 magpie.bak、magpie.old。
            // 只按 basename 全等匹配会漏掉这些 —— 实测就漏了 magpie.bak。
            // 因此改成「去掉 (deleted) 后缀后以 magpie 开头」，再配合 uid 校验保证不误伤。
            String bare = base.endsWith(" (deleted)")
                    ? base.substring(0, base.length() - " (deleted)".length()) : base;
            boolean isKernel = cmd.contains(bin) || (bare.startsWith("magpie") && underOwnData(ctx, cmd));
            if (!isKernel) {
                continue;
            }
            // 别杀我们自己正在用的那个内核，也别杀它的子进程（插件宿主 magpie-bun）：
            // 它们才是要接管端口的那一套。boot() 阶段还没有子进程，
            // ourKernelPid() 返回 -1，不影响正常清理。
            int mine = ourKernelPid();
            if (mine > 0 && (pid == mine || procPpid(pid) == mine)) {
                continue;
            }
            appendLog("清理残留 magpie 进程 pid=" + pid);
            try {
                android.os.Process.killProcess(pid);
                killed++;
            } catch (Throwable ignored) {
            }
            try {
                android.os.Process.sendSignal(pid, 9);
            } catch (Throwable ignored) {
            }
        }
        return killed;
    }

    /** uid → 应用显示名；查不到返回 ""。getPackagesForUid 是公开 API，不需要权限。 */
    static String appNameForUid(Context ctx, int uid) {
        if (uid <= 0) {
            return "";
        }
        try {
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs == null || pkgs.length == 0) {
                return "";
            }
            android.content.pm.ApplicationInfo ai =
                    ctx.getPackageManager().getApplicationInfo(pkgs[0], 0);
            CharSequence label = ctx.getPackageManager().getApplicationLabel(ai);
            return label == null ? pkgs[0] : label.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    static boolean portBusy(int port) {
        java.net.ServerSocket s = null;
        try {
            s = new java.net.ServerSocket();
            s.setReuseAddress(true);
            s.bind(new java.net.InetSocketAddress("127.0.0.1", port), 1);
            return false; // 绑上了 = 空闲
        } catch (Throwable t) {
            return true;  // 绑不上 = 被占
        } finally {
            try {
                if (s != null) {
                    s.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------
    // 插件补丁表：桌面浏览器 / 桌面进程内存这些东西 Android 上没有，
    // 靠这张表把插件的登录换成一条 Android 能走的路
    // ------------------------------------------------------------------

    /**
     * 一条插件补丁。
     *
     * <p>{@code anchor} 是插件里稳定的一段源码，{@code replacement} 是换成带
     * Android 兜底的版本，{@code helper} 追加到文件末尾（新增的函数定义）。
     *
     * <p>只做锚点替换：锚点找不到就跳过、只记一行日志 —— 绝不整文件覆盖，
     * 否则插件作者的新逻辑会被一起丢掉。
     */
    private static final class Patch {
        final String id;
        final String file;
        final String mark;
        final String helperMark;
        final String anchor;
        final String replacement;
        final String helper;

        Patch(String id, String file, String mark, String helperMark,
              String anchor, String replacement, String helper) {
            this.id = id;
            this.file = file;
            this.mark = mark;
            this.helperMark = helperMark;
            this.anchor = anchor;
            this.replacement = replacement;
            this.helper = helper;
        }
    }

    private static final String MARVIS_FILE =
            "data/plugins/node_modules/magpie-marvis/src/hooks/methods.mjs";
    private static final String MARVIS_MARK = "MAGPIE_ANDROID_PASTE";
    private static final String MARVIS_HELPER_MARK = "MAGPIE_ANDROID_PASTE_HELPER";

    private static final String MARVIS_ANCHOR =
            "        async callback(_url, _input, signal) {\n"
                    + "          const browser = findBrowser()";

    private static final String MARVIS_REPLACEMENT =
            "        async callback(_url, _input, signal) {\n"
                    + "          /* MAGPIE_ANDROID_PASTE */\n"
                    + "          // Android 上没有可 spawn 的 Chromium：等壳把用户粘贴的回调地址写进文件。\n"
                    + "          if (!findBrowser()) {\n"
                    + "            const pasted = await waitPastedCallback(signal)\n"
                    + "            const st = stateOfUrl(pasted)\n"
                    + "            const vg = pendingDevices.take(st) || (loginType === \"WX\" ? st : \"\")\n"
                    + "            if (!vg) {\n"
                    + "              throw new Error(\"登录流程已失效（找不到这次登录的设备标识）。请重新点一次登录。\")\n"
                    + "            }\n"
                    + "            let acct = await parseCallback(pasted, \"\", { loginType, guid: vg })\n"
                    + "            acct = await withProfile({ ...acct, guid: vg }, loginType)\n"
                    + "            return authOf({ ...acct, guid: vg, loginType: acct.loginType ?? LOGIN_TYPE[loginType] ?? \"1\" })\n"
                    + "          }\n"
                    + "          const browser = findBrowser()";

    private static final String MARVIS_HELPER = "\n\n/* MAGPIE_ANDROID_PASTE_HELPER */\n"
            + "// 壳把粘贴的回调地址写在 HOME/marvis-login-url.txt，读完即删。\n"
            + "async function waitPastedCallback(signal) {\n"
            + "  const fs = await import(\"node:fs/promises\")\n"
            + "  const os = await import(\"node:os\")\n"
            + "  const path = await import(\"node:path\")\n"
            + "  const file = path.join(os.homedir(), \"marvis-login-url.txt\")\n"
            + "  const started = Date.now()\n"
            + "  while (Date.now() - started < 10 * 60_000) {\n"
            + "    if (signal && signal.aborted) throw new Error(\"登录已取消\")\n"
            + "    try {\n"
            + "      const raw = (await fs.readFile(file, \"utf8\")).trim()\n"
            + "      if (raw) {\n"
            + "        await fs.unlink(file).catch(() => {})\n"
            + "        return raw\n"
            + "      }\n"
            + "    } catch {\n"
            + "      /* 还没写进来 */\n"
            + "    }\n"
            + "    await new Promise((r) => setTimeout(r, 500))\n"
            + "  }\n"
            + "  throw new Error(\"等待粘贴 Marvis 授权回调超时（10 分钟）。请重新点一次登录。\")\n"
            + "}\n";

    // ---- Antigravity 桥接插件：install.mjs 的 agyPlatform() 少了 android 分支 ----
    //     Google 官方其实有 android_arm64 清单；插件 platform 判断到 android 直接 return null →
    //     误报 "Antigravity CLI has no build for android arm64"。补一条 android 分支即可
    //     （插件随后自己会去读 manifests/android_arm64.json 下载安装）。
    private static final String AGY_PATCH_ID = "opencode-antigravity-bridge";
    private static final String AGY_ANCHOR =
            "  if (platform === \"linux\") return `linux_${cpu}${musl ? \"_musl\" : \"\"}`";
    private static final String AGY_REPLACEMENT =
            "  if (platform === \"android\") return `android_${cpu}`\n"
                    + "  if (platform === \"linux\") return `linux_${cpu}${musl ? \"_musl\" : \"\"}`";
    /** 幂等标记：已含这段就说明补过。 */
    private static final String AGY_MARK = "android_${cpu}";

    // ---- 源控 AI（magpie-yuankongai）：browser-login.mjs 在 Android 上没有 Chromium 会直接失败。
    //      改为等「壳内 WebView 网页登录」把 token 写到 HOME/magpie-browser-login-token.txt，读完即删。
    //      ★关键：插件读 uid 是 auth.metadata.userId，必须走 verifyToken 拿 metadata，不能自己拼 auth。
    private static final String YK_FILE =
            "data/plugins/node_modules/magpie-yuankongai/src/browser-login.mjs";
    // v2：helper 改为「先写请求文件再等 token」，mark 换新，保证老包（v1 已打）升级时能重写。
    private static final String YK_MARK = "MAGPIE_ANDROID_PASTE_TOKEN2";
    private static final String YK_HELPER_MARK = "MAGPIE_ANDROID_PASTE_TOKEN_HELPER2";
    /** v1 的 helper 注释标记（升级时用来把旧的整段 helper 删掉）。 */
    private static final String YK_V1_HELPER_MARK = "MAGPIE_ANDROID_PASTE_TOKEN_HELPER";
    private static final String YK_ANCHOR =
            "  const executable = executablePath || browserCandidates({ browserEnv, environment, platformName })[0]\n"
                    + "  if (!executable) {\n"
                    + "    const hint = browserEnv ? `装 Chrome / Edge，或设置 ${browserEnv}。` : \"装 Chrome / Edge 再试。\"\n"
                    + "    return { type: \"failed\", error: `没有找到 Chromium 浏览器。${hint}` }\n"
                    + "  }";
    /** v1 的替换段原文：老包升级时用它反向还原成 {@link #YK_ANCHOR}，好让 v2 补丁重新命中。 */
    private static final String YK_V1_REPLACEMENT =
            "  const executable = executablePath || browserCandidates({ browserEnv, environment, platformName })[0]\n"
                    + "  if (!executable) {\n"
                    + "    /* MAGPIE_ANDROID_PASTE_TOKEN */\n"
                    + "    const raw = await waitPastedToken(signal)\n"
                    + "    let stored = {}\n"
                    + "    try { stored = JSON.parse(raw) } catch { return { type: \"failed\", error: \"登录 token 格式不正确\" } }\n"
                    + "    const tok = String(stored.token ?? \"\").trim()\n"
                    + "    if (!tok) return { type: \"failed\", error: \"没有读到 token，请在 App 里重新点登录\" }\n"
                    + "    const verification = await verifyToken(tok, { signal, storage: stored })\n"
                    + "    if (!verification?.ok) return { type: \"failed\", error: String(verification?.message ?? \"token 校验失败\") }\n"
                    + "    return { type: \"success\", access: tok, account: verification.account, metadata: verification.metadata ?? {} }\n"
                    + "  }";
    private static final String YK_REPLACEMENT =
            "  const executable = executablePath || browserCandidates({ browserEnv, environment, platformName })[0]\n"
                    + "  if (!executable) {\n"
                    + "    /* MAGPIE_ANDROID_PASTE_TOKEN2 */\n"
                    + "    const raw = await waitPastedToken(signal, loginUrl, providerName)\n"
                    + "    let stored = {}\n"
                    + "    try { stored = JSON.parse(raw) } catch { return { type: \"failed\", error: \"登录 token 格式不正确\" } }\n"
                    + "    const tok = String(stored.token ?? \"\").trim()\n"
                    + "    if (!tok) return { type: \"failed\", error: \"没有读到 token，请在 App 里重新点登录\" }\n"
                    + "    const verification = await verifyToken(tok, { signal, storage: stored })\n"
                    + "    if (!verification?.ok) return { type: \"failed\", error: String(verification?.message ?? \"token 校验失败\") }\n"
                    + "    return { type: \"success\", access: tok, account: verification.account, metadata: verification.metadata ?? {} }\n"
                    + "  }";
    private static final String YK_HELPER = "\n\n/* MAGPIE_ANDROID_PASTE_TOKEN_HELPER2 */\n"
            + "// 壳把网页登录拿到的 token 写在 HOME/magpie-browser-login-token.txt，读完即删。\n"
            + "async function waitPastedToken(signal, loginUrl, providerName) {\n"
            + "  const fs = await import(\"node:fs/promises\")\n"
            + "  const os = await import(\"node:os\")\n"
            + "  const path = await import(\"node:path\")\n"
            + "  const home = os.homedir()\n"
            + "  const reqFile = path.join(home, \"magpie-browser-login-request.json\")\n"
            + "  const tokFile = path.join(home, \"magpie-browser-login-token.txt\")\n"
            + "  // provider：按登录页 host 判断，壳据此决定抓 localStorage 还是 cookie\n"
            + "  const u = String(loginUrl || \"\")\n"
            + "  const provider = u.includes(\"e2sci\") ? \"e2sci\" : u.includes(\"chatexcel\") ? \"chatexcel\" : \"e2sci\"\n"
            + "  await fs.writeFile(reqFile, JSON.stringify({ provider, url: u }), \"utf8\").catch(() => {})\n"
            + "  const started = Date.now()\n"
            + "  while (Date.now() - started < 10 * 60_000) {\n"
            + "    if (signal && signal.aborted) throw new Error(\"登录已取消\")\n"
            + "    try {\n"
            + "      const raw = (await fs.readFile(tokFile, \"utf8\")).trim()\n"
            + "      if (raw) { await fs.unlink(tokFile).catch(() => {}); return raw }\n"
            + "    } catch {}\n"
            + "    await new Promise((r) => setTimeout(r, 500))\n"
            + "  }\n"
            + "  throw new Error(\"等待 App 内网页登录超时（10 分钟）。请重新点一次登录。\")\n"
            + "}\n";

    // ---- MClaw（@magpie-community/opencode-mclaw-auth）：browser.mjs 无 Chromium 时 requireBrowser 抛错。
    //      不改 requireBrowser 的「返回可执行路径」语义，只做两处：
    //      (a) assertBrowserSigninPrerequisites 在无浏览器/无图形界面时不再抛，返回 null 让流程继续；
    //      (b) startBrowserHarvest 在 openMclawBrowser 失败时，改走壳内 WebView 网页登录拿 Cookie。
    //      凭据是 Cookie `authorization`（域 .yun.139.com），壳抓到后写 magpie-browser-login-token.json。
    private static final String MC_FILE =
            "data/plugins/node_modules/@magpie-community/opencode-mclaw-auth/browser.mjs";
    private static final String MC_MARK = "MAGPIE_MCLAW_WEBLOGIN";
    private static final String MC_HELPER_MARK = "MAGPIE_MCLAW_WEBLOGIN_HELPER";
    private static final String MC_ANCHOR =
            "export async function assertBrowserSigninPrerequisites({ platform = process.platform, env = process.env, candidates } = {}) {\n"
                    + "  if (platform === 'linux' && !env.DISPLAY && !env.WAYLAND_DISPLAY) {\n"
                    + "    throw new Error('当前 Linux 会话没有图形界面（未设置 DISPLAY / WAYLAND_DISPLAY），MClaw 的浏览器登录无法弹出窗口；请在有图形界面的本地会话里运行 magpie。')\n"
                    + "  }\n"
                    + "  return requireBrowser({ platform, env, candidates })\n"
                    + "}";
    private static final String MC_REPLACEMENT =
            "export async function assertBrowserSigninPrerequisites({ platform = process.platform, env = process.env, candidates } = {}) {\n"
                    + "  /* MAGPIE_MCLAW_WEBLOGIN */\n"
                    + "  try {\n"
                    + "    return await requireBrowser({ platform, env, candidates })\n"
                    + "  } catch (e) {\n"
                    + "    // Android 无 Chromium / 无图形界面：这里不失败，交给 startBrowserHarvest 走壳内 WebView 登录\n"
                    + "    return null\n"
                    + "  }\n"
                    + "}";
    private static final String MC_HELPER = "\n\n/* MAGPIE_MCLAW_WEBLOGIN_HELPER */\n"
            + "async function waitWebLoginCookie() {\n"
            + "  const fs = await import(\"node:fs/promises\")\n"
            + "  const os = await import(\"node:os\")\n"
            + "  const path = await import(\"node:path\")\n"
            + "  const home = os.homedir()\n"
            + "  const reqFile = path.join(home, \"magpie-browser-login-request.json\")\n"
            + "  const tokFile = path.join(home, \"magpie-browser-login-token.json\")\n"
            + "  await fs.writeFile(reqFile, JSON.stringify({ provider: \"mclaw\", url: \"https://yun.139.com/\" }), \"utf8\").catch(() => {})\n"
            + "  const started = Date.now()\n"
            + "  while (Date.now() - started < 10 * 60_000) {\n"
            + "    try {\n"
            + "      const raw = (await fs.readFile(tokFile, \"utf8\")).trim()\n"
            + "      if (raw) {\n"
            + "        await fs.unlink(tokFile).catch(() => {})\n"
            + "        let o = {}\n"
            + "        try { o = JSON.parse(raw) } catch { o = { token: raw } }\n"
            + "        const v = String(o.token ?? \"\").trim()\n"
            + "        const exp = Number(o.expires) > 0 ? Number(o.expires) : 0\n"
            + "        if (v) return { name: \"authorization\", value: v, expiresMs: exp }\n"
            + "      }\n"
            + "    } catch {}\n"
            + "    await new Promise((r) => setTimeout(r, 500))\n"
            + "  }\n"
            + "  throw new Error(\"等待 App 内网页登录超时（10 分钟）。请重新点一次登录。\")\n"
            + "}\n";
    private static final String MC_START_MARK = "MAGPIE_MCLAW_WEBLOGIN_START";
    private static final String MC_START_HELPER_MARK = "MAGPIE_MCLAW_WEBLOGIN_START_HELPER";
    private static final String MC_START_ANCHOR =
            "      const { browser, page, profilePath: used, release } = await openMclawBrowser({\n"
                    + "        headless: false, startUrl: 'https://yun.139.com/', profilePath,\n"
                    + "      })";
    private static final String MC_START_REPLACEMENT =
            "      /* MAGPIE_MCLAW_WEBLOGIN_START (MAGPIE_MCLAW_WEBLOGIN_START_HELPER) */\n"
                    + "      let __mclawOpened\n"
                    + "      try {\n"
                    + "        __mclawOpened = await openMclawBrowser({\n"
                    + "          headless: false, startUrl: 'https://yun.139.com/', profilePath,\n"
                    + "        })\n"
                    + "      } catch (e) {\n"
                    + "        const cookie = await waitWebLoginCookie()\n"
                    + "        resolved = true\n"
                    + "        return { cookie, profilePath, release: async () => {}, close: async () => {} }\n"
                    + "      }\n"
                    + "      const { browser, page, profilePath: used, release } = __mclawOpened";

    /** 已知需要 Android 适配的插件。加新插件就往这里加一条。 */
    private static final Patch[] PATCHES = {
            new Patch("magpie-marvis", MARVIS_FILE, MARVIS_MARK, MARVIS_HELPER_MARK,
                    MARVIS_ANCHOR, MARVIS_REPLACEMENT, MARVIS_HELPER),
            new Patch("magpie-yuankongai", YK_FILE, YK_MARK, YK_HELPER_MARK,
                    YK_ANCHOR, YK_REPLACEMENT, YK_HELPER),
    };

    /** 补丁出问题时留给 UI 的一句话（一次性，读完即清）。 */
    private static volatile String patchNote = "";

    static String takePatchNote() {
        String n = patchNote;
        patchNote = "";
        return n;
    }

    /** 每次启动网关前跑一遍：已经补过的跳过，插件更新后被覆盖的补回来。 */
    static void patchPlugins(Context ctx) {
        // 老包升级：v1 的 YK 补丁只轮询 token、不写请求文件。先把 v1 段还原成原始 anchor，
        // 好让下面换了新 mark 的 v2 Patch 能重新命中、写入「写请求文件」的新版本。
        preYuankongV2(ctx);
        for (Patch p : PATCHES) {
            applyPatch(ctx, p);
        }
        // MClaw 单独走：它的补丁要按函数名/调用点定位，不能靠整段原文锚点
        patchMclaw(ctx);
        // Antigravity 桥接插件的 install.mjs 装在版本化目录里，路径不固定，单独扫描补。
        patchAntigravityPlugin(ctx);
    }

    /**
     * 老包升级：若 browser-login.mjs 是 v1 补丁（含旧 helper 注释、且没有 v2 helperMark），
     * 把旧 helper 整段删掉、把 v1 替换段反向还原成 {@link #YK_ANCHOR}。之后正常 Patch（新 mark）
     * 就会重新命中并写入带「写请求文件」的新版本。已是 v2 或没打过补丁则不动。
     */
    private static void preYuankongV2(Context ctx) {
        try {
            File f = new File(rootDir(ctx), YK_FILE);
            if (!f.isFile()) {
                return;
            }
            String src = readText(f);
            if (src == null || src.contains(YK_HELPER_MARK)) {
                return; // 已是 v2
            }
            if (!src.contains(YK_V1_HELPER_MARK)) {
                return; // 没打过 v1，交给正常 Patch
            }
            String out = src;
            int idx = out.indexOf("/* " + YK_V1_HELPER_MARK + " */");
            if (idx > 0) {
                out = out.substring(0, idx); // 旧 helper 追加在文件末尾，从此截掉
            }
            if (out.contains(YK_V1_REPLACEMENT)) {
                out = out.replace(YK_V1_REPLACEMENT, YK_ANCHOR);
            }
            if (!out.equals(src) && writePatched(f, src, out)) {
                appendLog("插件补丁升级：magpie-yuankongai v1 → 已还原，准备重打 v2（带请求文件）");
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * MClaw 插件的 Android 接管补丁（按结构定位，见 {@link McLawPatch}）。
     *
     * <p>老实现把插件源码整段当锚点抄下来，插件一改版就失效：2026-12-20 实测
     * 两个 MClaw 补丁一个都没打上，用户点登录仍然报「找不到 Chrome」。
     * 现在改成按函数名定位，结构没大改就能命中；命中不了会留一句话给 UI。
     */
    private static void patchMclaw(Context ctx) {
        File f = new File(rootDir(ctx), MC_FILE);
        if (!f.isFile()) {
            return;   // 没装这个插件
        }
        String src;
        try {
            src = readText(f);
        } catch (IOException e) {
            appendLog("插件补丁：读不到 magpie-mclaw-weblogin（" + e.getMessage() + "）");
            return;
        }
        if (McLawPatch.looksPatched(src)) {
            return;
        }
        String out = McLawPatch.apply(src);
        if (out == null || out.equals(src) || !McLawPatch.looksPatched(out)) {
            patchNote = "MClaw 的 Android 接管补丁没生效：插件已改版，需要更新这个 App";
            appendLog("插件补丁跳过：magpie-mclaw-weblogin 结构变了，定位不到改造点");
            return;
        }
        writePatched(f, src, out, "magpie-mclaw-weblogin");
    }

    /** 写补丁：先留 .bak，再写临时文件、原子替换，任何一步失败都不留半截文件。 */
    private static void writePatched(File f, String src, String out, String id) {
        try {
            File parent = f.getParentFile();
            File bak = new File(parent, f.getName() + ".bak");
            try (FileOutputStream bo = new FileOutputStream(bak)) {
                bo.write(src.getBytes(StandardCharsets.UTF_8));
            }
            File tmp = new File(parent, f.getName() + ".magpie-tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(out.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new IOException("临时文件 rename 失败");
            }
            appendLog("插件补丁已写入：" + id);
        } catch (IOException e) {
            appendLog("插件补丁写入失败：" + id + "（" + e.getMessage() + "）");
        }
    }

    private static void applyPatch(Context ctx, Patch p) {
        File f = new File(rootDir(ctx), p.file);
        if (!f.isFile()) {
            return; // 没装这个插件
        }
        String src;
        try {
            src = readText(f);
        } catch (IOException e) {
            appendLog("插件补丁：读不到 " + p.id + "（" + e.getMessage() + "）");
            return;
        }
        if (src.contains(p.mark) && src.contains(p.helperMark)) {
            return; // 已经补过
        }
        if (!src.contains(p.anchor)) {
            patchNote = p.id + " 的兼容补丁没生效：插件已改版，需要更新这个 App";
            appendLog("插件补丁跳过：" + p.id + " 锚点找不到（插件结构变了）");
            return;
        }
        String out = src.replace(p.anchor, p.replacement);
        if (!out.contains(p.helperMark)) {
            out = out + p.helper;
        }
        try {
            File parent = f.getParentFile();
            // 先备份原文件（.bak），再写临时文件、最后 rename 原子替换：崩溃也不会写坏 methods.mjs。
            File bak = new File(parent, f.getName() + ".bak");
            try (FileOutputStream bo = new FileOutputStream(bak)) {
                bo.write(src.getBytes(StandardCharsets.UTF_8));
            }
            File tmp = new File(parent, f.getName() + ".magpie-tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(out.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                // rename 失败（极少见）：保留 .bak 与原文件，报错，不留半截文件
                tmp.delete();
                throw new IOException("临时文件 rename 失败");
            }
            appendLog("插件补丁已写入：" + p.id);
        } catch (IOException e) {
            patchNote = p.id + " 的兼容补丁写不进去";
            appendLog("插件补丁写入失败：" + p.id + " " + e.getMessage());
        }
    }

    /**
     * 补 Antigravity 桥接插件：install.mjs 的 agyPlatform() 缺 android 分支。
     *
     * <p>插件装在版本化目录（含 @GH@…install-cache），落点不固定，所以遍历 data/plugins 下
     * 所有名为 install.mjs、且含 agyPlatform 的文件做锚点替换；找不到锚点就跳过记日志，
     * 绝不整文件覆盖。已含 {@link #AGY_MARK} 视为已补，幂等跳过。每次 boot 都会跑，
     * 插件更新后被覆盖会自动补回。
     */
    private static void patchAntigravityPlugin(Context ctx) {
        File plugins = new File(dataDir(ctx), "plugins");
        if (!plugins.isDirectory()) {
            return;
        }
        java.util.List<File> hits = new java.util.ArrayList<>();
        collectInstallMjs(plugins, hits, 0, new int[]{0});
        for (File f : hits) {
            String src;
            try {
                src = readText(f);
            } catch (IOException e) {
                continue;
            }
            if (src == null || !src.contains("agyPlatform")) {
                continue;
            }
            if (src.contains(AGY_MARK)) {
                continue; // 已补过
            }
            if (!src.contains(AGY_ANCHOR)) {
                appendLog("插件补丁跳过：" + AGY_PATCH_ID + " 锚点找不到（install.mjs 结构变了）");
                continue;
            }
            String out = src.replace(AGY_ANCHOR, AGY_REPLACEMENT);
            if (writePatched(f, src, out)) {
                appendLog("已补 antigravity 插件 android 平台支持：" + f.getAbsolutePath());
            }
        }
    }

    /** 递归收集 data/plugins 下名为 install.mjs 的文件（深度/数量/遍历目录数设上限，避免拖慢启动）。 */
    private static void collectInstallMjs(File dir, java.util.List<File> out, int depth, int[] dirs) {
        if (dir == null || depth > 12 || out.size() > 200 || dirs[0] > 3000) {
            return;
        }
        dirs[0]++;
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        for (File k : kids) {
            if (k.isDirectory()) {
                if (".git".equals(k.getName())) {
                    continue;
                }
                collectInstallMjs(k, out, depth + 1, dirs);
            } else if ("install.mjs".equals(k.getName())) {
                out.add(k);
            }
        }
    }

    /** 原子写补丁：备份 .bak → 写 .magpie-tmp → rename 覆盖。成功返回 true。 */
    private static boolean writePatched(File f, String src, String out) {
        try {
            File parent = f.getParentFile();
            File bak = new File(parent, f.getName() + ".bak");
            try (FileOutputStream bo = new FileOutputStream(bak)) {
                bo.write(src.getBytes(StandardCharsets.UTF_8));
            }
            File tmp = new File(parent, f.getName() + ".magpie-tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(out.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                return false;
            }
            return true;
        } catch (IOException e) {
            appendLog("插件补丁写入失败：" + AGY_PATCH_ID + " " + e.getMessage());
            return false;
        }
    }

    /** 给「粘贴 Marvis 授权回调」对话框看的：插件在不在、版本、补丁状态。 */
    static String patchStatus(Context ctx) {
        StringBuilder sb = new StringBuilder();
        for (Patch p : PATCHES) {
            File f = new File(rootDir(ctx), p.file);
            String ver = pluginVersion(ctx, p.id);
            sb.append(p.id).append(ver.isEmpty() ? "" : " " + ver).append("：");
            if (!f.isFile()) {
                sb.append("没装这个插件");
            } else {
                String src;
                try {
                    src = readText(f);
                } catch (IOException e) {
                    src = "";
                }
                if (src.contains(p.mark) && src.contains(p.helperMark)) {
                    sb.append("兼容补丁已生效");
                } else if (src.contains(p.anchor)) {
                    sb.append("补丁待写入（重启网关即可）");
                } else {
                    sb.append("补丁不适用（插件已改版，需要更新这个 App）");
                }
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static String pluginVersion(Context ctx, String id) {
        File f = new File(rootDir(ctx), "data/plugins/node_modules/" + id + "/package.json");
        if (!f.isFile()) {
            return "";
        }
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"version\"\\s*:\\s*\"([^\"]+)\"").matcher(readText(f));
            return m.find() ? m.group(1) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private static String readText(File f) throws IOException {
        try (InputStream in = new java.io.FileInputStream(f);
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    // ------------------------------------------------------------------
    // wake lock
    // ------------------------------------------------------------------

    /**
     * 取唤醒锁。
     *
     * <p>必须同步：亮屏广播、日志线程、启动线程都可能同时调进来。原来只判
     * {@code wakeLock == null}，两个线程能同时通过检查各建一把，后赋值的覆盖前一把，
     * 前一把再没人 release —— 后果是设备一直不睡、耗电。
     */
    /**
     * 唤醒锁自己的锁。不要复用 {@code synchronized (GatewayService.class)}：
     * 那把还被启动流程用着，混在一起容易把自己绕进死锁（01 #13）。
     */
    private static final Object WAKE_LOCK_GUARD = new Object();

    private static void acquireWakeLock(Context ctx) {
        if (!Prefs.holdWakeLock(ctx)) {
            releaseWakeLock();
            return;
        }
        try {
            synchronized (WAKE_LOCK_GUARD) {
                if (wakeLock == null) {
                    PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                    if (pm != null) {
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magpie:gateway");
                        wakeLock.setReferenceCounted(false);
                    }
                }
                if (wakeLock != null && !wakeLock.isHeld()) {
                    wakeLock.acquire();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void releaseWakeLock() {
        try {
            // 同一把锁：原来这里没加锁，「判断 isHeld + release」中间可能被
            // 另一个线程插进来，重复释放或漏释放（01 #13）
            synchronized (WAKE_LOCK_GUARD) {
                if (wakeLock != null && wakeLock.isHeld()) {
                    wakeLock.release();
                }
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 唤醒锁策略：默认不长期持有 PARTIAL_WAKE_LOCK（低功耗优先）。
     * 只有用户开启「常驻 CPU 唤醒锁（高耗电增强）」时才持有；若同时开了息屏省电，
     * 息屏闲置超时后释放、亮屏或新请求后补回。
     */
    private static void startWakeSleeper(final Context ctx) {
        if (sleeperRunning) {
            return;
        }
        sleeperRunning = true;

        // 初始息屏状态：原来 screenOff 一律从 false（当作亮屏）开始，如果
        // App 是在息屏状态下起来的，要等下一次息屏事件才会改对 —— 在那之前
        // 省电根本不会触发。这里直接问一次系统。
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 20) {
                screenOff = !pm.isInteractive();
            }
        } catch (Throwable ignored) {
        }

        registerScreenReceiver(ctx);

        Thread t = new Thread(() -> {
            while (sleeperRunning) {
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException e) {
                    return;
                }
                try {
                    if (!Prefs.holdWakeLock(ctx)) {
                        if (wakeLock != null && wakeLock.isHeld()) {
                            releaseWakeLock();
                        }
                        continue;
                    }
                    if (screenReceiver == null) {
                        registerScreenReceiver(ctx);
                    }
                    boolean saver = Prefs.wakeSaverEnabled(ctx);
                    int minutes = Prefs.wakeSaverMinutes(ctx);
                    if (saver && minutes > 0 && screenOff
                            && System.currentTimeMillis() - lastActivityAt >= minutes * 60_000L) {
                        if (wakeLock != null && wakeLock.isHeld()) {
                            releaseWakeLock();
                            appendLog("息屏省电：息屏闲置 " + minutes + " 分钟，释放常驻 CPU 唤醒锁");
                        }
                    } else if (!screenOff || !saver) {
                        acquireWakeLock(ctx);
                    }
                } catch (Exception ignored) {
                }
            }
        }, "magpie-wake-sleeper");
        t.setDaemon(true);
        wakeSleeperThread = t;
        t.start();
    }

    private static void releaseWakeLockSafelyOff(Context ctx) {
        if (!Prefs.holdWakeLock(ctx)) {
            releaseWakeLock();
            return;
        }
        acquireWakeLock(ctx);
    }

    private static void registerScreenReceiver(final Context ctx) {
        if (screenReceiver != null) {
            return;
        }
        android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, android.content.Intent in) {
                String a = in == null ? "" : in.getAction();
                if (android.content.Intent.ACTION_SCREEN_OFF.equals(a)) {
                    screenOff = true;
                    lastActivityAt = System.currentTimeMillis();
                } else if (android.content.Intent.ACTION_SCREEN_ON.equals(a)) {
                    screenOff = false;
                    if (Prefs.holdWakeLock(ctx)) {
                        acquireWakeLock(c);
                    }
                }
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter();
        f.addAction(android.content.Intent.ACTION_SCREEN_OFF);
        f.addAction(android.content.Intent.ACTION_SCREEN_ON);
        try {
            // targetSdk 34 起动态注册非系统广播必须声明导出标志，否则抛
            // SecurityException。常量值 0x4 = RECEIVER_NOT_EXPORTED（API 33 才有，
            // 用字面量兼容）。这里只收系统屏幕开关广播，不需要导出。
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(r, f, 0x4);
            } else {
                ctx.registerReceiver(r, f);
            }
            screenReceiver = r;
        } catch (Throwable t) {
            screenReceiver = null;
        }
    }

    static void onWakeSaverChanged(Context ctx) {
        if (Prefs.holdWakeLock(ctx)) {
            startWakeSleeper(ctx);
        }
        releaseWakeLockSafelyOff(ctx);
    }

    /** 常驻 CPU 唤醒锁开关变更：默认关；关闭时立刻释放，开启时立即持有。 */
    static void onHoldWakeLockChanged(Context ctx) {
        if (Prefs.holdWakeLock(ctx)) {
            acquireWakeLock(ctx);
            startWakeSleeper(ctx);
            appendLog("用户开启常驻 CPU 唤醒锁（高耗电增强）：持续持有 PARTIAL_WAKE_LOCK");
        } else {
            releaseWakeLock();
            appendLog("关闭常驻 CPU 唤醒锁：已释放 PARTIAL_WAKE_LOCK（默认低功耗模式）");
        }
    }

    private static void stopWakeSleeper(Context ctx) {
        sleeperRunning = false;
        Thread t = wakeSleeperThread;
        wakeSleeperThread = null;
        if (t != null) {
            t.interrupt(); // 让守夜线程立刻从 sleep 醒来退出
            try {
                t.join(1000); // 等它真退出，避免快速 stop→start 叠出两个守夜线程
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (screenReceiver != null) {
            try {
                ctx.unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
            screenReceiver = null;
        }
        screenOff = false;
    }

    /** 有新请求进来时（pumpLog 看到新日志）：仅在用户开启常驻唤醒锁且非省电闲置期时补回。 */
    private static void ensureWakeLockForActivity(Context ctx) {
        if (!Prefs.holdWakeLock(ctx)) {
            return;
        }
        if (Prefs.wakeSaverEnabled(ctx) && screenOff) {
            return;
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            acquireWakeLock(ctx);
        }
    }

    // ------------------------------------------------------------------
    // notification
    // ------------------------------------------------------------------

    static void createChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, I18n.t("Magpie 网关"), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(I18n.t("后台运行 magpie 网关"));
        ch.setShowBadge(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private static Notification notification(Context ctx, String title, String body, int flags) {
        return notification(ctx, title, body, null, flags);
    }

    private static Notification notification(Context ctx, String title, String body,
                                             String bigText, int flags) {
        Intent open = new Intent(ctx, NativeHome.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(ctx, CHANNEL_ID);
        } else {
            b = new Notification.Builder(ctx);
        }
        b.setContentTitle(I18n.t(title))
                .setContentText(I18n.t(body))
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pi)
                .setOngoing((flags & Notification.FLAG_ONGOING_EVENT) != 0)
                .setWhen(System.currentTimeMillis());
        String big = (bigText != null && !bigText.isEmpty()) ? bigText : body;
        try {
            b.setStyle(new Notification.BigTextStyle().bigText(I18n.t(big)));
        } catch (Throwable ignored) {
        }
        if ((flags & Notification.FLAG_ONGOING_EVENT) != 0) {
            Intent stopIntent = new Intent(ctx, GatewayService.class).setAction(actionStop(ctx));
            PendingIntent stopPi = PendingIntent.getService(ctx, 902, stopIntent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(0, I18n.t("停止网关"), stopPi);
        }
        return b.getNotification();
    }

    private void notifyReady(Context ctx) {
        postState(ctx, ST_RUNNING);
    }

    private void notifyDown(Context ctx, int code) {
        postState(ctx, ST_DOWN);
    }

    /** 运行中通知的网关地址一行。 */
    private static String gatewayLine(Context ctx) {
        return "网关 http://" + Prefs.browserHost(ctx) + ":" + gatewayPort(ctx)
                + (Prefs.lan(ctx) ? " · 局域网共享已开" : "");
    }

    /** 按状态生成前台通知。运行中带今日用量摘要（token 用量 / 输出速度 / 缓存命中率）。 */
    private static Notification stateNotification(Context ctx, int st) {
        if (st == ST_RUNNING) {
            String gw = gatewayLine(ctx);
            String summary = TodayStats.notifLine(ctx);
            if (!summary.isEmpty()) {
                String big = TodayStats.notifBigText(ctx) + "\n" + gw;
                return notification(ctx, "Magpie 运行中", summary, big, FOREGROUND_FLAGS);
            }
            return notification(ctx, "Magpie 运行中", gw, FOREGROUND_FLAGS);
        }
        if (st == ST_DOWN) {
            String detail = nextRecoverySummary != null && !nextRecoverySummary.isEmpty()
                    ? nextRecoverySummary
                    : (lastExitReason(ctx).isEmpty() ? "网关进程未运行（可打开应用手动启动）"
                        : "最近退出：" + lastExitReason(ctx));
            return notification(ctx, "Magpie 网关未就绪", detail, detail, FOREGROUND_FLAGS);
        }
        return notification(ctx, "Magpie 正在启动网关…", "正在拉起内核，请稍候", FOREGROUND_FLAGS);
    }

    /** 通知内容签名：状态、网关地址、今日摘要、待恢复说明任一变化都要重发通知。 */
    private static String notifKey(Context ctx, int st) {
        if (st == ST_RUNNING) {
            return st + "|" + gatewayLine(ctx) + "|" + TodayStats.notifLine(ctx);
        }
        if (st == ST_DOWN) {
            return st + "|" + (nextRecoverySummary == null ? "" : nextRecoverySummary)
                    + "|" + lastExitReason(ctx);
        }
        return String.valueOf(st);
    }

    /** 去重地更新前台通知：内容没变就不重发（notify 有系统频控）。 */
    private static void postState(Context ctx, int st) {
        postStateStatic(ctx, st);
    }

    private static void postStateStatic(Context ctx, int st) {
        GatewayService inst = activeInstance;
        if (inst == null) {
            return;
        }
        String key = notifKey(ctx, st);
        if (st == lastPostedState && key.equals(lastPostedKey)) {
            return;
        }
        lastPostedState = st;
        lastPostedKey = key;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, stateNotification(ctx, st));
        }
        MagpieWidgetProvider.refresh(ctx);
    }

    /**
     * 兼容旧调用（MainActivity 通知点击）。按真实 HTTP 就绪状态对齐通知，不只看 process.isAlive()。
     */
    static void syncNotification(Context ctx, boolean aliveIgnored) {
        boolean serving = ready;
        postStateStatic(ctx, serving ? ST_RUNNING
                : (isAlive() || isStarting() ? ST_STARTING : ST_DOWN));
    }

    /** onStartCommand 用：不在主线程探测端口（500ms connect 会卡主线程），只用快速状态；
     *  真实端口状态由后台对账线程 7s 内校正，boot() 进后台前也会再查一次端口防重复启动。 */
    private int startState() {
        return ready ? ST_RUNNING
                : (nextRecoverySummary != null && !nextRecoverySummary.isEmpty() ? ST_DOWN : ST_STARTING);
    }

    /** 对账线程用：综合 HTTP 就绪（ready）与启动状态。 */
    private int effectiveState() {
        if (isServing()) {
            return ST_RUNNING;
        }
        if (nextRecoverySummary != null && !nextRecoverySummary.isEmpty()) {
            return ST_DOWN;
        }
        synchronized (LOCK) {
            if (starting.get() || (process != null && process.isAlive())) {
                return ST_STARTING;
            }
        }
        return ST_DOWN;
    }

    /** 网关是否真的在服务：以 HTTP 鉴权探活通过（ready）为准，不以 TCP LISTEN 为准。 */
    private boolean isServing() {
        return ready;
    }

    /**
     * 起一个「通知对账 + 低频 HTTP 健康巡检」后台线程：
     * 每 10 秒对账一次通知（仅本地状态判断），每 60 秒做一次本机回环 HTTP 探活；
     * 冷启动宽限期外连续 2 次 HTTP 失败（即使 TCP 仍在 LISTEN）走带退避/熔断的恢复。
     */
    private void startNotifTicker() {
        if (notifTickerRunning) {
            return;
        }
        notifTickerRunning = true;
        Thread t = new Thread(() -> {
            long lastSummaryAt = 0;
            while (notifTickerRunning) {
                try {
                    long now = System.currentTimeMillis();
                    boolean dueHealth = false;
                    synchronized (LOCK) {
                        if (process != null && process.isAlive() && ready
                                && !isUserStopped(GatewayService.this) && !stopping.get()
                                && now - lastBootStartedAt > BOOT_GRACE_MS
                                && now - lastHttpHealthCheckAt >= 60_000L) {
                            lastHttpHealthCheckAt = now;
                            dueHealth = true;
                        } else if (lastHttpHealthCheckAt == 0L && ready) {
                            lastHttpHealthCheckAt = now;
                        }
                    }
                    if (dueHealth) {
                        int stHttp = probeQuick(webPort(this));
                        if (stHttp == GW_PROBE_OK) {
                            consecutiveHttpFails = 0;
                        } else if (stHttp == GW_PROBE_FAIL) {
                            consecutiveHttpFails++;
                            appendLog("HTTP 周期健康探测无响应（第 " + consecutiveHttpFails
                                    + " 次，TCP 监听=" + portOpen("127.0.0.1", webPort(this))
                                    + "，" + lastProbeWhy() + "）");
                            if (consecutiveHttpFails >= 2) {
                                consecutiveHttpFails = 0;
                                ready = false;
                                requestHungRecovery(GatewayService.this,
                                        lastProbeWhy() + "（连续 2 次周期探活失败）");
                            }
                        }
                    }
                    int st = effectiveState();
                    postState(GatewayService.this, st);
                    if (st == ST_RUNNING && now - lastSummaryAt >= 56_000L) {
                        lastSummaryAt = now;
                        if (TodayStats.refresh(GatewayService.this)) {
                            postState(GatewayService.this, effectiveState());
                        }
                    }
                } catch (Exception ignored) {
                }
                sleep(10_000);
            }
            // 退出时把引用清空，允许后续（服务重建）再启动一个对账线程。
            // 循环条件用独立的 notifTickerRunning，不看 stopping：restart 期间
            // stopping 会 true→false，若拿它当条件线程会被误杀且永不再起。
            synchronized (LOCK) {
                if (notifThread == Thread.currentThread()) {
                    notifThread = null;
                }
            }
        }, "magpie-notif");
        t.setDaemon(true);
        notifThread = t;
        t.start();
    }

    static void postNotice(Context ctx, String title, String body) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID + 7, notification(ctx, title, body, 0));
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void writeFile(File f, String content) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建目录 " + dir);
        }
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * 流式复制文件（8K 缓冲）。用于把包内内核从 nativeLibraryDir 释放到私有目录。
     *
     * <p>不用 {@code java.nio.file.Files}：那是 API 26，minSdk 24 的 7.x 上会抛 Error。
     */
    static void copyFile(File src, File dst) throws IOException {
        File dir = dst.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建目录 " + dir);
        }
        try (InputStream in = new BufferedInputStream(
                new java.io.FileInputStream(src), 1 << 16);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
        }
    }
}
