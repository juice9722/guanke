import hashlib
import io
import json
import urllib.request
import zipfile
from pathlib import Path

URL = (
    "https://download.openmmlab.com/mmpose/v1/projects/rtmo/onnx_sdk/"
    "rtmo-s_8xb32-600e_body7-640x640-dac2bf74_20231211.zip"
)
root = Path(__file__).resolve().parents[1]
with urllib.request.urlopen(URL, timeout=60) as response:
    archive = response.read()
with zipfile.ZipFile(io.BytesIO(archive)) as package:
    names = [name for name in package.namelist() if name.endswith(".onnx")]
    if len(names) != 1:
        raise ValueError("Expected exactly one ONNX model")
    model = package.read(names[0])
expected_hash = "d0703d40d19f3921da51ae725402d5fdae4d2478c7442072d3101bd396f370d8"
if hashlib.sha256(model).hexdigest() != expected_hash:
    raise ValueError("RTMO weight checksum differs from the pinned baseline")
destination = root / "models"
destination.mkdir(exist_ok=True)
(destination / "rtmo-s.onnx").write_bytes(model)
(destination / "rtmo-manifest.json").write_text(
    json.dumps(
        {
            "url": URL,
            "sha256": hashlib.sha256(model).hexdigest(),
            "upstream": "https://github.com/open-mmlab/mmpose",
            "checkpoint": "rtmo-s_8xb32-600e_body7-640x640-dac2bf74_20231211",
        },
        indent=2,
    ),
    encoding="utf-8",
)
print("RTMO model ready:", destination / "rtmo-s.onnx")
