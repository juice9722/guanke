"""Exercise a disposable Compose deployment, never a user's existing database."""

import argparse
import hashlib
import io
import json
import os
import subprocess
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path

import httpx
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/system"
OUT.mkdir(parents=True, exist_ok=True)
EVENTS = []


def record(name, **details):
    EVENTS.append(
        {"name": name, "at": datetime.now(timezone.utc).isoformat(), **details}
    )
    (OUT / "verification.json").write_text(
        json.dumps(EVENTS, indent=2), encoding="utf-8"
    )
    print(name, details, flush=True)


def command(*args, check=True):
    return subprocess.run(args, cwd=ROOT, check=check, capture_output=True, text=True)


def compose(*args, check=True):
    return command("docker", "compose", *args, check=check)


def wait_health(client, seconds=180):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            response = client.get("/actuator/health")
            if response.status_code == 200 and response.json()["status"] == "UP":
                return
        except httpx.HTTPError:
            pass
        time.sleep(2)
    raise TimeoutError("Backend health did not recover")


def wait_task(client, identifier, expected, seconds=150):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        response = client.get(f"/api/tasks/{identifier}")
        response.raise_for_status()
        task = response.json()
        if task["status"] == expected:
            return task
        time.sleep(1)
    raise AssertionError(f"Expected {expected}: {task}")


def main(minutes):
    if os.environ.get("COMPOSE_PROJECT_NAME") != "classroom-verification":
        raise RuntimeError(
            "This destructive recovery test requires its isolated Compose project"
        )
    teacher = ("teacher", os.environ["TEACHER_PASSWORD"])
    student = ("student", os.environ["STUDENT_PASSWORD"])
    with httpx.Client(
        base_url="http://127.0.0.1:8080", auth=teacher, timeout=30
    ) as client:
        wait_health(client)
        version = compose("exec", "-T", "mysql", "mysql", "--version").stdout.strip()
        record(
            "mysql-compose-startup",
            version=version,
            revision=os.environ.get("GITHUB_SHA"),
        )
        response = client.post(
            "/api/classrooms",
            json={"name": "Synthetic environment verification", "expectedStudents": 60},
        )
        response.raise_for_status()
        classroom = response.json()["id"]
        image = io.BytesIO()
        Image.new("RGB", (640, 480), "white").save(image, format="PNG")
        fixture = image.getvalue()

        def submit(key=None):
            response = client.post(
                f"/api/classrooms/{classroom}/tasks",
                headers={"Idempotency-Key": key or str(uuid.uuid4())},
                files={"file": ("synthetic-empty.png", fixture, "image/png")},
            )
            assert response.status_code == 202, response.text
            return response.json()["id"]

        key = str(uuid.uuid4())
        identifier = submit(key)
        assert submit(key) == identifier
        task = wait_task(client, identifier, "SUCCEEDED")
        assert task["result"]["summary"]["head_up_rate"] is None
        record(
            "real-rtmo-synthetic-empty-image",
            task_id=identifier,
            idempotency=True,
            no_classroom_accuracy_claim=True,
        )
        for filename, payload in [("empty.png", b""), ("broken.png", b"not an image")]:
            response = client.post(
                f"/api/classrooms/{classroom}/tasks",
                headers={"Idempotency-Key": str(uuid.uuid4())},
                files={"file": (filename, payload)},
            )
            assert 400 <= response.status_code < 500, response.text
        assert client.get(f"/api/tasks/{identifier}", auth=student).status_code == 403
        record("invalid-media-and-permissions", passed=True)

        compose("stop", "ai")
        failed = submit()
        failure = wait_task(client, failed, "FAILED")
        assert failure["errorCode"]
        compose("start", "ai")
        time.sleep(15)
        response = client.post(f"/api/tasks/{failed}/retry")
        response.raise_for_status()
        wait_task(client, failed, "SUCCEEDED")
        record("ai-outage-retry", task_id=failed)

        compose("restart", "backend", "mysql")
        wait_health(client)
        wait_task(client, identifier, "SUCCEEDED")
        assert client.get(f"/api/classrooms/{classroom}/export").status_code == 200
        record("database-and-backend-restart", persisted_task=identifier)

        compose("pause", "ai")
        interrupted = submit()
        wait_task(client, interrupted, "RUNNING")
        backend_id = compose("ps", "-a", "-q", "backend").stdout.strip()
        assert backend_id and "\n" not in backend_id
        try:
            compose("kill", "-s", "SIGKILL", "backend")
        finally:
            compose("unpause", "ai")
            # Restart the killed container without Compose's transient dependency-health gate.
            command("docker", "start", backend_id)
        wait_health(client)
        recovered = wait_task(client, interrupted, "FAILED", seconds=230)
        assert recovered["errorCode"] == "WORKER_INTERRUPTED", recovered
        client.post(f"/api/tasks/{interrupted}/retry").raise_for_status()
        wait_task(client, interrupted, "SUCCEEDED")
        record("inflight-worker-kill-recovery", task_id=interrupted)

        compose("stop", "mysql")
        try:
            response = client.get("/api/classrooms")
            assert response.status_code >= 500, response.text
            outage_status = response.status_code
        except httpx.TimeoutException:
            outage_status = "client-timeout-with-no-success"
        finally:
            compose("start", "mysql")
        wait_health(client)
        wait_task(client, identifier, "SUCCEEDED")
        record("live-database-outage-recovery", outage_response=outage_status)

        backup = OUT / "backup"
        result = command(
            "pwsh",
            "-NoProfile",
            "-File",
            "scripts/backup.ps1",
            "-OutputDirectory",
            str(backup),
        )
        (OUT / "backup.log").write_text(result.stdout + result.stderr, encoding="utf-8")
        wait_health(client)
        before = client.get(f"/api/classrooms/{classroom}/export").content
        response = client.post(
            f"/api/classrooms/{classroom}/feedback",
            auth=student,
            json={"emoji": "NEED_HELP"},
        )
        response.raise_for_status()
        assert client.get(f"/api/classrooms/{classroom}/export").content != before
        dump = next(backup.glob("*.sql"))
        media = next(backup.glob("media-*"))
        result = command(
            "pwsh",
            "-NoProfile",
            "-File",
            "scripts/restore.ps1",
            "-DatabaseDump",
            str(dump),
            "-MediaDirectory",
            str(media),
            "-ReplaceExisting",
        )
        (OUT / "restore.log").write_text(
            result.stdout + result.stderr, encoding="utf-8"
        )
        wait_health(client)
        assert client.get(f"/api/classrooms/{classroom}/export").content == before
        wait_task(client, identifier, "SUCCEEDED")
        record(
            "backup-restore", sql_sha256=hashlib.sha256(dump.read_bytes()).hexdigest()
        )

        command(
            "pwsh", "-NoProfile", "-File", "scripts/deploy.ps1", "-Tag", "verification"
        )
        rollback = command(
            "pwsh",
            "-NoProfile",
            "-File",
            "scripts/deploy.ps1",
            "-Tag",
            "intentionally-missing",
            "-PreviousTag",
            "verification",
            check=False,
        )
        assert rollback.returncode != 0
        wait_health(client)
        wait_task(client, identifier, "SUCCEEDED")
        (OUT / "rollback.log").write_text(
            rollback.stdout + rollback.stderr, encoding="utf-8"
        )
        record("deployment-failure-rollback", restored="verification")

        command(
            "python", "scripts/benchmark.py", "--output", str(OUT / "api-load.json")
        )
        started = time.monotonic()
        completed = 0
        while time.monotonic() - started < minutes * 60:
            response = client.post(
                f"/api/classrooms/{classroom}/feedback",
                auth=student,
                json={"emoji": "ENGAGED"},
            )
            response.raise_for_status()
            wait_task(client, submit(), "SUCCEEDED")
            completed += 1
            stats = command(
                "docker", "stats", "--no-stream", "--format", "{{json .}}"
            ).stdout
            with (OUT / "resources.jsonl").open("a", encoding="utf-8") as output:
                output.write(
                    json.dumps(
                        {"elapsed_seconds": time.monotonic() - started, "stats": stats}
                    )
                    + "\n"
                )
            if completed % 5 == 0:
                print(f"Soak completed cycles: {completed}", flush=True)
            time.sleep(10)
        record(
            "sustained-synthetic-workload",
            elapsed_seconds=time.monotonic() - started,
            cycles=completed,
            failed_cycles=0,
            classroom_throughput_verified=False,
        )


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--soak-minutes", type=int, default=45)
    args = parser.parse_args()
    if not 1 <= args.soak_minutes <= 60:
        parser.error("soak-minutes must be 1..60")
    try:
        main(args.soak_minutes)
    except Exception as error:
        if isinstance(error, subprocess.CalledProcessError):
            (OUT / "failed-command.txt").write_text(
                (error.stdout or "") + (error.stderr or ""), encoding="utf-8"
            )
        record("failed", error=str(error))
        raise
