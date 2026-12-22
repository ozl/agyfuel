# Rules

## Silent execution and Antigravity 2.16 controls

- Persistent services must be owned by the OS service manager only. The Windows collector belongs only to the hidden `AntigravityLimitsCollector_Windows` scheduled task; never run or supervise it from a chat turn, interactive terminal, or recurring AGY command loop.
- When Antigravity offers live subagent cards, use one bounded card for each non-overlapping long operation (Android evidence, Windows lifecycle acceptance, WSL provisioning, build/test, or GitHub/CI). Keep its state, logs, and terminal out of the main chat transcript.
- Run long work through a stored, reviewable runner script in a hidden terminal with redirected disk logs and a bounded timeout. The main chat may receive only launch, material progress, completion, failure, or unavailable-dependency updates. Do not poll every few seconds in the chat.
- Do not use `powershell -Command`, inline PowerShell, encoded commands, or execution-policy bypass. Put any required PowerShell logic in a reviewed `.ps1` file and invoke it using `powershell.exe -NoProfile -NonInteractive -File`.
- Use Antigravity's WSL settings surface for Ubuntu discovery and terminal routing when available. Do not fall back to asking the operator to launch WSL or enter commands.
- Use prompt file-drop for supplied Word, Excel, PowerPoint, PDFs, screenshots, and evidence rather than requesting manual transcription. Keep sensitive files local and redact only when a release artifact requires it.
- Preserve dirty-worktree safety. Before applying an older conversation's proposed edits, compare them with current source and evidence; never replay stale edits blindly.

## Operator-ADB handoff boundary

- When the Android device is reachable via ADB and AGY has a terminal tool, AGY must execute ordinary read-only validation, sync triggering, screenshot capture, and evidence inspection itself.
- Do not ask the operator to run `adb` commands or upload screenshots that AGY can access locally.
- Use the configured absolute ADB path when PATH resolution is unreliable, and report the exact tool error if the terminal or device is genuinely unavailable.
- Capture and inspect screenshots internally, redact only if necessary, then update evidence with exact paths and timestamps.
- This rule does not authorize destructive actions: do not clear app data, remove profiles, alter pairing state, read credentials, extract tokens, or reboot repeatedly. Follow the existing approval and fail-closed boundaries for those actions.
- If AGY lacks terminal access, state that concrete limitation rather than claiming the Android device is inaccessible; hand off only to an AGY execution context with terminal access.

## Widget Live Validation

- When validating the physical Android widget, actively tap the SYNC button (via uiautomator dump and adb shell input tap) to verify live WorkManager background sync and quota update. Do not rely solely on passive screenshots.
