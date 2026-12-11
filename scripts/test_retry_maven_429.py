import os
import pathlib
import subprocess
import tempfile
import unittest


@unittest.skipUnless(os.name == "posix", "The retry script runs on Linux CI")
class RetryMaven429Test(unittest.TestCase):
    def test_retries_only_maven_central_rate_limit(self):
        script = pathlib.Path(__file__).with_name("retry_maven_429.sh")
        with tempfile.TemporaryDirectory() as directory:
            sleep = pathlib.Path(directory) / "sleep"
            sleep.write_text('#!/bin/sh\n[ "$1" -ge 30 ] && [ "$1" -le 59 ]\n')
            sleep.chmod(0o755)
            env = dict(os.environ, PATH=f"{directory}:{os.environ['PATH']}")
            for message, attempts in (
                ("compilation failed", 1),
                ("https://example.org/dep.jar: Received status code 429", 1),
                ("https://repo.maven.apache.org/dep.jar: Received status code 429", 2),
            ):
                with self.subTest(message=message):
                    result = subprocess.run(
                        ["bash", str(script), "bash", "-c", 'echo "$1"; exit 42', "build", message],
                        env=env,
                        capture_output=True,
                        text=True,
                        timeout=5,
                    )
                    self.assertEqual(result.returncode, 42)
                    self.assertEqual(result.stdout.splitlines().count(message), attempts)
