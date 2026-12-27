# Auto Lyrics

Apple Music、Spotify、YouTube Musicなどで再生中の曲を検出し、[LRCLIB](https://lrclib.net)の歌詞を再生位置に合わせて表示するAndroidアプリです。Android 17以上が対象です。

- **単語単位の同期**: LRCLIBに単語タイミングがある曲では、歌った部分が左から塗られていきます。ない曲は行単位で強調し、時刻を推測で補うことはしません。
- **流れる歌詞**: 行はばねの動きで、下の行ほど少し遅れて流れます。
- **ホーム画面のウィジェットも同じ動き**: 約45秒分の歌詞と動きをRemoteComposeの描画プログラムとして渡し、ランチャー側で描きます。アプリはフレームを送りません。

**車載画面での歌詞表示は、デバッグ版と配信版だけのテスト機能です。** 停車中に、Android Autoのアプリ一覧から全画面の歌詞を開けます。手順はアプリの「車載診断」にあります。Android Autoのウィジェットは未公開のため、まだ使えません。ウィジェットの歌詞は「車載診断」でオフにでき、走行中はオフにしてください。リリース版では、Android Autoに接続中のウィジェットに曲名とアーティストだけを表示します。理由と実機での確認手順は[docs/p0-car-widget.md](docs/p0-car-widget.md)にあります。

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

## 配信

mainにマージすると、署名したアプリをFirebase App Distributionへ自動で配信し、同じAPKをGitHub Releasesにも置きます。インストールと更新はApp Distributionから行います。初期設定とFirebaseの各機能の使い方は[docs/release.md](docs/release.md)にあります。

## 構成

| モジュール | 内容 |
|---|---|
| `core/model` | 楽曲、再生時計、歌詞の動きの式、プレーヤーの選択、車載の安全判定（純粋なKotlin） |
| `core/lyrics` | LRCLIBクライアント、候補の照合、LRCと単語タイミングの解析、歌詞の取得と行送り（純粋なKotlin） |
| `core/playback` | MediaSessionの監視、車との接続状態 |
| `core/storage` | 歌詞キャッシュ、選択・補正、設定 |
| `app` | スマートフォンの画面（`ui`）、ウィジェット（`widget`。動く歌詞は`LyricsDocument`、それ以外はGlance）、Firebase（`firebase`） |

## プライバシー

- LRCLIBに送るのは、曲名・アーティスト・アルバム・曲の長さだけです。
- Firebase（Google）には、利用状況、不具合の内容、通信の速さと、アプリを識別する番号を送ります。曲名・アーティスト・歌詞・通知の内容は送りません。利用状況と不具合の記録は、設定でオフにできます。詳しくは[docs/release.md](docs/release.md)にあります。
- 「通知へのアクセス」はMediaSessionの参照に必要な許可です。サービスは全種類の通知を受け取らない設定にしており、通知の内容は扱いません。
- 歌詞は端末内に最大500曲まで保存し、バックアップや端末の移行の対象から外しています。
- 歌詞の表示・保存・配布に必要な権利は、LRCLIBのAPIを使えることとは別に、公開前の確認が必要です。
