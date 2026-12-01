"""Verify identities and consecutive Bearer workloads using synthetic test accounts."""

import argparse
import asyncio
import json
import os
import subprocess
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path

import httpx


async def verify(base_url: str, output: Path, rounds: int = 1,
                 jfr_pid: int | None = None, jcmd: str = "jcmd", keepalive: int = 20) -> dict:
    if not 1 <= rounds <= 10:
        raise ValueError("rounds must be between 1 and 10")
    if not 0 <= keepalive <= 60:
        raise ValueError("keepalive must be between 0 and 60")
    prefix = "probe_" + uuid.uuid4().hex[:8]
    password = "synthetic-account-password"
    measurements = []
    async with httpx.AsyncClient(base_url=base_url, timeout=30,
                                limits=httpx.Limits(max_connections=60,
                                                   max_keepalive_connections=keepalive)) as client:
        teacher = await client.post("/api/auth/login", json={
            "username": "teacher", "password": os.environ["TEACHER_PASSWORD"]})
        teacher.raise_for_status()
        teacher_headers = {"Authorization": "Bearer " + teacher.json()["token"]}
        created = await client.post("/api/classrooms", headers=teacher_headers,
                                    json={"name": "Synthetic account verification", "expectedStudents": 60})
        created.raise_for_status()
        room = created.json()["id"]
        identities = []
        for index in range(60):
            credentials = {"username": f"{prefix}_{index}", "password": password}
            response = await client.post("/api/auth/register", json=credentials)
            assert response.status_code == 201, response.status_code
            response = await client.post("/api/auth/login", json=credentials)
            response.raise_for_status()
            headers = {"Authorization": "Bearer " + response.json()["token"]}
            identities.append((credentials, headers))
            response = await client.get("/api/me", headers=headers)
            assert response.json()["username"] == credentials["username"]

        if jfr_pid is not None:
            output.parent.mkdir(parents=True, exist_ok=True)
            subprocess.run([jcmd, str(jfr_pid), "JFR.start", "name=bearer-workload",
                            "settings=profile", f"filename={output.with_suffix('.jfr').resolve()}"],
                           check=True, timeout=15)

        async def workload(index, headers, round_index):
            for operation in range(10):
                started = time.perf_counter()
                try:
                    if operation % 2 == 0:
                        response = await client.post(f"/api/classrooms/{room}/feedback", headers=headers,
                                                     json={"emoji": "CONFUSED"})
                    else:
                        response = await client.get("/api/me/feedback?size=20", headers=headers)
                    status = response.status_code
                except httpx.HTTPError:
                    status = 0
                measurements.append({"client": index, "round": round_index,
                                     "operation": operation, "status": status,
                                     "seconds": time.perf_counter() - started})

        workload_started_at = datetime.now(timezone.utc).isoformat()
        try:
            for round_index in range(rounds):
                await asyncio.gather(*(workload(index, headers, round_index)
                                       for index, (_, headers) in enumerate(identities)))
        finally:
            if jfr_pid is not None:
                subprocess.run([jcmd, str(jfr_pid), "JFR.stop", "name=bearer-workload"],
                               check=True, timeout=15)
        credentials, headers = identities[0]
        history = await client.get("/api/me/feedback?size=50&username=student", headers=headers)
        history.raise_for_status()
        assert len(history.json()["items"]) == min(5 * rounds, 50)
        assert all(row["username"] == credentials["username"] for row in history.json()["items"])
        forbidden = await client.post("/api/classrooms", headers=headers,
                                      json={"name": "forbidden", "expectedStudents": 30})
        assert forbidden.status_code == 403
        changed = await client.post("/api/me/password", headers=headers,
                                   json={"oldPassword": password, "newPassword": password + "-changed"})
        changed.raise_for_status()
        assert (await client.get("/api/me", headers=headers)).status_code == 401
        credentials["password"] = password + "-changed"
        replacement = await client.post("/api/auth/login", json=credentials)
        replacement.raise_for_status()
        identities[0] = (credentials, {"Authorization": "Bearer " + replacement.json()["token"]})
        for _, headers in identities:
            (await client.post("/api/auth/logout", headers=headers)).raise_for_status()
        (await client.post("/api/auth/logout", headers=teacher_headers)).raise_for_status()
    times = sorted(item["seconds"] for item in measurements)
    failures = sum(not 200 <= item["status"] < 300 for item in measurements)
    p95 = times[int(len(times) * .95) - 1]
    report = {"recorded_at": datetime.now(timezone.utc).isoformat(), "clients": 60,
              "workload_started_at": workload_started_at, "rounds": rounds,
              "jfr_enabled": jfr_pid is not None,
              "max_connections": 60, "max_keepalive_connections": keepalive,
              "requests": len(measurements), "failures": failures, "p95_seconds": p95,
              "target_met": failures == 0 and p95 <= 1,
              "scope": "synthetic distinct accounts; consecutive Bearer feedback/history; login excluded",
              "account_checks": ["registration", "private history", "teacher operation denied",
                                 "password change revokes old token", "new login", "logout"],
              "measurements": measurements}
    report["round_results"] = []
    for index in range(rounds):
        samples = [row for row in measurements if row["round"] == index]
        latencies = sorted(row["seconds"] for row in samples)
        report["round_results"].append({"round": index, "requests": len(samples),
                                        "failures": sum(not 200 <= row["status"] < 300 for row in samples),
                                        "p95_seconds": latencies[int(len(samples) * .95) - 1]})
    report["target_met"] = failures == 0 and all(row["p95_seconds"] <= 1 for row in report["round_results"])
    report["target_policy"] = "Every 600-request round must meet P95 <= 1 second; no failed requests"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2), encoding="utf-8")
    assert failures == 0, f"{failures} workload requests failed; see report"
    print(json.dumps({key: value for key, value in report.items() if key != "measurements"}, indent=2))
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:18080")
    parser.add_argument("--output", type=Path, default=Path("artifacts/accounts-load.json"))
    parser.add_argument("--rounds", type=int, default=1)
    parser.add_argument("--jfr-pid", type=int)
    parser.add_argument("--jcmd", default="jcmd")
    parser.add_argument("--keepalive", type=int, default=20)
    args = parser.parse_args()
    asyncio.run(verify(args.base_url, args.output, args.rounds, args.jfr_pid, args.jcmd, args.keepalive))
