# v1.0.1 构建与验证

项目根目录提供构建入口。安装包下载见 [Releases](https://github.com/nigibasa/rime-nas-sync/releases/tag/v1.0.1)。本项目的应用、工具和服务由不同进程组成，分别打包。

## 准备方案

使用 Python 3.10+。构建时用 SHA-256 校验万象 Lite v18.4.1 原始发行包。程序不读取当前用户的词库。如果已有官方缓存，支持在命令后加 `--base <本地官方方案包>`。

```sh
python schema/build.py --out dist
```

## Android

使用 JDK 21、Git、Android SDK Platform 35 和 37、Build Tools 37.0.0、Gradle 9.8.2，设置好 `ANDROID_HOME` 和 `JAVA_HOME`。在项目根目录运行以下命令。

```sh
python android/build.py --out dist/helper-unsigned.apk
python keyboard/prepare.py --preset dist/rime-nas-schema-android.zip --out trime-nas
cd trime-nas
gradle :app:assembleRelease
```

键盘工程基于 [Trime Merge Alerts v1.0.1 的对应源码](https://github.com/nigibasa/trime-merge-alerts/releases/download/v1.0.1/trime-merge-alerts-v1.0.1-source.zip)。脚本会校验下载文件并应用本仓库的增量修改。发布页的 `rime-nas-source-v1.0.1.zip` 还包含构建使用的基础源码 ZIP 及两份方案 ZIP，解压到项目根目录后可以跳过方案生成。若使用自行制作的方案，请检查其内容后自行更新 prepare.py 中的预置摘要。请保留 [原生引擎与数据的来源说明](https://github.com/nigibasa/trime-merge-alerts/blob/v1.0.1/android/notices/README.md)。如需修改原生代码，可参照[对应源码获取和编译步骤](https://github.com/nigibasa/trime-merge-alerts/blob/v1.0.1/android/BUILD.md)。

对 `dist/helper-unsigned.apk` 和 `trime-nas/app/build/outputs/apk/release/app-release-unsigned.apk` 使用 Android SDK apksigner 与自己的同一把密钥签名。配套键盘只允许同签名的助手请求额外合并。重签名版本不能覆盖原签名安装。请勿提交签名密钥。

## Windows

Windows 10/11 及 .NET Framework 4.8，使用 PowerShell。安装向导在编译时记录方案 ZIP 的摘要。

```powershell
./windows/build.ps1 -OutDir ./dist
./windows/install/build.ps1 -SchemaZip ./dist/rime-nas-schema-windows.zip -OutDir ./dist
```

将两个生成的 EXE 和未解压的 Windows 方案 ZIP 放在同一个目录。小狼毫通过官方发行页单独安装。

## NAS 与测试

部署说明见 [NAS](nas/README.md)。本地测试使用 Python、OpenSSL、临时目录及合成词条。

```sh
python -B nas/test_sync.py
```

仓库的手动验证任务使用公开发行包及一次性测试环境，不使用用户的服务器地址、词条、令牌或签名密钥。
