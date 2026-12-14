#!/usr/bin/env python3
"""Fetch one agent download and print what a pin needs. It NEVER executes or extracts anything it downloads.

Run as `python3 -I native/tools/agent-pins/agent_artifact.py --workdir <new empty folder> --url URL
[--member NAME] [--expect-sha256 HEX] [--expect-sha512-sri SRI]`. Those five options are all there are: the format is
not an option; a gzip download with --member is read as a tar.gz, anything else as a plain file.

Prints JSON: url, sha256, sha512Sri and size (downloadBytes) of the downloaded bytes, and elfMachine, the ELF machine
read from the first bytes of the program (183 = arm64, 62 = x86-64; null when it is not ELF). For a tar.gz with
--member it adds memberBytes, the uncompressed size of that exact member (a regular file), and installedBytes, the sum
of the sizes of every regular file in the archive (the member and its siblings; directories count nothing): what the
installer writes to the phone and so the pin's installedBytes. A plain executable's pin number is its downloadBytes;
an npm package's is the registry's unpackedSize, read separately.
The archive is refused (STOP, nothing printed) as the phone's installer (AgentPhoneScripts.EXTRACT_PY) would refuse
it: a link or any entry that is neither a regular file nor a directory, an unsafe path (absolute, `..`, backslash,
control character, empty or over 4096 characters), two entries for one path, over 20000 entries, a file over 1 GiB or
over 2 GiB in all; also a member name the pin's own rule rejects, and a damaged archive. The download is kept in the
work folder only; the archive is read in memory (no extraction, so no path or link can be followed).
Cross-checks, before the archive is read: --expect-sha256 for a GitHub asset digest, --expect-sha512-sri for an npm
tarball's dist.integrity.
"""
import argparse, base64, hashlib, json, os, pathlib, re, sys, tarfile, urllib.request, zlib

MEMBER = re.compile(r"(?:\./)?[a-zA-Z0-9_./+-]+")  # AgentPhoneScripts.MEMBER, matched whole
MAX_ENTRIES, MAX_FILE, MAX_TOTAL = 20000, 1 << 30, 1 << 31  # AgentPhoneScripts.EXTRACT_PY's limits


def elf_machine(head):
    if head[:4] != b"\x7fELF":
        return None
    return int.from_bytes(head[18:20], "little")


def safe_path(name):
    """The installer's safe(): the normalized path, None for the archive root, ValueError when unsafe."""
    if not name or len(name) > 4096 or "\\" in name or any(ord(c) < 32 for c in name):
        raise ValueError(name)
    if name.startswith("/") or ".." in name.split("/"):
        raise ValueError(name)
    value = pathlib.PurePosixPath(name)
    return None if str(value) == "." else value


def check_entries(members):
    """STOPs on what the installer refuses; returns the installed size, the sum of the regular files."""
    if len(members) > MAX_ENTRIES or sum(m.size for m in members) > MAX_TOTAL:
        sys.exit("STOP: archive is larger than the installer accepts")
    seen = set()
    for m in members:
        if not (m.isdir() or m.isfile()):
            sys.exit(f"STOP: archive holds a link or special file ({m.name!r}); the installer refuses it")
        try:
            path = safe_path(m.name)
        except ValueError:
            sys.exit(f"STOP: unsafe path in archive: {m.name!r}")
        if path is None:
            if not m.isdir():
                sys.exit("STOP: unsafe path in archive: the root is not a directory")
            continue
        if path in seen:
            sys.exit(f"STOP: ambiguous archive: two entries for {str(path)!r}")
        if m.size > MAX_FILE:
            sys.exit(f"STOP: archive file {m.name!r} is larger than the installer accepts")
        seen.add(path)
    return sum(m.size for m in members if m.isfile())


def measure_tar(path, member, out):
    try:
        if not MEMBER.fullmatch(member) or safe_path(member) is None:
            raise ValueError(member)
    except ValueError:
        sys.exit(f"STOP: unsafe member name {member!r}")
    try:
        with tarfile.open(path, mode="r:gz") as t:
            members = t.getmembers()
            installed = check_entries(members)
            m = next((x for x in members if x.name == member), None)
            if m is None:
                sys.exit(f"STOP: member {member} not in archive; first entries {[x.name for x in members[:8]]}")
            if not m.isfile():
                sys.exit("STOP: member is not a regular file")
            out["memberBytes"] = m.size
            out["installedBytes"] = installed
            with t.extractfile(m) as f:
                out["elfMachine"] = elf_machine(f.read(32))
    except (tarfile.TarError, EOFError, OSError, zlib.error) as e:
        sys.exit(f"STOP: archive is damaged ({type(e).__name__})")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--workdir", required=True)
    ap.add_argument("--url", required=True)
    ap.add_argument("--member")
    ap.add_argument("--expect-sha256")
    ap.add_argument("--expect-sha512-sri")
    a = ap.parse_args()
    os.makedirs(a.workdir)  # must be new
    path = os.path.join(a.workdir, "download")
    s256, s512, size = hashlib.sha256(), hashlib.sha512(), 0
    req = urllib.request.Request(a.url)
    with urllib.request.urlopen(req) as r, open(path, "wb") as f:
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            s256.update(b); s512.update(b); size += len(b); f.write(b)
    out = {"url": a.url, "sha256": s256.hexdigest(), "downloadBytes": size}
    if a.expect_sha256 and a.expect_sha256 != out["sha256"]:
        sys.exit("STOP: sha256 differs from the source's own digest")
    sri = "sha512-" + base64.b64encode(s512.digest()).decode()
    out["sha512Sri"] = sri
    if a.expect_sha512_sri and a.expect_sha512_sri != sri:
        sys.exit("STOP: sha512 differs from the registry's integrity")
    with open(path, "rb") as f:
        head = f.read(4)
    if head[:2] == b"\x1f\x8b" and a.member is not None:
        measure_tar(path, a.member, out)
    else:
        with open(path, "rb") as f:
            out["elfMachine"] = elf_machine(f.read(32))
    print(json.dumps(out))


if __name__ == "__main__":
    main()
