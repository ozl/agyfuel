import json
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class CollectorServiceManagerTests(unittest.TestCase):
    def setUp(self):
        self.test_dir = tempfile.TemporaryDirectory()
        self.td = Path(self.test_dir.name)

        # Isolated config and home directories
        self.fake_home = self.td / "fake_home"
        self.fake_config = self.fake_home / ".config"
        self.fake_bin = self.td / "bin"
        for p in [self.fake_home, self.fake_config, self.fake_bin]:
            p.mkdir(parents=True, exist_ok=True)

        # Copy collector_service_manager.sh to test directory
        src_script = Path(__file__).resolve().parent / "collector_service_manager.sh"
        self.script_path = self.td / "collector_service_manager.sh"
        shutil.copy2(src_script, self.script_path)

        # Create dummy python binary
        fake_python = self.fake_bin / "python3"
        with open(fake_python, "w", encoding="utf-8", newline="\n") as f:
            f.write("#!/bin/sh\nexit 0\n")
        fake_python.chmod(fake_python.stat().st_mode | stat.S_IEXEC | stat.S_IXGRP | stat.S_IXOTH)

        # State log for mock commands
        self.state_file = self.td / "mock_state"
        self.state_file.write_text("inactive\n", encoding="utf-8")

        # Create mock systemctl
        mock_systemctl = self.fake_bin / "systemctl"
        mock_systemctl_script = f"""#!/bin/sh
set -e
STATE_FILE="{self._to_bash_path(self.state_file)}"
if [ "$1" != "--user" ]; then
    echo "Expected --user flag" >&2
    exit 1
fi
shift

CMD="$1"
case "$CMD" in
    daemon-reload)
        exit 0
        ;;
    enable)
        exit 0
        ;;
    disable)
        exit 0
        ;;
    start)
        echo "active" > "$STATE_FILE"
        exit 0
        ;;
    stop)
        echo "inactive" > "$STATE_FILE"
        exit 0
        ;;
    is-active)
        STATUS=$(cat "$STATE_FILE" 2>/dev/null || echo "inactive")
        echo "$STATUS"
        [ "$STATUS" = "active" ] && exit 0 || exit 3
        ;;
    *)
        exit 0
        ;;
esac
"""
        with open(mock_systemctl, "w", encoding="utf-8", newline="\n") as f:
            f.write(mock_systemctl_script)
        mock_systemctl.chmod(mock_systemctl.stat().st_mode | stat.S_IEXEC | stat.S_IXGRP | stat.S_IXOTH)

        # Create mock ss
        mock_ss = self.fake_bin / "ss"
        mock_ss_script = "#!/bin/sh\nexit 0\n"
        with open(mock_ss, "w", encoding="utf-8", newline="\n") as f:
            f.write(mock_ss_script)
        mock_ss.chmod(mock_ss.stat().st_mode | stat.S_IEXEC | stat.S_IXGRP | stat.S_IXOTH)

        # Isolated environment
        self.env = os.environ.copy()
        self.env["HOME"] = str(self.fake_home)
        self.env["XDG_CONFIG_HOME"] = str(self.fake_config)
        self.env["PATH"] = f"{self.fake_bin}:{self.env.get('PATH', '')}"

    def tearDown(self):
        self.test_dir.cleanup()

    def _to_bash_path(self, path: Path) -> str:
        s = str(path.resolve())
        if len(s) >= 2 and s[1] == ":":
            drive = s[0].lower()
            rest = s[2:].replace("\\", "/")
            return f"/mnt/{drive}{rest}"
        return s.replace("\\", "/")

    def run_cmd(self, *args):
        # On Windows, system32 bash maps to WSL
        bash_script = self._to_bash_path(self.script_path)
        bash_home = self._to_bash_path(self.fake_home)
        bash_config = self._to_bash_path(self.fake_config)
        bash_bin = self._to_bash_path(self.fake_bin)

        bash_cmd = (
            f"export HOME='{bash_home}'; "
            f"export XDG_CONFIG_HOME='{bash_config}'; "
            f'export PATH="{bash_bin}:$PATH"; '
            f"/bin/bash '{bash_script}' " + " ".join(f"'{a}'" for a in args)
        )

        cmd = ["bash", "-c", bash_cmd]
        result = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            check=False
        )
        return result.stdout.strip(), result.stderr.strip(), result.returncode

    def test_isolated_lifecycle_without_touching_host_environment(self):
        """Validates install, status, start, stop, and uninstall strictly within isolated temp environment."""
        # Verify bash is available in this test environment (e.g. WSL / Git Bash)
        try:
            subprocess.run(["bash", "--version"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
        except (FileNotFoundError, subprocess.SubprocessError):
            self.skipTest("bash shell not available for shell script test on this platform")

        # 1. Install
        out, err, code = self.run_cmd("install")
        self.assertEqual(code, 0, f"install failed with: {err}")
        install_data = json.loads(out)
        self.assertEqual(install_data.get("install"), "PASS")
        unit_file = self.fake_config / "systemd" / "user" / "antigravity-limits-collector.service"
        self.assertTrue(unit_file.exists(), "Unit file must be created inside isolated XDG_CONFIG_HOME")
        content = unit_file.read_text(encoding="utf-8")
        self.assertIn("ExecStart=", content)

        # 2. Idempotent install
        out2, err2, code2 = self.run_cmd("install")
        self.assertEqual(code2, 0)
        self.assertEqual(json.loads(out2).get("install"), "PASS")

        # 3. Status before start
        out_status, _, code_status = self.run_cmd("status")
        self.assertEqual(code_status, 0)
        status_data = json.loads(out_status)
        self.assertEqual(status_data.get("status"), "inactive")

        # 4. Start
        out_start, _, code_start = self.run_cmd("start")
        self.assertEqual(code_start, 0)
        self.assertEqual(json.loads(out_start).get("start"), "PASS")

        out_status2, _, _ = self.run_cmd("status")
        self.assertEqual(json.loads(out_status2).get("status"), "active")

        # 5. Stop
        out_stop, _, code_stop = self.run_cmd("stop")
        self.assertEqual(code_stop, 0)
        self.assertEqual(json.loads(out_stop).get("stop"), "PASS")

        out_status3, _, _ = self.run_cmd("status")
        self.assertEqual(json.loads(out_status3).get("status"), "inactive")

        # 6. Uninstall
        out_un, _, code_un = self.run_cmd("uninstall")
        self.assertEqual(code_un, 0)
        self.assertEqual(json.loads(out_un).get("uninstall"), "PASS")
        self.assertFalse(unit_file.exists(), "Unit file must be deleted upon uninstall")


if __name__ == "__main__":
    unittest.main()
