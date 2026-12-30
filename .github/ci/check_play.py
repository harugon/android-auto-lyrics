#!/usr/bin/env python3
"""Google Play に出す AAB / APK に、自己更新（:updater 等）とその権限が入っていないことを確かめる。

使い方: check_play.py path/to/app-carNav-beta.aab [path/to/app-carNav-beta.apk ...]
"""
from __future__ import annotations

import argparse
import sys
import zipfile
from pathlib import Path

FORBIDDEN_PERMISSIONS = (
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
)
FORBIDDEN_CLASSES = (
    (b"Lcom/harugon/updater/", "独自アップデータ（:updater）のクラスが入っています"),
    (b"Lcom/google/firebase/appdistribution/impl/", "Firebase App Distribution 実装クラスが入っています"),
)


def _contains_manifest_string(manifest: bytes, text: str) -> bool:
    return text.encode("utf-8") in manifest or text.encode("utf-16le") in manifest


def problems(path: Path) -> list[str]:
    try:
        with zipfile.ZipFile(path) as z:
            names = z.namelist()
            if "base/manifest/AndroidManifest.xml" in names:
                manifest_name = "base/manifest/AndroidManifest.xml"
                dex = [n for n in names if n.startswith("base/dex/") and n.endswith(".dex")]
            elif "AndroidManifest.xml" in names:
                manifest_name = "AndroidManifest.xml"
                dex = [n for n in names if n.endswith(".dex") and "/" not in n]
            else:
                return [f"{path}: AndroidManifest.xml がありません（AAB / APK ではありません）"]

            manifest = z.read(manifest_name)
            found = [
                f"{path}: 権限 {perm} が入っています"
                for perm in FORBIDDEN_PERMISSIONS
                if _contains_manifest_string(manifest, perm)
            ]
            if not dex:
                found.append(f"{path}: dex ファイルがありません")
            dex_blobs = [z.read(n) for n in dex]
            for marker, message in FORBIDDEN_CLASSES:
                if any(marker in blob for blob in dex_blobs):
                    found.append(f"{path}: {message}")
            return found
    except (OSError, zipfile.BadZipFile) as e:
        return [f"{path}: アーカイブを読めません: {e}"]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("artifacts", nargs="+", type=Path)
    args = parser.parse_args(argv)
    all_problems: list[str] = []
    for artifact in args.artifacts:
        all_problems.extend(problems(artifact))
    for p in all_problems:
        print(f"error: {p}", file=sys.stderr)
    return 1 if all_problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
