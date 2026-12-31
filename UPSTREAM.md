# 来源和修改说明

该工程基于 [MKtalk/AICallAgent](https://github.com/MKtalk/AICallAgent)，上游 Git tree 为 `222a3c2504767159260a55f34a9ca1e426732212`。原始许可与版权声明见 [LICENSE](LICENSE) 和 [NOTICE](NOTICE)。

此处为独立维护的中文衍生版，包含对原工程源码、测试、资源和构建配置的修改。主要变化包括 DeepSeek 对话、中文日常对话、可选 MiniMax 语音、Shizuku 音频通道、加密配置与回复记录、来电筛选、后台值守和连接检测。

保留部分上游本地模型代码，当前构建排除 LiteRtModelDriver，不包含 LiteRT 运行库或模型权重。Shizuku API 许可见 [MIT 声明](app/src/main/assets/licenses/Shizuku-API-MIT.txt)。Shizuku 管理应用需单独安装。

本仓库从整理后的源码快照开始，未导入上游 Git 历史。示例和回归测试使用虚构数据。构建通过 Gradle 解析依赖，不依赖原开发机的私有目录。
