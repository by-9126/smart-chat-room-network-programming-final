"""Fetch the licensed Jigsaw training archive without committing it to Git."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
from urllib.request import Request, urlopen


REPOSITORY = "Heliosoph/Jigsaw-Toxic-Comments"
DEFAULT_REVISION = "main"
DEFAULT_URL = "https://huggingface.co/datasets/{repo}/resolve/{revision}/train.csv.gz"


def download(output: Path, revision: str) -> str:
    url = DEFAULT_URL.format(repo=REPOSITORY, revision=revision)
    request = Request(url, headers={"User-Agent": "smart-chat-moderation/1.0"})
    output.parent.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256()
    try:
        with urlopen(request, timeout=30) as response, output.open("wb") as target:
            if response.status != 200:
                raise RuntimeError(f"Dataset download failed: HTTP {response.status}")
            while chunk := response.read(1024 * 1024):
                target.write(chunk)
                digest.update(chunk)
    except Exception:
        output.unlink(missing_ok=True)
        raise
    sha256 = digest.hexdigest()
    output.with_suffix(output.suffix + ".sha256").write_text(f"{sha256}  {output.name}\n", encoding="utf-8")
    source_manifest = {
        "repository": REPOSITORY,
        "revision": revision,
        "url": url,
        "sha256": sha256,
        "license": "CC0-1.0 dataset; Wikipedia source comments CC BY-SA 3.0",
    }
    output.with_suffix(output.suffix + ".source.json").write_text(
        json.dumps(source_manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return sha256


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=Path("data/source/train.csv.gz"))
    parser.add_argument("--revision", default=os.environ.get("JIGSAW_DATASET_REVISION", DEFAULT_REVISION),
                        help="Hugging Face revision; set to a commit hash for repeatable downloads")
    args = parser.parse_args()
    sha = download(args.output, args.revision)
    print(f"Saved {args.output} (SHA-256 {sha})")


if __name__ == "__main__":
    main()
