"""Build the formal project document and its embedded TikZ diagrams."""
import argparse
import subprocess
from pathlib import Path


def build(latexmk: str, output_dir: Path | None):
    root = Path(__file__).resolve().parents[1]
    report = root / "docs/report"
    command = [latexmk, "-xelatex", "-interaction=nonstopmode", "-halt-on-error"]
    if output_dir is not None:
        output_dir.mkdir(parents=True, exist_ok=True)
        command.append(f"-outdir={output_dir.resolve().as_posix()}")
    subprocess.run([*command, "main.tex"], cwd=report, check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--latexmk", default="latexmk")
    parser.add_argument("--output-dir", type=Path)
    args = parser.parse_args()
    build(args.latexmk, args.output_dir)
