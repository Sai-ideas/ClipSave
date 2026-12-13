#!/usr/bin/env bash
set -euo pipefail

report="${1:?Pass an output path for the instrumentation report}"
timeout "${INSTRUMENTATION_TIMEOUT:-180s}" adb shell am instrument -w -r \
  -e scope markdown-save dev.local.clipvault.test/dev.local.clipvault.PinbaoRegression \
  2>&1 | tee "$report"

if ! grep -Eq '^(INSTRUMENTATION_RESULT: stream=)?PASS Pinbao Markdown saving at [0-9]+dp,' "$report" \
    || ! grep -Eq '^INSTRUMENTATION_CODE: -1[[:space:]]*$' "$report"; then
  echo 'Pinbao Markdown save regression did not report success.' >&2
  exit 1
fi
