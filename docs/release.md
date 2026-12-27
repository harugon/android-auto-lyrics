# 配信とFirebase

mainにマージすると、GitHub Actions（`.github/workflows/release.yml`）がテスト、署名、[Firebase App Distribution](https://firebase.google.com/docs/app-distribution)への配信を行う。同じ署名済みAPKは、GitHub Releasesにも置く。テスターはApp Distributionからインストールし、その後の更新はアプリの起動時か、設定の「更新を確認」から行う。ReleasesのAPKは、App Distributionを使わないときの入手先になる。

| ビルド | 用途 | 車載の全画面の歌詞 | アプリ内の更新 |
|---|---|---|---|
| `debug` | 手元での開発 | あり | なし |
| `beta` | mainへのマージで配信する版 | あり | あり |
| `release` | Google Playなどでの公開用。自動配信はしない | なし | なし |

IDはすべて`com.harugon.autolyrics`。`debug`と`beta`は署名が違うため、入れ替えるときは先にアンインストールする。バージョンコードはGitHub Actionsの実行番号。バージョン名は`0.2.<実行番号>`。

## 初期設定（最初の1回）

1. [Firebaseコンソール](https://console.firebase.google.com)でプロジェクトを作る。Google Analyticsは有効にする。
2. [Google Cloud Shell](https://shell.cloud.google.com)で、GitHubにログインする。

   ```bash
   gh auth login
   ```

3. リポジトリを取得する。

   ```bash
   gh repo clone harugon/android-auto-lyrics && cd android-auto-lyrics
   ```

4. 準備スクリプトを実行する。アプリの登録、署名鍵の作成、テスターの登録、GitHubのSecretsの登録までを行う。

   ```bash
   scripts/setup-firebase.sh <FirebaseのプロジェクトID> <テスターのGoogleアカウント>
   ```

5. `~/auto-lyrics-keys`の`release.jks`と`password.txt`を、安全な場所にも保存する。**なくすと、インストール済みのアプリを更新できなくなる。**
6. FirebaseコンソールでApp Distributionを開き、「始める」を押す。
7. リポジトリのSettings → Secrets and variables → Actions → Variablesに、`LRCLIB_CONTACT`として公開してよいURLか連絡先を登録する。LRCLIBに送るUser-Agentに入る。

秘密の値はGitHubのSecretsにだけ置き、リポジトリには入れない。登録するSecretsは`GOOGLE_SERVICES_JSON`、`FIREBASE_SERVICE_ACCOUNT`、`SIGNING_KEYSTORE_BASE64`、`SIGNING_PASSWORD`の4つ。足りなければ、配信は何が足りないかを表示して止まる。GitHub Releasesに上げるのは署名済みのbeta APKだけで、署名鍵、パスワード、`google-services.json`、サービスアカウントの鍵は上げない。

組織の設定でサービスアカウントの鍵を作れない場合、スクリプトはその段階で止まる。

## 機能ごとの使い方

| 機能 | アプリでの扱い | コンソールでの操作 |
|---|---|---|
| Crashlytics | クラッシュを記録する | なし |
| Analytics | 自動の計測と、`lyrics_result`（歌詞が見つかったか、単語同期か行同期か）を記録する | `result`をカスタムディメンションに登録すると、内訳を見られる |
| Remote Config | `car_lyrics_enabled`と`widget_animation_enabled`（どちらも初期値`true`）を反映する | 同じ名前のパラメータを作って公開する |
| A/B Testing | 上の2つのパラメータを使う | Remote Configのテストを作る |
| Cloud Messaging | 設定で通知を許可した人に届く | Messagingから通知を送る |
| In-App Messaging | スマートフォンの画面に出る。車載画面には出さない | Messagingからアプリ内メッセージを作る |
| Performance Monitoring | 起動時間と、LRCLIBとの通信時間を計測する | なし |
| App Check | Play Integrityで確認する（`debug`はデバッグ用トークン） | App Checkにアプリを登録する。SHA-256は準備スクリプトの最後に出る。Google Play以外で配るため、詳細設定で`PLAY_RECOGNIZED`を必須から外す |
| App Distribution | インストールと更新 | `testers`グループにテスターを追加する |

App Checkが守るのはFirebaseのサービスで、LRCLIBは対象外。今のアプリには自前のサーバーやデータベースがないため、効果は限られる。

## GitHub Releases

Firebaseへの配信が終わると、同じワークフローが署名済みのbeta APKをGitHub Releasesへ上げる。タグは`v0.2.<実行番号>`、リリース名は`Auto Lyrics 0.2.<実行番号>`、資産名は`auto-lyrics-0.2.<実行番号>-beta.apk`。実行番号はバージョンコードと同じ`GITHUB_RUN_NUMBER`。

同じワークフロー実行をやり直すと、実行番号は変わらない。そのときは新しいリリースを作らず、同じタグの資産と説明を差し替える。ワークフローの権限は、リリース作成に必要な`contents: write`だけ。

## Firebaseに送らないもの

曲名、アーティスト、アルバム、歌詞、LRCLIBの曲ID、通知の内容は、どの機能にも渡さない。Performance MonitoringのGradleプラグインはURLから曲を特定できる値まで扱うため使わず、`LrclibMetrics`が固定のURLで計測する。広告IDの権限も外している。

設定の「利用状況と不具合の記録を送る」をオフにすると、Analytics、Crashlytics、Performance Monitoring、In-App Messagingの収集が止まる。Remote Config、Cloud Messaging、App Check、App Distributionは動作に必要なため、オフにしてもアプリを識別する番号を使って通信する。

## Firebaseなしのビルド

`app/google-services.json`がなければ、Firebaseの機能が動かないアプリになる。それ以外は同じように使える。
