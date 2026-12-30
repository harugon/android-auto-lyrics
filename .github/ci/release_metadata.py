#!/usr/bin/env python3
"""APK から独自アップデータ（:updater）用の update.json を生成する。

使い方:
  release_metadata.py generate --apk dist/auto-lyrics-0.2.1-beta.apk \
    --app-id autolyrics --package-name com.harugon.autolyrics --tag v0.2.1 \
    --out dist/update.json --notes-file notes.txt --commit <sha> --build-tools <dir>
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

SCHEMA_VERSION = 1
TAG_RE = re.compile(r"^v(\d+\.\d+\.\d+)$")


class MetadataError(Exception):
    pass


def parse_badging(text: str) -> dict:
    """`aapt2 dump badging` の出力から必要な値を取り出す。"""
    m = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", text, re.M)
    if not m:
        raise MetadataError("could not read package line from aapt2 output")
    out = {"packageName": m.group(1), "versionCode": int(m.group(2)), "versionName": m.group(3)}
    sdk = re.search(r"^(?:minSdkVersion|sdkVersion):'(\d+)'", text, re.M)
    target = re.search(r"^targetSdkVersion:'(\d+)'", text, re.M)
    if not sdk or not target:
        raise MetadataError("could not read minSdk/targetSdk from aapt2 output")
    out["minSdk"] = int(sdk.group(1))
    out["targetSdk"] = int(target.group(1))
    return out


def parse_signer_sha256(text: str) -> str:
    """`apksigner verify --print-certs` の出力から署名者の証明書 SHA-256 を取り出す。署名者は1人に限る。"""
    found = re.findall(
        r"^(?:Signer #\d+|V\d+(?:\.\d+)? Signer(?: #\d+)?):? certificate SHA-256 digest: ([0-9a-fA-F:]+)\s*$",
        text,
        re.M,
    )
    digests = sorted({d.replace(":", "").lower() for d in found})
    if len(digests) != 1:
        raise MetadataError(f"expected exactly one signer, found {len(digests)}")
    return digests[0]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def build_metadata(
    *,
    apk: Path,
    badging: dict,
    signer: str,
    app_id: str,
    package_name: str,
    tag: str,
    channel: str,
    notes: str,
    commit: str | None,
    published_at: str | None = None,
) -> dict:
    m = TAG_RE.match(tag)
    if not m:
        raise MetadataError(f"release tag must look like v1.2.3, got {tag!r}")
    if badging["packageName"] != package_name:
        raise MetadataError(f"APK package {badging['packageName']} != expected {package_name}")
    if badging["versionName"] != m.group(1):
        raise MetadataError(f"APK versionName {badging['versionName']} does not match tag {tag}")
    if badging["versionCode"] <= 0:
        raise MetadataError("versionCode must be positive")
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,62}", app_id):
        raise MetadataError(f"invalid appId {app_id!r}")
    if not re.fullmatch(r"[A-Za-z0-9_.-]+\.apk", apk.name):
        raise MetadataError(f"invalid APK file name {apk.name!r}")
    data = {
        "schemaVersion": SCHEMA_VERSION,
        "appId": app_id,
        "packageName": badging["packageName"],
        "versionCode": badging["versionCode"],
        "versionName": badging["versionName"],
        "releaseTag": tag,
        "channel": channel,
        "minSdk": badging["minSdk"],
        "targetSdk": badging["targetSdk"],
        "assetName": apk.name,
        "sizeBytes": apk.stat().st_size,
        "sha256": sha256_file(apk),
        "signingCertificateSha256": signer,
        "publishedAt": published_at or dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "releaseNotes": notes.strip()[:4000],
    }
    if commit:
        data["commitSha"] = commit
    return data


def run_tool(build_tools: Path, name: str, *args: str) -> str:
    exe = build_tools / name
    if not exe.exists():
        raise MetadataError(f"{exe} not found")
    res = subprocess.run([str(exe), *args], capture_output=True, text=True)
    if res.returncode != 0:
        raise MetadataError(f"{name} failed: {res.stderr.strip()[:500]}")
    return res.stdout


def cmd_generate(a: argparse.Namespace) -> None:
    apk = Path(a.apk)
    build_tools = Path(a.build_tools or os.environ.get("ANDROID_BUILD_TOOLS", ""))
    signer = parse_signer_sha256(run_tool(build_tools, "apksigner", "verify", "--print-certs", str(apk)))
    badging = parse_badging(run_tool(build_tools, "aapt2", "dump", "badging", str(apk)))
    if a.expected_cert and a.expected_cert.replace(":", "").lower() != signer:
        raise MetadataError("APK is signed with an unexpected certificate")
    notes = Path(a.notes_file).read_text(encoding="utf-8") if a.notes_file else ""
    data = build_metadata(
        apk=apk,
        badging=badging,
        signer=signer,
        app_id=a.app_id,
        package_name=a.package_name,
        tag=a.tag,
        channel=a.channel,
        notes=notes,
        commit=a.commit,
    )
    Path(a.out).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: data[k] for k in ("versionCode", "versionName", "sha256", "signingCertificateSha256")}))


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    g = sub.add_parser("generate")
    g.add_argument("--apk", required=True)
    g.add_argument("--app-id", required=True)
    g.add_argument("--package-name", required=True)
    g.add_argument("--tag", required=True)
    g.add_argument("--out", required=True)
    g.add_argument("--channel", default="stable")
    g.add_argument("--notes-file")
    g.add_argument("--commit")
    g.add_argument("--build-tools")
    g.add_argument("--expected-cert", help="署名証明書の SHA-256（指定すると一致を確かめる）")
    g.set_defaults(func=cmd_generate)
    a = p.parse_args(argv)
    try:
        a.func(a)
    except MetadataError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
