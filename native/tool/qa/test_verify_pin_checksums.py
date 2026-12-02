#!/usr/bin/env python3
"""Tests for verify_pin_checksums.py, the release gate on the Node.js and agent download pins (B-BUILD-029).

    python3 -I -m unittest native/tool/qa/test_verify_pin_checksums.py

Offline: the live mode is pointed at a local mock server (127.0.0.1) that serves a synthetic SHASUMS256.txt and answers
HEAD for synthetic agent artifacts, so no test touches the network.
"""
import http.server
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
TOOL = os.path.join(HERE, 'verify_pin_checksums.py')
NATIVE = os.path.abspath(os.path.join(HERE, '..', '..'))

PINS_REL = 'engine/agents/pins/agent-pins.json'
SETUP_REL = 'engine/linuxsetup/src/commonMain/kotlin/io/github/eslamasabry/oc/engine/linuxsetup/SetupScripts.kt'
FX_REL = 'e2e/fixtures/servers/fx_linuxdl.py'

VERSION = 'v9.9.9'
GZ = {'arm64': '1' * 64, 'x64': '2' * 64}
XZ = {'arm64': '3' * 64, 'x64': '4' * 64}
AGENT_SHA = {'arm64': '5' * 64, 'x64': '6' * 64}
AGENT_BYTES = {'arm64': 11, 'x64': 12}


def shasums(version=VERSION, gz=None, xz=None, drop_gz=()):
    gz, xz = gz or GZ, xz or XZ
    lines = []
    for arch in ('arm64', 'x64'):
        if arch not in drop_gz:
            lines.append(f'{gz[arch]}  node-{version}-linux-{arch}.tar.gz')
        lines.append(f'{xz[arch]}  node-{version}-linux-{arch}.tar.xz')
    lines.append(f'{"7" * 64}  node-{version}-darwin-arm64.tar.gz')
    return ('\n'.join(lines) + '\n').encode()


class MockHandler(http.server.BaseHTTPRequestHandler):
    """Serves ROUTES: path -> (status, body bytes, Content-Length to announce or None for the body's length)."""
    routes = {}

    def _answer(self, with_body):
        status, body, length = self.routes.get(self.path, (404, b'not found', None))
        self.send_response(status)
        self.send_header('Content-Length', str(len(body) if length is None else length))
        self.end_headers()
        if with_body:
            self.wfile.write(body)

    def do_GET(self):  # noqa: N802 (http.server's name)
        self._answer(True)

    def do_HEAD(self):  # noqa: N802
        self._answer(False)

    def log_message(self, *args):
        return None


def kotlin_source(version=VERSION, arm64=None, x64=None, suffix='tar.gz'):
    arm64, x64 = arm64 or GZ['arm64'], x64 or GZ['x64']
    return (
        'public val NODE_INSTALL: String = """\n'
        f"node_file=/var/cache/oc-setup/node-${{'$'}}node_version-linux-${{'$'}}node_arch.{suffix}\n"
        f"oc_download \"${{NodePins.BASE_URL}}/${{'$'}}node_version/node-${{'$'}}node_version-linux-"
        f"${{'$'}}node_arch.{suffix}\" \\\n"
        '"""\n'
        'public object NodePins {\n'
        f'    public const val VERSION: String = "{version}"\n'
        '    public const val BASE_URL: String = "https://nodejs.org/dist"\n'
        f'    public const val SHA256_ARM64: String = "{arm64}"\n'
        f'    public const val SHA256_X64: String = "{x64}"\n'
        '}\n')


def fx_source(version=VERSION, arm64=None, x64=None, suffix='tar.gz'):
    arm64, x64 = arm64 or GZ['arm64'], x64 or GZ['x64']
    rows = []
    for arch, sha in (('arm64', arm64), ('x64', x64)):
        url = f'https://nodejs.org/dist/{version}/node-{version}-linux-{arch}.{suffix}'
        rows.append(f'    {{"name": "node {arch}", "url": "{url}", "sha256": "{sha}", "source": "x"}},\n')
    return 'PINS: list[dict[str, str]] = [\n' + ''.join(rows) + ']\n'


class Fixture(unittest.TestCase):
    """A synthetic native tree in a temp folder; the agent and Node URLs point at self.base."""
    base = 'http://127.0.0.1:9'

    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.root, ignore_errors=True)
        MockHandler.routes = {f'/dist/{VERSION}/SHASUMS256.txt': (200, shasums(), None)}
        for arch in ('arm64', 'x64'):
            MockHandler.routes[f'/agents/one-{arch}.tgz'] = (200, b'x' * AGENT_BYTES[arch], None)
        self.write_tree()

    def write_tree(self, node_pins=None, kotlin=None, fx=None, agents=None):
        artifacts = {arch: {'url': f'{self.base}/agents/one-{arch}.tgz', 'sha256': AGENT_SHA[arch], 'format': 'tarGz',
                            'member': 'bin/one', 'downloadBytes': AGENT_BYTES[arch]} for arch in ('arm64', 'x64')}
        pins = {'schema': 1, 'node': {'version': VERSION, 'sha256': dict(node_pins or GZ)},
                'agents': agents if agents is not None else [{'id': 'one', 'recipe': {'artifacts': artifacts}}]}
        for rel, text in ((PINS_REL, json.dumps(pins, indent=2)), (SETUP_REL, kotlin or kotlin_source()),
                          (FX_REL, fx or fx_source())):
            path = os.path.join(self.root, rel)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, 'w', encoding='utf-8') as fh:
                fh.write(text)

    def run_tool(self, *args, root=None):
        env = {k: v for k, v in os.environ.items() if not k.lower().endswith('_proxy')}
        cmd = [sys.executable, '-I', TOOL, '--native-root', root or self.root,
               '--node-dist', f'{self.base}/dist', *args]
        p = subprocess.run(cmd, env=env, capture_output=True, text=True, timeout=60)
        return p.returncode, p.stdout + p.stderr


class Offline(Fixture):
    def test_B_BUILD_029_the_repository_pins_agree_offline(self):
        code, out = self.run_tool('--offline', root=NATIVE)
        self.assertEqual(code, 0, out)

    def test_B_BUILD_029_offline_a_hash_that_differs_between_sources_fails_naming_the_file(self):
        self.write_tree(kotlin=kotlin_source(arm64='9' * 64))
        code, out = self.run_tool('--offline')
        self.assertEqual(code, 1, out)
        self.assertIn('SetupScripts.kt', out)
        self.assertIn('arm64', out)

    def test_B_BUILD_029_offline_a_tar_xz_node_url_fails(self):
        self.write_tree(fx=fx_source(suffix='tar.xz'))
        code, out = self.run_tool('--offline')
        self.assertEqual(code, 1, out)
        self.assertIn('fx_linuxdl.py', out)
        self.assertIn('.tar.xz', out)

    def test_B_BUILD_029_offline_a_tar_xz_download_in_the_setup_script_fails(self):
        self.write_tree(kotlin=kotlin_source(suffix='tar.xz'))
        code, out = self.run_tool('--offline')
        self.assertEqual(code, 1, out)
        self.assertIn('.tar.gz', out)

    def test_B_BUILD_029_offline_a_malformed_hash_fails(self):
        self.write_tree(node_pins={'arm64': 'zz', 'x64': GZ['x64']})
        code, out = self.run_tool('--offline')
        self.assertEqual(code, 1, out)
        self.assertIn('agent-pins.json', out)


class Live(Fixture):
    """Live mode against a local mock of nodejs.org/dist and of the agents' download hosts."""

    @classmethod
    def setUpClass(cls):
        cls.server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), MockHandler)
        cls.base = f'http://127.0.0.1:{cls.server.server_address[1]}'
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def test_B_BUILD_029_a_tar_xz_hash_pasted_for_the_tar_gz_url_fails_naming_the_mismatch(self):
        node = {'arm64': XZ['arm64'], 'x64': GZ['x64']}
        self.write_tree(node_pins=node, kotlin=kotlin_source(arm64=XZ['arm64']), fx=fx_source(arm64=XZ['arm64']))
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn(f'node-{VERSION}-linux-arm64.tar.xz', out)
        self.assertIn(f'node-{VERSION}-linux-arm64.tar.gz', out)
        self.assertNotIn('linux-x64.tar.xz', out)

    def test_B_BUILD_029_matching_tar_gz_hashes_and_http_200_pass(self):
        code, out = self.run_tool()
        self.assertEqual(code, 0, out)

    def test_B_BUILD_029_a_missing_tar_gz_line_in_shasums_fails(self):
        MockHandler.routes[f'/dist/{VERSION}/SHASUMS256.txt'] = (200, shasums(drop_gz=('x64',)), None)
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn(f'node-{VERSION}-linux-x64.tar.gz', out)

    def test_B_BUILD_029_an_agent_artifact_answering_404_fails(self):
        del MockHandler.routes['/agents/one-x64.tgz']
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn('404', out)
        self.assertIn('one x64', out)

    def test_B_BUILD_029_an_agent_artifact_with_another_content_length_fails(self):
        MockHandler.routes['/agents/one-arm64.tgz'] = (200, b'x' * AGENT_BYTES['arm64'], 999)
        code, out = self.run_tool()
        self.assertEqual(code, 1, out)
        self.assertIn('999', out)
        self.assertIn('one arm64', out)

    def test_B_BUILD_029_an_unreachable_shasums_file_cannot_pass(self):
        del MockHandler.routes[f'/dist/{VERSION}/SHASUMS256.txt']
        code, out = self.run_tool()
        self.assertNotEqual(code, 0, out)
        self.assertIn('SHASUMS256.txt', out)


if __name__ == '__main__':
    unittest.main(verbosity=2)
