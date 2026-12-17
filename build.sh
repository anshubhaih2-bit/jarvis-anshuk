#!/usr/bin/env bash
# JARVIS - Anshu Edition: one-command APK builder.
# Works in Google Cloud Shell (shell.cloud.google.com) or any Linux machine with internet.
# Usage:   bash build.sh
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"
TOOLS="$HOME/jarvis-tools"
SDK="$TOOLS/android-sdk"
GRADLE_VER=8.9
mkdir -p "$TOOLS" "$SDK"
say(){ printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }

# Java 17 matches this project best; use it when it is installed
J17="$(ls -d /usr/lib/jvm/*17* 2>/dev/null | head -1 || true)"
if [ -n "$J17" ]; then export JAVA_HOME="$J17"; export PATH="$JAVA_HOME/bin:$PATH"; fi
command -v java >/dev/null || { echo "Java not found. In Cloud Shell it is preinstalled."; exit 1; }
java -version 2>&1 | head -1

say "1/4  Android SDK (first run only, about 1-2 minutes)"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  curl -fL --retry 3 -o "$TOOLS/cmdline.zip" https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  rm -rf "$SDK/cmdline-tools"; mkdir -p "$SDK/cmdline-tools"
  unzip -q "$TOOLS/cmdline.zip" -d "$SDK/cmdline-tools"
  mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses >/dev/null 2>&1 || true
"$SDK/cmdline-tools/latest/bin/sdkmanager" "platform-tools" "platforms;android-34" "build-tools;34.0.0"

say "2/4  Gradle $GRADLE_VER (first run only)"
if [ ! -x "$TOOLS/gradle-$GRADLE_VER/bin/gradle" ]; then
  curl -fL --retry 3 -o "$TOOLS/gradle.zip" "https://services.gradle.org/distributions/gradle-$GRADLE_VER-bin.zip"
  unzip -q "$TOOLS/gradle.zip" -d "$TOOLS"
fi
GRADLE="$TOOLS/gradle-$GRADLE_VER/bin/gradle"

say "3/4  Building the APK (first build takes 4-8 minutes, please wait)"
echo "sdk.dir=$SDK" > local.properties
"$GRADLE" assembleDebug --no-daemon --console=plain -Dorg.gradle.jvmargs=-Xmx1536m

APK="app/build/outputs/apk/debug/app-debug.apk"
[ -f "$APK" ] || { echo "Build did not produce an APK. Send the last 30 lines above to your helper."; exit 1; }
cp "$APK" "$ROOT/JARVIS-Anshu.apk"

say "4/4  Done:  $ROOT/JARVIS-Anshu.apk"
if command -v cloudshell >/dev/null 2>&1; then cloudshell download "$ROOT/JARVIS-Anshu.apk"; fi
