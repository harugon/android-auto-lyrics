#!/usr/bin/env bash
# FirebaseとGitHubの初期設定をまとめて行う。Google Cloud Shellでの実行を想定している。
# 使い方: scripts/setup-firebase.sh <FirebaseのプロジェクトID> <テスターのメールアドレス>
#
# 何度実行してもよい。署名鍵は、既にあればそのまま使う。
set -euo pipefail

if [ $# -ne 2 ]; then
  echo "使い方: $0 <FirebaseのプロジェクトID> <テスターのメールアドレス>" >&2
  exit 1
fi
project=$1
tester=$2
package=com.harugon.autolyrics
keys="$HOME/auto-lyrics-keys"
account="auto-lyrics-ci@$project.iam.gserviceaccount.com"

for command in firebase gcloud gh jq keytool openssl base64; do
  command -v "$command" > /dev/null || { echo "$command が見つかりません" >&2; exit 1; }
done
gh auth status > /dev/null 2>&1 || { echo "先に gh auth login を実行してください" >&2; exit 1; }

umask 077
mkdir -p "$keys"

echo "== APIを有効にする"
gcloud services enable firebaseappdistribution.googleapis.com firebaseapptesters.googleapis.com \
  firebaseappcheck.googleapis.com playintegrity.googleapis.com firebaseremoteconfig.googleapis.com --project "$project"

echo "== Androidアプリを登録する"
find_app() {
  firebase apps:list ANDROID --project "$project" --json |
    jq -r --arg package "$package" '[.result[] | select(.packageName == $package) | .appId][0] // empty'
}
app=$(find_app)
if [ -z "$app" ]; then
  firebase apps:create ANDROID "Auto Lyrics" --package-name "$package" --project "$project" > /dev/null
  app=$(find_app)
fi
[ -n "$app" ] || { echo "アプリを登録できませんでした" >&2; exit 1; }
config="$keys/google-services.json"
rm -f "$config"
firebase apps:sdkconfig ANDROID "$app" --project "$project" --out "$config" > /dev/null

echo "== 署名鍵を用意する"
if [ ! -f "$keys/release.jks" ]; then
  [ -f "$keys/password.txt" ] || openssl rand -hex 24 > "$keys/password.txt"
  keytool -genkeypair -keystore "$keys/release.jks" -storetype PKCS12 -alias release \
    -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Auto Lyrics" -storepass:file "$keys/password.txt"
fi
sha=$(keytool -list -v -keystore "$keys/release.jks" -alias release -storepass:file "$keys/password.txt" |
  sed -n 's/.*SHA256: //p' | head -1)
firebase apps:android:sha:create "$app" "$sha" --project "$project" > /dev/null 2>&1 ||
  echo "   署名の登録は省略しました（登録済みの場合も、ここに来ます）"

echo "== 配信用のサービスアカウントを用意する"
gcloud iam service-accounts describe "$account" --project "$project" > /dev/null 2>&1 ||
  gcloud iam service-accounts create auto-lyrics-ci --display-name "Auto Lyrics CI" --project "$project"
# 作成直後は権限の付与に失敗することがあるため、少し待って繰り返す。
for attempt in 1 2 3 4 5 6; do
  gcloud projects add-iam-policy-binding "$project" --member "serviceAccount:$account" \
    --role roles/firebaseappdistro.admin --condition None > /dev/null && break
  [ "$attempt" -lt 6 ] || exit 1
  sleep 10
done
if [ ! -f "$keys/service-account.json" ]; then
  gcloud iam service-accounts keys create "$keys/service-account.json" --iam-account "$account" --project "$project"
fi

echo "== テスターを登録する"
firebase appdistribution:group:create testers testers --project "$project" > /dev/null 2>&1 || true
firebase appdistribution:testers:add --group-alias testers "$tester" --project "$project"

echo "== GitHubのSecretsに登録する"
gh secret set GOOGLE_SERVICES_JSON < "$config"
gh secret set FIREBASE_SERVICE_ACCOUNT < "$keys/service-account.json"
base64 -w0 "$keys/release.jks" | gh secret set SIGNING_KEYSTORE_BASE64
tr -d '\n' < "$keys/password.txt" | gh secret set SIGNING_PASSWORD

cat <<MESSAGE

完了しました。mainにマージすると配信が始まります。

$keys の release.jks と password.txt を、必ず安全な場所にも保存してください。
なくすと、インストール済みのアプリを更新できなくなります。

App Checkに登録するSHA-256:
$sha
MESSAGE
