# AGYFuel
Google Antigravity 与 OpenAI Codex 配额小组件

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="AGYFuel 图标" width="160" /></p>

面向 Android 的隐私优先实时主屏幕小组件和配套仪表盘，用于查看 Google Antigravity 与 OpenAI Codex 的配额、速率窗口、模型可用性及 API 支出。

## 概览

AGYFuel 在 Windows 工作站本地收集 Antigravity 账户配额，并同步到 Android Glance 小组件和仪表盘。数据采集在本地进行；远程传输方式由操作者选择；数据源不可用时，应用会安全失败。

### 功能
- Small（2×2）、Medium（4×2）和 Large（4×4）小组件，显示进度环、条形图、重置倒计时和当前模型。
- 通过隐藏的 `agy usage --json` 命令读取 Antigravity 配额，并把 Gemini、Claude 的 5 小时和每周配额映射到 Schema v1。不可用数据不会显示为 `0%`。
- 仪表盘和小组件会突出显示可用余额不高于 20% 的配额。
- 可选记录 Antigravity CLI 状态栏使用事件；桌面 IDE 历史记录及缓存/思考用量目前无法从已验证来源获得。
- 显示 Codex 计划限额、下次重置时间，以及可选的 OpenAI 组织 API 月度支出。
- Windows 凭据使用 DPAPI，Android 凭据使用 Android Keystore；不允许远程明文 HTTP。
- 一次性六位数配对码，无需手动复制长令牌。
- 当前版本：Android `versionName = "1.0"`、`versionCode = 11`。

## 安全与隐私

采集器不会把数据发送到 AGYFuel 自有云服务。若配置远程隧道或代理，其服务提供商会终止 HTTPS，并可能按其条款处理流量或连接元数据。Windows 上的桥接令牌由 DPAPI 保护；Android 令牌使用 Android Keystore 支持的 AES-GCM 加密。远程端点必须使用 HTTPS。提供商凭据保留在工作站，不会发送到 Android。

## 快速开始

### 1. Windows 工作站
需要 Windows 10/11、Python 3.10+ 和已安装的 Google Antigravity。启动采集器：

```cmd
cd collector
run_collector.bat
```

也可以运行 `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`。

### 2. 安全 HTTPS 连接
采集器仅绑定到本机回环地址 `127.0.0.1:8765`。需要通过 HTTPS 反向代理或受限的私有网络服务为手机提供安全访问。不要启用公开访问功能，除非你了解并接受相应风险。应用会拒绝远程明文 HTTP。

### 3. 配对 Android
在 Windows 运行 `python collector/antigravity_collector.py --pair` 生成一次性六位数代码。在 AGYFuel 中打开 Settings，输入安全的桥接地址和配对码，然后点 Pair。配对令牌会加密保存在 Android Keystore 中。

### 4. 添加小组件
在 Android 主屏幕长按并选择 Widgets，找到 AGYFuel，选择 Small、Medium 或 Large，再放到主屏幕。

## 测试与构建

采集器测试：`python -m unittest discover -s collector -p "test_*.py"`  
Android 单元测试：`.\gradlew.bat testDebugUnitTest --rerun-tasks`  
构建调试 APK：`.\gradlew.bat assembleDebug`

完整安装、代理配置、配对和故障排除说明见[英文用户手册](docs/USER_MANUAL.md)。

## 许可证

本项目采用 [MIT 许可证](LICENSE)。AGYFuel 是独立开源项目，与 Google 或 OpenAI 无隶属或背书关系。
