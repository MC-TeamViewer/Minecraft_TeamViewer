from __future__ import annotations

import pathlib
import subprocess
import sys
import unittest


SCRIPT = pathlib.Path(__file__).with_name("run_adapter_tck.py")


class RunAdapterTckTest(unittest.TestCase):
    def test_passes_when_client_exits_zero(self) -> None:
        completed = subprocess.run(
            [
                sys.executable,
                str(SCRIPT),
                "--timeout",
                "5",
                "--",
                sys.executable,
                "-c",
                "import sys; sys.exit(0)",
            ],
            check=False,
            capture_output=True,
            text=True,
            timeout=10,
        )

        self.assertEqual(0, completed.returncode, completed.stderr)
        self.assertIn("Adapter TCK passed", completed.stdout)

    def test_fails_when_client_exits_nonzero(self) -> None:
        completed = subprocess.run(
            [
                sys.executable,
                str(SCRIPT),
                "--timeout",
                "5",
                "--",
                sys.executable,
                "-c",
                "import sys; sys.exit(3)",
            ],
            check=False,
            capture_output=True,
            text=True,
            timeout=10,
        )

        self.assertEqual(1, completed.returncode)
        self.assertIn("Adapter TCK failed", completed.stderr)

    def test_fails_on_timeout_when_client_hangs(self) -> None:
        completed = subprocess.run(
            [
                sys.executable,
                str(SCRIPT),
                "--timeout",
                "1",
                "--",
                sys.executable,
                "-c",
                "import time; time.sleep(30)",
            ],
            check=False,
            capture_output=True,
            text=True,
            timeout=15,
        )

        self.assertEqual(1, completed.returncode)
        self.assertIn("Timed out waiting for client exit", completed.stderr)


if __name__ == "__main__":
    unittest.main()
