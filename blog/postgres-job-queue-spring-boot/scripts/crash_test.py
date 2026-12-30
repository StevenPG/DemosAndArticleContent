#!/usr/bin/env python3
"""kill -9 a worker in the middle of a job, and time how long until another worker gets the job.

The rescuer is a separate process that is already running and waiting when the victim dies.
Usage: python3 scripts/crash_test.py [repeats]
"""
import os
import pathlib
import re
import signal
import statistics
import subprocess
import sys
import tempfile
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
JAR = ROOT / "build/libs/postgres-job-queue-spring-boot-0.0.1-SNAPSHOT.jar"
CASES = [  # contender, setting, lease seconds, Kafka partitions
    ("handwritten", "10 s lease", 10, 16),
    ("pgmq", "10 s lease", 10, 16),
    ("kafka-share-group", "defaults, 16 partitions", None, 16),
    ("kafka-share-group", "defaults, 1 partition", None, 1),
    ("kafka", "defaults, 16 partitions", None, 16),
]


def start(contender, role, lease, partitions, topic_file):
    args = ["java", f"-Dkafka.partitions={partitions}", "-jar", str(JAR), "--bench=crash", f"--only={contender}", f"--role={role}",
            f"--topic-file={topic_file}", f"--out={os.devnull}"]
    if lease:
        args.append(f"--lease={lease}")
    return subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)


def wait_for(process, pattern):
    for line in process.stdout:
        if m := re.search(pattern, line):
            return m
    raise RuntimeError(f"process ended before printing {pattern}")


def once(contender, lease, partitions):
    topic_file = tempfile.mktemp()
    victim = start(contender, "victim", lease, partitions, topic_file)
    picked_up = int(wait_for(victim, r"HANDLING (\d+)")[1]) / 1000
    rescuer = start(contender, "rescuer", lease, partitions, topic_file)
    try:
        wait_for(rescuer, "STARTED")
        time.sleep(1)
        killed = time.time()
        victim.send_signal(signal.SIGKILL)
        got = int(wait_for(rescuer, r"HANDLING (\d+)")[1]) / 1000
        return got - picked_up, got - killed
    finally:
        victim.kill()
        rescuer.kill()


if __name__ == "__main__":
    repeats = int(sys.argv[1]) if len(sys.argv) > 1 else 3
    print("| Queue | Setting | From pickup to rescue, s | From kill -9 to rescue, s | Every run, from kill -9 |")
    print("| --- | --- | --- | --- | --- |")
    for contender, setting, lease, partitions in CASES:
        runs = [once(contender, lease, partitions) for _ in range(repeats)]
        cells = [f"{statistics.median(c):.1f} ({min(c):.1f}-{max(c):.1f})" for c in zip(*runs)]
        print(f"| {contender} | {setting} | {cells[0]} | {cells[1]} | "
              + ", ".join(f"{r[1]:.1f}" for r in runs) + " |", flush=True)
