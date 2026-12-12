#!/usr/bin/env python3
"""Run a development client until it self-verifies the runtime TCK.

客户端在 TEAMVIEWER_RUN_TCK=1 下于 TCK 通过后以退出码 0 自行结束:
退出码 0 = 通过;非零 = 失败;超时未退出 = 里程碑未达成。"""

from __future__ import annotations

import argparse
import os
import signal
import subprocess
import sys
import time


def stop_process_group(process: subprocess.Popen[bytes]) -> None:
    if process.poll() is not None:
        return
    os.killpg(process.pid, signal.SIGTERM)
    try:
        process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        os.killpg(process.pid, signal.SIGKILL)
        process.wait(timeout=10)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("command", nargs=argparse.REMAINDER)
    args = parser.parse_args()
    command = args.command[1:] if args.command[:1] == ["--"] else args.command
    if not command:
        parser.error("a client command is required after --")

    process = subprocess.Popen(command, start_new_session=True)
    deadline = time.monotonic() + args.timeout
    try:
        while time.monotonic() < deadline:
            exit_code = process.poll()
            if exit_code is not None:
                if exit_code == 0:
                    print("Adapter TCK passed: client exited with code 0")
                    return 0
                print(
                    f"Adapter TCK failed: client exited with code {exit_code}",
                    file=sys.stderr,
                )
                return 1
            time.sleep(0.25)
        print(
            "Timed out waiting for client exit "
            "(runtime TCK milestones were not reached)",
            file=sys.stderr,
        )
        return 1
    finally:
        stop_process_group(process)


if __name__ == "__main__":
    raise SystemExit(main())
