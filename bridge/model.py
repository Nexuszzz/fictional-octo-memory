"""Fetch the open model, once. No account and no key are needed.

    python -m bridge.model models          the ear: Qwen3.5 0.8B, 533 MB
    python -m bridge.model models --eyes   the eyes as well: Qwen3.5 2B, 1.9 GB

Both are by the Qwen team, licence Apache 2.0, packed by Unsloth, and come from Docker Hub (ai/qwen3.5). Every file is
checked against the fingerprint below, so nobody can slip in another one.
"""
from __future__ import annotations

import hashlib
import sys
from pathlib import Path

import httpx

REPO = "ai/qwen3.5"
EAR = {"ear.gguf": "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"}
EYES = {"eyes.gguf": "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223", "eyes-mmproj.gguf": "7035e9cb8d7c6a9681d07eef9a364783e86ea4cd73faab2eabb4f43a101830c7"}


def fetch(http: httpx.Client, name: str, want: str, folder: Path) -> None:
    path, part, sha = folder / name, folder / (name + ".part"), hashlib.sha256()
    if path.exists():
        return print(f"{name} is already there")
    token = http.get("https://auth.docker.io/token", params={"service": "registry.docker.io", "scope": f"repository:{REPO}:pull"}).raise_for_status().json()["token"]
    with http.stream("GET", f"https://registry-1.docker.io/v2/{REPO}/blobs/sha256:{want}", headers={"Authorization": f"Bearer {token}"}) as r, part.open("wb") as f:
        r.raise_for_status()
        for block in r.iter_bytes(1 << 20):
            f.write(block)
            sha.update(block)
    if sha.hexdigest() != want:
        part.unlink()
        raise SystemExit(f"{name} is damaged or not the right file. Try again.")
    part.rename(path)
    print(f"{name} is ready ({path.stat().st_size // 1_000_000} MB)")


def main(args: list[str]) -> None:
    folder = Path(next((a for a in args if not a.startswith("-")), "models"))
    folder.mkdir(parents=True, exist_ok=True)
    with httpx.Client(timeout=60, follow_redirects=True) as http:
        for name, want in (EAR | EYES if "--eyes" in args else EAR).items():
            fetch(http, name, want, folder)


if __name__ == "__main__":
    main(sys.argv[1:])
