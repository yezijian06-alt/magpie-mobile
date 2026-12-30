package com.magpie.android;

import android.app.AlertDialog;

/**
 * 纯净版说明：原版「App 安装包（APK）自更新」会下载原作者仓库的 APK 替换当前客户端，
 * 在并存包名下既会装回带推广的版本、又有安装包替换风险，因此下载与安装代码已全部移除。
 *
 * <p>此类仅保留弹窗上色回调接口（供 BusyDialog / PluginTools 等通用面板复用）。
 * magpie 内核（ELF）更新仍由 {@link Updater} 与 {@link UpdateActivity} 负责并校验官方 SHA-256。
 */
final class ShellUpdateFlow {
    interface Style {
        void apply(AlertDialog dialog);
    }

    static Style m3(android.content.Context ctx, Ui ui) {
        return dlg -> {
            try {
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setBackgroundDrawable(ui.dialogBg());
                }
            } catch (Throwable ignored) {
            }
        };
    }

    private ShellUpdateFlow() {
    }
}
