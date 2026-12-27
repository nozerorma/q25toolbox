#!/bin/sh
# Rebuilds the overlay APK bundled in the app. Needs the Android SDK (ANDROID_HOME).
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"; BT="$SDK/build-tools/34.0.0"
# Not named .apk: git ignores those.
OUT=../../app/src/main/assets/hotfixes/power_profile/power_profile.overlay
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$BT/aapt2" compile --dir res -o "$T/res.zip"
"$BT/aapt2" link -I "$SDK/platforms/android-34/android.jar" --manifest AndroidManifest.xml -o "$T/u.apk" "$T/res.zip"
"$BT/zipalign" -f 4 "$T/u.apk" "$T/a.apk"
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out "$OUT" "$T/a.apk"
rm -f "$OUT.idsig"
