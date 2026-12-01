"""Delivery integrity controls use synthetic temporary files only."""
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

SPEC = importlib.util.spec_from_file_location("delivery", Path(__file__).parents[1] / "scripts/package_delivery.py")
delivery = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(delivery)


class DeliveryTest(unittest.TestCase):
    def test_archive_destinations_cannot_escape(self):
        for name in ("../data", "/data", "C:/data", "a\\b", ""):
            with self.subTest(name=name), self.assertRaises(ValueError):
                delivery.safe_relative(name)

    def test_build_environment_and_secrets_excluded(self):
        root = Path("sample")
        for name in ("backend/target/app.jar", "android/local.properties", "backend/.env"):
            self.assertFalse(delivery.include_source(root / name, root))
        for name in ("ai/model.pt", "backend/password.pem", "ai/recording.mp4"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                delivery.include_source(root / name, root)
        self.assertTrue(delivery.include_source(root / "backend/src/Main.java", root))

    def test_snapshot_has_exact_hashed_source(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "README.md").write_text("synthetic", encoding="utf-8")
            manifest = delivery.snapshot(root, root / "source.zip")
            self.assertEqual(len(manifest["files"]), 1)
            with zipfile.ZipFile(root / "source.zip") as archive:
                self.assertEqual(archive.read("README.md"), b"synthetic")
                self.assertEqual(manifest, json.loads(archive.read("SOURCE-MANIFEST.json")))

    def test_only_reviewed_evidence_and_portable_tools_are_retained(self):
        root = Path("sample")
        for name in (
            "docs/evidence/acceptance/current-code/verify.log",
            "docs/evidence/acceptance/cloud/console.png",
            "scripts/course_demo/demo.py",
            "scripts/cloud_web_smoke.py",
            "backend/data/classroom.mv.db",
            "backend/data/media/upload.jpg",
            "ai/classroom_ai.egg-info/SOURCES.txt",
        ):
            with self.subTest(name=name):
                self.assertFalse(delivery.include_source(root / name, root))
        self.assertTrue(delivery.include_source(root / "docs/evidence/acceptance/README.md", root))
        self.assertTrue(delivery.include_source(root / "backend/src/main/resources/db/migration/V1__schema.sql", root))
        with self.assertRaises(ValueError):
            delivery.include_source(root / "docs/evidence/acceptance/private.key", root)

    def test_wrong_artifact_digest_fails_before_creating_output(self):
        with tempfile.TemporaryDirectory() as directory:
            parent = Path(directory)
            root = parent / "repo"
            root.mkdir()
            artifact = parent / "report.pdf"
            artifact.write_bytes(b"synthetic")
            plan = {"output": str(parent / "delivery"), "zip_output": str(parent / "delivery.zip"),
                    "artifacts": [{"source": str(artifact), "target": "report.pdf", "sha256": "0" * 64}]}
            with self.assertRaises(ValueError):
                delivery.package(plan, root)
            self.assertFalse((parent / "delivery").exists())

    def test_duplicate_artifact_destination_rejected(self):
        plan = {"output": "not-existing-delivery", "zip_output": "not-existing-delivery.zip",
                "artifacts": [{"target": "report.pdf"}, {"target": "report.pdf"}]}
        with self.assertRaises(ValueError):
            delivery.package(plan, Path("unrelated-repo").resolve())

    def test_package_roundtrip_verifies_manifest_and_preserves_existing(self):
        with tempfile.TemporaryDirectory() as directory:
            parent = Path(directory)
            root = parent / "repo"
            root.mkdir()
            (root / "README.md").write_text("synthetic", encoding="utf-8")
            artifact = parent / "report.pdf"
            artifact.write_bytes(b"synthetic pdf")
            plan = {"output": str(parent / "delivery"), "zip_output": str(parent / "delivery.zip"),
                    "artifacts": [{"source": str(artifact), "target": "文档/report.pdf",
                                   "sha256": hashlib.sha256(artifact.read_bytes()).hexdigest()}]}
            delivery.package(plan, root)
            with zipfile.ZipFile(parent / "delivery.zip") as archive:
                self.assertIsNone(archive.testzip())
                manifest = json.loads(archive.read("manifest.json"))
                for name, record in manifest["files"].items():
                    self.assertEqual(hashlib.sha256(archive.read(name)).hexdigest(), record["sha256"])
            with self.assertRaises(ValueError):
                delivery.package(plan, root)

    def test_flat_submission_contains_only_requested_files(self):
        with tempfile.TemporaryDirectory() as directory:
            parent = Path(directory)
            root = parent / "repo"
            root.mkdir()
            artifact = parent / "report.pdf"
            artifact.write_bytes(b"synthetic pdf")
            plan = {"output": str(parent / "delivery"), "zip_output": str(parent / "delivery.zip"),
                    "source_target": "观课源码.zip", "include_manifest": False,
                    "artifacts": [{"source": str(artifact), "target": "观课项目文档.pdf",
                                   "sha256": delivery.digest(artifact)}]}
            delivery.package(plan, root)
            with zipfile.ZipFile(parent / "delivery.zip") as archive:
                self.assertEqual(set(archive.namelist()), {"观课源码.zip", "观课项目文档.pdf"})


if __name__ == "__main__":
    unittest.main()
