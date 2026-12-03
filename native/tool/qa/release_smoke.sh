#!/usr/bin/env bash
# Release smoke: checks a-h on one connected Android device or emulator (update, server, reply, permission,
# Conversations, agents, Settings pages, force-stop relaunch), then a logcat gate for crashes and ANRs of the app; a
# failed check leaves failure-<check>.xml (and .png on an emulator). Details: native/tool/qa/release_smoke.py.
#
#   OC_SMOKE_SERIAL=<adb serial> [OC_ADB=<adb>] native/tool/qa/release_smoke.sh --new-apk <build.apk> [--previous-apk <old.apk>]
#       [--out DIR] [--commit SHA]        optional env: OC_SMOKE_PROJECT (a project name to pick for a new conversation)
#
# The serial is only ever read from the environment. Exit: 0 all passed, 1 a check or logcat failed, 2 could not run.
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
case "${1:-}" in -h | --help) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;; esac
command -v python3 >/dev/null || { echo "release smoke: python3 is needed" >&2; exit 2; }
# adb: OC_ADB, else PATH, else the Android SDK platform-tools (release_smoke.py finds it).
exec python3 -I "$here/release_smoke.py" "$@"
