"""Run the course JMeter plan with disposable, explicitly synthetic feedback."""

import argparse
import base64
import csv
import json
import os
import subprocess
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

import httpx

parser = argparse.ArgumentParser()
parser.add_argument("--java", default="java")
parser.add_argument("--jmeter", type=Path, required=True)
parser.add_argument("--base", default="http://127.0.0.1:8080")
parser.add_argument("--output", type=Path, default=Path("artifacts/jmeter"))
args = parser.parse_args()
args.output.mkdir(parents=True, exist_ok=True)
with httpx.Client(base_url=args.base, timeout=30) as client:
    response = client.post(
        "/api/classrooms",
        auth=("teacher", os.environ["TEACHER_PASSWORD"]),
        json={
            "name": "JMeter synthetic feedback (not classroom evidence)",
            "expectedStudents": 60,
        },
    )
    response.raise_for_status()
    classroom = response.json()["id"]
server = urlsplit(args.base)
environment = os.environ.copy()
environment["JMETER_AUTHORIZATION"] = (
    "Basic "
    + base64.b64encode(("student:" + os.environ["STUDENT_PASSWORD"]).encode()).decode()
)
result_file = args.output / "samples.csv"
if result_file.exists():
    raise FileExistsError(
        "Choose a new output directory to preserve previous measurements"
    )
subprocess.run(
    [
        args.java,
        "-jar",
        str(args.jmeter),
        "-n",
        "-t",
        "tests/performance/classroom.jmx",
        "-l",
        str(result_file),
        "-j",
        str(args.output / "jmeter.log"),
        f"-Jhost={server.hostname}",
        f"-Jport={server.port or (443 if server.scheme == 'https' else 80)}",
        f"-Jprotocol={server.scheme}",
        f"-JclassroomId={classroom}",
        "-Jclients=60",
        "-Jrounds=5",
    ],
    env=environment,
    check=True,
)
with result_file.open(encoding="utf-8") as source:
    samples = list(csv.DictReader(source))
durations = sorted(float(row["elapsed"]) for row in samples)
failures = sum(row["success"].lower() != "true" for row in samples)
if len(samples) != 600:
    raise AssertionError(f"Expected 600 query/feedback samples, got {len(samples)}")
p95 = durations[int(len(durations) * 0.95) - 1]
report = {
    "recorded_at": datetime.now(timezone.utc).isoformat(),
    "tool": "Apache JMeter 5.6.3",
    "clients": 60,
    "samples": len(samples),
    "failures": failures,
    "p95_ms": p95,
    "target_p95_ms": 1000,
    "target_met": failures == 0 and p95 <= 1000,
    "fixture": "Shared prototype account; synthetic feedback; 1-second ramp-up",
}
(args.output / "summary.json").write_text(
    json.dumps(report, indent=2), encoding="utf-8"
)
print(json.dumps(report, indent=2))
if failures:
    raise SystemExit("JMeter detected unsuccessful requests")
