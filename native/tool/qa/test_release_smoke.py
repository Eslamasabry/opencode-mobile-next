#!/usr/bin/env python3
"""Self-tests for native/tool/qa/release_smoke.py (Level 2: walkthroughs a-h, the logcat crash gate, failure dumps).

    python3 -I -m unittest discover -s native/tool/qa -p test_release_smoke.py
    (tool/release/test/run_tests.sh runs it, and so :quality:releaseToolsSelfTest and the fast lane)

No device, no adb, no network: the logcat reader and the result file are plain functions, and the failure dump runs
against a fake adb written into a temporary folder.
"""
import importlib.util, json, os, shutil, stat, tempfile, unittest, warnings
import xml.etree.ElementTree as ET
from unittest import mock

warnings.simplefilter("ignore", ResourceWarning)

HERE = os.path.dirname(os.path.abspath(__file__))
PKG = 'io.github.eslamasabry.opencode_mobile'


def load():
    spec = importlib.util.spec_from_file_location('release_smoke', os.path.join(HERE, 'release_smoke.py'))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def line(tag, text, level='E'):
    return f'12-03 10:00:00.000  4321  4321 {level} {tag}: {text}'


OWN_FATAL = '\n'.join([
    line('AndroidRuntime', 'FATAL EXCEPTION: main'),
    line('AndroidRuntime', f'Process: {PKG}, PID: 4321'),
    line('AndroidRuntime', 'java.lang.IllegalStateException: boom'),
    line('AndroidRuntime', '\tat io.github.eslamasabry.oc.Thing.run(Thing.kt:1)'),
])
OTHER_FATAL = '\n'.join([
    line('AndroidRuntime', 'FATAL EXCEPTION: main'),
    line('AndroidRuntime', 'Process: com.example.other, PID: 999'),
    line('AndroidRuntime', 'java.lang.NullPointerException'),
])
OWN_ANR = line('ActivityManager', f'ANR in {PKG} ({PKG}/.MainActivity)')
DUPLICATE_KEY = line('AndroidRuntime', 'java.lang.IllegalArgumentException: Key "ses_1" was already used. If you are '
                     'using LazyColumn/Row please make sure you provide a unique key for each item.')
LOOKAHEAD = '\n'.join([
    line('System.err', 'java.lang.IllegalArgumentException: Failed requirement.', level='W'),
    line('System.err', '\tat androidx.compose.ui.node.LookaheadPassDelegate.measure-BRTryo0(Unknown Source:12)',
         level='W'),
])
CLEAN = '\n'.join([
    line('ActivityTaskManager', f'Displayed {PKG}/.MainActivity: +812ms', level='I'),
    line('OkHttp', 'java.lang.IllegalArgumentException: unexpected url', level='W'),
    line('ActivityManager', 'ANR in com.example.other (com.example.other/.Main)'),
    line('AndroidRuntime', 'Shutting down VM', level='D'),
])


class LogcatGate(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load()

    def kinds(self, text):
        return sorted({f['kind'] for f in self.mod.logcat_findings(text)})

    def test_L2_SMOKE_001_a_fatal_exception_of_the_app_is_found(self):
        self.assertEqual(self.kinds(CLEAN + '\n' + OWN_FATAL), ['fatal'])

    def test_L2_SMOKE_002_an_anr_of_the_app_is_found(self):
        self.assertEqual(self.kinds(CLEAN + '\n' + OWN_ANR), ['anr'])

    def test_L2_SMOKE_003_a_lazy_list_duplicate_key_is_found(self):
        self.assertEqual(self.kinds(DUPLICATE_KEY), ['compose'])

    def test_L2_SMOKE_004_a_lookahead_illegal_argument_is_found(self):
        self.assertEqual(self.kinds(CLEAN + '\n' + LOOKAHEAD), ['compose'])

    def test_L2_SMOKE_005_a_clean_log_passes(self):
        self.assertEqual(self.mod.logcat_findings(CLEAN), [])
        self.assertEqual(self.mod.logcat_findings(''), [])

    def test_L2_SMOKE_006_another_apps_crash_is_not_the_apps(self):
        self.assertEqual(self.mod.logcat_findings(OTHER_FATAL), [])

    def test_L2_SMOKE_007_a_finding_names_the_exception_class_never_its_message(self):
        found = self.mod.logcat_findings(OWN_FATAL + '\n' + DUPLICATE_KEY)
        text = json.dumps(found)
        self.assertIn('java.lang.IllegalStateException', text)
        self.assertNotIn('boom', text)
        self.assertNotIn('ses_1', text)


def all_checks(failed=''):
    return {k: {'name': k, 'pass': k not in failed, 'note': ''} for k in 'abcdefgh'}


class ResultFile(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load()

    def result(self, checks, found=()):
        logcat = {'clean': not found, 'found': list(found)}
        return self.mod.build_result('f' * 40, 10190, 'Test Phone', 'a' * 64, '2026-12-03T00:00:00Z', checks, logcat)

    def test_L2_SMOKE_010_the_smoke_runs_checks_a_to_h(self):
        self.assertEqual(tuple(self.mod.REQUIRED_CHECKS), tuple('abcdefgh'))
        self.assertEqual(sorted(self.mod.CHECK_NAMES), list('abcdefgh'))
        for k in 'efgh':
            self.assertTrue(callable(getattr(self.mod, f'check_{k}', None)), f'no check_{k}')

    def test_L2_SMOKE_011_the_result_names_every_check_and_the_logcat_verdict(self):
        r = self.result(all_checks())
        self.assertEqual(sorted(r['checks']), list('abcdefgh'))
        self.assertEqual(r['required_checks'], list('abcdefgh'))
        self.assertIs(r['logcat_clean'], True)
        self.assertIs(r['pass'], True)
        json.dumps(r)

    def test_L2_SMOKE_012_a_crash_in_logcat_fails_the_run_even_when_every_check_passed(self):
        r = self.result(all_checks(), found=[{'kind': 'fatal', 'what': 'java.lang.IllegalStateException'}])
        self.assertIs(r['logcat_clean'], False)
        self.assertIs(r['pass'], False)

    def test_L2_SMOKE_013_one_failed_check_fails_the_run(self):
        for k in 'aeh':
            self.assertIs(self.result(all_checks(failed=k))['pass'], False, k)

    def test_L2_SMOKE_014_a_missing_check_fails_the_run(self):
        checks = all_checks()
        del checks['g']
        self.assertIs(self.result(checks)['pass'], False)


FAKE_ADB = r'''#!/usr/bin/env bash
[[ "$1" == "-s" ]] && shift 2
echo "$*" >>"$FAKE_DIR/calls.log"
case "$*" in
  "shell getprop "*) f="$FAKE_DIR/prop.${*: -1}"; [[ -f "$f" ]] && cat "$f"; echo ;;
  "shell uiautomator dump "*) echo "UI hierchary dumped" ;;
  "exec-out cat "*) cat "$FAKE_DIR/screen.xml" ;;
  "exec-out screencap -p") printf '\x89PNG fake' ;;
  *) ;;
esac
'''


class FailureDumps(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load()

    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix='oc-smoke-test-')
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.fake = os.path.join(self.tmp, 'fake')
        os.makedirs(self.fake)
        adb = os.path.join(self.fake, 'adb')
        with open(adb, 'w') as fh:
            fh.write(FAKE_ADB)
        os.chmod(adb, os.stat(adb).st_mode | stat.S_IEXEC)
        os.environ['FAKE_DIR'] = self.fake
        self.saved = (self.mod.ADB, self.mod.SERIAL)
        self.mod.ADB, self.mod.SERIAL = adb, 'fake-serial'
        self.addCleanup(self.restore)
        self.out = os.path.join(self.tmp, 'out')
        os.makedirs(self.out)

    def restore(self):
        self.mod.ADB, self.mod.SERIAL = self.saved

    def phone(self, emulator, package=PKG):
        if emulator:
            with open(os.path.join(self.fake, 'prop.ro.boot.qemu'), 'w') as fh:
                fh.write('1')
        with open(os.path.join(self.fake, 'screen.xml'), 'w') as fh:
            fh.write(f'<hierarchy><node package="{package}" text="Conversations" class="x" bounds="[0,0][9,9]"/>'
                     '</hierarchy>')

    def plan(self, fail_key):
        def ok():
            return 'fine'

        def bad():
            raise self.mod.Fail('it broke')
        return [(k, f'check {k}', bad if k == fail_key else ok) for k in 'abcdefgh']

    def test_L2_SMOKE_020_a_failed_check_on_an_emulator_leaves_its_screen_as_xml_and_png(self):
        self.phone(emulator=True)
        results = self.mod.run_checks(self.plan('f'), self.out)
        self.assertIs(results['f']['pass'], False)
        self.assertTrue(all(results[k]['pass'] for k in 'abcdegh'))
        files = sorted(os.listdir(self.out))
        self.assertEqual(files, ['failure-f.png', 'failure-f.xml'])
        with open(os.path.join(self.out, 'failure-f.xml')) as fh:
            self.assertIn('Conversations', fh.read())
        with open(os.path.join(self.out, 'failure-f.png'), 'rb') as fh:
            self.assertTrue(fh.read().startswith(b'\x89PNG'))

    def test_L2_SMOKE_021_a_passing_run_leaves_no_failure_files(self):
        self.phone(emulator=True)
        results = self.mod.run_checks(self.plan(''), self.out)
        self.assertTrue(all(r['pass'] for r in results.values()))
        self.assertEqual(os.listdir(self.out), [])

    def test_L2_SMOKE_022_a_physical_phone_is_never_photographed(self):
        self.phone(emulator=False)
        self.mod.run_checks(self.plan('c'), self.out)
        self.assertEqual(sorted(os.listdir(self.out)), ['failure-c.xml'])
        with open(os.path.join(self.fake, 'calls.log')) as fh:
            self.assertNotIn('screencap', fh.read())

    def test_L2_SMOKE_023_another_apps_screen_on_a_phone_is_not_written(self):
        self.phone(emulator=False, package='com.example.other')
        self.mod.run_checks(self.plan('c'), self.out)
        self.assertEqual(os.listdir(self.out), [])


class Selectors(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load()

    def node(self, desc, cls='android.view.View'):
        return self.mod.Node(ET.Element('node', {'content-desc': desc, 'class': cls,
                                                'bounds': '[0,100][900,200]', 'package': PKG}))

    def test_L2_SMOKE_040_a_title_with_hex_digits_is_the_persons_own_text(self):
        for tok in ('OK-502a3a', 'OK-67de74'):
            title = f'Reply with exactly this word and nothing else: {tok}'
            node = self.node(f'{title}, projects · This phone, 12h ago')
            self.assertEqual(self.mod.user_texts([node]), {title})
        title = 'Create a file named smoke-34b0de.txt'
        node = self.node(f'{title}, projects · This phone, 2m ago')
        self.assertEqual(self.mod.user_texts([node]), {title})

    def test_L2_SMOKE_041_numbers_the_app_draws_are_not_the_persons_text(self):
        drawn = ('12h', '12h ago', '2m ago', '5 min ago', '3d ago', '1 h 5 min', '18', '+2', '+2 more', '42%',
                 '1 of 3 connecting', '2 of 3 connections', '12:34', '9:05 PM', '2026', 'Nov 12', '12 Nov',
                 'Nov 12, 2025', 'Running · 2')
        for s in drawn:
            self.assertEqual(self.mod.user_texts([self.node(s)]), set(), msg=s)

    def test_L2_SMOKE_042_a_period_separated_agent_card_is_a_tile(self):
        names = self.mod.agent_names()
        for label in ('Claude Code. Not installed · 414 MB', 'Claude Code, Not installed',
                      'Claude Code\nNot installed', 'Claude Code'):
            node = self.node(label)
            self.assertEqual(self.mod.agent_tiles([node], names), [node], msg=label)
        self.assertEqual(self.mod.agent_tiles([self.node('Claude Codex. Not installed')], names), [])

    def test_L2_SMOKE_043_the_agents_check_opens_and_names_a_period_separated_card(self):
        sheet = {'open': False}

        def screen():
            return [self.node('Sheet')] if sheet['open'] else [self.node('Claude Code. Not installed · 414 MB')]

        def tap(_node):
            sheet['open'] = True

        def back():
            sheet['open'] = False

        for name in ('launch', 'conversations_screen', 'open_in_settings', 'home_settled'):
            patcher = mock.patch.object(self.mod, name)
            patcher.start()
            self.addCleanup(patcher.stop)
        for name, fn in (('screen', screen), ('tap', tap), ('back', back)):
            patcher = mock.patch.object(self.mod, name, fn)
            patcher.start()
            self.addCleanup(patcher.stop)
        with mock.patch.dict(os.environ, {'OC_SMOKE_WAIT_SCALE': '0.01'}):
            self.assertEqual(self.mod.check_f({}), "1 agent(s) listed; Claude Code's sheet opened and closed")


class RunningFilter(unittest.TestCase):
    """check e's Running filter on a fake Conversations screen: its filter row scrolls sideways (offset 0 or 1)."""

    @classmethod
    def setUpClass(cls):
        cls.mod = load()

    def node(self, label, bounds):
        return self.mod.Node(ET.Element('node', {'content-desc': label, 'class': 'android.view.View',
                                                'bounds': bounds, 'package': PKG}))

    def phone(self, anchors=True, reveal=True, running_at_start=False, tap_on_scrolls_back=False):
        """A fake phone; -> its state. Offset 0 shows the row's first chips, offset 1 its last (Running)."""
        word, state = self.mod.word, {'offset': 0, 'on': False, 'swipes': []}

        def screen():
            ns = [self.node(word('chatsHomeTitle'), '[40,100][600,200]'),
                  self.node(word('chatsHomeNewChat'), '[900,2200][1040,2340]')]
            if state['offset'] == 0 and anchors:
                ns += [self.node('demo-project', '[40,300][400,380]'),
                       self.node(word('chatsSourcesAll'), '[420,300][800,380]')]
            if (state['offset'] == 0 and running_at_start) or (state['offset'] == 1 and reveal):
                ns.append(self.node(word('chatsHomeRunning'), '[820,300][1000,380]'))
            if not state['on']:
                ns.append(self.node('Fix the login page', '[40,600][1040,700]'))
            return ns

        def tap(node):
            if node.label() == word('chatsHomeRunning'):
                state['on'] = not state['on']
                if state['on'] and tap_on_scrolls_back:
                    state['offset'] = 0

        def adb(*args, **_kw):
            if args[:3] == ('shell', 'input', 'swipe'):
                x1, y1, x2, y2 = args[3:7]
                state['swipes'].append((x1, y1, x2, y2))
                state['offset'] = 1 if int(x2) < int(x1) else 0
            return mock.Mock(stdout='', stderr='', returncode=0)

        for name, fn in (('screen', screen), ('tap', tap), ('adb', adb), ('screen_size', lambda: (1080, 2400))):
            patcher = mock.patch.object(self.mod, name, fn)
            patcher.start()
            self.addCleanup(patcher.stop)
        patcher = mock.patch.dict(os.environ, {'OC_SMOKE_WAIT_SCALE': '0.01'})
        patcher.start()
        self.addCleanup(patcher.stop)
        return state

    def lefts(self, state):
        return [s for s in state['swipes'] if int(s[2]) < int(s[0])]

    def rights(self, state):
        return [s for s in state['swipes'] if int(s[2]) > int(s[0])]

    def run_filter(self):
        return self.mod.running_filter({'demo-project', 'Fix the login page'})

    def test_L2_SMOKE_050_a_running_chip_off_the_right_edge_is_swiped_into_view(self):
        state = self.phone()
        self.assertEqual(self.run_filter(), 'Running on and off')
        x1, y1, x2, y2 = state['swipes'][0]
        self.assertEqual((y1, y2), ('340', '340'))
        self.assertEqual((int(x1), int(x2)), (972, 432))
        self.assertEqual(len(self.lefts(state)), 1)
        self.assertFalse(state['on'])
        self.assertEqual(state['offset'], 0)
        self.assertEqual(state['swipes'][1:], [('810', '340', '1069', '340')] * 3)

    def test_L2_SMOKE_051_a_running_chip_that_never_appears_fails_after_four_swipes(self):
        state = self.phone(reveal=False)
        with self.assertRaises(self.mod.Fail) as caught:
            self.run_filter()
        self.assertIn('no "Running" filter', str(caught.exception))
        self.assertEqual(len(self.lefts(state)), 4)
        self.assertEqual(self.rights(state), [])

    def test_L2_SMOKE_052_a_visible_running_chip_is_not_swiped(self):
        state = self.phone(running_at_start=True)
        self.assertEqual(self.run_filter(), 'Running on and off')
        self.assertFalse(state['on'])
        self.assertEqual(state['swipes'], [])

    def test_L2_SMOKE_053_no_chip_row_on_screen_means_no_swipe(self):
        state = self.phone(anchors=False, reveal=False)
        with self.assertRaises(self.mod.Fail):
            self.run_filter()
        self.assertEqual(state['swipes'], [])

    def test_L2_SMOKE_054_a_chip_pushed_off_again_after_the_tap_is_revealed_again(self):
        state = self.phone(tap_on_scrolls_back=True)
        self.assertEqual(self.run_filter(), 'Running on and off')
        self.assertEqual(len(self.lefts(state)), 2)
        self.assertEqual(state['swipes'][2:], [('810', '340', '1069', '340')] * 5)
        self.assertFalse(state['on'])
        self.assertEqual(state['offset'], 0)


if __name__ == '__main__':
    unittest.main(verbosity=2)
