#!/usr/bin/env python3
"""AAB を Google Play の内部テストに上げる。

使い方: PLAY_ACCESS_TOKEN=... upload_play.py --package com.example --version-code 7 --name 0.2.7 app.aab

審査前のアプリでは、API からは下書きのリリースしか作れないことがある。その場合は下書きで上げ、
Play Console で公開ボタンを押すよう案内する。

このアプリは内部テストから外に出さない。編集の確定（commit）は、送っていないほかの変更もまとめて送るため、
内部テスト以外にリリースがあるとき、または審査中の変更があるときは、何も上げずに止める。
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

HOST = "https://androidpublisher.googleapis.com"
TRACK = "internal"


class PlayError(Exception):
    pass


def call(method: str, path: str, token: str, body: dict | None = None, data: bytes | None = None) -> dict:
    content_type = "application/octet-stream"
    if data is None:
        content_type = "application/json"
        data = json.dumps(body).encode() if body is not None else (b"" if method == "POST" else None)
    request = urllib.request.Request(
        HOST + path, data=data, method=method,
        headers={"Authorization": f"Bearer {token}", "Content-Type": content_type},
    )
    try:
        with urllib.request.urlopen(request, timeout=300) as response:
            raw = response.read()
    except urllib.error.HTTPError as e:
        raise PlayError(f"{method} {path.split('?')[0]}: HTTP {e.code} {e.read().decode(errors='replace')}") from e
    except urllib.error.URLError as e:
        raise PlayError(f"{method} {path.split('?')[0]}: {e.reason}") from e
    return json.loads(raw) if raw else {}


def upload(package: str, version_code: int, name: str, aab: Path, token: str) -> str:
    """@return 結果。published / draft / exists のいずれか。"""
    app = f"/androidpublisher/v3/applications/{package}"
    edit = call("POST", f"{app}/edits", token, body={})["id"]
    committed = False
    try:
        # 同じ実行をやり直したときは、上げ直さない。
        tracks = call("GET", f"{app}/edits/{edit}/tracks", token).get("tracks", [])
        others = [t["track"] for t in tracks if t["track"] != TRACK and t.get("releases")]
        if others:
            raise PlayError(f"内部テスト以外のトラックにリリースがあるため、止めました: {', '.join(others)}")
        internal = [r for t in tracks if t["track"] == TRACK for r in t.get("releases", [])]
        if any(str(version_code) in r.get("versionCodes", []) for r in internal):
            return "exists"

        bundle = call("POST", f"/upload{app}/edits/{edit}/bundles?uploadType=media", token, data=aab.read_bytes())
        if bundle.get("versionCode") != version_code:
            raise PlayError(f"バージョンコードが違います: {bundle.get('versionCode')} != {version_code}")

        def release(status: str) -> None:
            call("PUT", f"{app}/edits/{edit}/tracks/{TRACK}", token, body={
                "track": TRACK,
                "releases": [{"name": name, "versionCodes": [str(version_code)], "status": status}],
            })
            call("POST", f"{app}/edits/{edit}:commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW", token)

        result = "published"
        try:
            release("completed")
        except PlayError as e:
            if "draft app" not in str(e):
                raise
            release("draft")
            result = "draft"
        committed = True
        return result
    finally:
        if not committed:
            try:
                call("DELETE", f"{app}/edits/{edit}", token)
            except PlayError:
                pass  # 確定していない編集は、放っておいても失効する。


MESSAGES = {
    "published": "内部テストに公開しました。スマートフォンの Play ストアから更新できます。",
    "draft": "内部テストに下書きとして上げました。Play Console の「内部テスト」で公開してください。",
    "exists": "このバージョンは、すでに内部テストにあります。",
}


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("aab", type=Path)
    parser.add_argument("--package", required=True)
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--name", required=True)
    args = parser.parse_args(argv)
    token = os.environ.get("PLAY_ACCESS_TOKEN", "")
    if not token:
        print("::error::PLAY_ACCESS_TOKEN がありません")
        return 1
    try:
        result = upload(args.package, args.version_code, args.name, args.aab, token)
    except PlayError as e:
        print(f"::error::Google Play に上げられませんでした: {' '.join(str(e).split())}")
        return 1
    message = f"{args.name}: {MESSAGES[result]}"
    print(f"::{'warning' if result == 'draft' else 'notice'}::{message}")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(f"### Auto Lyrics Nav（内部テスト）\n- {message}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
