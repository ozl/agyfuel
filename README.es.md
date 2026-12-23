# AGYFuel
Widget de cuotas para Google Antigravity y OpenAI Codex

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [Español](README.es.md) | [Português](README.pt.md) | [Italiano](README.it.md)

<p align="center"><img src="docs/assets/agyfuel-icon.jpg" alt="Icono de AGYFuel" width="160" /></p>

Un widget para la pantalla de inicio de Android y un panel en tiempo real, centrados en la privacidad, para supervisar cuotas, ventanas de uso, disponibilidad de modelos y gastos de API de Google Antigravity y OpenAI Codex.

## Descripción general

AGYFuel recopila localmente en una estación de trabajo Windows el estado de las cuotas de una cuenta de Antigravity y lo sincroniza con los widgets Android Glance y el panel. La recopilación es local, el operador elige el transporte y la aplicación falla de forma segura si una fuente no está disponible.

### Funciones
- Widgets adaptables Small (2×2), Medium (4×2) y Large (4×4), con anillos de progreso, barras, cuenta atrás de reinicio y estado del modelo activo.
- Lectura de cuotas de Antigravity mediante el comando oculto `agy usage --json`; asigna los periodos de cinco horas y semanales de Gemini y Claude al esquema v1. Los datos no disponibles nunca se muestran como `0 %`.
- El panel y los widgets destacan los periodos disponibles con un saldo igual o inferior al 20 %.
- Registro opcional de eventos de uso de la línea de estado de Antigravity CLI. El historial del IDE de escritorio y el desglose de caché/razonamiento no están disponibles en fuentes verificadas.
- Límites del plan de Codex, próxima hora de reinicio y gasto mensual opcional de la API de organización de OpenAI.
- Credenciales de Windows protegidas con DPAPI y credenciales de Android con Android Keystore. Se bloquea el HTTP remoto sin cifrar.
- Código de emparejamiento de un solo uso de seis dígitos, sin copiar manualmente tokens largos.
- Versión actual: Android `versionName = "1.0"`, `versionCode = 11`.

## Seguridad y privacidad

El recopilador no envía datos a ningún servicio en la nube operado por AGYFuel. Si eliges un túnel o proxy remoto, el proveedor termina HTTPS y puede procesar tráfico o metadatos de conexión según sus condiciones. DPAPI protege los tokens del puente en Windows; los tokens de Android se cifran con AES-GCM mediante Android Keystore. Los extremos remotos deben usar HTTPS. Las credenciales de proveedores permanecen en la estación de trabajo.

## Inicio rápido

### 1. Estación de trabajo Windows
Requisitos: Windows 10/11, Python 3.10+ y Google Antigravity instalado. Inicia el recopilador:

```cmd
cd collector
run_collector.bat
```

También puedes ejecutar `python collector/antigravity_collector.py --host 127.0.0.1 --port 8765`.

### 2. Conexión HTTPS segura
El recopilador solo escucha en la dirección local de bucle invertido `127.0.0.1:8765`. Para acceder desde el teléfono, configura un proxy inverso HTTPS o un servicio de red privada con acceso restringido. No habilites el acceso público sin comprender y aceptar los riesgos. La aplicación rechaza el HTTP remoto sin cifrar.

### 3. Emparejar Android
En Windows, ejecuta `python collector/antigravity_collector.py --pair` para generar un código de seis dígitos de un solo uso. En AGYFuel, abre Settings, introduce la URL segura del puente y el código, y pulsa Pair. El token se cifra y se guarda en Android Keystore.

### 4. Añadir el widget
Mantén pulsada la pantalla de inicio de Android, abre Widgets, elige AGYFuel y coloca el tamaño Small, Medium o Large.

## Pruebas y compilación

Pruebas del recopilador: `python -m unittest discover -s collector -p "test_*.py"`  
Pruebas unitarias Android: `.\gradlew.bat testDebugUnitTest --rerun-tasks`  
Compilar APK de depuración: `.\gradlew.bat assembleDebug`

Consulta el [manual de usuario en inglés](docs/USER_MANUAL.md) para la instalación completa, configuración del proxy, emparejamiento y resolución de problemas.

## Licencia

Este proyecto se distribuye bajo la [licencia MIT](LICENSE). AGYFuel es un proyecto de código abierto independiente, no afiliado ni respaldado por Google u OpenAI.
