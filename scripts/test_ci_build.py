import json
import os
import pathlib
import unittest
from unittest.mock import patch

import ci_build
import minecraft_targets as targets


class CiBuildTest(unittest.TestCase):
    def setUp(self):
        self.matrix = targets.load_manifest()

    def test_each_loader_builds_exactly_its_prefetched_groups(self):
        groups = ci_build.matrix_plan(self.matrix, "push")
        self.assertEqual({group["family"] for group in groups}, set(ci_build.GAME_CACHE_PATHS))
        with patch.dict(os.environ, CI_MATRIX=json.dumps(groups)), patch.object(ci_build, "run_targets") as run:
            for family in ci_build.GAME_CACHE_PATHS:
                expected = [list(group["entries"]) for group in groups if group["family"] == family]
                for command in ("prefetch", "build"):
                    run.reset_mock()
                    with patch("sys.argv", ["ci_build.py", command, family]):
                        ci_build.main()
                    self.assertEqual([call.args[1] for call in run.call_args_list], expected)
                    self.assertTrue(all(call.kwargs["prefetch"] == (command == "prefetch")
                                        for call in run.call_args_list))

    def test_push_groups_cover_every_standalone_once(self):
        groups = ci_build.matrix_plan(self.matrix, "push")
        entries = [entry for group in groups for entry in group["entries"]]
        self.assertCountEqual(
            [(entry["loader"], entry["minecraft"]) for entry in entries],
            [("fabric", version) for version in self.matrix.fabric]
            + [("neoforge", version) for version in self.matrix.neoforge],
        )
        for group in groups:
            self.assertLessEqual(len(group["entries"]), 4)
            self.assertEqual(len({entry["java"] for entry in group["entries"]}), 1)
        self.assertTrue(all(entry["kind"] == "standalone" for entry in entries))

    def test_schedule_keeps_every_exact_fabric_runtime(self):
        with patch.object(targets, "latest_neoforge_runtime_matrix", return_value={"include": []}):
            groups = ci_build.matrix_plan(self.matrix, "schedule")
        entries = [entry for group in groups for entry in group["entries"]]
        self.assertCountEqual([entry["release"] for entry in entries], self.matrix.official)
        self.assertTrue(all(entry["kind"] == "fabric-runtime" for entry in entries))

    def test_manual_build_checks_fabric_releases_once(self):
        with patch.object(targets, "latest_neoforge_runtime_matrix", return_value={"include": []}):
            groups = ci_build.matrix_plan(self.matrix, "workflow_dispatch")
        releases = [
            entry.get("release", entry["minecraft"])
            for group in groups
            for entry in group["entries"]
            if entry["loader"] == "fabric"
        ]
        self.assertCountEqual(releases, self.matrix.official)

    def test_legacy_tck_uses_separate_cache_and_offline_gradle(self):
        version = self.matrix.neoforge_legacy[0]
        entry = dict(targets.matrix_entry(self.matrix, "neoforge", version),
                     kind="neoforge-runtime", neoforge_runtime="20.2.93")
        with patch.object(targets, "java_home", return_value=pathlib.Path("/jdk")):
            online = ci_build.gradle_job(self.matrix, entry, prefetch=True)
            offline = ci_build.gradle_job(self.matrix, entry, prefetch=False)
            standalone = ci_build.gradle_job(self.matrix, dict(entry, kind="standalone"), prefetch=False)
        self.assertIn("-Pci_prefetch_client=true", online.command)
        self.assertIn(":ciPrefetchDependencies", online.command)
        self.assertIn("--offline", offline.command)
        self.assertIn("--init-script", standalone.command)
        self.assertIn("neoforge-legacy", offline.command)
        self.assertIn("-Pneoforge_runtime_version=20.2.93", offline.command)
        self.assertNotEqual(online.label, standalone.label)
