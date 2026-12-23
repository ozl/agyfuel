# AGYFuel
Google Antigravity 및 OpenAI Codex 할당량 위젯

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="AGYFuel 아이콘" width="160" /></p>

Google Antigravity와 OpenAI Codex의 할당량, 사용 시간대, 모델 가용성 및 API 지출을 확인하는 개인정보 보호 중심의 실시간 Android 홈 화면 위젯과 대시보드입니다.

## 개요

AGYFuel은 Windows 워크스테이션에서 Antigravity 계정 할당량을 로컬로 수집해 Android Glance 위젯과 대시보드에 동기화합니다. 수집은 로컬에서 이뤄지고 전송 방식은 운영자가 선택합니다. 데이터 소스를 사용할 수 없으면 앱은 안전하게 실패합니다.

### 기능
- Small(2×2), Medium(4×2), Large(4×4) 위젯에서 진행 링, 막대, 재설정 카운트다운과 현재 모델을 확인할 수 있습니다.
- 숨겨진 `agy usage --json` 명령으로 Antigravity 할당량을 읽고 Gemini 및 Claude의 5시간/주간 구간을 Schema v1에 매핑합니다. 사용할 수 없는 데이터는 `0%`로 표시하지 않습니다.
- 사용 가능한 잔여량이 20% 이하인 구간을 대시보드와 위젯에서 강조합니다.
- 선택적으로 Antigravity CLI 상태 표시줄 사용 이벤트를 기록합니다. 데스크톱 IDE 기록과 캐시/추론 사용량은 검증된 출처가 없어 제공하지 않습니다.
- Codex 요금제 한도, 다음 재설정 시각, 선택적 OpenAI 조직 API 월간 지출을 표시합니다.
- Windows 자격 증명은 DPAPI, Android 자격 증명은 Android Keystore로 보호하며 원격 일반 HTTP 연결을 허용하지 않습니다.
- 긴 토큰을 수동으로 복사할 필요가 없는 일회용 6자리 페어링 코드.
- 현재 버전: Android `versionName = "1.0"`, `versionCode = 11`.

## 보안 및 개인정보 보호

수집기는 AGYFuel이 운영하는 클라우드 서비스로 데이터를 보내지 않습니다. 원격 터널이나 프록시를 선택하면 해당 제공자가 HTTPS를 종료하고 자체 약관에 따라 트래픽이나 연결 메타데이터를 처리할 수 있습니다. Windows 브리지 토큰은 DPAPI로 보호하고 Android 토큰은 Android Keystore 기반 AES-GCM으로 암호화합니다. 원격 엔드포인트는 HTTPS를 사용해야 합니다. 공급자 자격 증명은 워크스테이션에 남으며 Android로 전송되지 않습니다.

## 빠른 시작

### 1. Windows 워크스테이션
Windows 10/11, Python 3.10 이상, Google Antigravity 설치가 필요합니다. 수집기를 시작합니다.

```cmd
cd collector
run_collector.bat
```

또는 `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`를 실행합니다.

### 2. 보안 HTTPS 연결
수집기는 로컬 루프백 주소 `127.0.0.1:8765`에만 바인딩됩니다. 휴대전화에서 안전하게 접속하려면 HTTPS 리버스 프록시 또는 접근을 제한한 사설 네트워크 서비스를 구성하세요. 위험을 이해하고 동의하지 않은 상태에서 공개 접근을 켜지 마세요. 앱은 원격 일반 HTTP를 거부합니다.

### 3. Android 앱 페어링
Windows에서 `python collector/antigravity_collector.py --pair`를 실행해 일회용 6자리 코드를 만듭니다. AGYFuel의 Settings에서 보안 브리지 URL과 코드를 입력하고 Pair를 누릅니다. 페어링 토큰은 Android Keystore에 암호화되어 저장됩니다.

### 4. 위젯 추가
Android 홈 화면을 길게 누르고 Widgets를 선택한 뒤 AGYFuel의 Small, Medium 또는 Large 위젯을 추가합니다.

## 테스트 및 빌드

수집기 테스트: `python -m unittest discover -s collector -p "test_*.py"`  
Android 단위 테스트: `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
디버그 APK 빌드: `.\gradlew.bat assembleDebug`

자세한 설치, 프록시 구성, 페어링 및 문제 해결 방법은 [영문 사용자 설명서](docs/USER_MANUAL.md)를 확인하세요.

## 라이선스

이 프로젝트는 [MIT 라이선스](LICENSE)를 따릅니다. AGYFuel은 독립적인 오픈 소스 프로젝트이며 Google 또는 OpenAI와 제휴하거나 보증 관계가 없습니다.
