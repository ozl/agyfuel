# AGYFuel
Google Antigravity 與 OpenAI Codex 配額小工具

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="AGYFuel 圖示" width="160" /></p>

以隱私為優先的即時 Android 主畫面小工具與儀表板，用來監控 Google Antigravity 和 OpenAI Codex 的配額、使用時段、模型可用狀態及 API 支出。

## 概覽

AGYFuel 會在 Windows 工作站本機收集 Antigravity 帳戶配額，並同步到 Android Glance 小工具與儀表板。資料在本機收集；遠端傳輸方式由操作者選擇；來源無法使用時，應用程式會採取安全失敗處理。

### 功能
- Small（2×2）、Medium（4×2）及 Large（4×4）小工具，提供進度環、長條圖、重置倒數與目前模型狀態。
- 透過隱藏的 `agy usage --json` 命令取得 Antigravity 配額，並將 Gemini、Claude 的 5 小時／每週配額對應到 Schema v1。無法取得的資料不會顯示為 `0%`。
- 儀表板和小工具會標示可用餘額不高於 20% 的配額。
- 可選擇記錄 Antigravity CLI 狀態列使用事件；桌面 IDE 歷史以及快取／思考用量目前沒有已驗證的來源。
- 顯示 Codex 方案限制、下次重置時間，以及可選的 OpenAI 組織 API 每月支出。
- Windows 憑證使用 DPAPI 保護；Android 憑證使用 Android Keystore；不允許遠端明文 HTTP。
- 一次性六位數配對碼，無須手動複製長令牌。
- 目前版本：Android `versionName = "1.0"`、`versionCode = 11`。

## 安全與隱私

收集器不會將資料傳送到 AGYFuel 自有的雲端服務。若設定遠端通道或代理，服務供應商會終止 HTTPS，並可能依其條款處理流量或連線中繼資料。Windows 橋接令牌由 DPAPI 保護；Android 令牌使用 Android Keystore 支援的 AES-GCM 加密。遠端端點必須使用 HTTPS。供應商憑證留在工作站，不會傳送到 Android。

## 快速開始

### 1. Windows 工作站
需要 Windows 10/11、Python 3.10+，以及已安裝的 Google Antigravity。啟動收集器：

```cmd
cd collector
run_collector.bat
```

也可以執行 `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`。

### 2. 安全 HTTPS 連線
收集器只繫結到本機迴圈位址 `127.0.0.1:8765`。需透過 HTTPS 反向代理或受限的私人網路服務，讓手機安全連線。除非了解並接受風險，否則不要啟用公開存取功能。應用程式會拒絕遠端明文 HTTP。

### 3. 配對 Android
在 Windows 執行 `python collector/antigravity_collector.py --pair` 產生一次性六位數代碼。在 AGYFuel 開啟 Settings，輸入安全的橋接網址與配對碼，再點選 Pair。配對令牌會加密儲存在 Android Keystore。

### 4. 新增小工具
在 Android 主畫面長按並選擇 Widgets，找到 AGYFuel，選擇 Small、Medium 或 Large，再放到主畫面。

## 測試與建置

收集器測試：`python -m unittest discover -s collector -p "test_*.py"`  
Android 單元測試：`.\gradlew.bat testDebugUnitTest --rerun-tasks`  
建置除錯 APK：`.\gradlew.bat assembleDebug`

完整安裝、代理設定、配對與疑難排解說明請參閱[英文使用手冊](docs/USER_MANUAL.md)。

## 授權

本專案採用 [MIT 授權條款](LICENSE)。AGYFuel 是獨立開源專案，與 Google 或 OpenAI 無隸屬或背書關係。
