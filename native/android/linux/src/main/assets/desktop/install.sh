#!/bin/sh
set -eu
export DEBIAN_FRONTEND=noninteractive
export HOME=/root
printf '#!/bin/sh\nexit 101\n' >/usr/sbin/policy-rc.d
chmod 755 /usr/sbin/policy-rc.d
printf 'APT::Sandbox::User "root";\nAcquire::Retries "2";\nAcquire::Languages "none";\n' >/etc/apt/apt.conf.d/01-oc-desktop
# Skip unused Ubuntu themes. Keep Adwaita, hicolor and the active application icons.
printf 'path-exclude=/usr/share/icons/Humanity*/*\npath-exclude=/usr/share/icons/ubuntu-mono-*/*\n' >/etc/dpkg/dpkg.cfg.d/oc-desktop
apt-get update -o APT::Update::Error-Mode=any
apt-get install -y --no-install-recommends tigervnc-standalone-server xauth x11-utils x11-xkb-utils xkb-data dbus-x11 openbox tint2 pcmanfm-qt featherpad qterminal fonts-dejavu-core adwaita-icon-theme git ca-certificates
apt-get clean
mkdir -p /root/.config/openbox
cat >/root/.config/openbox/menu.xml <<'MENU'
<openbox_menu xmlns="http://openbox.org/3.4/menu">
  <menu id="root-menu" label="Workspace">
    <item label="Terminal"><action name="Execute"><command>qterminal -w /root/Workspace</command></action></item>
    <item label="Files"><action name="Execute"><command>pcmanfm-qt /root/Workspace</command></action></item>
    <item label="Text editor"><action name="Execute"><command>featherpad</command></action></item>
  </menu>
</openbox_menu>
MENU
printf '%s\n' 'PS1="\[\e[36m\]\w\[\e[0m\] $ "' > /root/.bashrc
for tool in Xtigervnc xauth dbus-run-session openbox tint2 pcmanfm-qt featherpad qterminal; do command -v "$tool" >/dev/null; done
mkdir -p /root/.config/tint2
sed '/^launcher_item_app = /d' /etc/xdg/tint2/tint2rc >/root/.config/tint2/tint2rc
cat >>/root/.config/tint2/tint2rc <<'PANEL'
launcher_item_app = qterminal.desktop
launcher_item_app = pcmanfm-qt.desktop
launcher_item_app = featherpad.desktop
PANEL
# Use the installed Adwaita symbols for the panel even without a full LXQt icon theme.
mkdir -p /root/.local/share/applications
for pair in qterminal:utilities-terminal pcmanfm-qt:system-file-manager; do
    app=${pair%:*}
    icon=/usr/share/icons/Adwaita/symbolic/legacy/${pair#*:}-symbolic.svg
    if [ -f "$icon" ]; then
        sed "s|^Icon=.*|Icon=$icon|" "/usr/share/applications/$app.desktop" >"/root/.local/share/applications/$app.desktop"
    fi
done
