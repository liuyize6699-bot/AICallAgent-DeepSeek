# AI Call Agent · DeepSeek 中文版

为三星手机设计的陌生来电代接应用。手机通过三星文本通话获取来电转写，使用本地短答或 DeepSeek 生成回复，再由三星系统声音或 MiniMax 本人音色播出。运行时无需电脑常开，云端对话与合成需要网络。

当前版本 **0.12.2**。适配重点为 Galaxy S23 Ultra、Android 16、One UI 8.5。其他机型、语言和电话应用版本需实机验证。此工程是 [MKtalk/AICallAgent](https://github.com/MKtalk/AICallAgent) 的独立衍生版。

## 下载安装

**[下载 Android 安装包 · v0.12.2](https://github.com/liuyize6699-bot/AICallAgent-DeepSeek/releases/download/v0.12.2/AI-Call-Agent-DeepSeek-0.12.2.apk)**　·　[版本说明和校验文件](https://github.com/liuyize6699-bot/AICallAgent-DeepSeek/releases/tag/v0.12.2)　·　[第一次使用指南](docs/使用与排障.md)

需要 Android 12 或更高版本、支持中文文本通话的三星手机和自己的 DeepSeek API Key。手机可直接安装 APK。仅在自行编译时需要开发电脑。

> 已装同包名调试版的用户请保留原应用。正式签名不同，无法直接覆盖。卸载会清除本机配置和回复记录。

1. 手动试通三星文本通话，确认对方能听到你输入的回复。
2. 在手机上下载并安装上方 APK，打开 AI Call Agent。
3. 在手机填写自己的 DeepSeek API Key，先使用三星系统声音。**这条路线不需要 MiniMax 或 Shizuku。**
4. 点「一键开启」，完成电话、联系人、通知、来电筛选和无障碍设置。看到「已待命」后，用未保存的知情测试号码拨入。
5. 如需本人音色，按指南第 6 节设置 MiniMax 和 Shizuku。更改设置后回到首页重新开启。

## 日常使用

- **一键开启 / 关闭** 控制陌生号码代接与后台值守。联系人和无法核对的号码保留人工接听。
- **检测连接** 可检查本机或验证云服务。通知栏显示待命、接通、转写、回复和暂停状态。
- **最近 10 次代接结果** 用于定位中断阶段。本人音色的回复文字另存于手机，最多保留 500 条。
- **日常对话** 支持本地问候、快递和汽车售后等常见场景。可在个人资料中设置说话风格，请仅填写允许发送给云服务的内容。

详细步骤见 [使用与排障](docs/使用与排障.md)。先用知情测试者验证陌生号码、联系人、锁屏及连续多轮对话，再决定是否日常开启。

## 构建和测试

需要 JDK 17、Android SDK Platform 36 和对应 Build Tools。设置 `JAVA_HOME` 与 `ANDROID_HOME`，或在本机的 `local.properties` 设置 SDK 路径。首次构建需访问 Gradle、Google Maven 与 Maven Central。

建议将项目放在纯英文路径。在仓库根目录使用 Windows PowerShell 执行

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
```

macOS 或 Linux 使用 `./gradlew assembleDebug testDebugUnitTest lintDebug`。调试包输出到 `app/build/outputs/apk/debug/app-debug.apk`。若 Windows 的 Gradle 测试进程在中文路径下报告测试类 ClassNotFoundException，设置上述两个环境变量后使用 Python 3 运行备用测试入口。

```powershell
.\gradlew.bat assembleDebug prepareJvmTests lintDebug
python scripts/verify-unit-tests.py
```

不同电脑的调试签名可能不同。覆盖安装要求签名一致。卸载会删除手机上的加密配置和历史记录，请勿为了换签名直接卸载仍在使用的版本。

## 项目结构

| 路径 | 内容 |
| --- | --- |
| [应用源码](app/src/main/java/com/aicallagent/app) | 首页、权限、来电筛选、无障碍与前台服务 |
| [cloud](app/src/main/java/com/aicallagent/app/cloud) | DeepSeek、日常对话与身份保护 |
| [model](app/src/main/java/com/aicallagent/app/model) | 通话状态机、短答与对话流程 |
| [voice](app/src/main/java/com/aicallagent/app/voice) | 本人音色合成和播放 |
| [control](app/src/main/java/com/aicallagent/app/control) | 开关、恢复策略与代接结果 |
| [单元测试](app/src/test) · [设备测试](app/src/androidTest) | 离线回归和设备检查 |

## 数据与权限

密钥、个人资料、音色配置及回复记录请留在设备上。云端对话可能向 DeepSeek 发送转写、上下文及配置的参考资料，语音合成会向 MiniMax 发送待播报文字与音色参数。只填写允许发送的内容，按服务商计费规则使用。仅使用获授权的音色，并确认来电处理和告知要求。

源码与发布包不含个人密钥、音色样本、私人配置、通话记录或签名私钥。测试中的人名和对话均为示例。无障碍、来电筛选和 Shizuku 涉及敏感权限，请先审查代码。

来源、修改与第三方许可见 [UPSTREAM.md](UPSTREAM.md)、[LICENSE](LICENSE) 和 [NOTICE](NOTICE)。
