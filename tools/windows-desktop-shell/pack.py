"""Build a Windows portable folder from independently SHA-256-pinned ZIPs."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import stat
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
RESERVED = re.compile(r"^(aux|con|nul|prn|com[0-9]|lpt[0-9])(?:\.|$)", re.I)


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def path_parts(name):
    parts = name.rstrip("/").split("/")
    if not parts or any(not p or p in (".", "..") or p.endswith((" ", ".")) or
                        RESERVED.match(p) or re.search(r'[<>:"\\|?*\x00-\x1f]', p) for p in parts):
        raise ValueError("Unsafe Windows archive path")
    return parts


def extract(archive, wanted, root):
    if not re.fullmatch(r"[a-f0-9]{64}", wanted) or digest(archive) != wanted:
        raise ValueError("Archive SHA-256 does not match its pinned digest")
    with zipfile.ZipFile(archive) as z:
        entries = z.infolist()
        if len(entries) > 50000 or sum(x.file_size for x in entries) > 1_000_000_000:
            raise ValueError("Archive exceeds the portable package limit")
        seen = set()
        for entry in entries:
            parts = path_parts(entry.filename)
            key = "/".join(parts).casefold()
            if key in seen or stat.S_ISLNK(entry.external_attr >> 16):
                raise ValueError("Archive contains a duplicate or symbolic link")
            seen.add(key)
            target = root.joinpath(*parts)
            if entry.is_dir():
                target.mkdir(parents=True, exist_ok=True)
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            with z.open(entry) as reader, target.open("xb") as writer:
                shutil.copyfileobj(reader, writer)


def pack(electron, electron_sha, pos, pos_sha, output):
    output = output.resolve()
    if output.exists():
        raise FileExistsError("Use a new portable package directory")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix=".pos-desktop-") as stage:
        root = Path(stage) / "portable"
        extract(electron, electron_sha, root)
        if not (root / "electron.exe").is_file() or not (root / "resources").is_dir():
            raise ValueError("Expected the official Windows Electron distribution layout")
        pos_root = root / "resources" / "pos"
        extract(pos, pos_sha, pos_root)
        manifest = json.loads((pos_root / "RELEASE-MANIFEST.json").read_text(encoding="utf-8"))
        files = manifest["files"]
        required = {"runtime/node.exe", "scripts/windows/desktop-sidecar.mjs", "scripts/windows/lifecycle.mjs", "scripts/windows/preview-maintenance.mjs", "dist/index.html"}
        if not required.issubset(files):
            raise ValueError("POS package lacks the manifest-listed desktop entry points")
        for name, expected in files.items():
            if digest(pos_root.joinpath(*path_parts(name))) != expected:
                raise ValueError("POS manifest member failed SHA-256 verification")
        app = root / "resources" / "app"
        app.mkdir()
        for name in ("main.cjs", "policy.cjs", "integrity.cjs", "package.json"):
            shutil.copyfile(HERE / name, app / name)
        payload = [{"path": f.relative_to(pos_root).as_posix(),
                    "size": f.stat().st_size, "sha256": digest(f)}
                   for f in sorted(pos_root.rglob("*")) if f.is_file()]
        (app / "payload-integrity.json").write_text(
            json.dumps({"version": 1, "files": payload}, ensure_ascii=True, separators=(",", ":")),
            encoding="utf-8")
        (root / "electron.exe").rename(root / "Printshop POS.exe")
        (root / "POS Backup and Restore.cmd").write_bytes(
            b'@echo off\r\nstart "" "%~dp0Printshop POS.exe" --pos-m2-maintenance\r\n')
        root.rename(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("electron", type=Path)
    parser.add_argument("electron_sha")
    parser.add_argument("pos", type=Path)
    parser.add_argument("pos_sha")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    pack(args.electron, args.electron_sha, args.pos, args.pos_sha, args.output)
