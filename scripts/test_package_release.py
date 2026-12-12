import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parent / "package-release.py"
spec = importlib.util.spec_from_file_location("package_release", SCRIPT)
package_release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(package_release)


class RequireNativeTest(unittest.TestCase):
    """The native installer step must be able to fail the build."""

    def run_main(self, extra_args):
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / "app.jar"
            jar.write_bytes(b"jar")
            icon = Path(tmp) / "icon.png"
            icon.write_bytes(b"png")
            dest = Path(tmp) / "dist"

            def fake_run(cmd):
                if "app-image" in cmd:
                    produced = dest / "app-image" / "jvosk"
                    produced.mkdir(parents=True)
                    (produced / "launcher").write_text("x")
                    return
                raise subprocess.CalledProcessError(1, cmd)

            argv = ["package-release.py", "--jar", str(jar), "--version", "1.0.0",
                    "--dest", str(dest), "--icon", str(icon), *extra_args]
            with mock.patch.object(package_release, "run", fake_run), \
                    mock.patch.object(package_release, "jpackage_bin", lambda: "jpackage"), \
                    mock.patch.object(sys, "argv", argv):
                return package_release.main()

    def test_missing_native_installer_is_tolerated_by_default(self):
        self.assertEqual(0, self.run_main([]))

    def test_missing_native_installer_fails_when_required(self):
        with self.assertRaises(SystemExit) as raised:
            self.run_main(["--require-native"])
        self.assertIn("Native installer", str(raised.exception))


if __name__ == "__main__":
    unittest.main()
