#!/usr/bin/env bash
set -euo pipefail

sdk_root="$RUNNER_TEMP/android-sdk"
archive="$RUNNER_TEMP/android-command-line-tools.zip"
curl --fail --silent --show-error --location --retry 3 \
  https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip \
  --output "$archive"
echo "5fdcc763663eefb86a5b8879697aa6088b041e70  $archive" | sha1sum --check
mkdir -p "$sdk_root/cmdline-tools"
unzip -q "$archive" -d "$sdk_root/cmdline-tools"
mv "$sdk_root/cmdline-tools/cmdline-tools" "$sdk_root/cmdline-tools/latest"
sdkmanager="$sdk_root/cmdline-tools/latest/bin/sdkmanager"
"$sdkmanager" --sdk_root="$sdk_root" --licenses < <(yes) > /dev/null
"$sdkmanager" --sdk_root="$sdk_root" "$@"
echo "ANDROID_HOME=$sdk_root" >> "$GITHUB_ENV"
echo "ANDROID_SDK_ROOT=$sdk_root" >> "$GITHUB_ENV"
