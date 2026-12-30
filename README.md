# Magpie Mobile

在 Android 手机上运行 Magpie 网关。把多个模型供应商接到同一个本地地址，供手机上的聊天应用、Agent 和终端工具调用。模型请求由你配置的供应商处理。

[下载 Android 安装包](https://github.com/yezijian06-alt/magpie-mobile/releases/latest) · [接入指南](docs/AGENT-GUIDE.md) · [兼容性矩阵](COMPATIBILITY.md) · [反馈问题](https://github.com/yezijian06-alt/magpie-mobile/issues)

## 开始使用

1. 在支持 ARM64 的 Android 7.0 及以上设备上安装发行页的 APK，打开应用并启动网关。
2. 在首页点「添加供应商」，填写供应商地址和密钥，选择模型后运行「连通测试」。
3. 打开「接入」，选择目标应用，按提示导入配置文件或手动填写。使用 OpenAI 兼容接口时，常用的 Base URL 是 `http://127.0.0.1:3425/v1`。
4. 在目标应用中发送一条消息，回到「统计」查看请求记录和用量。

同机原生应用默认可使用占位密钥 `magpie`。携带 Origin 的网页客户端需要配置允许的来源和网关专用密钥。与原版同时运行时，可将本应用的 API 端口改为 3525 以避免冲突。

## 界面与功能

<img src="docs/home.png" width="32%" alt="网关首页与今日用量"> <img src="docs/connect.png" width="32%" alt="接入应用列表">

- OriginOS 风格的首页、模型、接入、统计和我的，支持深色模式。
- 统一管理供应商、测试模型连通性，查看路由与请求用量，导出或恢复配置。
- 为 27 个应用和终端工具提供接入方案，另有通用配置卡。9 项提供文件配置，18 项提供手动指引。

模拟器使用合成上游完成了 16 项流式对话验证，其中 11 项通过工具执行和结果回传。各客户端的版本、限制和验证情况见[兼容性矩阵](COMPATIBILITY.md)。

## 从源码构建

准备 Python 3、JDK 17、Android SDK Platform 34 和 Build Tools 34.0.0，设置 `JAVA_HOME` 与 `ANDROID_SDK`。
从[上游 v1.8.491 完整版 APK](https://github.com/yqing004-boop/magpie-android/releases/tag/v1.8.491) 提取 `assets/bin/magpie.bin`，放入 `app/src/main/assets/bin/magpie.bin`。构建脚本按 [pinned-hashes.txt](scripts/pinned-hashes.txt) 校验内核。

~~~sh
python scripts/run-tests.py
python scripts/build-apk.py
~~~

输出文件为 `dist/Magpie-Mobile-v1.0.0.apk`。首次构建会生成本地签名密钥。后续覆盖安装需要使用相同签名。

## 来源与许可

本项目是基于[图图没耳朵的 Magpie Android](https://github.com/yqing004-boop/magpie-android) v1.8.491 的独立修改版，沿用 [yetone/magpie](https://github.com/yetone/magpie) 内核和 Web 界面。感谢原作者及社区贡献者。

[MIT 许可证](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md)
