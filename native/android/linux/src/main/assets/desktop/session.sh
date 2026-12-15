#!/bin/sh
set -eu
umask 077
export HOME=/root DISPLAY=:41 XDG_RUNTIME_DIR=/tmp/run-oc XAUTHORITY=/tmp/oc-auth
export NO_AT_BRIDGE=1 LIBGL_ALWAYS_SOFTWARE=1
export QT_QPA_PLATFORM=xcb QT_X11_NO_MITSHM=1
mkdir -p "$XDG_RUNTIME_DIR" /tmp/.X11-unix /root/Desktop /root/Workspace
chmod 700 "$XDG_RUNTIME_DIR"
rm -f /tmp/.X41-lock /tmp/.X11-unix/X41 /tmp/desk.sock "$XAUTHORITY" /tmp/oc-auth-c /tmp/oc-auth-l
touch "$XAUTHORITY"
xauth -f "$XAUTHORITY" add "$DISPLAY" . "$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
Xtigervnc "$DISPLAY" -geometry "$1" -depth 24 -rfbunixpath /tmp/desk.sock -rfbunixmode 0600 -rfbport -1 -SecurityTypes None -nolisten tcp -auth "$XAUTHORITY" -AlwaysShared -AcceptCutText=0 -SendCutText=0 &
server=$!
trap 'kill "$server" 2>/dev/null || true; rm -f /tmp/desk.sock "$XAUTHORITY"' EXIT
i=0
until xdpyinfo >/dev/null 2>&1; do
    kill -0 "$server"
    i=$((i+1))
    [ "$i" -lt 200 ] || exit 1
    sleep 0.1
done
cd /root/Workspace
dbus-run-session -- sh -ec '
  openbox &
  manager=$!
  tint2 &
  pcmanfm-qt /root/Workspace &
  qterminal -w /root/Workspace &
  wait "$manager"
'
