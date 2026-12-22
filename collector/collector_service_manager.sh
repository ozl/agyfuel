#!/usr/bin/env bash
# collector_service_manager.sh - Manage Antigravity Limits Collector systemd service on Linux/WSL2
# Usage: collector_service_manager.sh [install|start|stop|status|repair|uninstall]

set -euo pipefail

COMMAND="${1:-}"    # required operation

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
USER_CONFIG_DIR="${XDG_CONFIG_HOME:-$HOME/.config}"
PYTHON_INTERPRETER_FILE="$USER_CONFIG_DIR/antigravity_limits/python_interpreter.txt"
PYTHON_EXE=""
if [[ -f "$PYTHON_INTERPRETER_FILE" ]]; then
  PYTHON_EXE=$(head -n1 "$PYTHON_INTERPRETER_FILE" | tr -d '\r')
  if [[ "$PYTHON_EXE" == *.exe ]]; then
    PYTHON_EXE=""
  fi
fi

if [[ -z "$PYTHON_EXE" || ! -x "$PYTHON_EXE" ]]; then
  # fallback candidates relative to script dir or on PATH
  CANDIDATES=("python3" "python")
  for cand in "${CANDIDATES[@]}"; do
    if [[ "$cand" != */* ]] && command -v "$cand" >/dev/null 2>&1; then
      PYTHON_EXE=$(command -v "$cand")
      break
    elif [[ -x "$cand" ]]; then
      PYTHON_EXE="$cand"
      break
    fi
  done
fi
if [[ -z "$PYTHON_EXE" ]]; then
  echo "{\"error\": \"Python interpreter not found\"}" >&2
  exit 1
fi
# Linux services must never launch Windows interop executables or relative config paths.
if [[ "$PYTHON_EXE" != /* || "$PYTHON_EXE" == *.exe ]]; then
  echo 'Native absolute Linux Python path required' >&2
  exit 1
fi

SERVICE_NAME="antigravity-limits-collector.service"
USER_SYSTEMD_DIR="$USER_CONFIG_DIR/systemd/user"
UNIT_PATH="$USER_SYSTEMD_DIR/$SERVICE_NAME"
[[ "$USER_CONFIG_DIR" == /* ]] || { echo 'Absolute XDG_CONFIG_HOME required' >&2; exit 1; }

systemd_quote() {
  local value="$1"
  [[ "$value" != *$'\n'* && "$value" != *$'\r'* ]] || return 1
  value="${value//\\/\\\\}"
  value="${value//\"/\\\"}"
  value="${value//%/%%}"
  value="${value//\$/\$\$}"
  printf '"%s"' "$value"
}

render_unit() {
  local python_arg script_arg
  python_arg=$(systemd_quote "$PYTHON_EXE")
  script_arg=$(systemd_quote "$SCRIPT_DIR/antigravity_collector.py")
  printf '%s\n' '[Unit]' 'Description=Antigravity Limits Collector Service' 'After=network.target' '' \
    '[Service]' 'Type=simple' "ExecStart=$python_arg $script_arg --host 127.0.0.1 --port 8765" \
    'Restart=on-failure' 'RestartSec=5s' 'StandardOutput=null' 'StandardError=journal' '' \
    '[Install]' 'WantedBy=default.target'
}

require_owned_unit() {
  # Never stop, replace or remove another installation merely because its name matches.
  [[ -f "$UNIT_PATH" && ! -L "$UNIT_PATH" ]] || { echo 'Owned regular service unit required' >&2; return 1; }
  local expected observed
  expected=$(render_unit)
  observed=$(<"$UNIT_PATH")
  [[ "$observed" == "$expected" ]] || { echo 'Service unit identity mismatch; no mutation performed' >&2; return 1; }
}

install_service() {
  if [[ -e "$UNIT_PATH" || -L "$UNIT_PATH" ]]; then require_owned_unit; fi
  mkdir -p "$USER_SYSTEMD_DIR"
  local candidate
  candidate=$(mktemp "$USER_SYSTEMD_DIR/.collector-unit.XXXXXX")
  if ! render_unit > "$candidate"; then rm -f -- "$candidate"; return 1; fi
  chmod 600 "$candidate"
  mv -f -- "$candidate" "$UNIT_PATH"
  systemctl --user daemon-reload
  systemctl --user enable --now "$SERVICE_NAME"
  echo '{"install": "PASS", "collectorReadiness": "NOT_VERIFIED"}'
}

start_service() {
  require_owned_unit
  systemctl --user start "$SERVICE_NAME"
  echo "{\"start\": \"PASS\"}"
}

stop_service() {
  require_owned_unit
  systemctl --user stop "$SERVICE_NAME"
  echo "{\"stop\": \"PASS\"}"
}

status_service() {
  require_owned_unit
  STATUS=$(systemctl --user show "$SERVICE_NAME" --property=ActiveState --value)
  [[ "$STATUS" =~ ^[a-z-]+$ ]] || { echo 'Invalid service status response' >&2; return 1; }
  echo "{\"status\": \"$STATUS\", \"collectorIdentity\": \"NOT_VERIFIED\"}"
}

repair_service() {
  stop_service >/dev/null
  install_service
  echo "{\"repair\": \"PASS\"}"
}

uninstall_service() {
  stop_service >/dev/null
  systemctl --user disable "$SERVICE_NAME"
  rm -f "$UNIT_PATH"
  systemctl --user daemon-reload
  echo "{\"uninstall\": \"PASS\"}"
}

case "$COMMAND" in
  render) render_unit;;
  install) install_service;;
  start) start_service;;
  stop) stop_service;;
  status) status_service;;
  repair) repair_service;;
  uninstall) uninstall_service;;
  *) echo "Usage: $0 [install|start|stop|status|repair|uninstall]" >&2; exit 1;;
esac
