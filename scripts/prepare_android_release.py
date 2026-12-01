"""Verify the Android release and assemble the files served by Nginx."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory


MAX_APK_BYTES = 64 * 1024 * 1024
PACKAGE = "edu.ustc.classroom.android"
BADGING = re.compile(r"^package: name='([^']+)' versionCode='([1-9][0-9]{0,9})' versionName='([^']+)'.*$", re.M)
CERTIFICATE = re.compile(r"^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})\s*$", re.M)


def tool_output(*command):
    result = subprocess.run(command, check=True, capture_output=True, encoding="utf-8", timeout=60)
    return result.stdout


def prepare(apk, build_tools, java, expected_certificate, output):
    aapt = build_tools / ("aapt.exe" if (build_tools / "aapt.exe").is_file() else "aapt")
    signing_tool = build_tools / "lib/apksigner.jar"
    if not re.fullmatch("[a-f0-9]{64}", expected_certificate):
        raise ValueError("Expected a lower-case, 64-character signing-certificate SHA-256.")
    if output.exists():
        raise FileExistsError(output)

    with TemporaryDirectory(prefix=".android-release-", dir=output.parent) as directory:
        staged = Path(directory) / "files"
        staged.mkdir()
        latest = staged / "guanke.apk"
        size = apk.stat().st_size
        if not 0 < size <= MAX_APK_BYTES:
            raise ValueError("The APK must be between 1 byte and 64 MiB.")
        shutil.copyfile(apk, latest)
        if latest.stat().st_size != size:
            raise ValueError("The APK size changed during staging.")

        signing = tool_output(java, "-jar", str(signing_tool), "verify", "--print-certs", str(latest))
        if CERTIFICATE.findall(signing) != [expected_certificate]:
            raise ValueError("The APK does not use the expected single signing certificate.")
        package = BADGING.search(tool_output(str(aapt), "dump", "badging", str(latest)))
        if not package:
            raise ValueError("Could not read the APK application ID and version.")
        application_id, code, name = package.groups()
        version_code = int(code)
        if (application_id != PACKAGE or version_code > 2_147_483_647 or len(name) > 30
                or not re.fullmatch(r"[0-9]+(?:\.[0-9]+){1,3}", name)):
            raise ValueError("The APK application ID or version does not match the update contract.")
        with latest.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()

        shutil.copyfile(latest, staged / f"guanke-{version_code}.apk")
        metadata = {"versionCode": version_code, "versionName": name, "sizeBytes": size, "sha256": digest}
        (staged / "guanke-update.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8", newline="\n")
        staged.rename(output)
    return metadata


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--certificate-sha256", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--java", default="java")
    options = parser.parse_args()
    try:
        metadata = prepare(options.apk.resolve(), options.build_tools.resolve(), options.java,
                           options.certificate_sha256, options.output.resolve())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Android release preparation failed: {error}\n")
    print(json.dumps(metadata))


if __name__ == "__main__":
    main()
