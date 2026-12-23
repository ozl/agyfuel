# AGYFuel
Google Antigravity と OpenAI Codex のクォータウィジェット

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="AGYFuel アイコン" width="160" /></p>

Google Antigravity と OpenAI Codex のクォータ、利用枠、モデルの利用可否、API 支出を確認する、プライバシー重視の Android ホーム画面ウィジェットとダッシュボードです。

## 概要

AGYFuel は Windows ワークステーション上で Antigravity アカウントのクォータをローカルに収集し、Android の Glance ウィジェットとダッシュボードに同期します。収集はローカルで行い、転送方法は利用者が選択します。データソースが利用できない場合、アプリは安全側に停止します。

### 主な機能
- Small（2×2）、Medium（4×2）、Large（4×4）のウィジェット。進捗リング、バー、リセットまでの時間、現在のモデルを表示します。
- 非表示の `agy usage --json` コマンドで Antigravity のクォータを取得し、Gemini と Claude の5時間／週間枠を Schema v1 に対応付けます。利用できない値を `0%` として表示しません。
- 利用可能な残量が20%以下の枠をダッシュボードとウィジェットで強調します。
- オプトインで Antigravity CLI のステータスライン使用イベントを記録します。デスクトップ IDE の履歴やキャッシュ／思考量は、確認済みのデータソースがないため表示しません。
- Codex のプラン上限、次回リセット時刻、任意の OpenAI 組織 API 月間支出を表示します。
- Windows の認証情報は DPAPI、Android の認証情報は Android Keystore で保護します。リモートの平文 HTTP は許可しません。
- 長いトークンを手作業でコピーせずに済む、使い捨て6桁ペアリングコード。
- 現行版: Android `versionName = "1.0"`、`versionCode = 11`。

## セキュリティとプライバシー

コレクターは AGYFuel が運営するクラウドサービスへデータを送信しません。リモートトンネルやプロキシを選択した場合、その事業者が HTTPS を終端し、規約に基づいて通信や接続メタデータを処理することがあります。Windows のブリッジトークンは DPAPI で保護され、Android のトークンは Android Keystore を利用した AES-GCM で暗号化されます。リモート接続には HTTPS が必要です。プロバイダーの認証情報はワークステーション内に保持され、Android へ送信されません。

## クイックスタート

### 1. Windows ワークステーション
Windows 10/11、Python 3.10 以降、Google Antigravity のインストールが必要です。コレクターを起動します。

```cmd
cd collector
run_collector.bat
```

または `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765` を実行します。

### 2. 安全な HTTPS 接続
コレクターはローカルループバックの `127.0.0.1:8765` のみにバインドします。スマートフォンから安全にアクセスするには、HTTPS リバースプロキシまたはアクセスを制限したプライベートネットワークサービスを設定してください。リスクを理解していない状態で公開アクセスを有効にしないでください。アプリはリモートの平文 HTTP を拒否します。

### 3. Android アプリをペアリング
Windows で `python collector/antigravity_collector.py --pair` を実行し、使い捨ての6桁コードを生成します。AGYFuel の Settings で安全なブリッジ URL とコードを入力して Pair をタップします。ペアリングトークンは Android Keystore に暗号化して保存されます。

### 4. ウィジェットを追加
Android のホーム画面を長押しして Widgets を選び、AGYFuel の Small、Medium、Large のいずれかを配置します。

## テストとビルド

コレクターのテスト: `python -m unittest discover -s collector -p "test_*.py"`  
Android 単体テスト: `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
デバッグ APK のビルド: `.\gradlew.bat assembleDebug`

詳しいインストール、プロキシ設定、ペアリング、トラブルシューティングは[英語のユーザーマニュアル](docs/USER_MANUAL.md)を参照してください。

## ライセンス

本プロジェクトは [MIT License](LICENSE) で公開されています。AGYFuel は独立したオープンソースプロジェクトであり、Google または OpenAI との提携・推奨関係はありません。
