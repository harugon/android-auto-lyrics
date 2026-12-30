# 配信とFirebase

mainにマージすると、GitHub Actions（`.github/workflows/release.yml`）がテスト、署名、[Firebase App Distribution](https://firebase.google.com/docs/app-distribution)への配信（`carGameBeta`）、[Google Play の内部テスト](https://support.google.com/googleplay/android-developer/answer/9845334)へのアップロード（`carNavBeta`、任意）、GitHub Releasesへの添付を行う。テスターはApp Distribution（`carGame`）や内部テスト（`carNav`）からインストールする。

| ビルド | 用途 | 車載の歌詞表示 | アプリ内の更新 |
|---|---|---|---|
| `carGameDebug` / `carNavDebug` | 手元での開発 | あり | なし |
| `carGameBeta` / `carNavBeta` | mainへのマージで配信する版（リリース署名済み） | あり | `carGameBeta`のみ |
| `carGameRelease` | Google Playなどでの公開用。自動配信はしない | なし | なし |

IDは`carGame`が`com.harugon.autolyrics`、`carNav`が`com.harugon.autolyrics.nav`のため、同一端末に共存できる。`debug`と`beta`は署名が違うため、入れ替えるときは先にアンインストールする。バージョンコードはGitHub Actionsの実行番号。バージョン名は`0.2.<実行番号>`。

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

## Google Play の内部テスト（`carNavBeta`）

`carNavBeta`（`com.harugon.autolyrics.nav`）は、`distribute` ジョブ（`carGameBeta` の Firebase App Distribution 配信と GitHub Releases への両 APK 添付）が完了したあとに、後続の `upload-car-nav-play` ジョブが AAB を内部テストに上げる（`.github/ci/upload_play.py`、Android Publisher API の `edits`）。認証には JSON 鍵を使わず、GitHub Actions の OIDC（Workload Identity 連携、`id-token: write`）を使う。

内部アプリ共有は使わない。審査前のアプリでは、内部テストに公開済みでも API が `NOT_PUBLISHED` を返して受け付けなかったため。

### 1. GCP 側（Workload Identity 連携）

1. Google Play Android Developer API（`androidpublisher.googleapis.com`）と IAM Service Account Credentials API（`iamcredentials.googleapis.com`）を有効にし、アップロード専用のサービスアカウントを作成する（JSON 鍵は発行しない）。
2. IAM の Workload Identity 連携で、プール名 `github`、OIDC プロバイダー名 `auto-lyrics`（発行者 `https://token.actions.githubusercontent.com`）を作成する。
3. 属性マッピングと属性条件にリポジトリおよび `refs/heads/main` の条件（例: `assertion.repository == '<owner>/<repo>' && assertion.ref == 'refs/heads/main'`）を設定する。
4. 作成したサービスアカウントに対し、上記プールの対象プリンシパルから `roles/iam.workloadIdentityUser` を付与する。

### 2. Google Play Console 側

1. `com.harugon.autolyrics.nav` 用のアプリ枠を作成する。
2. 初回のみ、`release` ワークフローの Actions Artifacts（`auto-lyrics-nav-0.2.<実行番号>-beta.aab`）からリリース署名済みの AAB をダウンロードするか、手元で `-Pautolyrics.updater=false` を付けてビルドする。
   ```bash
   SIGNING_STORE_FILE=<keystoreのパス> SIGNING_PASSWORD=<パスワード> \
     ./gradlew :app:bundleCarNavBeta --no-configuration-cache -Pautolyrics.updater=false
   ```
   取得した AAB（手元ビルド時は `app/build/outputs/bundle/carNavBeta/app-carNav-beta.aab`）を Play Console の「内部テスト」にアップロードし、内部テストとして公開する（審査への送信はしない）。CI では `.github/ci/check_play.py` により、Google Play 向け AAB / APK に自己更新クラス（`:updater`）および `REQUEST_INSTALL_PACKAGES` / `UPDATE_PACKAGES_WITHOUT_USER_ACTION` 権限が含まれていないことを自動検証する。
3. 「ユーザーと権限」から手順 1 のサービスアカウントを招待し、**対象アプリを `com.harugon.autolyrics.nav` のみに限定**して、テストトラックへのリリース権限と読み取り権限だけを付与する（製品版トラックの権限は付与しない）。
4. 「内部テスト → テスター数」で、テスターのメーリングリストを設定する。

### 3. GitHub 側（Actions の Variables または Secrets）

リポジトリの Settings → Secrets and variables → Actions の Variables か Secrets に以下を登録する。秘密の値ではないため Variables を推奨するが、どちらでも動く。両方にあれば Variables を優先する。

- `PLAY_WORKLOAD_IDENTITY_PROVIDER`: `projects/<PROJECT_NUMBER>/locations/global/workloadIdentityPools/github/providers/auto-lyrics`
- `PLAY_SERVICE_ACCOUNT`: 手順 1 で作成したサービスアカウントのメールアドレス（`<sa-name>@<project-id>.iam.gserviceaccount.com`）

2 つの値が設定されていると、`https://www.googleapis.com/auth/androidpublisher` スコープの短期アクセストークンを取得し、内部テストに公開する。Play 側がアプリを下書き扱いにしていて公開を断った場合は、下書きのリリースとして上げ、ジョブに警告を出す。そのときは Play Console の「内部テスト」で公開する。

**このアプリは内部テストから外に出さない。** API の確定処理は、Play Console で送っていないほかの変更もまとめて送る。そのため、内部テスト以外のトラックにリリースがあるとき、または審査中の変更があるときは、何も上げずに失敗させる。ストアの掲載情報など、トラック以外の未送信の変更は検出できないので、Play Console に残さない。

いずれかの値が未設定（空）の場合はアップロードだけをスキップし、`carGameBeta` の配信と GitHub Releases 作成はそのまま完了する。

### 4. スマートフォン側

1. Play Console の「内部テスト → テスター数」にある参加用リンクを、テスターのアカウントで開いて参加する。
2. Google Play ストアから `Auto Lyrics Nav` をインストールする。以後は Play ストアで更新できる。審査前は一時的なアプリ名（`com.harugon.autolyrics.nav (unreviewed)`）で表示される。
3. 初回起動後、`Auto Lyrics Nav`（`com.harugon.autolyrics.nav`）は別アプリとして入るため、設定画面から「通知へのアクセス」を改めて許可する。

## 独自アップデータ（`carGameBeta`）

GitHub Releases 向けに配信する `carGameBeta`（`com.harugon.autolyrics`）には、`:updater` モジュールによる独自自動アップデートを組み込める。

- GitHub Actions の **Variables** に `AUTOLYRICS_UPDATE_BASE_URL`（配信サーバーの HTTPS ベース URL、末尾 `/` なし。手元ビルドは `local.properties` の `update.baseUrl`）を設定すると、`:updater` が組み込まれ `${UPDATE_BASE_URL}/autolyrics.json`・`${UPDATE_BASE_URL}/autolyrics.apk`（`appId = "autolyrics"`）から更新を取得する。
- `-Pautolyrics.updater=false` を付けてビルドした場合（Google Play 向けの `carNavBeta` は CI で必ず指定）および URL 未設定時は、`:updater` モジュールも `REQUEST_INSTALL_PACKAGES` 等の権限もアプリに入らない。

## GitHub Releases

配信が終わると、同じワークフローが署名済みの `carGameBeta` / `carNavBeta` APK と、独自アップデータ用の `update.json`・`SHA256SUMS.txt` を GitHub Releases へ上げる。タグは `v0.2.<実行番号>`、リリース名は `Auto Lyrics 0.2.<実行番号>`、資産名は `auto-lyrics-0.2.<実行番号>-beta.apk`、`auto-lyrics-nav-0.2.<実行番号>-beta.apk`、`update.json`、`SHA256SUMS.txt`。実行番号はバージョンコードと同じ `GITHUB_RUN_NUMBER`。

同じワークフロー実行をやり直すと、実行番号は変わらない。そのときは新しいリリースを作らず、同じタグの資産と説明を差し替える。`distribute` ジョブの権限は `contents: write`、`upload-car-nav-play` ジョブの権限は `contents: read` と `id-token: write`。

## Firebaseに送らないもの

曲名、アーティスト、アルバム、歌詞、LRCLIBの曲ID、通知の内容は、どの機能にも渡さない。Performance MonitoringのGradleプラグインはURLから曲を特定できる値まで扱うため使わず、`LrclibMetrics`が固定のURLで計測する。広告IDの権限も外している。

設定の「利用状況と不具合の記録を送る」をオフにすると、Analytics、Crashlytics、Performance Monitoring、In-App Messagingの収集が止まる。Remote Config、Cloud Messaging、App Check、App Distributionは動作に必要なため、オフにしてもアプリを識別する番号を使って通信する。

## Firebaseなしのビルド

`app/google-services.json`がなければ、Firebaseの機能が動かないアプリになる。それ以外は同じように使える。
