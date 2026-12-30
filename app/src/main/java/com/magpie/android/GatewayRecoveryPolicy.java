package com.magpie.android;

/**
 * 网关异常退出恢复策略（纯 Java 无 Android 依赖，可进 JVM 单元测试）。
 *
 * <p>规则：
 * <ul>
 *   <li>退避间隔：2s → 4s → 8s → 16s → 30s（封顶 30s，按窗口内已重试次数索引）。</li>
 *   <li>滑动窗口：10 分钟窗口内最多允许 5 次自动拉起；第 6 次触发熔断。</li>
 *   <li>熔断冷却：触发熔断后 15 分钟内不自动拉起；冷却结束后允许一次试探恢复，成功后清零。</li>
 *   <li>用户主动停止：任何时候用户主动停止（gateway.off），都必须立即取消待执行恢复，
 *       本策略提供的 cancelPending 判定用于延迟醒来后二次核对。</li>
 * </ul>
 */
public final class GatewayRecoveryPolicy {

    public static final long[] BACKOFF_MS = {2_000L, 4_000L, 8_000L, 16_000L, 30_000L};
    public static final int MAX_RETRIES_PER_WINDOW = 5;
    public static final long WINDOW_MS = 10L * 60L * 1000L;
    public static final long CIRCUIT_COOLDOWN_MS = 15L * 60L * 1000L;
    /** 只有单次进程稳定存活（HTTP 就绪后仍持续存活）满 60 秒，才把下一轮异常视为「孤立事件」清零窗口。 */
    public static final long STABLE_RESET_MS = 60_000L;

    private GatewayRecoveryPolicy() {
    }

    /** 按窗口内第几次重试（1 起算）返回退避毫秒；<=0 返回第一次。 */
    public static long backoffDelayMs(int attemptIndexInWindow) {
        if (attemptIndexInWindow <= 1) {
            return BACKOFF_MS[0];
        }
        int idx = Math.min(attemptIndexInWindow - 1, BACKOFF_MS.length - 1);
        return BACKOFF_MS[idx];
    }

    /** 把已有窗口状态规整到当前时间：窗口已过则清零计数。 */
    public static WindowState normalize(WindowState st, long now) {
        WindowState out = new WindowState(st.count, st.windowStartAt, st.circuitOpenUntil);
        if (out.circuitOpenUntil > 0 && now >= out.circuitOpenUntil) {
            // 冷却期结束：允许一次试探恢复，清空失败窗口，熔断时间标记保留到试探前判断
            out.circuitOpenUntil = 0;
            out.windowStartAt = 0;
            out.count = 0;
        }
        if (out.windowStartAt <= 0 || now < out.windowStartAt || now - out.windowStartAt > WINDOW_MS) {
            out.windowStartAt = 0;
            out.count = 0;
        }
        return out;
    }

    public static final class WindowState {
        public int count;
        public long windowStartAt;
        public long circuitOpenUntil;

        public WindowState(int count, long windowStartAt, long circuitOpenUntil) {
            this.count = count;
            this.windowStartAt = windowStartAt;
            this.circuitOpenUntil = circuitOpenUntil;
        }
    }

    /** 尝试登记一次新的自动恢复决策。 */
    public static Decision decide(WindowState rawState, long now, boolean userStopped) {
        if (userStopped) {
            return new Decision(false, 0L, "用户已主动停止（gateway.off），取消自动拉起", rawState);
        }
        WindowState st = normalize(rawState, now);
        if (st.circuitOpenUntil > now) {
            long remainMin = Math.max(1, (st.circuitOpenUntil - now + 59_999L) / 60_000L);
            return new Decision(false, 0L, "异常重启熔断中（剩余约 " + remainMin + " 分钟），暂停自动拉起", st);
        }
        if (st.count >= MAX_RETRIES_PER_WINDOW) {
            st.circuitOpenUntil = now + CIRCUIT_COOLDOWN_MS;
            return new Decision(false, 0L, "10 分钟内异常退出已达 " + MAX_RETRIES_PER_WINDOW
                    + " 次，触发熔断（冷却 15 分钟）", st);
        }
        int nextAttempt = st.count + 1;
        if (st.windowStartAt == 0) {
            st.windowStartAt = now;
        }
        st.count = nextAttempt;
        long delay = backoffDelayMs(nextAttempt);
        return new Decision(true, delay, "第 " + nextAttempt + "/" + MAX_RETRIES_PER_WINDOW
                + " 次自动恢复（窗口内）", st);
    }

    /** 当前是否处于熔断冷却期（用于拒绝被动拉起，不改动计数）。 */
    public static boolean isCircuitCooling(WindowState rawState, long now) {
        if (rawState == null) {
            return false;
        }
        return rawState.circuitOpenUntil > now;
    }

    public static final class Decision {
        public final boolean allowed;
        public final long delayMs;
        public final String reason;
        public final WindowState state;

        Decision(boolean allowed, long delayMs, String reason, WindowState state) {
            this.allowed = allowed;
            this.delayMs = delayMs;
            this.reason = reason;
            this.state = state;
        }
    }

    /**
     * 进程退出时是否把窗口计数清零。
     * 必须同时满足：本轮曾真正 HTTP 就绪，且退出时距本轮启动已 >= 60 秒。
     * 这样「每次起来 3 秒就被杀/又崩」不会靠清零窗口绕过熔断，而偶发一次几小时后的崩溃也不会被旧账拖累。
     */
    public static boolean shouldResetWindowOnExit(boolean everReady, long runDurationMs) {
        return everReady && runDurationMs >= STABLE_RESET_MS;
    }

    /** 把退出码翻译成脱敏、可读的短原因（绝不包含命令行参数或密钥）。 */
    public static String describeExitCode(int code) {
        switch (code) {
            case 0:
                return "内核正常退出 (code=0)";
            case 1:
                return "内核启动/配置错误退出 (code=1)";
            case 2:
                return "内核运行时 panic/致命错误 (code=2)";
            case 137:
                return "被 SIGKILL 强杀 (code=137，可能 OOM 或手动强杀)";
            case 139:
                return "内核段错误 SIGSEGV (code=139)";
            case 141:
                return "SIGPIPE (code=141)";
            case 143:
                return "被 SIGTERM 终止 (code=143)";
            default:
                return "内核异常退出 (code=" + code + ")";
        }
    }

    /** 是否允许拉起/继续运行内核：服务未销毁、仍是当前活动实例、未在停止中、用户未主动停止、非看板模式。 */
    public static boolean shouldAllowKernelLaunch(boolean serviceDestroyed, boolean isActiveInstance,
                                                  boolean stopping, boolean userStopped, boolean dashboardActive) {
        return !serviceDestroyed && isActiveInstance && !stopping && !userStopped && !dashboardActive;
    }

    /** 杀完旧内核后是否允许继续重启：服务未销毁、仍是当前实例、用户未主动停止、非看板模式。 */
    public static boolean shouldContinueRestartAfterKill(boolean serviceDestroyed, boolean isActiveInstance,
                                                         boolean userStopped, boolean dashboardActive) {
        return !serviceDestroyed && isActiveInstance && !userStopped && !dashboardActive;
    }

    /** watch 线程发现内核退出时：重启流程中的旧内核退出由重启线程接管，绝不 stopSelf。 */
    public static boolean shouldKeepServiceForRestart(boolean userStopped, boolean restarting) {
        return restarting && !userStopped;
    }

    /**
     * watch 线程发现内核退出时，是否应视为「重启/恢复流程中的旧内核退出」而交给重启线程接管。
     * 若退出的是本次重启刚拉起的新内核（校验期间立即崩溃），必须继续进入退避/熔断恢复，不能被吞掉。
     */
    public static boolean isOldKernelExitDuringRestart(boolean userStopped, boolean restarting,
                                                       boolean spawnedByCurrentRestart) {
        return shouldKeepServiceForRestart(userStopped, restarting) && !spawnedByCurrentRestart;
    }
}
