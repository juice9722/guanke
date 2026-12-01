"""Render the single project document and report mechanical layout checks.

Contact sheets support human visual review; a successful run does not certify layout.
"""
import argparse
import hashlib
import json
from pathlib import Path

import fitz
from PIL import Image, ImageDraw


def check(report: Path, output: Path):
    output.mkdir(parents=True, exist_ok=True)
    source = report / "main.pdf"
    pages = []
    empty_pages = []
    with fitz.open(source) as document:
        for number, page in enumerate(document):
            if not page.get_text().strip():
                empty_pages.append(number + 1)
            pixmap = page.get_pixmap(matrix=fitz.Matrix(0.6, 0.6), alpha=False)
            picture = Image.frombytes("RGB", [pixmap.width, pixmap.height], pixmap.samples)
            ImageDraw.Draw(picture).text((12, 10), f"Project / {number + 1}", fill="red")
            pages.append(picture)
    if not pages:
        raise ValueError("Project document has no pages")
    width, height = pages[0].size
    for start in range(0, len(pages), 8):
        sheet = Image.new("RGB", (width * 4, height * 2), "#cccccc")
        for index, picture in enumerate(pages[start:start + 8]):
            sheet.paste(picture, ((index % 4) * width, (index // 4) * height))
        sheet.save(output / f"main-{start + 1}.png")
    log = (report / "main.log").read_text(encoding="utf-8", errors="replace")
    problems = [line for line in log.splitlines() if
                "Missing character:" in line or "Overfull" in line or "undefined" in line.lower()]
    result = {"file": str(source), "sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
              "pages": len(pages), "empty_text_pages": empty_pages, "log_problems": problems,
              "visual_review": "Required: inspect generated contact sheets and full-size pages"}
    (output / "check.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if problems or empty_pages:
        raise SystemExit("Document issues need review")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report-dir", type=Path, default=Path("artifacts/reports"))
    parser.add_argument("--output-dir", type=Path, default=Path("artifacts/pdf-review"))
    args = parser.parse_args()
    check(args.report_dir, args.output_dir)
