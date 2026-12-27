# 同期歌詞（Android Auto Lyrics）

Apple Music、Spotify、YouTube Musicなどで再生中の曲を検出し、[LRCLIB](https://lrclib.net)の歌詞を再生位置に合わせて表示するAndroidアプリです。Android 17以上が対象です。

**車載画面での歌詞表示は無効です。** Android Autoに接続中のウィジェットには曲名とアーティストだけを表示します。理由と実機での確認手順は[docs/p0-car-widget.md](docs/p0-car-widget.md)にあります。

## ビルド

JDK 21と、Android SDK Platform 37.2が必要です。

```bash
./gradlew assembleDebug
```

```bash
./gradlew test
```

テスト名に日本語を使っているため、ロケールがUTF-8でない環境では`LC_ALL=C.UTF-8`を設定してください。画面とウィジェットのテストは、描画結果を`app/build/screenshots/`に保存します。

LRCLIBはクライアントの識別を求めています。配布するビルドでは、公開してよいURLか連絡先を必ず指定してください。

```bash
./gradlew assembleRelease -Pautolyrics.contact=https://example.com/app
```

## 構成

| モジュール | 内容 |
|---|---|
| `core/model` | 楽曲、再生時計、プレーヤーの選択、車載の安全判定（純粋なKotlin） |
| `core/lyrics` | LRCLIBクライアント、候補の照合、LRC解析、歌詞の取得と行送り（純粋なKotlin） |
| `core/playback` | MediaSessionの監視、車との接続状態 |
| `core/storage` | 歌詞キャッシュ、選択・補正、設定 |
| `app` | スマートフォンの画面（`ui`）、Glanceウィジェット（`widget`） |

## プライバシー

- LRCLIBに送るのは、曲名・アーティスト・アルバム・曲の長さだけです。
- 「通知へのアクセス」はMediaSessionの参照に必要な許可です。サービスは全種類の通知を受け取らない設定にしており、通知の内容は扱いません。
- 歌詞は端末内に最大500曲まで保存し、バックアップや端末の移行の対象から外しています。
- 歌詞の表示・保存・配布に必要な権利は、LRCLIBのAPIを使えることとは別に、公開前の確認が必要です。
