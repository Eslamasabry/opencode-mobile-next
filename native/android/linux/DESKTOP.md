# In-app Linux desktop

Open Linux, then **Open desktop**. To work in an existing phone project, browse into its folder and choose **Open this folder in desktop**. The selected directory is writable at `/root/Workspace`. Saving a file there changes the original. Without a selection, Workspace lives in the desktop's own home.

The desktop activity is private to the mobile app. There is no second launcher, companion APK, remote host, forwarded display port or clipboard bridge. Android handles pairing and keyboard layout. Tap to click, hold for the context menu, drag to move and scroll with two fingers. Save before stopping. Android can also end the process under memory pressure.

## Storage and startup

- The existing phone runtime stays on its own version and installation path. Desktop uses a checksum-pinned Ubuntu Base 26.04.1 LTS for arm64 or amd64. Read the [Ubuntu Base release directory](https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/) when updating both digests.
- Represent archive hard links with relative symlinks to avoid duplicating the multicall executable. For the PRoot loader, select the individual GNU binaries included in the same base wherever a Rust coreutils alias has a GNU counterpart.
- Download packages via signed Ubuntu repositories inside a fresh staging directory. Publish `files/desktop-v1` only on successful setup. Retry discards staging only. A future update must explicitly preserve desktop home data. Never treat a missing marker as permission to discard an existing desktop.
- DesktopSession owns one PRoot tree and a filesystem socket. Xtigervnc uses a mode 0600 Unix socket with no TCP listener. X clients use a per-session cookie. The display client supports raw framebuffer updates only.
- PRoot shares the Android app UID. Folder selection limits the intended mount and is not a security boundary for hostile code. Desktop refuses to start during protected agent mode.

## Quick verification

Run the Desktop tests in android/linux and LinuxDesktopEntryTest in feature/linux. On an expendable Android profile, check setup, first frame, terminal typing, mouse buttons, wheel, touch, screen rotation, device disconnect while holding Ctrl, stop/reopen and project file persistence. Verify the original phone terminal still sees its files. Do not use owner projects for destructive checks.

## Android component review

| Change | Component | Exposure | Input checks |
| --- | --- | --- | --- |
| CR16-DESKTOP | .desktop.DesktopActivity | Non-exported, explicit internal intent only, no filter or URI grant | Optional project path is validated again at bind time. Only existing non-symlink subdirectories of phone projects are eligible. Commands and socket paths come from the app. |
