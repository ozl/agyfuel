# AGYFuel
Widget per le quote di Google Antigravity e OpenAI Codex

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="Icona AGYFuel" width="160" /></p>

Un widget Android per la schermata Home e una dashboard in tempo reale, attenti alla privacy, per monitorare quote, finestre di utilizzo, disponibilità dei modelli e spesa API di Google Antigravity e OpenAI Codex.

## Panoramica

AGYFuel raccoglie localmente su una workstation Windows lo stato delle quote di un account Antigravity e lo sincronizza con i widget Android Glance e la dashboard. La raccolta è locale, l’operatore sceglie il trasporto e l’app adotta un comportamento fail-closed quando una fonte non è disponibile.

### Funzionalità
- Widget Small (2×2), Medium (4×2) e Large (4×4), con anelli di avanzamento, barre, conto alla rovescia per il ripristino e modello attivo.
- Lettura delle quote Antigravity tramite il comando nascosto `agy usage --json` e associazione delle finestre di cinque ore e settimanali di Gemini e Claude allo Schema v1. I dati non disponibili non vengono mai mostrati come `0%`.
- La dashboard e i widget evidenziano le finestre disponibili con saldo pari o inferiore al 20%.
- Registrazione facoltativa degli eventi d’uso della barra di stato di Antigravity CLI. La cronologia dell’IDE desktop e i dettagli di cache/ragionamento non sono disponibili da fonti verificate.
- Limiti del piano Codex, prossima ora di ripristino e spesa mensile facoltativa dell’API dell’organizzazione OpenAI.
- Credenziali Windows protette con DPAPI e credenziali Android con Android Keystore. HTTP remoto non cifrato non è consentito.
- Codice di associazione monouso a sei cifre, senza copiare manualmente token lunghi.
- Versione corrente: Android `versionName = "1.0"`, `versionCode = 11`.

## Sicurezza e privacy

Il collector non invia dati a un servizio cloud gestito da AGYFuel. Se scegli un tunnel o proxy remoto, il fornitore termina HTTPS e può trattare traffico o metadati di connessione secondo i propri termini. I token del bridge su Windows sono protetti da DPAPI; i token Android sono cifrati con AES-GCM tramite Android Keystore. Gli endpoint remoti devono usare HTTPS. Le credenziali dei provider restano sulla workstation.

## Guida rapida

### 1. Workstation Windows
Requisiti: Windows 10/11, Python 3.10+ e Google Antigravity installato. Avvia il collector:

```cmd
cd collector
run_collector.bat
```

In alternativa, esegui `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`.

### 2. Connessione HTTPS sicura
Il collector si associa solo all’indirizzo loopback locale `127.0.0.1:8765`. Per accedervi dal telefono, configura un proxy inverso HTTPS o un servizio di rete privata con accesso limitato. Non abilitare l’accesso pubblico senza aver compreso e accettato i rischi. L’app rifiuta HTTP remoto non cifrato.

### 3. Associare l’app Android
Su Windows, esegui `python collector/antigravity_collector.py --pair` per generare un codice monouso di sei cifre. In AGYFuel apri Settings, inserisci l’URL HTTPS sicuro del bridge e il codice, quindi tocca Pair. Il token viene cifrato e salvato in Android Keystore.

### 4. Aggiungere il widget
Tieni premuta la schermata Home di Android, apri Widgets, scegli AGYFuel e aggiungi la dimensione Small, Medium o Large.

## Test e compilazione

Test del collector: `python -m unittest discover -s collector -p "test_*.py"`  
Test unitari Android: `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
Compilazione dell’APK debug: `.\gradlew.bat assembleDebug`

Per installazione completa, proxy, associazione e risoluzione dei problemi, consulta il [manuale utente in inglese](docs/USER_MANUAL.md).

## Licenza

Questo progetto è distribuito con [licenza MIT](LICENSE). AGYFuel è un progetto open source indipendente, non affiliato né approvato da Google o OpenAI.
