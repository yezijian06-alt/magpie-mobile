package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

/** 把用户导到各厂商的「电池无限制 / 自启动 / 后台高耗电 / 最近任务锁定」设置页；无法直达时回退应用详情并给手动路径。 */
final class ReviveGuide {
    private ReviveGuide() {
    }

    private static final String[][] CANDIDATES = {
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
            {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
            {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            {"com.oplus.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
            {"com.hihonor.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
            {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
            {"com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"},
            {"com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"},
    };

    private static String brandLower() {
        String s = (Build.BRAND == null ? "" : Build.BRAND) + " "
                + (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);
        return s.toLowerCase(java.util.Locale.US);
    }

    /** 电池 → 无限制。已在白名单就提示，否则跳系统请求页；失败回退电池优化列表/应用详情。 */
    static void openBattery(Activity act) {
        try {
            PowerManager pm = (PowerManager) act.getSystemService(Activity.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 23
                    && pm.isIgnoringBatteryOptimizations(act.getPackageName())) {
                I18n.toast(act, "已在电池优化白名单里（厂商自有省电策略仍需单独确认）", Toast.LENGTH_LONG).show();
                return;
            }
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + act.getPackageName()));
            act.startActivity(i);
        } catch (Throwable t) {
            try {
                act.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                I18n.toast(act, "请手动前往：设置 → 电池 → 应用耗电管理 / 电池优化 → 选择 Magpie 纯净版 → 无限制",
                        Toast.LENGTH_LONG).show();
                openAppDetails(act);
            }
        }
    }

    /** 自启动管理：按品牌顺序尝试候选 Activity，失败回退应用详情并展示手动路径。 */
    static void openAutostart(Activity act) {
        String b = brandLower();
        java.util.List<String[]> ordered = new java.util.ArrayList<>();
        if (b.contains("vivo") || b.contains("iqoo")) {
            ordered.add(new String[]{"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"});
            ordered.add(new String[]{"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"});
        } else if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            ordered.add(new String[]{"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"});
        } else if (b.contains("oppo") || b.contains("oneplus") || b.contains("realme") || b.contains("oplus")) {
            ordered.add(new String[]{"com.oplus.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"});
            ordered.add(new String[]{"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"});
            ordered.add(new String[]{"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"});
        } else if (b.contains("honor")) {
            ordered.add(new String[]{"com.hihonor.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"});
            ordered.add(new String[]{"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"});
        }
        for (String[] c : CANDIDATES) {
            ordered.add(c);
        }
        for (String[] c : ordered) {
            try {
                Intent i = new Intent();
                i.setClassName(c[0], c[1]);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (act.getPackageManager().resolveActivity(i, 0) == null) {
                    continue;
                }
                act.startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        I18n.toast(act, "未能直达自启动页，已打开应用详情。手动路径：" + manualAutostartPath(),
                Toast.LENGTH_LONG).show();
        openAppDetails(act);
    }

    static String manualAutostartPath() {
        String b = brandLower();
        if (b.contains("vivo") || b.contains("iqoo")) {
            return "i管家 → 应用管理 → 权限管理 → 自启动 → Magpie 纯净版（或：设置 → 应用与权限 → 权限管理 → 自启动）";
        }
        if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            return "设置 → 应用设置 → 应用管理 → Magpie 纯净版 → 自启动（或手机管家 → 应用管理 → 自启动管理）";
        }
        if (b.contains("oppo") || b.contains("oneplus") || b.contains("realme")) {
            return "设置 → 应用 → 自启动管理（或手机管家 → 权限隐私 → 自启动管理）→ Magpie 纯净版";
        }
        if (b.contains("honor")) {
            return "设置 → 应用 → 应用启动管理 → Magpie 纯净版 → 关闭自动管理，手动勾选允许自启动/关联启动/后台活动";
        }
        if (b.contains("huawei")) {
            return "设置 → 应用和服务 → 应用启动管理 → Magpie 纯净版 → 手动管理三项全开（或手机管家 → 应用启动管理）";
        }
        return "设置 → 应用 → Magpie 纯净版 → 权限/自启动（部分原生系统无独立自启动开关）";
    }

    /** 厂商后台高耗电 / 省电策略 / 后台联网：先给清晰的手动路径说明，并提供可尝试的直达按钮。 */
    static void openBrandBgSettings(Activity act) {
        String b = brandLower();
        final String title;
        final String msg;
        if (b.contains("vivo") || b.contains("iqoo")) {
            title = "OriginOS / iQOO 后台放行指引";
            msg = "请逐项确认（iQOO 同属 OriginOS，菜单名一致）：\n\n"
                    + "1. 后台高耗电（关键）：设置 → 电池 → 后台耗电管理（部分版本在「更多设置」或 i管家 → 省电管理）→ Magpie 纯净版 → 选「允许后台高耗电」。\n\n"
                    + "2. 自启动：i管家 → 应用管理 → 权限管理 → 自启动 → Magpie 纯净版 → 打开；或 设置 → 应用与权限 → 权限管理 → 自启动。\n\n"
                    + "3. 电池优化白名单：设置 → 电池 → 更多设置 → 优化电池充电/电池优化（或点下方「去电池白名单」）。\n\n"
                    + "4. 后台联网（i管家联网管理）：i管家 → 流量管理（网络管理）→ 联网管理 → Magpie 纯净版 → 勾选 WLAN、数据网络，并确认「后台联网」未被限制。\n\n"
                    + "5. 最近任务加锁：打开多任务 → 找到 Magpie 纯净版卡片 → 下拉卡片或长按 → 点「锁定」（出现小锁图标）。\n\n"
                    + "6. 睡眠/熄屏断网：设置 → 电池 → 更多设置 → 睡眠模式 / 熄屏断网 / 睡眠待机优化 → 关闭或把本应用加入例外。\n\n"
                    + "提示：不同 OriginOS 3/4/5/6 版本菜单名称略有差异；无法直达时点「应用详情」手动进入。";
        } else if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            title = "HyperOS / MIUI 后台放行指引";
            msg = "1. 省电策略：设置 → 应用设置 → 应用管理 → Magpie 纯净版 → 省电策略 → 选「无限制」（HyperOS 2/3 在 设置 → 电池 → 应用省电策略）。\n"
                    + "2. 自启动：同页打开「自启动」，或在手机管家 → 应用管理 → 自启动管理里开启。\n"
                    + "3. 后台联网：设置 → 应用 → Magpie 纯净版 → 联网控制 → 确保 WLAN 与移动数据均已勾选。\n"
                    + "4. 最近任务锁定：多任务界面长按 Magpie 卡片 → 点锁头（或下拉卡片出现小锁）。\n"
                    + "5. 休眠/神隐模式：设置 → 电池 → 更多电池功能 → 休眠模式/场景配置，避免对网关限网。";
        } else if (b.contains("oppo") || b.contains("oneplus") || b.contains("realme")) {
            title = "ColorOS / OxygenOS 后台放行指引";
            msg = "1. 耗电管理：长按桌面图标 → 应用信息 → 耗电管理 → 打开「允许完全后台行为 / 允许自启动 / 允许关联启动」；或在 设置 → 电池 → 应用耗电管理 → Magpie 纯净版 中设为「允许后台运行」。\n"
                    + "2. 睡眠待机优化：设置 → 电池 → 更多设置（高级设置）→ 睡眠待机优化 → 关闭（或把本应用加入不受限制名单）。\n"
                    + "3. 应用速冻：设置 → 电池 → 应用速冻（部分版本在「高级设置」）→ 将 Magpie 纯净版移出速冻名单。\n"
                    + "4. 自启动：手机管家 → 权限隐私 → 自启动管理 → Magpie 纯净版。\n"
                    + "5. 最近任务加锁：多任务界面下拉卡片 → 锁定。";
        } else if (b.contains("honor")) {
            title = "荣耀 MagicOS 后台放行指引";
            msg = "1. 应用启动管理（关键）：设置 → 应用 → 应用启动管理 → Magpie 纯净版 → 关闭「自动管理」，手动打开「允许自启动」「允许关联启动」「允许后台活动」三项。\n"
                    + "2. 电池：设置 → 电池 → 更多电池设置 → 休眠时始终保持网络连接 → 开启；应用耗电排行 → Magpie 纯净版 → 不限制。\n"
                    + "3. 最近任务加锁：多任务界面下拉卡片出现小锁图标。\n"
                    + "（注：荣耀 MagicOS 与华为 HarmonyOS/EMUI 菜单不同，已单独列出。）";
        } else if (b.contains("huawei")) {
            title = "华为 HarmonyOS / EMUI 后台放行指引";
            msg = "1. 应用启动管理：手机管家 → 应用启动管理（或 设置 → 应用和服务 → 应用启动管理）→ Magpie 纯净版 → 关闭自动管理，勾选允许自启动、允许关联启动、允许后台活动。\n"
                    + "2. 电池：设置 → 电池 → 更多电池设置 → 休眠时始终保持网络连接 → 开启。\n"
                    + "3. 最近任务加锁：多任务界面下拉 Magpie 卡片加锁。";
        } else if (b.contains("samsung")) {
            title = "三星 One UI 后台放行指引";
            msg = "1. 电池不受限制：设置 → 应用程序 → Magpie 纯净版 → 电池 → 选「不受限制」。\n"
                    + "2. 永不休眠：设置 → 电池 → 后台使用限制（背景使用限制）→ 「永不休眠的应用」（永不自动休眠）→ 添加 Magpie 纯净版，确保不在「休眠应用」「深度休眠应用」名单里。\n"
                    + "3. 自适应电池：若开了自适应电池，可把本应用单独设为不受限制。";
        } else {
            title = "Android 后台设置指引";
            msg = "1. 电池优化：将 Magpie 纯净版设为「无限制 / 不优化」。\n"
                    + "2. 后台运行限制：应用信息页 → 电池 → 后台活动设为允许（Android 13+ 若提示「受限设置」，可在应用详情右上角菜单允许受限设置）。\n"
                    + "3. Android 12+ 限制后台启动前台服务：首次请在 Magpie 界面内启动网关；Android 13+ 请允许通知权限。";
        }

        try {
            AlertDialog.Builder builder = new AlertDialog.Builder(act)
                    .setTitle(title)
                    .setMessage(msg)
                    .setPositiveButton("尝试直达设置页", (d, w) -> tryDirectBrandPage(act))
                    .setNeutralButton("应用详情", (d, w) -> openAppDetails(act))
                    .setNegativeButton("关闭", null);
            AlertDialog dlg = builder.create();
            dlg.show();
        } catch (Throwable ignored) {
        }
    }

    private static void tryDirectBrandPage(Activity act) {
        String b = brandLower();
        String[][] tries;
        if (b.contains("vivo") || b.contains("iqoo")) {
            tries = new String[][]{
                    {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                    {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
            };
        } else if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            tries = new String[][]{
                    {"com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"},
                    {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            };
        } else if (b.contains("oppo") || b.contains("oneplus") || b.contains("realme")) {
            tries = new String[][]{
                    {"com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"},
                    {"com.oplus.battery", "com.oplus.battery.appinfo.BatteryAppInfoActivity"},
                    {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            };
        } else if (b.contains("samsung")) {
            tries = new String[][]{
                    {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
                    {"com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"},
            };
        } else {
            tries = new String[][]{
                    {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                    {"com.hihonor.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            };
        }
        for (String[] t : tries) {
            try {
                Intent i = new Intent();
                i.setClassName(t[0], t[1]);
                i.putExtra("packageName", act.getPackageName());
                i.putExtra("pkgName", act.getPackageName());
                if (act.getPackageManager().resolveActivity(i, 0) != null) {
                    act.startActivity(i);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        // vivo 高耗电部分版本有非标准导出组件，额外试一下 action
        if (b.contains("vivo") || b.contains("iqoo")) {
            try {
                Intent i = new Intent("com.vivo.intent.action.BG_HIGH_POWER_SAVE");
                i.setPackage("com.vivo.permissionmanager");
                act.startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        I18n.toast(act, "当前系统版本未开放直达页面，已回退到应用详情，请按弹窗中的手动路径进入",
                Toast.LENGTH_LONG).show();
        openAppDetails(act);
    }

    /** 锁定最近任务：各系统位置不同，弹说明。 */
    static void showRecentsTip(Activity act) {
        String b = brandLower();
        String specific;
        if (b.contains("vivo") || b.contains("iqoo")) {
            specific = "OriginOS/iQOO：打开多任务 → 找到 Magpie 纯净版卡片 → 向下拖动卡片出现小锁（或长按卡片右上角菜单）→ 锁定。";
        } else if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            specific = "HyperOS/MIUI：多任务界面长按 Magpie 纯净版卡片 → 点出现的锁头图标（或下拉卡片）。锁定后点「一键清理」也不会清掉。";
        } else if (b.contains("oppo") || b.contains("oneplus") || b.contains("realme")) {
            specific = "ColorOS：多任务界面下拉 Magpie 纯净版卡片 → 点「锁定」，或点卡片右上角 ⋮ → 锁定。";
        } else if (b.contains("samsung")) {
            specific = "三星 One UI：点底部「最近应用程序」→ 点应用图标 → 选「锁定此应用程序」。";
        } else {
            specific = "多任务界面找到 Magpie 纯净版卡片 → 下拉卡片或点右上角菜单 → 选「锁定」。";
        }
        try {
            new AlertDialog.Builder(act)
                    .setTitle(I18n.t("锁定最近任务（后台更抗清理）"))
                    .setMessage(I18n.t(specific + "\n\n注意：在最近任务里「上滑划掉卡片」通常不会停止前台服务，但部分 ROM 会连服务一起清理；加锁可避免误清理。系统设置里的「强行停止（Force stop）」则会停止一切，App 不会也不能绕过。"))
                    .setPositiveButton(I18n.t("知道了"), null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    static void openAppDetails(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + act.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            try {
                act.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable t2) {
                I18n.toast(act, "打不开系统设置页，请手动打开系统「设置 → 应用 → Magpie 纯净版」",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    /** 供 RunConditions.Check 安全启动任意候选 Intent：resolve 检查 + 逐级回退 + Toast 手动路径。 */
    static boolean tryStart(Intent intent, Activity act, String manualHint) {
        if (intent != null) {
            try {
                act.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException e) {
                // 继续尝试回退
            } catch (Throwable t) {
                // 权限/导出限制等，继续回退
            }
        }
        if (manualHint != null && !manualHint.isEmpty()) {
            I18n.toast(act, "未能直达该设置页。手动路径：" + manualHint, Toast.LENGTH_LONG).show();
        }
        openAppDetails(act);
        return false;
    }
}