#!/usr/bin/env bash
set -euo pipefail

fail() {
  printf '构建失败：%s\n' "$1" >&2
  exit 1
}

project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
source_dir="$project/app/src/main"
dist="$project/dist"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}
tools="$sdk/build-tools/35.0.0"
android_jar="$sdk/platforms/android-34/android.jar"

[[ -f "$source_dir/AndroidManifest.xml" && -d "$source_dir/res" && -d "$source_dir/java" ]] ||
  fail '缺少 AndroidManifest.xml、资源或 Java 源文件。'
[[ -r "$android_jar" ]] || fail "找不到 Android SDK Platform 34（$android_jar）。"
for tool in aapt aapt2 d8 zipalign apksigner; do
  [[ -x "$tools/$tool" ]] || fail "找不到 Android Build Tools 35.0.0 的 $tool。"
done

usable_jdk() {
  [[ -x "$1/bin/javac" && -x "$1/bin/jar" && -x "$1/bin/keytool" ]] || return 1
  local major
  major=$("$1/bin/javac" -version 2>&1 | sed -nE 's/^javac ([0-9]+).*/\1/p') || return 1
  [[ -n "$major" && "$major" -ge 17 ]]
}

studio_jdk='/Applications/Android Studio.app/Contents/jbr/Contents/Home'
if [[ -n "${JAVA_HOME:-}" ]] && usable_jdk "$JAVA_HOME"; then
  jdk="$JAVA_HOME"
elif usable_jdk "$studio_jdk"; then
  jdk="$studio_jdk"
else
  fail '请用 JAVA_HOME 指向 JDK 17 或更高版本。'
fi
export JAVA_HOME="$jdk"

mkdir -p "$dist"
build_dir=$(mktemp -d "$dist/.build.XXXXXXXX")
trap 'rm -rf -- "$build_dir"' EXIT
mkdir "$build_dir/generated" "$build_dir/classes" "$build_dir/dex"

"$tools/aapt2" compile --dir "$source_dir/res" -o "$build_dir/resources.zip"
"$tools/aapt2" link -I "$android_jar" \
  --manifest "$source_dir/AndroidManifest.xml" --java "$build_dir/generated" \
  -o "$build_dir/unsigned.apk" "$build_dir/resources.zip"

metadata=$("$tools/aapt" dump badging "$build_dir/unsigned.apk")
version=$(sed -nE "s/^package: .* versionName='([0-9]+(\.[0-9]+)*)'.*/\1/p" <<< "$metadata")
min_sdk=$(sed -nE "s/^sdkVersion:'([0-9]+)'$/\1/p" <<< "$metadata")
[[ -n "$version" && -n "$min_sdk" ]] || fail 'Manifest 需要提供数字版本号和 minSdkVersion。'

java_sources=()
while IFS= read -r -d '' source_file; do
  java_sources+=("$source_file")
done < <(find "$source_dir/java" "$build_dir/generated" -type f -name '*.java' -print0)
[[ ${#java_sources[@]} -gt 0 ]] || fail '找不到 Java 源文件。'
"$jdk/bin/javac" --release 8 -encoding UTF-8 -classpath "$android_jar" \
  -d "$build_dir/classes" "${java_sources[@]}"
"$jdk/bin/jar" cf "$build_dir/classes.jar" -C "$build_dir/classes" .
"$tools/d8" --release --min-api "$min_sdk" --lib "$android_jar" \
  --output "$build_dir/dex" "$build_dir/classes.jar"
(
  cd "$build_dir/dex"
  zip -q "$build_dir/unsigned.apk" classes*.dex
)
"$tools/zipalign" -P 16 4 "$build_dir/unsigned.apk" "$build_dir/aligned.apk"

signing_parent="$HOME/.local/share/imultica-android"
signing_dir="$signing_parent/signing"
keystore="$signing_dir/release.p12"
password_file="$signing_dir/password"

initialize_signing_identity() (
  umask 077
  mkdir -p "$signing_parent"
  local lock="$signing_parent/.initialize-signing" staging=''
  mkdir "$lock" 2>/dev/null || fail "另一个构建正在初始化签名。完成后重试（$lock）。"
  trap '[[ -z "$staging" ]] || rm -rf -- "$staging"; rmdir -- "$lock"' EXIT
  trap 'exit 1' HUP INT TERM
  if [[ -e "$signing_dir" || -L "$signing_dir" ]]; then
    return 0
  fi
  staging=$(mktemp -d "$signing_parent/.signing.XXXXXXXX")
  openssl rand -hex 32 > "$staging/password"
  "$jdk/bin/keytool" -genkeypair -noprompt -alias imultica-android \
    -keystore "$staging/release.p12" -storetype PKCS12 \
    -storepass:file "$staging/password" \
    -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=iMultica Android Local Release'
  mv -- "$staging" "$signing_dir"
  staging=''
)

if [[ ! -e "$signing_dir" && ! -L "$signing_dir" ]]; then
  initialize_signing_identity
fi
[[ -d "$signing_dir" && -O "$signing_dir" && ! -L "$signing_dir" &&
   -f "$keystore" && -O "$keystore" && ! -L "$keystore" &&
   -s "$password_file" && -O "$password_file" && ! -L "$password_file" ]] ||
  fail "签名文件不完整或归属异常。请从备份恢复原签名（$signing_dir）。"
chmod 700 "$signing_dir"
chmod 600 "$keystore" "$password_file"

"$tools/apksigner" sign --ks "$keystore" --ks-key-alias imultica-android \
  --ks-pass "file:$password_file" --debuggable-apk-permitted false --v4-signing-enabled false \
  --out "$build_dir/signed.apk" "$build_dir/aligned.apk"
"$tools/zipalign" -c -P 16 4 "$build_dir/signed.apk"
"$tools/apksigner" verify --verbose "$build_dir/signed.apk"
"$tools/aapt" dump badging "$build_dir/signed.apk" |
  sed -nE '/^package: |^sdkVersion:|^targetSdkVersion:|^launchable-activity:|^application-label:/p'

apk="$dist/iMultica-Android-v$version.apk"
mv -f -- "$build_dir/signed.apk" "$apk"
shasum -a 256 "$apk"
