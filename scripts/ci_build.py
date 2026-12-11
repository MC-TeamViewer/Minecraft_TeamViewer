"""Prepare and build the Minecraft matrices on GitHub Actions."""

import argparse
import hashlib
import json
import os
import pathlib
import subprocess
from collections import defaultdict
from itertools import batched

import minecraft_targets as targets
from parallel_build import BuildJob, require_shared_outputs, run_jobs

ROOT = pathlib.Path(__file__).resolve().parents[1]
# These are game dependencies. Gradle execution history stays on the runner.
GAME_CACHE_PATHS = {
    "fabric": ["build/ci-gradle/caches/fabric-loom", ".gradle/loom-cache", "fabric/.gradle/loom-cache"],
    "neoforge-modern": ["build/ci-gradle/caches/neoformruntime"],
    "neoforge-legacy": [
        "build/ci-gradle/caches/minecraft",
        "build/ci-gradle/caches/ng_execute",
        "neoforge-legacy/.gradle/caches/minecraft",
        "neoforge-legacy/.gradle/repositories",
    ],
}


def matrix_plan(matrix, event):
    entries = []
    if event != "schedule":
        for loader, versions in (("fabric", matrix.fabric), ("neoforge", matrix.neoforge)):
            for version in versions:
                entries.append(dict(targets.matrix_entry(matrix, loader, version), kind="standalone"))
    if event in {"schedule", "workflow_dispatch"}:
        for release in matrix.official:
            owner = targets.fabric_owner(matrix, release)
            if event == "workflow_dispatch" and release == owner:
                continue
            entries.append(dict(targets.matrix_entry(matrix, "fabric", owner, release=release), kind="fabric-runtime"))
        for entry in targets.latest_neoforge_runtime_matrix(matrix)["include"]:
            entries.append(dict(entry, kind="neoforge-runtime"))

    grouped = defaultdict(list)
    for entry in entries:
        family = "fabric" if entry["loader"] == "fabric" else "neoforge-" + entry["build_kind"]
        grouped[family, entry["java"]].append(entry)
    groups = []
    for (family, java), members in grouped.items():
        for index, group in enumerate(batched(members, 4), start=1):
            groups.append({"id": f"{family}-jdk{java}-{index}", "family": family, "entries": group})
    return groups


def write_plan(matrix, event):
    groups = matrix_plan(matrix, event)
    plan = {"include": groups}
    digest = hashlib.sha256(os.environ["CI_CACHE_INPUTS"].encode())
    digest.update(json.dumps(plan, sort_keys=True).encode())
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        print("matrix=" + json.dumps(plan, separators=(",", ":")), file=output)
        print("cache-key=" + digest.hexdigest(), file=output)
        print("java<<EOF\n" + "\n".join(targets.gradle_java_versions(matrix)) + "\nEOF", file=output)
        print("shared-java=" + matrix.properties["shared_java_release"], file=output)
    print(f"{sum(len(group['entries']) for group in groups)} targets in {len(groups)} jobs")


def gradle_job(matrix, entry, prefetch):
    loader = entry["loader"]
    target = entry["minecraft"]
    kind = entry["kind"]
    legacy = entry.get("build_kind") == "legacy"
    runtime = entry.get("release") or entry.get("neoforge_runtime") or target
    label = f"{kind}-{loader}-{target}-{runtime}"
    command = ["./gradlew", "--no-daemon", "--configure-on-demand", "--max-workers=2", "-Pparallel_target_build=true",
               f"--project-cache-dir={ROOT / 'build/parallel-project-cache' / label}"]
    if legacy:
        command += ["-p", "neoforge-legacy"]
    project = "" if legacy else f":{loader}"
    command += [f"-P{loader}_target={target}"]
    if kind in {"fabric-runtime", "neoforge-runtime"}:
        command += [f"-P{loader}_runtime_version={runtime}"]
    if prefetch:
        command = ["bash", "scripts/retry_maven_429.sh", *command,
                   "--init-script", str(ROOT / "gradle/ci-prefetch.init.gradle"), f"{project}:ciPrefetchDependencies"]
        if kind == "neoforge-runtime":
            command += ["-Pci_prefetch_client=true", "-Padapter_tck_runtime=true"]
    else:
        command += ["--offline"]
        if kind == "fabric-runtime":
            command += [":fabric:compileClientJava", ":fabric:verifyMapPluginContracts"]
        else:
            command += [f"{project}:build"]
    return BuildJob(
        label, label + ".log", tuple(command),
        environment=(("JAVA_HOME", str(targets.java_home(matrix, loader, target))),),
        artifact=(loader, target) if not prefetch and kind == "standalone" else None,
    )


def run_targets(matrix, entries, name, prefetch):
    require_shared_outputs()
    jobs = [gradle_job(matrix, entry, prefetch) for entry in entries]
    by_label = dict(zip((job.label for job in jobs), entries))

    def after_build(job):
        if job.artifact:
            targets.collect_artifact(matrix, *job.artifact)
        if not prefetch and by_label[job.label]["kind"] == "neoforge-runtime":
            run_client = [
                "runClient" if "-p" in job.command else ":neoforge:runClient", "-Padapter_tck_runtime=true",
            ]
            version = by_label[job.label]["minecraft"]
            module = "neoforge-legacy" if "-p" in job.command else "neoforge"
            run_dir = ROOT / module / "run"
            if module == "neoforge-legacy" or version != matrix.properties["default_neoforge_target"]:
                run_dir /= version
            subprocess.run(
                ["python3", "scripts/run_adapter_tck.py", "--timeout", "300", "--", "xvfb-run", "-a",
                 *job.command[:-1], *run_client],
                env={**os.environ, **dict(job.environment), "TEAMVIEWER_RUN_TCK": "1",
                     "TEAMVIEWER_TCK_REPORT": str(run_dir / "logs/teamviewer-adapter-capabilities.json")},
                check=True,
            )

    # Fabric releases in the same family can share files in Loom's project cache.
    run_jobs(jobs, 1, ROOT / "build/ci-logs" / name, on_success=after_build)


def package_inputs(matrix):
    target = matrix.properties["default_fabric_target"]
    subprocess.run(
        ["bash", "scripts/retry_maven_429.sh", "./gradlew", "--no-daemon", "--configure-on-demand",
         "-Pparallel_target_build=true",
         "--init-script", "gradle/ci-prefetch.init.gradle", ":fabric:processIncludeJars",
         ":universal:ciPrefetchDependencies", ":neoforge-aio:ciPrefetchDependencies",
         ":adapter-relocator:ciPrefetchDependencies"],
        env={**os.environ, "JAVA_HOME": str(targets.java_home(matrix, "fabric", target))},
        check=True,
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("plan", "prefetch", "build", "package-inputs", "cache-paths"))
    parser.add_argument("selection", nargs="?")
    args = parser.parse_args()
    if args.command == "cache-paths":
        print("\n".join(GAME_CACHE_PATHS[args.selection]))
        return
    matrix = targets.load_manifest()
    if args.command == "plan":
        write_plan(matrix, os.environ["GITHUB_EVENT_NAME"])
    elif args.command == "package-inputs":
        package_inputs(matrix)
    elif args.command == "prefetch":
        groups = json.loads(os.environ["CI_MATRIX"])["include"]
        entries = [entry for group in groups if group["family"] == args.selection for entry in group["entries"]]
        if entries:
            run_targets(matrix, entries, args.selection, prefetch=True)
    else:
        group = json.loads(os.environ["CI_GROUP"])
        run_targets(matrix, group["entries"], group["id"], prefetch=False)


if __name__ == "__main__":
    main()
