#!/usr/bin/env python3
"""Release gate: the Node.js and agent download pins must be the real upstream files (B-BUILD-029).

    python3 -I native/tool/qa/verify_pin_checksums.py [--offline]

Reads the Node.js pin from native/engine/agents/pins/agent-pins.json and its copies in SetupScripts.kt (NodePins, the
NODE_INSTALL download) and native/e2e/fixtures/servers/fx_linuxdl.py (PINS).

--offline (no network): the Node version and the arm64/x64 SHA-256 agree in all three files, every hash is 64 hex
digits, and every Node download is the exact node-<version>-linux-<arch>.tar.gz (never .tar.xz). Agent hashes that
fx_linuxdl.py and SetupScripts.kt (OpenCodePins) repeat must agree with agent-pins.json.

Live (the default; scripts/native-release.sh runs it): the offline checks, then <node-dist>/<version>/SHASUMS256.txt
must list exactly the pinned hash for node-<version>-linux-arm64.tar.gz and -x64.tar.gz (a hash that belongs to the
.tar.xz file is named as such), and an HTTP HEAD on every agent artifact URL must answer 200 with the pinned
downloadBytes as its Content-Length when the server sends one.

Exit: 0 every check passed, 1 a pin is wrong, 2 could not check (a file or the network missing).
"""
import argparse
import ast
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

PINS_REL = 'engine/agents/pins/agent-pins.json'
SETUP_REL = 'engine/linuxsetup/src/commonMain/kotlin/io/github/eslamasabry/oc/engine/linuxsetup/SetupScripts.kt'
FX_REL = 'e2e/fixtures/servers/fx_linuxdl.py'
NODE_DIST = 'https://nodejs.org/dist'
ARCHES = ('arm64', 'x64')
HEX64 = re.compile(r'[0-9a-f]{64}')
NODE_URL = re.compile(r'https://nodejs\.org/dist/(?P<dir>[^/]+)/node-(?P<version>[^/]+?)-linux-(?P<arch>[^.]+)\.'
                      r'(?P<suffix>tar\.[a-z0-9]+)$')
USER_AGENT = 'oc-release-pin-check/1'


class CannotCheck(Exception):
    """A source file or the network is missing: the gate cannot say yes."""


def node_file(version, arch, suffix='tar.gz'):
    return f'node-{version}-linux-{arch}.{suffix}'


def read(root, rel):
    path = root / rel
    try:
        return path.read_text(encoding='utf-8')
    except OSError as e:
        raise CannotCheck(f'cannot read {rel}: {e.strerror}') from e


def kotlin_const(text, name):
    m = re.search(rf'\bconst val {name}: String = "([^"]*)"', text)
    return m.group(1) if m else None


def fx_pins(text):
    """The PINS list of fx_linuxdl.py, read without running the file."""
    for node in ast.parse(text).body:
        if isinstance(node, ast.AnnAssign):
            targets = [node.target]
        elif isinstance(node, ast.Assign):
            targets = node.targets
        else:
            continue
        if any(isinstance(t, ast.Name) and t.id == 'PINS' for t in targets) and node.value is not None:
            return ast.literal_eval(node.value)
    raise CannotCheck(f'{FX_REL} has no PINS list')


def load(root):
    try:
        pins = json.loads(read(root, PINS_REL))
    except json.JSONDecodeError as e:
        raise CannotCheck(f'{PINS_REL} is not JSON: {e.msg}') from e
    return {'pins': pins, 'kotlin': read(root, SETUP_REL), 'fx': fx_pins(read(root, FX_REL))}


def check_node_pin(pins, problems):
    node = pins.get('node') or {}
    version, hashes = node.get('version'), node.get('sha256') or {}
    if not isinstance(version, str) or not re.fullmatch(r'v\d+\.\d+\.\d+', version):
        problems.append(f'{PINS_REL}: node.version {version!r} is not v<major>.<minor>.<patch>')
    for arch in ARCHES:
        if not HEX64.fullmatch(str(hashes.get(arch, ''))):
            problems.append(f'{PINS_REL}: node.sha256.{arch} is not a 64-digit lowercase SHA-256')
    return version, {arch: hashes.get(arch) for arch in ARCHES}


def check_kotlin(text, version, hashes, problems):
    block = re.search(r'object NodePins \{(.*?)\n\}', text, re.S)
    node_pins = block.group(1) if block else ''
    if kotlin_const(node_pins, 'VERSION') != version:
        problems.append(f'SetupScripts.kt: NodePins.VERSION {kotlin_const(node_pins, "VERSION")!r} is not {version!r}')
    if kotlin_const(node_pins, 'BASE_URL') != NODE_DIST:
        problems.append(f'SetupScripts.kt: NodePins.BASE_URL is not {NODE_DIST}')
    for arch in ARCHES:
        found = kotlin_const(node_pins, f'SHA256_{arch.upper()}')
        if found != hashes[arch]:
            problems.append(f'SetupScripts.kt: NodePins.SHA256_{arch.upper()} {found} differs from {PINS_REL} '
                            f'node.sha256.{arch} {hashes[arch]}')
    install = [line.rstrip(' \\"') for line in text.splitlines()
               if 'node_arch' in line and ('node_file=' in line or 'oc_download' in line)]
    if len(install) < 2 or not all(line.endswith('node_arch.tar.gz') for line in install):
        problems.append('SetupScripts.kt: NODE_INSTALL must download and keep node-<version>-linux-<arch>.tar.gz, '
                        'the file the pinned hashes are for')
    if '.tar.xz' in text:
        problems.append('SetupScripts.kt: names a .tar.xz file; the Node pins are for the .tar.gz files')


def check_fx(fx, version, hashes, problems):
    seen = {}
    for pin in fx:
        m = NODE_URL.match(str(pin.get('url', '')))
        if not m:
            continue
        arch, name = m.group('arch'), pin.get('name', pin.get('url'))
        seen[arch] = seen.get(arch, 0) + 1
        want = f'https://nodejs.org/dist/{version}/{node_file(version, arch)}'
        if pin['url'] != want:
            problems.append(f'fx_linuxdl.py: {name}: URL {pin["url"]} is not {want} (a .tar.xz or another version '
                            'does not match the pinned .tar.gz hash)')
        if arch in hashes and pin.get('sha256') != hashes[arch]:
            problems.append(f'fx_linuxdl.py: {name}: sha256 {pin.get("sha256")} differs from {PINS_REL} '
                            f'node.sha256.{arch} {hashes[arch]}')
    for arch in ARCHES:
        if seen.get(arch) != 1:
            problems.append(f'fx_linuxdl.py: expected one Node {arch} pin, found {seen.get(arch, 0)}')


def artifacts(pins):
    """(label, artifact) for every agent download in agent-pins.json."""
    for agent in pins.get('agents', []):
        for arch, art in sorted((agent.get('recipe') or {}).get('artifacts', {}).items()):
            yield f'{agent.get("id")} {arch}', art


def check_agents(pins, kotlin, fx, problems):
    by_url = {}
    for label, art in artifacts(pins):
        url, sha = str(art.get('url', '')), str(art.get('sha256', ''))
        by_url.setdefault(url, sha)
        if not HEX64.fullmatch(sha):
            problems.append(f'{PINS_REL}: {label}: sha256 is not a 64-digit lowercase SHA-256')
        if art.get('format') in ('tarGz', 'npmTarGz') and not url.endswith(('.tar.gz', '.tgz')):
            problems.append(f'{PINS_REL}: {label}: format {art.get("format")} but the URL is not a .tar.gz/.tgz: {url}')
    for pin in fx:
        url = pin.get('url')
        if url in by_url and pin.get('sha256') != by_url[url]:
            problems.append(f'fx_linuxdl.py: {pin.get("name", url)}: sha256 differs from {PINS_REL} for {url}')
    block = re.search(r'object OpenCodePins \{(.*?)\n\}', kotlin, re.S)
    opencode = {art.get('sha256') for label, art in artifacts(pins) if label.startswith('opencode2 ')}
    if block and opencode and set(re.findall(r'sha256 = "([^"]*)"', block.group(1))) != opencode:
        problems.append(f'SetupScripts.kt: OpenCodePins hashes differ from {PINS_REL} opencode2 artifacts')


def offline_problems(sources):
    problems = []
    pins = sources['pins']
    version, hashes = check_node_pin(pins, problems)
    check_kotlin(sources['kotlin'], version, hashes, problems)
    check_fx(sources['fx'], version, hashes, problems)
    check_agents(pins, sources['kotlin'], sources['fx'], problems)
    return problems


def http(url, method, timeout):
    req = urllib.request.Request(url, method=method, headers={'User-Agent': USER_AGENT})
    return urllib.request.urlopen(req, timeout=timeout)  # noqa: S310 (the URLs are the pinned https downloads)


def upstream_sums(dist, version, timeout):
    url = f'{dist.rstrip("/")}/{version}/SHASUMS256.txt'
    try:
        with http(url, 'GET', timeout) as resp:
            text = resp.read().decode('utf-8', 'replace')
    except (urllib.error.URLError, OSError) as e:
        raise CannotCheck(f'cannot fetch {url}: {getattr(e, "reason", e)}') from e
    sums = {}
    for line in text.splitlines():
        parts = line.split()
        if len(parts) == 2 and HEX64.fullmatch(parts[0]):
            sums[parts[1].lstrip('*')] = parts[0]
    return sums


def node_live_problems(version, hashes, sums):
    problems = []
    for arch in ARCHES:
        gz, xz = node_file(version, arch), node_file(version, arch, 'tar.xz')
        pinned = hashes[arch]
        if gz not in sums:
            problems.append(f'SHASUMS256.txt for {version} has no line for {gz}')
        elif sums[gz] != pinned and sums.get(xz) == pinned:
            problems.append(f'node {arch}: the pinned SHA-256 {pinned} is the hash of {xz}, but the app downloads '
                            f'{gz}, whose upstream SHA-256 is {sums[gz]}')
        elif sums[gz] != pinned:
            problems.append(f'node {arch}: the pinned SHA-256 {pinned} is not upstream {gz} ({sums[gz]})')
    return problems


def artifact_problem(label, art, timeout):
    url = art.get('url', '')
    try:
        with http(url, 'HEAD', timeout) as resp:
            status, length = resp.status, resp.headers.get('Content-Length')
    except urllib.error.HTTPError as e:
        return f'{label}: HEAD {url} answered HTTP {e.code}'
    except (urllib.error.URLError, OSError) as e:
        raise CannotCheck(f'{label}: cannot reach {url}: {getattr(e, "reason", e)}') from e
    if status != 200:
        return f'{label}: HEAD {url} answered HTTP {status}, not 200'
    want = art.get('downloadBytes')
    if length is not None and not length.strip().isdigit():
        return f'{label}: HEAD {url} sent a Content-Length that is not a number'
    if length is not None and want is not None and int(length) != int(want):
        return f'{label}: {url} is {length} bytes upstream, the pin says downloadBytes {want}'
    return None


def live_problems(sources, dist, timeout):
    pins = sources['pins']
    node = pins['node']
    problems = node_live_problems(node['version'], node['sha256'], upstream_sums(dist, node['version'], timeout))
    checked = set()
    for label, art in artifacts(pins):
        key = (art.get('url'), art.get('downloadBytes'))
        if key in checked:
            continue
        checked.add(key)
        problem = artifact_problem(label, art, timeout)
        if problem:
            problems.append(problem)
    return problems


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument('--offline', action='store_true', help='structural checks only, no network')
    ap.add_argument('--native-root', type=Path, default=Path(__file__).resolve().parents[2])
    ap.add_argument('--node-dist', default=NODE_DIST, help='base of the Node.js downloads (tests point it elsewhere)')
    ap.add_argument('--timeout', type=float, default=30.0)
    args = ap.parse_args(argv)
    try:
        sources = load(args.native_root)
        problems = offline_problems(sources)
        if not problems and not args.offline:
            problems = live_problems(sources, args.node_dist, args.timeout)
    except CannotCheck as e:
        print(f'verify_pin_checksums: cannot check: {e}', file=sys.stderr)
        return 2
    for problem in problems:
        print(f'verify_pin_checksums: MISMATCH: {problem}', file=sys.stderr)
    mode = 'offline' if args.offline else 'live'
    print(f'verify_pin_checksums: {mode}: {"FAIL" if problems else "PASS"} ({len(problems)} problem(s))')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
