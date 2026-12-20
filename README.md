# Rime NAS Sync · 万象词库同步

一台 Windows 电脑、一部 Android 手机、一台支持 Docker 的 NAS。电脑用小狼毫全拼，手机用同文九键，两个输入法都使用万象 Lite。回家连上 Wi-Fi 后，手机助手会尝试自动交换个人词库快照，无需打开 NAS 客户端。

## 下载安装

| 设备 | 下载 | 用途 |
| --- | --- | --- |
| NAS | [Docker 部署包](https://github.com/nigibasa/rime-nas-sync/releases/download/v1.0.1/rime-nas-docker-v1.0.1.zip) | 生成两份配对文件，保存双方快照和历史 |
| Windows 10 / 11 | [小狼毫方案与同步工具](https://github.com/nigibasa/rime-nas-sync/releases/download/v1.0.1/rime-nas-windows-v1.0.1.zip) | 安装万象全拼、横排九候选，设置登录及定时同步 |
| Android 10 及以上 | [① 同文·万象九键 APK](https://github.com/nigibasa/rime-nas-sync/releases/download/v1.0.1/rime-nas-keyboard-v1.0.1.apk) | 离线键盘，预装九键、全拼和独立合并失败提醒 |
| 同一部手机 | [② Rime 词库同步 APK](https://github.com/nigibasa/rime-nas-sync/releases/download/v1.0.1/rime-nas-helper-v1.0.1.apk) | 连接自己的 NAS，只需授权同文的同步子目录 |

[发布页及 SHA-256](https://github.com/nigibasa/rime-nas-sync/releases/tag/v1.0.1) · [源码与构建](BUILD.md) · [许可与来源](NOTICE.md)

v1.0.1 修复了 NAS 在拒绝无效凭据时可能提前断开连接的问题。两个 APK 与 v1.0.0 使用完全相同的签名和内容，已安装预览版的用户只需更新 NAS 服务。更新前请保留原来的 .env 和 data 目录。

## 首次配置

### 1. 在 NAS 上生成配对文件

给 NAS 固定一个家庭局域网 IPv4 地址。将 Docker 包完整解压到不对外共享的目录。复制 `.env.example` 为 `.env`，将 `NAS_HOST` 填成 NAS 的实际内网 IPv4。进入含有 `compose.yaml` 的目录运行以下命令，也可以在 NAS 的容器管理器中创建对应的 Compose 项目。

```sh
docker compose up -d --build
```

启动后将 `data/pairing/pc.rimepair` 传到自己的电脑，将 `phone.rimepair` 传到自己的手机。**两份文件都是登录凭据**，请使用可信的本地方式传递，不要上传到 GitHub、问题反馈或聊天中。导入成功后可以删除中转副本。详见 [NAS 配置、轮换与备份](nas/README.md)。

### 2. 电脑使用万象 Lite

解压 Windows 包，保留内部的方案 ZIP。双击 `Install.exe`。电脑需要[官方小狼毫 0.17.4](https://github.com/rime/weasel/releases/tag/0.17.4)，未安装时按向导打开官方下载页。已在使用万象 Lite 的用户可以保留自己的配置。需要切换方案时先备份，确认后安装到单独的用户目录，旧目录保留。

用全拼输入并选中几个词。打开 `RimeNasSync.exe`，导入电脑配对文件，核对地址，点「立即同步」，成功后开启自动同步。Windows 程序未做 Authenticode 签名，请核对发布页的校验值。[Windows 说明与回退](windows/README.md)

### 3. 手机上先装键盘，再装同步助手

1. 打开「同文·万象九键」，按向导启用并切换到该输入法，使用应用专属存储。首次部署需编译词库，请耐心等待。输入并选中几个词后，在同文的「配置」里手动同步一次，生成本机快照。保持后台定时同步开启。
2. 打开「Rime 词库同步」，导入手机配对文件并核实 NAS 地址。点「授权同文的 sync 文件夹」，在系统文件选择器中选择「同文·万象九键」下的 `rime/sync`。不要选整个存储根目录。如果已有多个设备快照，按本机安装标识选择。
3. 点「立即同步」确认传输正常，再开启自动同步。允许两个应用发送失败通知。若系统限制后台活动，请分别允许两个应用在后台运行。之后无需手动启动应用。[手机设置与排错](android/README.md)

## 什么时候能在另一台设备上看到新词？

- 手机在 Wi-Fi 连接时尝试传输，另有 15 分钟周期任务。手动同步或锁屏重连时，配套助手还会请求同文合并。输入法自身默认每 30 分钟尝试合并。
- Windows 在登录后和每 30 分钟调用小狼毫的同步功能。双方分别导出、交换、合并，可能要等多轮。系统冻结应用、低电量、休眠或断网时会延后。
- 首次验证可让电脑先选词并立即同步，再在手机助手里立即同步，等同文合并后查看候选。反向验证时，先在手机同文里选词并执行同步，再让手机助手和电脑分别立即同步。词条学习频率和候选排序由各自的 Rime 引擎决定。

## 数据边界

键盘没有 INTERNET 权限。助手只交换 `wanxiang_lite.userdb.txt`，使用独立配对凭据与固定证书的 HTTPS 连接。手机需连接与 NAS 同一 IPv4 子网的 Wi-Fi，电脑也可使用同子网有线网络。无公网中继，不需要 NAS 厂商客户端。请勿将端口映射到公网。

**词库快照可能包含私人词条、编码、学习统计和 Rime 安装标识。** NAS 上的快照与历史文件采用明文存储，请限制访问权限并自行管理备份。两端自己生成独立的安装标识，不要复制对方的 `installation.yaml`、正在运行的数据库或配对文件。每套服务仅供同一用户的一台电脑和一部手机使用。

本项目不自动迁移旧词库，不同步剪贴板、皮肤、设置和自定义短语文件。请勿让多个工具同时管理相同的同步目录。输入法可以接触输入内容，请仅安装可信来源的应用。
