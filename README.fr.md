# AGYFuel
Widget de quotas pour Google Antigravity et OpenAI Codex

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="Icône AGYFuel" width="160" /></p>

Un widget Android pour l’écran d’accueil et un tableau de bord en temps réel, conçus pour protéger la vie privée et suivre les quotas, fenêtres d’utilisation, modèles disponibles et dépenses API de Google Antigravity et OpenAI Codex.

## Présentation

AGYFuel collecte localement sur un poste Windows l’état des quotas d’un compte Antigravity, puis le synchronise avec les widgets Android Glance et le tableau de bord. La collecte reste locale, l’opérateur choisit le transport, et l’application échoue de manière sécurisée lorsqu’une source est indisponible.

### Fonctionnalités
- Widgets réactifs Small (2×2), Medium (4×2) et Large (4×4), avec anneaux de progression, barres, compte à rebours de réinitialisation et modèle actif.
- Lecture des quotas Antigravity avec la commande masquée `agy usage --json`, puis association des périodes de cinq heures et hebdomadaires Gemini et Claude au schéma v1. Une donnée indisponible n’est jamais affichée comme `0 %`.
- Mise en évidence des quotas disponibles dont le solde est inférieur ou égal à 20 %.
- Enregistrement facultatif des événements d’utilisation de la ligne d’état Antigravity CLI. L’historique de l’IDE de bureau et les détails cache/réflexion ne sont pas disponibles depuis des sources vérifiées.
- Limites du forfait Codex, prochaine heure de réinitialisation et dépenses mensuelles facultatives de l’API d’organisation OpenAI.
- Identifiants Windows protégés par DPAPI et identifiants Android par Android Keystore. Les connexions HTTP en clair à distance sont interdites.
- Code de jumelage à usage unique à six chiffres, sans copier manuellement de longs jetons.
- Version actuelle : Android `versionName = "1.0"`, `versionCode = 11`.

## Sécurité et confidentialité

Le collecteur n’envoie aucune donnée à un service cloud exploité par AGYFuel. Si vous choisissez un tunnel ou un proxy distant, son fournisseur termine HTTPS et peut traiter le trafic ou les métadonnées de connexion selon ses propres conditions. DPAPI protège les jetons du pont sous Windows ; les jetons Android sont chiffrés en AES-GCM avec Android Keystore. Les points de terminaison distants doivent utiliser HTTPS. Les identifiants des fournisseurs restent sur le poste Windows.

## Démarrage rapide

### 1. Poste Windows
Prérequis : Windows 10/11, Python 3.10+ et Google Antigravity installé. Démarrez le collecteur :

```cmd
cd collector
run_collector.bat
```

Vous pouvez aussi lancer `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`.

### 2. Connexion HTTPS sécurisée
Le collecteur écoute uniquement sur l’adresse locale `127.0.0.1:8765`. Pour y accéder depuis le téléphone, configurez un proxy inverse HTTPS ou un service réseau privé à accès limité. N’activez pas l’accès public sans comprendre et accepter les risques. L’application refuse le HTTP en clair à distance.

### 3. Jumeler l’application Android
Sous Windows, lancez `python collector/antigravity_collector.py --pair` pour créer un code à usage unique à six chiffres. Dans AGYFuel, ouvrez Settings, saisissez l’URL sécurisée du pont et le code, puis choisissez Pair. Le jeton est chiffré dans Android Keystore.

### 4. Ajouter le widget
Appuyez longuement sur l’écran d’accueil Android, ouvrez Widgets, choisissez AGYFuel puis placez la taille Small, Medium ou Large.

## Tests et compilation

Tests du collecteur : `python -m unittest discover -s collector -p "test_*.py"`  
Tests unitaires Android : `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
Compilation de l’APK debug : `.\gradlew.bat assembleDebug`

Consultez le [manuel utilisateur en anglais](docs/USER_MANUAL.md) pour l’installation complète, le proxy, le jumelage et le dépannage.

## Licence

Ce projet est distribué sous licence [MIT](LICENSE). AGYFuel est un projet open source indépendant, sans affiliation ni approbation de Google ou OpenAI.
