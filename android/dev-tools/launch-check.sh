#!/bin/bash
# launch-check.sh - 起動しているエミュレータにリリース版の APK を入れて開き、落ちずに動き続けるかを確かめる（開発と配布のルール 4章）
#
# 使い方:
#   ./dev-tools/launch-check.sh                                  # dist/oshi-x-image-collector-release-latest.apk を確かめる
#   ./dev-tools/launch-check.sh <APK>                            # 別の APK を確かめる
#   WAIT_SECONDS=60 ./dev-tools/launch-check.sh                  # 開いてから待つ秒数（既定 30）
#
# 確かめること:
#   - ランチャーの Activity を開いて待ったあと、アプリのプロセスが生きていること
#   - logcat にアプリの FATAL EXCEPTION が無いこと（ほかのプロセスのものは数えない）
#   落ちていたら logcat を出して 1 で終わる。GitHub Actions（android-apk.yml）はこれで Release への添付を止める
#
# 注意:
#   - 上書きで入れる（install -r）。署名の違う版（デバッグ版など）が入っているエミュレータでは入らないので、別の AVD を使う

set -u
export MSYS_NO_PATHCONV=1

PKG=com.hilamalu.oshixcollector
APK="${1:-dist/oshi-x-image-collector-release-latest.apk}"
WAIT_SECONDS="${WAIT_SECONDS:-30}"
SDK="${ANDROID_HOME:-${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk}"
A="$SDK/platform-tools/adb"
[ -x "$A.exe" ] && A="$A.exe"

if [ ! -f "$APK" ]; then
    echo "::error::APK がありません: $APK"
    exit 1
fi

"$A" wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
"$A" install -r "$APK" || { echo "::error::APK を入れられませんでした: $APK"; exit 1; }
"$A" logcat -c
# ランチャーに出る Activity を端末に問い合わせて開く（MainActivity の置き場所はアプリごとに違ってよい）
ACTIVITY="$("$A" shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$PKG" | tr -d '\r' | tail -1)"
case "$ACTIVITY" in
    "$PKG"/*) ;;
    *) echo "::error::ランチャーの Activity が見つかりません: $ACTIVITY"; exit 1 ;;
esac
"$A" shell am start -W -n "$ACTIVITY"
"$A" shell sleep "$WAIT_SECONDS"

PID="$("$A" shell pidof "$PKG" | tr -d '\r')"
# クラッシュのバッファには落ちたプロセスの名前が「Process: <パッケージ>」で残る
CRASH="$("$A" logcat -d -b crash | tr -d '\r')"

FAILED=false
if [ -z "$PID" ]; then
    echo "::error::${WAIT_SECONDS}秒後にアプリのプロセスがありません"
    FAILED=true
fi
if echo "$CRASH" | grep -q "Process: $PKG"; then
    echo "::error::logcat にアプリの FATAL EXCEPTION があります"
    FAILED=true
fi

if $FAILED; then
    echo "----- logcat（crash） -----"
    echo "$CRASH"
    echo "----- logcat（main・system） -----"
    "$A" logcat -d -b main -b system
    exit 1
fi

echo "起動の確認 OK（${WAIT_SECONDS}秒後も PID $PID で動いている）"
