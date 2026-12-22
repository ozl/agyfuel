#!/usr/bin/env bash
# Isolated filesystem fixtures; every systemctl call is replaced by this test's stub.
set -euo pipefail
test_root=$(mktemp -d)
trap 'rm -rf -- "$test_root"' EXIT
manager=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/collector_service_manager.sh
export XDG_CONFIG_HOME="$test_root/config with spaces"
export SERVICE_TEST_LOG="$test_root/controller.log"
mkdir -p "$test_root/bin" "$XDG_CONFIG_HOME/antigravity_limits"
printf '%s\n' /usr/bin/python3 > "$XDG_CONFIG_HOME/antigravity_limits/python_interpreter.txt"
cat > "$test_root/bin/systemctl" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SERVICE_TEST_LOG"
[[ "${SERVICE_TEST_FAIL:-0}" != 1 ]] || exit 17
if [[ "$*" == *'--property=ActiveState'* ]]; then printf '%s\n' active; fi
STUB
chmod +x "$test_root/bin/systemctl"
export PATH="$test_root/bin:$PATH"
checks=0
check() { "$@" || { echo 'Service test assertion failed' >&2; exit 1; }; checks=$((checks + 1)); }
expect_fail() { if bash "$manager" "$1" > "$test_root/output" 2>&1; then echo 'Expected rejection' >&2; exit 1; fi; checks=$((checks + 1)); }
bash "$manager" render > "$test_root/rendered"
check grep -q '^ExecStart="/usr/bin/python3" ' "$test_root/rendered"
check test ! -e "$SERVICE_TEST_LOG"
bash "$manager" install > "$test_root/output"
unit="$XDG_CONFIG_HOME/systemd/user/antigravity-limits-collector.service"
check cmp -s "$unit" "$test_root/rendered"
check grep -q 'enable --now antigravity-limits-collector.service' "$SERVICE_TEST_LOG"
bash "$manager" status > "$test_root/output"
check grep -q 'NOT_VERIFIED' "$test_root/output"
export SERVICE_TEST_FAIL=1
expect_fail stop
expect_fail uninstall
check test -f "$unit"
export SERVICE_TEST_FAIL=0
printf '\n# foreign modification\n' >> "$unit"
before=$(wc -l < "$SERVICE_TEST_LOG")
expect_fail install
expect_fail stop
expect_fail uninstall
check test "$(wc -l < "$SERVICE_TEST_LOG")" = "$before"
cp "$test_root/rendered" "$unit"
bash "$manager" uninstall > "$test_root/output"
check test ! -e "$unit"
printf '%s\n' /mnt/c/windows/python.exe > "$XDG_CONFIG_HOME/antigravity_limits/python_interpreter.txt"
# A Windows configured interpreter must never appear in a rendered Linux unit.
bash "$manager" render > "$test_root/rendered"
check grep -q '^ExecStart="/usr/bin/python3" ' "$test_root/rendered"
printf 'SERVICE_MANAGER_CHECKS=%s PASS (systemctl mocked)\n' "$checks"
