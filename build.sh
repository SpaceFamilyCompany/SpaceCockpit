#!/bin/bash
# ダッシュボード OS の APK を作る。使うのは ~/navi-dev の中の道具だけ。
set -euo pipefail
shopt -s nullglob

APP="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(dirname "$APP")"
export JAVA_HOME="$ROOT/tools/jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"

one() { [ $# -eq 1 ] && [ -e "$1" ] || { echo "道具が見つからないか、複数あります: $*" >&2; exit 1; }; echo "$1"; }
AI="$ROOT/tools/ai"
BT="$(dirname "$(one "$ROOT"/tools/build-tools/*/aapt2)")"
JAR="$(one "$ROOT"/tools/platform/*/android.jar)"
KEY="$ROOT/keys/debug.keystore"
OUT="$APP/build"

[ -f "$APP/assets/amanone/index.html" ] || echo "注意: 天ノ音が入っていないので、その画面は表示できません" >&2
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$ROOT/keys"

# テスト専用の署名鍵。作り直すと、入れてあるアプリに上書きできなくなる。
if [ ! -f "$KEY" ]; then
  keytool -genkeypair -keystore "$KEY" -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"
fi

"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res.zip"
DEBUG=()
[ "${1:-}" != --debug ] || DEBUG=(--debug-mode)
"$BT/aapt2" link ${DEBUG[@]+"${DEBUG[@]}"} -I "$JAR" --manifest "$APP/AndroidManifest.xml" -A "$APP/assets" -o "$OUT/base.apk" "$OUT/res.zip"
javac -encoding UTF-8 -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR" \
  -classpath "$AI/ort/classes.jar" \
  -d "$OUT/classes" "$APP"/src/dev/navi/dash/*.java
"$BT/d8" --min-api 31 --lib "$JAR" --output "$OUT/dex" "$OUT"/classes/dev/navi/dash/*.class \
  "$AI/ort/classes.jar"
(cd "$OUT/dex" && zip -q -X "$OUT/base.apk" classes.dex)
mkdir -p "$OUT/native/lib/arm64-v8a"
cp "$AI"/ort/jni/arm64-v8a/libonnxruntime.so "$AI"/ort/jni/arm64-v8a/libonnxruntime4j_jni.so "$OUT/native/lib/arm64-v8a/"
(cd "$OUT/native" && zip -q -X "$OUT/base.apk" lib/arm64-v8a/*.so)
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/dashos.apk"
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --ks-key-alias debug "$OUT/dashos.apk"
"$BT/apksigner" verify --verbose "$OUT/dashos.apk" | head -5
"$BT/aapt2" dump badging "$OUT/dashos.apk" | grep -E "^package|sdkVersion|targetSdk|uses-permission|launchable"
ls -lh "$OUT/dashos.apk"

# アプリ一覧に出す、アイコンだけのアプリ（CarPlay版と単体版）。
# 本体とは別のアプリにして、一覧に必ず出るようにする。コードは同じで、開く画面だけが違う。
for NAME in carplay solo; do
  L="$APP/launcher"
  LO="$OUT/launcher-$NAME"
  mkdir -p "$LO/classes" "$LO/dex"
  "$BT/aapt2" link -I "$JAR" --manifest "$L/$NAME.xml" -o "$LO/base.apk" "$OUT/res.zip"
  javac -encoding UTF-8 -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR" \
    -d "$LO/classes" "$L"/src/dev/navi/cockpit/*.java
  "$BT/d8" --min-api 31 --lib "$JAR" --output "$LO/dex" "$LO"/classes/dev/navi/cockpit/*.class
  (cd "$LO/dex" && zip -q -X "$LO/base.apk" classes.dex)
  "$BT/zipalign" -f 4 "$LO/base.apk" "$OUT/icon-$NAME.apk"
  "$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --ks-key-alias debug "$OUT/icon-$NAME.apk"
  "$BT/apksigner" verify "$OUT/icon-$NAME.apk"
  "$BT/aapt2" dump badging "$OUT/icon-$NAME.apk" | grep -E "^package|^application-label:|uses-permission|launchable"
done
