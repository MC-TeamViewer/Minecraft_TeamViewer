from __future__ import annotations

import ctypes
import pathlib
import sys
import tempfile
import unittest
from unittest import mock


sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))

import minecraft_targets
import parallel_build


class ParallelBuildTest(unittest.TestCase):
    def test_automatic_jobs_respect_cpu_memory_reserve_and_cap(self) -> None:
        self.assertEqual(1, parallel_build.automatic_job_count(16, 13 * parallel_build.GIB))
        self.assertEqual(2, parallel_build.automatic_job_count(16, 16 * parallel_build.GIB))
        self.assertEqual(1, parallel_build.automatic_job_count(16, 3 * parallel_build.GIB))
        self.assertEqual(3, parallel_build.automatic_job_count(3, 64 * parallel_build.GIB))
        self.assertEqual(8, parallel_build.automatic_job_count(64, 64 * parallel_build.GIB))
        self.assertEqual(1, parallel_build.automatic_job_count(32, None))

    def test_linux_cgroup_v2_uses_tightest_ancestor(self) -> None:
        mount = pathlib.Path("/run/cgroup test")
        parent = mount / "slice"
        child = parent / "build.scope"
        gib = parallel_build.GIB
        files = {
            pathlib.Path("/proc/meminfo"): f"MemAvailable: {32 * gib // 1024} kB",
            pathlib.Path("/proc/self/cgroup"): "0::/delegated/slice/build.scope",
            pathlib.Path("/proc/self/mountinfo"):
                r"1 0 0:1 /delegated /run/cgroup\040test rw - cgroup2 cgroup2 rw",
            mount / "memory.max": "max",
            mount / "memory.current": str(6 * gib),
            parent / "memory.max": str(8 * gib),
            parent / "memory.current": str(3 * gib),
            child / "memory.max": str(7 * gib),
            child / "memory.current": str(gib),
        }
        with mock.patch.object(sys, "platform", "linux"), mock.patch.object(
            parallel_build, "_read_text", side_effect=files.get
        ):
            self.assertEqual(5 * gib, parallel_build.available_memory_bytes())

    def test_linux_cgroup_v1_uses_memory_controller_mount(self) -> None:
        mount = pathlib.Path("/sys/fs/cgroup/memory")
        child = mount / "build"
        gib = parallel_build.GIB
        files = {
            pathlib.Path("/proc/self/cgroup"): "4:memory:/build",
            pathlib.Path("/proc/self/mountinfo"):
                "1 0 0:1 / /sys/fs/cgroup/memory rw - cgroup cgroup rw,memory",
            mount / "memory.limit_in_bytes": str((1 << 63) - 4096),
            mount / "memory.usage_in_bytes": str(4 * gib),
            child / "memory.limit_in_bytes": str(8 * gib),
            child / "memory.usage_in_bytes": str(2 * gib),
        }
        with mock.patch.object(sys, "platform", "linux"), mock.patch.object(
            parallel_build, "_read_text", side_effect=files.get
        ):
            self.assertEqual(6 * gib, parallel_build.available_memory_bytes())

    def test_macos_uses_reported_page_size(self) -> None:
        stats = (
            "Mach Virtual Memory Statistics: (page size of 16384 bytes)\n"
            "Pages free:                             100.\n"
            "Pages active:                           300.\n"
            "Pages inactive:                         200.\n"
        )
        with mock.patch.object(sys, "platform", "darwin"), mock.patch.object(
            parallel_build.subprocess, "check_output", return_value=stats
        ):
            self.assertEqual(300 * 16384, parallel_build.available_memory_bytes())

    def test_windows_uses_available_physical_memory(self) -> None:
        def memory_status(pointer):
            status = pointer._obj
            self.assertEqual(64, status.dwLength)
            status.ullTotalPhys = 32 * parallel_build.GIB
            status.ullAvailPhys = 12 * parallel_build.GIB
            return 1

        with mock.patch.object(sys, "platform", "win32"), mock.patch.object(
            ctypes, "windll", create=True
        ) as windows:
            windows.kernel32.GlobalMemoryStatusEx.side_effect = memory_status
            self.assertEqual(12 * parallel_build.GIB, parallel_build.available_memory_bytes())

    def test_explicit_jobs_and_invalid_values(self) -> None:
        self.assertEqual(1, parallel_build.resolve_job_count("1", 16, 32 * parallel_build.GIB))
        self.assertEqual(12, parallel_build.resolve_job_count("12", 2, 2 * parallel_build.GIB))
        for value in ("0", "-1", "many"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                parallel_build.resolve_job_count(value, 16, 32 * parallel_build.GIB)

    def test_manifest_jobs_cover_every_target_once(self) -> None:
        matrix = minecraft_targets.load_manifest()

        def fake_java_home(
            _matrix: minecraft_targets.Matrix, _loader: str, target: str
        ) -> pathlib.Path:
            return pathlib.Path("/jdk") / target

        adapters = parallel_build.adapter_jobs(
            matrix, "./gradlew", 3, java_home_resolver=fake_java_home
        )
        runtimes = parallel_build.fabric_runtime_jobs(
            matrix, "./gradlew", 3, java_home_resolver=fake_java_home
        )

        self.assertEqual(40, len(adapters))
        self.assertEqual(40, len({job.log_name for job in adapters}))
        self.assertEqual(33, len(runtimes))
        self.assertEqual(33, len({job.log_name for job in runtimes}))
        neoforge = [job for job in adapters if job.label.startswith("NeoForge")]
        self.assertEqual(21, len(neoforge))
        self.assertTrue(all(job.artifact is not None for job in neoforge))
        self.assertTrue(all(dict(job.environment)["JAVA_HOME"].startswith("/jdk/") for job in adapters))
        self.assertTrue(all("--max-workers=3" in " ".join(job.command) for job in adapters))
        self.assertTrue(all("-Pparallel_target_build=true" in job.command for job in adapters))
        self.assertTrue(all("-Pparallel_target_build=true" in job.command for job in runtimes))
        adapter_caches = {
            argument for job in adapters for argument in job.command
            if argument.startswith("--project-cache-dir=")
        }
        runtime_caches = {
            argument for job in runtimes for argument in job.command
            if argument.startswith("--project-cache-dir=")
        }
        self.assertEqual(40, len(adapter_caches))
        self.assertEqual(33, len(runtime_caches))

    def test_parallel_build_requires_every_shared_output(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = pathlib.Path(temp_dir)
            with self.assertRaises(RuntimeError):
                parallel_build.require_shared_outputs(root)
            for relative in parallel_build.SHARED_OUTPUT_MARKERS:
                marker = root / relative
                marker.parent.mkdir(parents=True, exist_ok=True)
                marker.touch()
            parallel_build.require_shared_outputs(root)

    def test_failure_stops_scheduling_and_preserves_logs(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = pathlib.Path(temp_dir)
            marker = root / "should-not-run"
            jobs = [
                parallel_build.BuildJob(
                    "failure",
                    "failure.log",
                    (sys.executable, "-c", "print('expected failure'); raise SystemExit(7)"),
                ),
                parallel_build.BuildJob(
                    "already-running",
                    "running.log",
                    (sys.executable, "-c", "import time; time.sleep(0.3)"),
                ),
                parallel_build.BuildJob(
                    "not-started",
                    "not-started.log",
                    (sys.executable, "-c", f"open({str(marker)!r}, 'w').close()"),
                ),
            ]

            with self.assertRaises(RuntimeError):
                parallel_build.run_jobs(
                    jobs, 2, root / "logs", cwd=root, poll_interval=0.01
                )

            self.assertFalse(marker.exists())
            self.assertIn("expected failure", (root / "logs/failure.log").read_text())
            self.assertFalse((root / "logs/not-started.log").exists())


if __name__ == "__main__":
    unittest.main()
