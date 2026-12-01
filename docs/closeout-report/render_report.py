"""Export DOCX with Microsoft Word, then render PDF pages with PyMuPDF."""

import argparse
import json
import os
from pathlib import Path
import subprocess

import pymupdf


def main():
    parser = argparse.ArgumentParser(
        description="Export a report to PDF and 150-DPI PNG pages on Windows."
    )
    parser.add_argument("docx", type=Path)
    parser.add_argument("output_dir", type=Path, help="New or empty output directory")
    args = parser.parse_args()
    source = args.docx.resolve()
    output_dir = args.output_dir.resolve()
    if os.name != "nt":
        parser.error("PDF export requires Windows and an installed Microsoft Word.")
    if not source.is_file() or source.suffix.lower() != ".docx":
        parser.error("Input must be an existing .docx file.")
    if output_dir.exists() and (not output_dir.is_dir() or any(output_dir.iterdir())):
        parser.error("Use a new or empty output directory to avoid mixing render results.")
    output_dir.mkdir(parents=True, exist_ok=True)
    output_pdf = output_dir / (source.stem + ".pdf")
    result = subprocess.run(
        ["powershell.exe", "-NoProfile", "-File",
         str(Path(__file__).with_name("export_word.ps1")),
         "-InputDocx", str(source), "-OutputPdf", str(output_pdf)],
        capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=90,
    )
    if result.returncode or not output_pdf.is_file():
        raise RuntimeError("Microsoft Word PDF export failed:\n" + result.stdout + result.stderr)

    pages = []
    with pymupdf.open(output_pdf) as document:
        for number, page in enumerate(document, start=1):
            image = page.get_pixmap(dpi=150, colorspace=pymupdf.csRGB, alpha=False)
            filename = f"page-{number}.png"
            image.save(output_dir / filename)
            pages.append({"file": filename, "width": image.width, "height": image.height})
    summary = {"source": str(source), "pdf": output_pdf.name, "dpi": 150,
               "page_count": len(pages), "pages": pages,
               "pdf_export": "Microsoft Word", "rasterizer": "PyMuPDF",
               "pymupdf_version": pymupdf.VersionBind}
    (output_dir / "render.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"Rendered {len(pages)} pages at 150 DPI using Microsoft Word and PyMuPDF.")


if __name__ == "__main__":
    main()
