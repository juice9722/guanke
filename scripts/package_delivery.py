"""Package reviewed final artifacts and a hash-indexed working-tree source snapshot.

The JSON plan supplies output/zip_output and artifacts [{source,target,sha256}].
Packaging verifies integrity, not test quality; review the referenced evidence first.
"""
import argparse
import hashlib
import json
import re
import shutil
import tempfile
import zipfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parents[1]
SOURCE_DIRS = ("backend", "android", "ai", "scripts", "deploy", "tests", "docs", ".github")
ROOT_FILES = ("README.md", "AGENTS.md", ".env.example", ".gitignore", ".gitattributes", ".dockerignore")
COMPOSE_FILES = ("compose.yml", "compose.three-class.yml", "compose.https.yml")
SKIP_DIRS = {"target", "build", ".gradle", ".idea", "node_modules", "__pycache__", ".pytest_cache",
             ".ruff_cache", ".venv", ".git", ".tools", "artifacts", "private", "models", "weights",
             "recordings", "signing"}
SKIP_SUFFIXES = {".pyc", ".class", ".aux", ".bbl", ".bcf", ".blg", ".fls", ".fdb_latexmk",
                 ".log", ".out", ".toc", ".synctex", ".apk", ".docx"}
PRIVATE_SUFFIXES = {".key", ".pem", ".p12", ".pfx", ".jks", ".keystore", ".dpapi",
                    ".pt", ".pth", ".ckpt", ".npz", ".npy", ".onnx", ".safetensors", ".pkl",
                    ".mp4", ".avi", ".mov", ".mkv", ".mp3", ".wav"}
SOURCE_EVIDENCE = {
    "docs/evidence/acceptance/README.md",
    "docs/evidence/acceptance/delivery/source-verification.md",
    "docs/evidence/acceptance/ai/validation-summary.json",
    "docs/evidence/acceptance/performance/release-0.4.36/summary.json",
}
SOURCE_SCRIPTS = {
    "benchmark_teaching.py", "build_docs.py", "check_pdfs.py", "ci.sh",
    "fetch_rtmo.py", "generate_api_checks.py", "package_delivery.py",
    "run_jmeter.py", "verify_accounts.py",
    "verify_containers.py", "prepare_android_release.py",
}
SOURCE_DEPLOY = {
    "nginx-https.conf", "nginx-acme.conf", "issue-admin-registration-code.sh",
    "guanke-certificate-renew.timer", "guanke-certificate-renew.service",
}
SECRET_PATTERNS = {
    "private key": rb"-----BEGIN (?:[A-Z0-9]+ )?PRIVATE KEY-----",
    "access key": rb"(?<![A-Za-z0-9])(?:AKIA|ASIA)[A-Z0-9]{16}(?![A-Za-z0-9])|"
                  rb"(?<![A-Za-z0-9])LTAI[A-Za-z0-9]{16,24}(?![A-Za-z0-9])",
    "access token": rb"(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{40,}|"
                    rb"eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{12,}\.[A-Za-z0-9_-]{16,})",
}


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def safe_relative(name):
    path = PurePosixPath(name)
    if not name or path.is_absolute() or ".." in path.parts or "\\" in name or ":" in name:
        raise ValueError(f"Unsafe archive path: {name}")
    return path


def include_source(path, root):
    relative = path.relative_to(root)
    lower = path.name.lower()
    parts = tuple(part.lower() for part in relative.parts)
    suffix = path.suffix.lower()
    if any(part in SKIP_DIRS or part.endswith(".egg-info") for part in parts):
        return False
    if parts[:2] in {("backend", "data"), ("backend", "logs"), ("backend", "uploads")}:
        return False
    if suffix in {".db", ".sqlite", ".sqlite3", ".hprof", ".tmp", ".bak", ".dump"}:
        return False
    if lower == "local.properties" or lower.startswith(".env") and lower != ".env.example":
        return False
    if suffix in PRIVATE_SUFFIXES or lower.endswith((".sql.gz", ".run.xml")):
        raise ValueError(f"Private material in source selection: {relative}")
    if lower in {"id_rsa", "id_ed25519"} or "private-accounts" in lower:
        raise ValueError(f"Credential file in source selection: {relative}")
    if suffix in SKIP_SUFFIXES or suffix == ".pdf" or lower in {".coverage", "coverage.xml", "test-results.xml"}:
        return False
    if parts[:2] == ("docs", "evidence"):
        return relative.as_posix() in SOURCE_EVIDENCE
    if parts[0] == "scripts":
        return (parts[:2] == ("scripts", "training") and len(parts) == 3
                and suffix in {".py", ".json", ".md"}) or (len(parts) == 2 and (
                    lower in SOURCE_SCRIPTS or lower.startswith("test_") and suffix == ".cjs"))
    if parts[0] == "deploy":
        return len(parts) == 2 and lower in SOURCE_DEPLOY
    return True


def source_files(root):
    files = [root / name for name in (*ROOT_FILES, *COMPOSE_FILES) if (root / name).is_file()]
    for name in SOURCE_DIRS:
        files.extend(path for path in (root / name).rglob("*") if path.is_file() and include_source(path, root))
    for path in files:
        if path.is_symlink() or not path.resolve().is_relative_to(root.resolve()):
            raise ValueError(f"Source link escapes snapshot: {path}")
    return sorted(set(files))


def snapshot(root, target):
    records = []
    with zipfile.ZipFile(target, "x", zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for path in source_files(root):
            name = path.relative_to(root).as_posix()
            safe_relative(name)
            content = path.read_bytes()
            for kind, pattern in SECRET_PATTERNS.items():
                if re.search(pattern, content):
                    raise ValueError(f"Potential {kind} in {name}")
            record = {"path": name, "bytes": len(content), "sha256": hashlib.sha256(content).hexdigest()}
            records.append(record)
            archive.writestr(name, content)
        encoded = json.dumps(records, ensure_ascii=False, sort_keys=True).encode("utf-8")
        manifest = {"snapshot_kind": "working-tree", "tree_sha256": hashlib.sha256(encoded).hexdigest(),
                    "files": records}
        archive.writestr("SOURCE-MANIFEST.json", json.dumps(manifest, ensure_ascii=False, indent=2))
    for record in records:
        if digest(root / record["path"]) != record["sha256"]:
            raise ValueError(f"Source changed while packaging: {record['path']}")
    with zipfile.ZipFile(target) as archive:
        if archive.testzip() is not None:
            raise ValueError("Source archive CRC failed")
    return manifest


def package(plan, root=ROOT):
    output, zip_output = Path(plan["output"]).resolve(), Path(plan["zip_output"]).resolve()
    if output.exists() or zip_output.exists():
        raise ValueError("Choose fresh output paths; existing submissions are preserved")
    if zip_output.is_relative_to(output) or output.is_relative_to(root):
        raise ValueError("Put the delivery directory outside the repository and the ZIP beside it")
    artifacts = plan["artifacts"]
    source_target = str(safe_relative(plan.get("source_target", "源码/观课源码.zip")))
    include_manifest = plan.get("include_manifest", True)
    if not isinstance(include_manifest, bool) or source_target == "manifest.json":
        raise ValueError("Invalid submission layout")
    targets = [str(safe_relative(item["target"])) for item in artifacts]
    if len(set(targets)) != len(targets) or "manifest.json" in targets or source_target in targets:
        raise ValueError("Duplicate or reserved artifact destination")
    for item in artifacts:
        if not re.fullmatch(r"[0-9a-f]{64}", item["sha256"]) or digest(Path(item["source"])) != item["sha256"]:
            raise ValueError(f"Artifact differs from reviewed hash: {item['target']}")
    output.parent.mkdir(parents=True, exist_ok=True)
    zip_output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="guanke-delivery-", dir=output.parent) as temporary:
        staging = Path(temporary)
        (staging / source_target).parent.mkdir(parents=True, exist_ok=True)
        source = snapshot(root, staging / source_target)
        for item in artifacts:
            destination = staging / item["target"]
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(item["source"], destination)
            if digest(destination) != item["sha256"]:
                raise ValueError(f"Copy digest mismatch: {item['target']}")
        files = {path.relative_to(staging).as_posix(): {"bytes": path.stat().st_size, "sha256": digest(path)}
                 for path in sorted(staging.rglob("*")) if path.is_file()}
        manifest = {"schema": "guanke-final-delivery-v3", "created_utc": datetime.now(timezone.utc).isoformat(),
                    "source_kind": "working-tree snapshot (includes uncommitted changes)",
                    "source_tree_sha256": source["tree_sha256"], "source_file_count": len(source["files"]),
                    "verification": plan.get("verification", {}), "files": files}
        if include_manifest:
            (staging / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
        with zipfile.ZipFile(zip_output, "x", zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
            for path in sorted(staging.rglob("*")):
                if path.is_file():
                    archive.write(path, path.relative_to(staging).as_posix())
        with zipfile.ZipFile(zip_output) as archive:
            expected = set(files) | ({"manifest.json"} if include_manifest else set())
            if archive.testzip() is not None or set(archive.namelist()) != expected:
                raise ValueError("Delivery archive integrity check failed")
            for name, record in files.items():
                if hashlib.sha256(archive.read(name)).hexdigest() != record["sha256"]:
                    raise ValueError(f"Archive digest mismatch: {name}")
        shutil.copytree(staging, output)
    print(json.dumps({"output": str(output), "zip": str(zip_output), "zip_sha256": digest(zip_output),
                      "source_files": len(source["files"])}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--plan", type=Path, required=True)
    arguments = parser.parse_args()
    package(json.loads(arguments.plan.read_text(encoding="utf-8-sig")))
