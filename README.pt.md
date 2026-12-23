# AGYFuel
Widget de cotas para Google Antigravity e OpenAI Codex

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="Ícone do AGYFuel" width="160" /></p>

Um widget Android para a tela inicial e um painel em tempo real, com foco na privacidade, para acompanhar cotas, janelas de uso, disponibilidade de modelos e gastos de API do Google Antigravity e OpenAI Codex.

## Visão geral

O AGYFuel coleta localmente, em uma estação de trabalho Windows, o estado das cotas de uma conta Antigravity e o sincroniza com os widgets Android Glance e o painel. A coleta é local, o operador escolhe o transporte, e o aplicativo falha de forma segura quando uma fonte fica indisponível.

### Recursos
- Widgets adaptáveis Small (2×2), Medium (4×2) e Large (4×4), com anéis de progresso, barras, contagem regressiva para redefinição e modelo ativo.
- Consulta das cotas Antigravity pelo comando oculto `agy usage --json`, associando as janelas de cinco horas e semanais do Gemini e Claude ao Schema v1. Dados indisponíveis nunca são exibidos como `0%`.
- O painel e os widgets destacam janelas disponíveis com saldo de até 20%.
- Registro opcional de eventos de uso da barra de status do Antigravity CLI. O histórico do IDE para desktop e os detalhes de cache/raciocínio não estão disponíveis em fontes verificadas.
- Limites do plano Codex, horário da próxima redefinição e gastos mensais opcionais da API de organização OpenAI.
- Credenciais do Windows protegidas pelo DPAPI e credenciais Android pelo Android Keystore. HTTP remoto sem criptografia é bloqueado.
- Código de pareamento de uso único com seis dígitos, sem copiar manualmente tokens longos.
- Versão atual: Android `versionName = "1.0"`, `versionCode = 11`.

## Segurança e privacidade

O coletor não envia dados para um serviço de nuvem operado pelo AGYFuel. Se você escolher um túnel ou proxy remoto, o provedor encerra o HTTPS e pode processar tráfego ou metadados de conexão conforme seus próprios termos. O DPAPI protege os tokens de ponte no Windows; tokens Android são criptografados com AES-GCM usando o Android Keystore. Pontos de acesso remotos devem usar HTTPS. As credenciais dos provedores permanecem na estação de trabalho.

## Início rápido

### 1. Estação de trabalho Windows
Requisitos: Windows 10/11, Python 3.10+ e Google Antigravity instalado. Inicie o coletor:

```cmd
cd collector
run_collector.bat
```

Ou execute `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`.

### 2. Conexão HTTPS segura
O coletor escuta somente no endereço local de loopback `127.0.0.1:8765`. Para acessar pelo telefone, configure um proxy reverso HTTPS ou um serviço de rede privada com acesso restrito. Não habilite acesso público sem entender e aceitar os riscos. O aplicativo rejeita HTTP remoto sem criptografia.

### 3. Parear o Android
No Windows, execute `python collector/antigravity_collector.py --pair` para gerar um código de seis dígitos de uso único. No AGYFuel, abra Settings, informe o endereço HTTPS seguro da ponte e o código e toque em Pair. O token será criptografado no Android Keystore.

### 4. Adicionar o widget
Mantenha pressionada a tela inicial do Android, abra Widgets, escolha AGYFuel e coloque o tamanho Small, Medium ou Large.

## Testes e compilação

Testes do coletor: `python -m unittest discover -s collector -p "test_*.py"`  
Testes unitários Android: `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
Compilar APK de depuração: `.\gradlew.bat assembleDebug`

Consulte o [manual do usuário em inglês](docs/USER_MANUAL.md) para instalação completa, configuração de proxy, pareamento e solução de problemas.

## Licença

Este projeto é distribuído sob a [licença MIT](LICENSE). AGYFuel é um projeto de código aberto independente, sem afiliação nem endosso do Google ou da OpenAI.
