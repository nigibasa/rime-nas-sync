# 来源与许可

Rime NAS Sync 是非官方社区项目，与同文、Rime、小狼毫、万象及 NAS 厂商没有隶属关系。本版本于 2026-12-20 整理了通用配对、传输、部署和失败提醒。项目自有代码按 [GPL-3.0-or-later](LICENSE) 提供。各上游组件、词库和资源保留各自的版权与许可。

- 手机键盘基于 [Trime v3.3.13](https://github.com/osfans/trime/tree/b5cad1a49095a3652e9188982de400ca3a653f37) 和 [Trime Merge Alerts v1.0.1](https://github.com/nigibasa/trime-merge-alerts/tree/v1.0.1)。本版增加首次预置万象方案、默认本地存储、独立应用 ID、同签名合并请求及专属显示名称。原生库、原有数据和 Android 依赖沿用基础版本。[各原生库、数据和插件对应源码与许可](https://github.com/nigibasa/trime-merge-alerts/blob/v1.0.1/android/notices/README.md)也可从键盘 APK 的 assets/notices 中查看。
- [万象拼音与词库](schema/SOURCES.md)按 CC BY 4.0 使用，包含双端配置及主题改动，另见 [librime-lua BSD 许可](schema/librime-lua-LICENSE.txt)、[OpenCC 许可](schema/OpenCC-Apache-2.0.txt)。未附可选大模型。
- 电脑端使用[官方小狼毫](https://github.com/rime/weasel/releases/tag/0.17.4)和独立的方案安装器、同步工具。发行包不含小狼毫二进制文件。
- [源码、构建说明及对应版本](https://github.com/nigibasa/rime-nas-sync/tree/v1.0.1)和[公开下载](https://github.com/nigibasa/rime-nas-sync/releases/tag/v1.0.1)供复核。
