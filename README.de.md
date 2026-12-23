# AGYFuel
Quota-Widget für Google Antigravity und OpenAI Codex

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="AGYFuel-Symbol" width="160" /></p>

Ein datenschutzorientiertes Android-Startbildschirm-Widget mit Dashboard zur Echtzeitüberwachung von Kontingenten, Zeitfenstern, Modellverfügbarkeit und API-Ausgaben für Google Antigravity und OpenAI Codex.

## Überblick

AGYFuel erfasst den Kontingentstatus eines Antigravity-Kontos lokal auf einem Windows-Arbeitsplatz und synchronisiert ihn mit Android-Glance-Widgets und dem Dashboard. Die Erfassung erfolgt lokal; die Transportart wählt der Betreiber. Ist eine Quelle nicht verfügbar, arbeitet die App nach dem Fail-Closed-Prinzip.

### Funktionen
- Responsive Widgets in Small (2×2), Medium (4×2) und Large (4×4) mit Fortschrittsringen, Balken, Zurücksetzungs-Countdowns und aktivem Modell.
- Antigravity-Kontingente über den versteckten Befehl `agy usage --json`; Gemini- und Claude-Kontingente für fünf Stunden und pro Woche werden Schema v1 zugeordnet. Nicht verfügbare Daten werden nie als `0%` angezeigt.
- Dashboard und Widgets heben verfügbare Kontingente mit höchstens 20 % Rest hervor.
- Optionales Protokollieren von Nutzungsereignissen über die Antigravity-CLI-Statuszeile. Desktop-IDE-Verlauf sowie Cache-/Denkaufteilung sind aus bestätigten Quellen nicht verfügbar.
- Codex-Planlimits, Zeitpunkt der nächsten Zurücksetzung und optional monatliche OpenAI-Organisations-API-Ausgaben.
- Windows-Zugangsdaten werden mit DPAPI geschützt, Android-Zugangsdaten mit Android Keystore; unverschlüsseltes HTTP über entfernte Verbindungen ist gesperrt.
- Einmaliger sechsstelliger Kopplungscode ohne manuelles Kopieren langer Tokens.
- Aktuelle Version: Android `versionName = "1.0"`, `versionCode = 11`.

## Sicherheit und Datenschutz

Der Collector sendet keine Daten an einen von AGYFuel betriebenen Cloud-Dienst. Bei einem gewählten Tunnel oder Proxy beendet dessen Anbieter HTTPS und kann Datenverkehr oder Verbindungsmetadaten gemäß den eigenen Bedingungen verarbeiten. Windows-Bridge-Tokens schützt DPAPI; Android-Tokens werden mit AES-GCM über den Android Keystore verschlüsselt. Remote-Endpunkte müssen HTTPS verwenden. Anbieter-Zugangsdaten bleiben auf dem Arbeitsplatzrechner.

## Schnellstart

### 1. Windows-Arbeitsplatz
Voraussetzungen: Windows 10/11, Python 3.10+ und eine aktive Google-Antigravity-Installation. Collector starten:

```cmd
cd collector
run_collector.bat
```

Alternativ: `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`.

### 2. Sichere HTTPS-Verbindung
Der Collector bindet ausschließlich an die lokale Loopback-Adresse `127.0.0.1:8765`. Für den sicheren Zugriff vom Smartphone ist ein HTTPS-Reverse-Proxy oder ein beschränkter privater Netzwerkdienst erforderlich. Aktiviere keinen öffentlichen Zugang, bevor du die Risiken verstanden hast. Die App lehnt entferntes unverschlüsseltes HTTP ab.

### 3. Android-App koppeln
Unter Windows `python collector/antigravity_collector.py --pair` ausführen und den einmaligen sechsstelligen Code erzeugen. In AGYFuel unter Settings die sichere Bridge-URL und den Code eingeben und Pair wählen. Das Pairing-Token wird verschlüsselt im Android Keystore gespeichert.

### 4. Widget hinzufügen
Android-Startbildschirm lange drücken, Widgets öffnen, AGYFuel auswählen und Small, Medium oder Large platzieren.

## Tests und Build

Collector-Tests: `python -m unittest discover -s collector -p "test_*.py"`  
Android-Unit-Tests: `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
Debug-APK bauen: `.\gradlew.bat assembleDebug`

Die vollständigen Installations-, Proxy-, Kopplungs- und Fehlerbehebungsanleitungen stehen im [englischen Benutzerhandbuch](docs/USER_MANUAL.md).

## Lizenz

Dieses Projekt steht unter der [MIT-Lizenz](LICENSE). AGYFuel ist ein unabhängiges Open-Source-Projekt und wird weder von Google noch von OpenAI unterstützt oder vertreten.
