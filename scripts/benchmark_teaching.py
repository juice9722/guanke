"""Measure the versioned NFR-P01/P02 workload against a disposable local classroom."""

import argparse
import asyncio
import json
import math
import os
import platform
import re
import subprocess
import time
import uuid
from pathlib import Path

import httpx


def percentile(values, fraction):
    ordered = sorted(values)
    return ordered[max(0, math.ceil(len(ordered) * fraction) - 1)]


async def measure(base, output, database_label, clients=60, round_count=3, cycles=10, source_revision=None):
    if not base.startswith("http://127.0.0.1:"):
        raise ValueError("Use a disposable loopback service for synthetic account creation")
    run_id = uuid.uuid4().hex[:8]
    password = "Fxt-" + uuid.uuid4().hex[:10]
    async with httpx.AsyncClient(base_url=base, timeout=20,
                                 limits=httpx.Limits(max_connections=80, max_keepalive_connections=80)) as client:
        async def post(path, payload, headers=None, auth=None):
            response = await client.post(path, json=payload, headers=headers, auth=auth)
            response.raise_for_status()
            return response.json() if response.content else None

        teacher = await post("/api/auth/login", {"username": "teacher", "password": os.environ["TEACHER_PASSWORD"]})
        owner = {"Authorization": "Bearer " + teacher["token"]}
        group = await post("/api/teaching/groups", {"name": "性能合成班级 " + run_id}, owner)
        setup_slots = asyncio.Semaphore(2)

        async def prepare(index):
            async with setup_slots:
                credentials = {"username": f"load_{run_id}_{index}", "password": password}
                await post("/api/auth/register", credentials)
                session = await post("/api/auth/login", credentials)
                headers = {"Authorization": "Bearer " + session["token"]}
                await post("/api/teaching/join", {"code": group["joinCode"]}, headers)
                return headers

        students = await asyncio.gather(*(prepare(index) for index in range(clients)))
        lesson = await post(f"/api/teaching/groups/{group['id']}/lessons", {"name": "NFR-P01三轮验证"}, owner)
        path = f"/api/teaching/lessons/{lesson['id']}"
        await post(path + "/state", {"state": "LIVE"}, owner)
        for headers in students:
            response = await client.get(path, headers=headers)
            response.raise_for_status()

        rounds = []
        for round_id in range(round_count):
            observations = []

            async def student(headers, index):
                for cycle in range(cycles):
                    for action in range(5):
                        started = time.perf_counter()
                        status = 0
                        event_id = None
                        key = None
                        try:
                            if action == 0:
                                key = str(uuid.uuid4())
                                payload = {"kind": "FEELING", "code": ["ENGAGED", "CONFUSED", "BORED"][index % 3],
                                           "note": "性能合成数据", "requestKey": key}
                                response = await client.post(path + "/events", json=payload, headers=headers)
                            else:
                                response = await client.get(path, headers=headers)
                            status = response.status_code
                            response.raise_for_status()
                            data = response.json()
                            if action == 0:
                                event_id = data['id']
                        except (httpx.HTTPError, ValueError, KeyError, TypeError):
                            if 200 <= status < 300:
                                status = 0
                        observations.append({"route": "feedback" if action == 0 else "query",
                                             "milliseconds": (time.perf_counter() - started) * 1000,
                                             "status": status, "confirmed_event_id": event_id, "request_key": key})
                    await asyncio.sleep(1)

            started = time.perf_counter()
            await asyncio.gather(*(student(headers, i) for i, headers in enumerate(students)))
            latencies = [item["milliseconds"] for item in observations]
            failed = sum(not 200 <= item["status"] < 300 for item in observations)
            rounds.append({"round": round_id + 1, "requests": len(observations), "failed": failed,
                           "elapsed_seconds": time.perf_counter() - started,
                           "p95_ms": percentile(latencies, .95), "p99_ms": percentile(latencies, .99),
                           "by_route_p95_ms": {route: percentile([x["milliseconds"] for x in observations if x["route"] == route], .95)
                                               for route in ("feedback", "query")},
                           "observations": observations})
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_text(json.dumps({'status': 'IN_PROGRESS', 'clients': clients, 'rounds': rounds}), encoding='utf-8')
        result = {"protocol": "requirements-supplement-20260908 NFR-P01/P02",
                  "source": source_revision or subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
                  "os": platform.platform(), "logical_cpus": os.cpu_count(), "database": database_label,
                  "network": "loopback", "ai_worker": False, "clients": clients, "cycles": cycles,
                  "group_id": group["id"], "lesson_id": lesson["id"], "synthetic": True,
                  "warmup_queries": clients, "think_seconds": 1, "rounds": rounds,
                  "passed": all(r["p95_ms"] <= 1000 and r["failed"] == 0
                                and all(value <= 1000 for value in r["by_route_p95_ms"].values()) for r in rounds)}
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
        for headers in [owner, *students]:
            await post("/api/auth/logout", {}, headers)
        print(json.dumps({"passed": result["passed"], "rounds": [{k: v for k, v in r.items() if k != "observations"} for r in rounds]}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:18091")
    parser.add_argument("--output", type=Path, default=Path("artifacts/ui-040/performance.json"))
    parser.add_argument("--database-label", default="local H2 file")
    parser.add_argument("--clients", type=int, default=60)
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--cycles", type=int, default=10)
    parser.add_argument("--source-revision")
    args = parser.parse_args()
    if not 1 <= args.clients <= 240 or not 1 <= args.rounds <= 3 or not 1 <= args.cycles <= 10:
        parser.error('Clients 1–240, rounds 1–3, cycles 1–10 are required')
    if args.source_revision and not re.fullmatch('[a-f0-9]{40}', args.source_revision):
        parser.error('Source revision must be a full commit SHA')
    asyncio.run(measure(args.base, args.output, args.database_label, args.clients, args.rounds, args.cycles, args.source_revision))
