#!/usr/bin/env bash
# Only call on an instrumentation failure in disposable synthetic-emulator CI.
set -euo pipefail
case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) exit 0;; esac
if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ] &&
   [ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]; then exit 0; fi
echo "Phonei app/test crash exception stack (synthetic emulator only):"
# No main log buffer, system logs, user data, or broad log artifact. Bound the crash
# buffer and restrict output to Java fatal exceptions belonging to Phonei packages.
adb logcat -b crash -d -v brief -t 120 | awk '
  /AndroidRuntime.*FATAL EXCEPTION/ { show=0; header=$0; next }
  /AndroidRuntime.*Process:/ {
    show = ($0 ~ /Process: com\.phonei\.(app\.dev|emulator\.tests|reader\.qa), PID:/)
    if (show && header != "") print header
    if (show) print
    next
  }
  show && /AndroidRuntime/ { print }
'
