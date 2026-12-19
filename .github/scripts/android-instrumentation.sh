#!/usr/bin/env bash
set -euo pipefail

scope="${1:?Pass the regression scope}"
report="${2:?Pass an output path for the instrumentation report}"
case "$scope" in
  markdown-save) suite='Pinbao Markdown saving' ;;
  article-images) suite='article image round trip' ;;
  backup) suite='portable backup' ;;
  *) echo "Unknown Pinbao regression scope: $scope" >&2; exit 2 ;;
esac

timeout "${INSTRUMENTATION_TIMEOUT:-180s}" adb shell am instrument -w -r \
  -e scope "$scope" dev.local.clipvault.test/dev.local.clipvault.PinbaoRegression \
  2>&1 | tee "$report"

if ! grep -Eq "^(INSTRUMENTATION_RESULT: stream=)?PASS $suite at [0-9]+dp," "$report" \
    || ! grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$report"; then
  echo "Pinbao regression did not report success for $scope." >&2
  exit 1
fi
