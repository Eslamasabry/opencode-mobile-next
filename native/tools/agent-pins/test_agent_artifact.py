#!/usr/bin/env python3
"""Tests for agent_artifact.py, the tool that measures an agent download for its pin (AGENTS-07).

    python3 -I -m unittest discover -s native/tools/agent-pins -p 'test_agent_artifact.py' -v

Offline and synthetic: every download is a small archive or file built here and fetched through a file:// URL, so no
test touches the network. Nothing in an archive is extracted to disk or executed; the tests watch for both.
"""
import base64
import contextlib
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)
import agent_artifact  # noqa: E402 (after the path line above)

NATIVE = os.path.abspath(os.path.join(HERE, '..', '..'))
PIN_FILES = (
    'engine/agents/pins/agent-pins.json',
    'engine/agents/src/commonMain/kotlin/io/github/eslamasabry/oc/engine/agents/catalog/AgentPinsJson.kt',
)


def elf(machine, size):
    """A synthetic ELF header (64-bit, little endian) for `machine`, padded to `size` bytes. Never run."""
    head = b'\x7fELF\x02\x01\x01' + b'\0' * 9 + (2).to_bytes(2, 'little') + machine.to_bytes(2, 'little')
    return head + b'\0' * (size - len(head))


ARM64_ELF = elf(183, 100)
X64_ELF = elf(62, 120)


def reg(name, data, mode=0o644):
    info = tarfile.TarInfo(name)
    info.size, info.mode = len(data), mode
    return info, data


def directory(name):
    info = tarfile.TarInfo(name)
    info.type, info.mode = tarfile.DIRTYPE, 0o755
    return info, None


def link(name, target, kind=tarfile.SYMTYPE):
    info = tarfile.TarInfo(name)
    info.type, info.linkname = kind, target
    return info, None


class AgentArtifactTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix='agent-artifact-test-')
        self.addCleanup(shutil.rmtree, self.tmp)
        self.workdir = os.path.join(self.tmp, 'work')
        self.marker = os.path.join(self.tmp, 'ran')

    def tar_gz(self, entries):
        path = os.path.join(self.tmp, 'agent.tar.gz')
        with tarfile.open(path, 'w:gz') as t:
            for info, data in entries:
                t.addfile(info, io.BytesIO(data) if data is not None else None)
        return path

    def plain(self, data):
        path = os.path.join(self.tmp, 'agent-bin')
        Path(path).write_bytes(data)
        return path

    def run_tool(self, source, *extra):
        """Runs main() as the command line would; returns (exit message or None, printed text)."""
        argv = ['agent_artifact.py', '--workdir', self.workdir, '--url', Path(source).as_uri(), *extra]
        out = io.StringIO()
        never = AssertionError('the tool must not extract or execute anything')
        with mock.patch.object(sys, 'argv', argv), contextlib.redirect_stdout(out), \
                mock.patch.object(tarfile.TarFile, 'extract', side_effect=never), \
                mock.patch.object(tarfile.TarFile, 'extractall', side_effect=never), \
                mock.patch.object(subprocess, 'Popen', side_effect=never), \
                mock.patch.object(os, 'system', side_effect=never):
            try:
                agent_artifact.main()
            except SystemExit as stop:
                return str(stop.code), out.getvalue()
        return None, out.getvalue()

    def measured(self, source, *extra):
        stop, printed = self.run_tool(source, *extra)
        self.assertIsNone(stop, stop)
        return json.loads(printed)

    def refused(self, source, *extra):
        stop, printed = self.run_tool(source, *extra)
        self.assertIsNotNone(stop, 'expected a STOP, got ' + printed)
        self.assertTrue(stop.startswith('STOP:'), stop)
        self.assertEqual('', printed, 'a refused download prints no measurement')
        return stop

    # Check 1: multi-file tar has full installedBytes and distinct memberBytes; single member unchanged.

    def test_B_AGENT_007_multi_file_tar_counts_every_regular_file_as_installed(self):
        siblings = [reg('lib/libagent.so', b's' * 300), reg('share/doc/README', b'd' * 50, 0o600)]
        path = self.tar_gz([directory('.'), reg('codex', ARM64_ELF, 0o755), directory('lib'), directory('share'),
                            directory('share/doc'), *siblings])
        out = self.measured(path, '--member', 'codex')
        self.assertEqual(100, out['memberBytes'])
        self.assertEqual(100 + 300 + 50, out['installedBytes'])
        self.assertNotEqual(out['memberBytes'], out['installedBytes'])
        self.assertEqual(183, out['elfMachine'])

    def test_B_AGENT_007_single_member_tar_keeps_its_member_size_as_installed(self):
        path = self.tar_gz([reg('codex-aarch64-unknown-linux-musl', ARM64_ELF, 0o755)])
        out = self.measured(path, '--member', 'codex-aarch64-unknown-linux-musl')
        self.assertEqual(100, out['memberBytes'])
        self.assertEqual(100, out['installedBytes'])
        self.assertEqual(183, out['elfMachine'])

    def test_B_AGENT_007_nested_member_is_measured_and_siblings_are_counted(self):
        path = self.tar_gz([directory('pkg'), directory('pkg/bin'), reg('pkg/bin/agent', X64_ELF, 0o755),
                            reg('pkg/bin/helper', b'h' * 7, 0o755)])
        out = self.measured(path, '--member', 'pkg/bin/agent')
        self.assertEqual((120, 127, 62), (out['memberBytes'], out['installedBytes'], out['elfMachine']))

    # Check 2: missing member, unsafe input, digest mismatch, and no extraction or execution.

    def test_B_SEC_002_missing_member_stops(self):
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755)])
        self.assertIn('not in archive', self.refused(path, '--member', 'claude'))

    def test_B_SEC_002_member_that_is_a_directory_stops(self):
        path = self.tar_gz([directory('codex'), reg('codex/x', b'x')])
        self.assertIn('not a regular file', self.refused(path, '--member', 'codex'))

    def test_B_SEC_002_symlink_sibling_stops_like_the_installer(self):
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), link('codex-latest', 'codex')])
        self.assertIn('link', self.refused(path, '--member', 'codex'))

    def test_B_SEC_002_hard_link_sibling_stops_like_the_installer(self):
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), link('codex-copy', 'codex', tarfile.LNKTYPE)])
        self.assertIn('link', self.refused(path, '--member', 'codex'))

    def test_B_SEC_002_required_member_that_is_a_symlink_stops(self):
        path = self.tar_gz([reg('real', ARM64_ELF, 0o755), link('codex', '/bin/sh')])
        self.refused(path, '--member', 'codex')

    def test_B_SEC_002_special_file_sibling_stops(self):
        fifo = tarfile.TarInfo('pipe')
        fifo.type = tarfile.FIFOTYPE
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), (fifo, None)])
        self.refused(path, '--member', 'codex')

    def test_B_SEC_002_path_escaping_or_absolute_sibling_stops(self):
        for bad in ('../escape', 'lib/../../escape', '/etc/escape', 'lib\\escape', 'lib/\x01escape'):
            with self.subTest(bad=bad):
                shutil.rmtree(self.workdir, ignore_errors=True)
                path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), reg(bad, b'x')])
                self.assertIn('unsafe', self.refused(path, '--member', 'codex'))

    def test_B_SEC_002_ambiguous_duplicate_paths_stop(self):
        for twin in ('codex', './codex', 'lib/../codex'):
            with self.subTest(twin=twin):
                shutil.rmtree(self.workdir, ignore_errors=True)
                path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), reg(twin, X64_ELF, 0o755)])
                self.refused(path, '--member', 'codex')

    def test_B_SEC_002_unsafe_member_argument_stops(self):
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755)])
        for bad in ('../codex', '/codex', 'co dex', ''):
            with self.subTest(bad=bad):
                shutil.rmtree(self.workdir, ignore_errors=True)
                self.refused(path, '--member', bad)

    def test_B_SEC_002_damaged_archive_stops(self):
        whole = Path(self.tar_gz([reg('codex', ARM64_ELF, 0o755), reg('lib/a', os.urandom(4096))])).read_bytes()
        cut = os.path.join(self.tmp, 'cut.tar.gz')
        Path(cut).write_bytes(whole[: len(whole) // 2])
        self.assertIn('damaged', self.refused(cut, '--member', 'codex'))

    def test_B_SEC_002_sha256_mismatch_stops_before_the_archive_is_read(self):
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755)])
        with mock.patch.object(tarfile, 'open', side_effect=AssertionError('read after a digest mismatch')):
            self.assertIn('sha256 differs', self.refused(path, '--member', 'codex', '--expect-sha256', '0' * 64))

    def test_B_SEC_002_sha512_integrity_mismatch_stops(self):
        path = self.tar_gz([reg('package/cli.js', b'console.log(1)\n')])
        wrong = 'sha512-' + base64.b64encode(b'\0' * 64).decode()
        self.assertIn('sha512 differs', self.refused(path, '--expect-sha512-sri', wrong))

    def test_B_SEC_002_nothing_is_extracted_or_executed(self):
        script = ('#!/bin/sh\ntouch ' + self.marker + '\n').encode()
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), reg('postinstall.sh', script, 0o755),
                            directory('lib'), reg('lib/hook.sh', script, 0o755)])
        out = self.measured(path, '--member', 'codex')
        self.assertEqual(100 + 2 * len(script), out['installedBytes'])
        self.assertEqual(['download'], sorted(os.listdir(self.workdir)), 'only the download is kept')
        self.assertFalse(os.path.exists(self.marker), 'an archive script ran')

    # Check 3: existing hash and ELF checks retained; executable and npm results unchanged; no pin changes.

    def test_B_AGENT_007_digests_and_sizes_are_those_of_the_downloaded_bytes(self):
        path = self.tar_gz([reg('codex', ARM64_ELF, 0o755), reg('lib/a', b'a' * 10)])
        data = Path(path).read_bytes()
        sri = 'sha512-' + base64.b64encode(hashlib.sha512(data).digest()).decode()
        out = self.measured(path, '--member', 'codex', '--expect-sha256', hashlib.sha256(data).hexdigest(),
                            '--expect-sha512-sri', sri)
        self.assertEqual(hashlib.sha256(data).hexdigest(), out['sha256'])
        self.assertEqual(len(data), out['downloadBytes'])
        self.assertEqual(sri, out['sha512Sri'])

    def test_B_AGENT_007_plain_executable_result_is_unchanged(self):
        path = self.plain(X64_ELF)
        out = self.measured(path, '--expect-sha256', hashlib.sha256(X64_ELF).hexdigest())
        self.assertEqual({'url', 'sha256', 'downloadBytes', 'sha512Sri', 'elfMachine'}, set(out))
        self.assertEqual((120, 62), (out['downloadBytes'], out['elfMachine']))

    def test_B_AGENT_007_non_elf_member_reports_no_machine(self):
        path = self.tar_gz([reg('codex', b'#!/bin/sh\necho no\n', 0o755)])
        self.assertIsNone(self.measured(path, '--member', 'codex')['elfMachine'])

    def test_B_AGENT_007_package_tarball_without_member_is_unchanged(self):
        """An npm package tarball read without --member: the result is the plain-download one, as before."""
        path = self.tar_gz([directory('package'), reg('package/package.json', b'{}'), reg('package/cli.js', b'x')])
        out = self.measured(path)
        self.assertEqual({'url', 'sha256', 'downloadBytes', 'sha512Sri', 'elfMachine'}, set(out))
        self.assertIsNone(out['elfMachine'])

    def test_B_AGENT_007_workdir_must_be_new(self):
        os.makedirs(self.workdir)
        with self.assertRaises(FileExistsError):
            self.run_tool(self.plain(X64_ELF))

    def test_B_AGENT_007_measuring_changes_no_pin_file(self):
        before = {p: hashlib.sha256(Path(NATIVE, p).read_bytes()).hexdigest() for p in PIN_FILES}
        self.measured(self.tar_gz([reg('codex', ARM64_ELF, 0o755), reg('lib/a', b'a')]), '--member', 'codex')
        after = {p: hashlib.sha256(Path(NATIVE, p).read_bytes()).hexdigest() for p in PIN_FILES}
        self.assertEqual(before, after)


if __name__ == '__main__':
    unittest.main()
