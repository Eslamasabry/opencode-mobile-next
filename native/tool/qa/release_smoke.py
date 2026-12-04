#!/usr/bin/env python3
"""Release smoke: eight walkthroughs on ONE connected Android device or emulator, a logcat crash gate, a result file.

    native/tool/qa/release_smoke.sh --new-apk <build.apk> [--previous-apk <old.apk>] [--out DIR] [--commit SHA]
    optional env: OC_SMOKE_SERVER (shown name of a saved connection for checks c and d), OC_SMOKE_PROJECT

The device is chosen by the environment variable OC_SMOKE_SERIAL (an adb serial). It is never written to a file.
Tools: adb (OC_ADB overrides; else adb on PATH, else $ANDROID_HOME or ~/Android/Sdk platform-tools), python3.
--commit takes a full or short commit of this repository (default HEAD). Before a run: the device holds an OLDER build
of the app with at least one conversation (adb install cannot go down), and New conversation's agent and model are the
cheap ones you want the two prompts to use (the script sends with whatever New conversation shows). Plain adb and uiautomator only; the labels it taps and looks for are read from
this repository's own words files (ui/words), so a renamed button changes the script's target with the app.

Checks, in order (a later check still runs after an earlier one fails, so one run reports everything):
  a  install: the new APK goes over the installed build (adb install -r, never uninstall) and the app opens with its
     conversations still there. What the person owns is whatever the Conversations screen shows before the install
     that is not one of the app's own words; every such text must still be there after it. No update prompt or
     What's new shows twice at once, offers the version just installed, or comes back after it was closed.
  b  server: Settings > Server > This phone says the phone's own server is running (it is started with the Start button when off).
  c  reply: New conversation, a prompt that asks for one exact word, Start, and that word comes back as a reply; then
     Back to Conversations, and the conversation opened again still shows the word.
  d  permission: a fresh New conversation and a prompt that makes the agent write one file; every permission question
     that follows is answered with "Allow once" (at most six: an agent may also ask to read or list), the questions
     go away and the run goes on.
  e  conversations: Conversations scrolls down and back, the Running filter goes on and off (its filter row is swiped
     sideways when Running is off screen), Needs you opens when it is shown, Search finds a conversation by a word of
     its title, All conversations opens, and each Back lands on Conversations with its title, Search, Settings and New
     conversation.
  f  agents: Settings > Agent > Agents on this phone lists the agents (names from the agent pins), one agent's sheet
     opens and Back closes it, and Back leads to Conversations.
  g  settings: Settings > This app > Appearance, Settings > Server > Servers and Settings > Help > About each open and
     Back leads to Conversations with nothing of its top bar missing.
  h  relaunch: am force-stop, a cold start, and the conversations are all still there on two looks in a row.
  logcat: cleared before check a and read after check h; a FATAL EXCEPTION of the app, an ANR of the app or Compose's
     IllegalArgumentException (a lazy list key "was already used", LookaheadPassDelegate) fails the run even when the
     screen recovered. Only the exception's class is written, never its message.

On a failed check its screen is kept: <out>/failure-<check>.xml (uiautomator) and, on an emulator only, the screenshot
<out>/failure-<check>.png. A physical phone is never photographed, and its XML is kept only while the app is on top.

Result file: <out>/smoke-<commit>.json with the commit, the installed version code, the device model, the time, the
APK's sha256, each check's pass or fail, "required_checks" (a-h) and "logcat_clean" ("pass": true only when every
required check passed and logcat_clean is true). scripts/native-release.sh refuses to go on without such a file for
its HEAD commit.
Exit: 0 all passed, 1 a check or the logcat gate failed, 2 could not run (no device, no APK, no adb).
"""
import argparse, datetime, glob, hashlib, json, os, re, secrets, shutil, subprocess, sys, time
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
NATIVE = os.path.abspath(os.path.join(HERE, '..', '..'))
REPO = os.path.abspath(os.path.join(NATIVE, '..'))
WORDS = os.path.join(NATIVE, 'ui', 'words', 'src', 'commonMain', 'composeResources', 'values')
PKG = 'io.github.eslamasabry.opencode_mobile'
def _find_adb():
    if os.environ.get('OC_ADB', '').strip():
        return os.environ['OC_ADB'].strip()
    for c in (shutil.which('adb'), os.path.join(os.environ.get('ANDROID_HOME', '/nonexistent'), 'platform-tools', 'adb'),
              os.path.expanduser('~/Android/Sdk/platform-tools/adb')):
        if c and os.path.isfile(c) and os.access(c, os.X_OK):
            return c
    return 'adb'


ADB = _find_adb()
SERIAL = os.environ.get('OC_SMOKE_SERIAL', '').strip()
DUMP = '/sdcard/oc_release_smoke_ui.xml'


def die(msg, code=2):
    print(f'release smoke: {msg}', file=sys.stderr)
    sys.exit(code)


def adb(*args, check=False, timeout=60):
    p = subprocess.run([ADB, '-s', SERIAL, *args], capture_output=True, text=True, timeout=timeout)
    if check and p.returncode != 0:
        die(f'adb {" ".join(args[:2])} failed: {(p.stdout + p.stderr).strip()[:300]}')
    return p


def shell(*args, timeout=60):
    return adb('shell', *args, timeout=timeout).stdout


# ---- the app's own words ------------------------------------------------------------------------------------------------
_words = {}
# The shared words, and the Android app's own (notices such as "The app was closed in the background" live there).
for _f in glob.glob(os.path.join(WORDS, '*.xml')) + glob.glob(os.path.join(NATIVE, 'androidApp', 'src', 'main', 'res', 'values', 'strings*.xml')):
    for _e in ET.parse(_f).getroot().iter('string'):
        _words[_e.get('name')] = ''.join(_e.itertext()).replace("\\'", "'").replace('\\u0027', "'").replace('\\n', '\n')


def word(key):
    if key not in _words:
        die(f'the words files have no "{key}" (the script is out of date with the app)')
    return _words[key]


CHROME = {v.strip() for v in _words.values() if '%' not in v and '{' not in v}
# The literal start of every word, up to its first placeholder: a notice or a status line on the Conversations screen
# ("The app was closed in the background, so ...") is the app's word, often cut short, never the person's own text.
_STARTS = sorted({re.split(r'%(?:\d+\$)?[sd]|\{', v.strip())[0].strip() for v in _words.values()}, key=len, reverse=True)
_STARTS = [t for t in _STARTS if len(t) >= 12]


# Whole words long enough to be unmistakable inside a longer line (a notice built from two words).
_LONG = [w for w in CHROME if len(w) >= 20]


def apps_words(text):
    """True when [text] is the app's own words: a word, a filled-in word, or a line that holds a long word."""
    t = text.strip()
    if t in CHROME or t.rstrip('…').strip() in CHROME:
        return True
    return any(t.startswith(w) for w in _STARTS) or any(w in t for w in _LONG)


# ---- uiautomator --------------------------------------------------------------------------------------------------------
class Node:
    def __init__(self, el):
        a = el.attrib
        self.text, self.desc, self.cls = a.get('text', ''), a.get('content-desc', ''), a.get('class', '')
        self.pkg = a.get('package', '')
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', a.get('bounds', ''))
        self.box = tuple(int(x) for x in m.groups()) if m else (0, 0, 0, 0)

    @property
    def center(self):
        x1, y1, x2, y2 = self.box
        return (x1 + x2) // 2, (y1 + y2) // 2

    def label(self):
        return self.text or self.desc


def screen():
    """-> list of Node for what is on screen now (empty when the dump failed)."""
    for _ in range(3):
        adb('shell', 'uiautomator', 'dump', DUMP)
        p = subprocess.run([ADB, '-s', SERIAL, 'exec-out', 'cat', DUMP], capture_output=True, timeout=60)
        try:
            root = ET.fromstring(p.stdout.decode('utf-8', 'replace'))
            return [Node(e) for e in root.iter('node')]
        except ET.ParseError:
            time.sleep(1)
    return []


def find(nodes, text, exact=True):
    t = text.strip()
    return [n for n in nodes if n.label().strip() and (n.label().strip() == t if exact else t in n.label())]


def row_titles(nodes, text):
    """The exact [text] labels that are a row's own title: nothing labelled sits to their left on the same line. A row's
    value can read the same as another row's title (Settings > Server shows "Servers  This phone" above the "This phone"
    row); the value has its row's title to its left, so it is left out."""
    def beside(a, b):
        return a.box[1] < b.box[3] and b.box[1] < a.box[3] and b.box[2] <= a.box[0]
    hits = find(nodes, text)
    return [h for h in hits if not any(n is not h and n.label().strip() and beside(h, n) for n in nodes)]


def tap(node):
    x, y = node.center
    adb('shell', 'input', 'tap', str(x), str(y))


def wait_for(what, timeout, test):
    """Polls the screen every 2 s until test(nodes) is truthy; -> (value, nodes). value is None on timeout."""
    # OC_SMOKE_WAIT_SCALE stretches every wait on a slow or loaded device (the result note says when it was used).
    end = time.time() + timeout * float(os.environ.get('OC_SMOKE_WAIT_SCALE', '1') or '1')
    nodes = []
    while time.time() < end:
        nodes = screen()
        v = test(nodes)
        if v:
            return v, nodes
        time.sleep(2)
    return None, nodes


def swipe_up():
    w, h = screen_size()
    adb('shell', 'input', 'swipe', str(w // 2), str(int(h * 0.75)), str(w // 2), str(int(h * 0.3)), '350')


def swipe_down():
    w, h = screen_size()
    adb('shell', 'input', 'swipe', str(w // 2), str(int(h * 0.3)), str(w // 2), str(int(h * 0.75)), '350')


def back():
    shell('input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1.5)


def labels(nodes):
    return {n.label().strip() for n in nodes if n.label().strip()}


def word_pattern(key):
    """A regex for a word with placeholders: "Version %1$s is ready" matches "Version 3.0.6 is ready"."""
    parts = re.split(r'%(?:\d+\$)?[sd]', word(key).strip())
    return re.compile('^' + '.+'.join(re.escape(p) for p in parts) + '$')


def screen_size():
    m = re.search(r'(\d+)x(\d+)', shell('wm', 'size'))
    return (int(m.group(1)), int(m.group(2))) if m else (1080, 2400)


def type_text(s):
    adb('shell', 'input', 'text', s.replace(' ', '%s'))


class Fail(Exception):
    pass


def launch():
    shell('input', 'keyevent', 'KEYCODE_WAKEUP')
    shell('wm', 'dismiss-keyguard')
    shell('am', 'force-stop', PKG)
    time.sleep(1)
    shell('monkey', '-p', PKG, '-c', 'android.intent.category.LAUNCHER', '1')


def home_ready(nodes):
    """The Conversations screen: its title AND its + button (the title can be drawn first on a loaded device)."""
    new = (word('chatsHomeNewChat'), word('chatsHomeNewShort'))
    return bool(find(nodes, word('chatsHomeTitle')) and (find(nodes, new[0]) or find(nodes, new[1])))


def conversations_screen(timeout=90):
    v, nodes = wait_for('Conversations', timeout, home_ready)
    if not v:
        raise Fail(f'the app did not show "{word("chatsHomeTitle")}" within {timeout} s (is the phone unlocked and the app past its setup?)')
    return nodes


def missing_chrome(nodes):
    """The Conversations top bar's parts that are not on screen: its title, Search and Settings, and the + button."""
    want = [word('chatsHomeTitle'), word('kitTopBarSearch'), word('librarySettingsTitle')]
    gone = [w for w in want if not find(nodes, w)]
    if not (find(nodes, word('chatsHomeNewChat')) or find(nodes, word('chatsHomeNewShort'))):
        gone.append(word('chatsHomeNewChat'))
    return gone


def back_to_home(steps=6):
    """Back, one press at a time, until Conversations shows (never Back on Conversations itself: it would exit)."""
    for _ in range(steps):
        nodes = screen()
        if home_ready(nodes):
            return nodes
        back()
    v, nodes = wait_for('Conversations', 20, home_ready)
    if not v:
        raise Fail(f'{steps} presses of Back did not lead to "{word("chatsHomeTitle")}"')
    return nodes


def home_settled(what):
    """Conversations, with nothing of its top bar missing after [what]."""
    nodes = back_to_home()
    gone = missing_chrome(nodes)
    if gone:
        v, nodes = wait_for('chrome', 15, lambda ns: not missing_chrome(ns))
        if not v:
            raise Fail(f'after {what} Conversations has no "{missing_chrome(nodes)[0]}"')
    return nodes


_AGE = r'\d+\s?(?:s|m|min|h|d|w|mo|y)'
_MONTH = r'(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sept?|Oct|Nov|Dec)'
_NUMERIC = re.compile(
    r'\+?\d+\+?%?(?:\s+more)?'
    r'|\d{1,2}:\d{2}(?::\d{2})?(?:\s?[AaPp][Mm])?'
    rf'|{_AGE}(?:\s{_AGE})*(?:\s+ago)?'
    r'|\d+\s+of\s+\d+(?:\s+(?:connecting|connections|done))?'
    rf'|{_MONTH}\s\d{{1,2}}|\d{{1,2}}\s{_MONTH}')


def numeric_only(text):
    """True when [text] holds nothing but a number the app drew: a count, a clock, an age, a position, a date."""
    t = text.strip()
    if _NUMERIC.fullmatch(t):
        return True
    head, dot, tail = t.rpartition(' · ')
    return bool(dot) and tail.isdigit() and head in CHROME


def user_rows(nodes):
    """(text, node) for the person's own texts on the Conversations screen: a row's title (a row can be one label
    "title, status, 2 min ago", whose time changes between two looks), never one of the app's words, a time or the
    box; numbers the app draws are left out while titles containing digits are kept."""
    out = []
    for n in nodes:
        t = n.label().strip().split(', ')[0].strip()
        if len(t) >= 3 and not apps_words(t) and not numeric_only(t) and not n.cls.endswith('EditText'):
            out.append((t, n))
    return out


def user_texts(nodes):
    return {t for t, _ in user_rows(nodes)}


def installed_code():
    m = re.search(r'versionCode=(\d+)', shell('dumpsys', 'package', PKG))
    return int(m.group(1)) if m else None


def apk_code(path):
    for tool in sorted(glob.glob(os.path.expanduser('~/Android/Sdk/build-tools/*/aapt2')) + glob.glob(os.environ.get('ANDROID_HOME', '/nonexistent') + '/build-tools/*/aapt2'), reverse=True) + ['aapt2']:
        try:
            out = subprocess.run([tool, 'dump', 'badging', path], capture_output=True, text=True, timeout=60).stdout
        except OSError:
            continue
        m = re.search(r"versionCode='(\d+)'", out)
        if m:
            return int(m.group(1))
    return None


# ---- the four checks ----------------------------------------------------------------------------------------------------
def check_a(new_apk, previous_apk, ctx):
    have = installed_code()
    new_code = apk_code(new_apk)
    if have is None:
        if not previous_apk:
            raise Fail('the previous release is not installed on this device and no --previous-apk was given (there is nothing to update over)')
        adb('install', '-r', previous_apk, timeout=300, check=True)
        have = installed_code()
        print(f'  a  installed the previous build ({have}) first; create a conversation in it and run again')
        raise Fail('the previous build was only just installed, so it holds no conversations yet')
    if new_code is not None and have >= new_code:
        raise Fail(f'the installed build ({have}) is not older than the new one ({new_code}); an update over it is not a test of '
                   'updating: install an older build of the same signer first (adb install -r), open a conversation in it, run again')
    launch()
    before = user_texts(conversations_screen())
    if not before:
        raise Fail('the previous build shows no conversations to keep; open one with a message in it first, then run again')
    p = adb('install', '-r', new_apk, timeout=600)
    if p.returncode != 0 or 'Success' not in p.stdout:
        raise Fail('the install over the previous build was refused: ' + (p.stdout + p.stderr).strip().splitlines()[-1][:160])
    ctx['version_code'] = installed_code()
    launch()
    after = user_texts(conversations_screen())
    lost = sorted(before - after)
    if lost:
        raise Fail(f'{len(lost)} of {len(before)} conversation texts were gone after the update, for instance "{lost[0][:60]}"')
    prompts = no_prompt_loop()
    return f'updated {have} -> {ctx["version_code"]}; {len(before)} of the person\'s own texts still there; {prompts}'


PROMPTS = {'appUpdateReadyTitle': 'appUpdateNotNow', 'appUpdateInstallReadyTitle': 'appUpdateNotNow',
           'whatsNewTitle': 'whatsNewClose'}


def prompts_on(nodes):
    """-> {word key: count} of the update prompts and What's new titles on screen."""
    pats = {k: word_pattern(k) for k in PROMPTS}
    seen = {}
    for n in nodes:
        for k, p in pats.items():
            if p.match(n.label().strip()):
                seen[k] = seen.get(k, 0) + 1
    return seen


def installed_name():
    m = re.search(r'versionName=(\S+)', shell('dumpsys', 'package', PKG))
    return m.group(1) if m else ''


def look_for_prompts(looks, name):
    """Looks [looks] times, 3 s apart; fails on a prompt shown twice at once or one offering the installed version."""
    seen = {}
    for _ in range(looks):
        nodes = screen()
        for k, count in prompts_on(nodes).items():
            if count > 1:
                raise Fail(f'"{word(k).split("%")[0].strip()}" showed {count} times at once after the update')
            offers = [n for n in nodes if word_pattern(k).match(n.label().strip()) and name and name in n.label()]
            if k != 'whatsNewTitle' and offers:
                raise Fail(f'an update prompt offers version {name}, the version just installed (an update loop)')
            seen[k] = nodes
        time.sleep(3)
    return seen


def no_prompt_loop():
    """After the update: no prompt twice at once, none offering the installed version, none back after Close."""
    name = installed_name()
    seen = look_for_prompts(3, name)
    if not seen:
        return 'no update prompt'
    for k, nodes in seen.items():
        close = find(screen(), word(PROMPTS[k]))
        if close:
            tap(close[0])
        else:
            back()
    launch()
    conversations_screen()
    again = look_for_prompts(2, name)
    for k in again:
        raise Fail(f'"{word(k).split("%")[0].strip()}" came back after it was closed and the app opened again')
    return f'{len(seen)} prompt(s) shown once and closed'


def open_settings():
    nodes = conversations_screen(30)
    s = find(nodes, word('librarySettingsTitle'))
    if not s:
        raise Fail(f'no "{word("librarySettingsTitle")}" entry on the Conversations screen')
    tap(s[0])
    v, nodes = wait_for('Settings', 60, lambda ns: find(ns, word('settingsHubSearch'), exact=False))
    if not v:
        raise Fail('Settings did not open')
    return nodes


def open_in_settings(group_key, row_key):
    """Settings > group > row. Settings lists groups (the "Server" group's second line names the server, e.g. "This
    phone · Connected"); the row is inside its group. -> the labels on screen just before the row was tapped."""
    nodes = open_settings()
    group, row = word(group_key), word(row_key)
    for _ in range(8):
        hit = find(nodes, group)
        if hit:
            tap(hit[0])
            break
        swipe_up()
        nodes = screen()
    else:
        raise Fail(f'no "{group}" row in Settings')
    v, nodes = wait_for(f'{row} row', 20, lambda ns: row_titles(ns, row))
    for _ in range(6):
        if v:
            before = labels(nodes)
            tap(v[0])
            return before
        swipe_up()
        nodes = screen()
        v = row_titles(nodes, row)
    raise Fail(f'no "{row}" row under Settings > {group}')


def open_this_phone():
    open_in_settings('settingsHubServer', 'settingsV3ThisPhone')


def check_b(ctx):
    launch()
    conversations_screen()
    open_this_phone()
    running = word('thisPhoneAnswerRunning')
    # After an update the phone's own server can take minutes to come up on a loaded device; wait for an answer.
    v, nodes = wait_for('server state', 180, lambda ns: find(ns, running) or find(ns, word('thisPhoneStart')) or find(ns, word('thisPhoneAnswerOff')))
    if not v:
        raise Fail('the "This phone" page showed neither a running nor a stopped server within 180 s')
    if not find(nodes, running):
        start = find(nodes, word('thisPhoneStart'))
        if not start:
            raise Fail(f'the server is not running and there is no "{word("thisPhoneStart")}" button')
        tap(start[0])
        v, nodes = wait_for('server running', 120, lambda ns: find(ns, running))
        if not v:
            raise Fail(f'the phone\'s own server did not say "{running}" within 120 s of Start')
        return 'started from "Start the server" and running'
    return 'already running'


def new_conversation(ctx=None):
    launch()
    nodes = conversations_screen()
    if ctx is not None:
        ctx['home_before'] = user_texts(nodes)
    nc = find(nodes, word('chatsHomeNewChat')) or find(nodes, word('chatsHomeNewShort'))
    if not nc:
        raise Fail(f'no "{word("chatsHomeNewChat")}" button')
    # The edge light's list can also offer "New conversation" (on the right edge, mid screen); the page's own + sits
    # lowest on the screen, so tap the lowest match.
    tap(max(nc, key=lambda n: n.box[3]))

    def composer(ns):
        return [n for n in ns if n.cls.endswith('EditText') or n.label().strip() in (word('kitComposerField'), word('chatUiAskOpenCode'))]
    v, nodes = wait_for('composer', 90, composer)
    if not v:
        project = os.environ.get('OC_SMOKE_PROJECT', '').strip()
        hit = find(nodes, project) if project else []
        if not hit:
            raise Fail('a project has to be picked and OC_SMOKE_PROJECT does not name one on screen (set it to a project of the phone\'s own server)')
        tap(hit[0])
        v, nodes = wait_for('composer', 30, composer)
        if not v:
            raise Fail('the conversation did not open with a message box')
    choose_server(composer)
    settle_setup()
    return composer


def choose_server(composer):
    """OC_SMOKE_SERVER (optional): the saved connection, by its shown name, that checks c and d run on. New conversation
    opens on the last-used place after every relaunch, so the script picks it each time: the line under the title
    ("Where it runs: ...") opens the project sheet, "Runs on" lists the connections, then OC_SMOKE_PROJECT picks the project."""
    server = os.environ.get('OC_SMOKE_SERVER', '').strip()
    if not server:
        return
    prefix = word('chatsNewWhereSpoken').split('%')[0].strip()
    v, nodes = wait_for('where line', 30, lambda ns: [n for n in ns if n.label().strip().startswith(prefix)])
    if not v:
        raise Fail(f'no "{prefix}" line on New conversation to choose {server}')
    tap(v[0])
    v, nodes = wait_for('server row', 20, lambda ns: find(ns, server))
    if not v:
        raise Fail(f'the project sheet lists no connection named "{server}" under "{word("chatsNewRunsOn")}"')
    tap(v[0])
    project = os.environ.get('OC_SMOKE_PROJECT', '').strip()
    if project:
        v, nodes = wait_for('project row', 60, lambda ns: find(ns, project))
        if not v:
            raise Fail(f'{server} lists no project "{project}"')
        tap(v[0])
    v, nodes = wait_for('composer', 30, composer)
    if not v:
        raise Fail(f'New conversation did not come back with a message box after choosing {server}')


def settle_setup(timeout=90):
    """Each check starts the app cold, so the phone's own server may still be starting when New conversation reads its
    projects and models ("This server's projects and models couldn't be read."). The page does not read again by
    itself; a person taps "Try again". Do the same, every few seconds, until the page has read them."""
    failed, retry = word('chatsNewSetupFailed'), word('commonRetry')
    end = time.time() + timeout
    while time.time() < end:
        nodes = screen()
        if not find(nodes, failed):
            return
        again = find(nodes, retry)
        if again:
            tap(again[0])
        time.sleep(5)
    raise Fail(f'New conversation still said "{failed}" after {timeout} s of "{retry}" (the server did not answer)')


def clear_field():
    # Select all and delete: New conversation brings back an earlier draft, which must not join the prompt.
    shell('input', 'keycombination', 'KEYCODE_CTRL_LEFT', 'KEYCODE_A')
    shell('input', 'keyevent', 'KEYCODE_DEL')


def send_buttons(nodes):
    """The button that sends: "Send" in a conversation, "Start" (or "Start with <agent>") on New conversation."""
    hits = find(nodes, word('kitComposerSend')) or find(nodes, word('upgradeNewStart'))
    if not hits:
        prefix = word('chatsNewStartWith').split('%')[0].strip()
        hits = [n for n in nodes if prefix and n.label().strip().startswith(prefix)]
    return hits


def send(composer, text):
    nodes = screen()
    box = composer(nodes)
    if not box:
        raise Fail('no message box to type in')
    tap(box[0])
    time.sleep(1)
    clear_field()
    type_text(text)
    time.sleep(1)
    nodes = screen()
    btn = send_buttons(nodes)
    if not btn:
        raise Fail(f'no "{word("kitComposerSend")}" or "{word("upgradeNewStart")}" button after typing')
    tap(btn[0])


def check_c(ctx):
    composer = new_conversation(ctx)
    ctx['composer'] = composer
    tok = 'OK-' + secrets.token_hex(3)
    send(composer, f'Reply with exactly this word and nothing else: {tok}')
    v, _ = wait_for('reply', 150, lambda ns: [n for n in ns if n.label().strip() == tok])
    if not v:
        raise Fail(f'no reply that is exactly "{tok}" within 150 s (was it sent, and does the server have a working model?)')
    reopen(tok, ctx.get('home_before', set()))
    return 'the reply came back, and it was still there when the conversation was opened again from Conversations'


def reopen(tok, before):
    """Back to Conversations, then open the new conversation again (the row that was not there before, else the top
    rows) until one shows [tok]."""
    nodes = back_to_home()
    v, nodes = wait_for('new row', 30, lambda ns: [n for t, n in user_rows(ns) if t not in before])
    rows = sorted(v or [n for _, n in user_rows(nodes)], key=lambda n: n.box[1])[:3]
    if not rows:
        raise Fail('Conversations shows no conversation to open again after the reply')
    for row in rows:
        tap(row)
        hit, _ = wait_for('reply again', 30, lambda ns: [n for n in ns if n.label().strip() == tok])
        if hit:
            back_to_home()
            return
        back_to_home()
    raise Fail(f'opened again from Conversations, no conversation showed the reply "{tok}"')


MAX_QUESTIONS = 6


def check_d(ctx):
    composer = new_conversation()  # its own conversation: check c's must not carry this prompt
    name = 'smoke-' + secrets.token_hex(3) + '.txt'
    send(composer, f'Create a file named {name} in the project with the word hello in it, in one write. Do nothing else.')
    allow = word('kitRequestAllowOnce')
    v, nodes = wait_for('permission question', 120, lambda ns: find(ns, allow))
    if not v:
        raise Fail(f'no permission question ("{allow}") within 120 s (is the permission mode "ask" and the model able to write files?)')
    answered = 0
    while v and answered < MAX_QUESTIONS:
        tap(v[0])
        answered += 1
        time.sleep(3)
        # The agent may ask again (read the file back, list the folder): answer each one, then wait for quiet.
        v, nodes = wait_for('another question', 20, lambda ns: find(ns, allow))
    if v:
        raise Fail(f'a permission question was still there after "{allow}" was pressed {answered} times')
    mentions = lambda ns: [n for n in ns if name in n.label()]
    v, nodes = wait_for('run goes on', 120, lambda ns: len(mentions(ns)) >= 2)
    if not v:
        raise Fail(f'after "Allow once" nothing new about {name} appeared within 120 s (the run did not go on)')
    return f'{answered} permission question(s) answered with Allow once, the run went on'


# ---- e  conversations: scroll, filters, Search, All conversations ---------------------------------------------
def check_e(ctx):
    launch()
    nodes = conversations_screen()
    mine = user_texts(nodes)
    for _ in range(3):
        swipe_up()
    for _ in range(4):
        swipe_down()
    home_settled('scrolling down and back up')
    done = [running_filter(mine)]
    done.append(needs_you())
    done.append(search(mine))
    done.append(all_conversations())
    return '; '.join(done)


def running_chip(nodes):
    count = word_pattern('chatsHomeRunningCount')
    return [n for n in nodes if n.label().strip() == word('chatsHomeRunning') or count.match(n.label().strip())]


# Running is the last chip of a row that scrolls sideways: with several servers it sits past the right edge.
CHIP_SWIPES = 4


def chip_row_anchor(nodes):
    """The first chip of the filter row on screen (the connections or the project chip), or None."""
    exact = {word('chatsSourcesAll'), word('chatsHomeAllProjects'), word('chatsHomeOtherFolders')}
    pats = (word_pattern('chatsSourcesSome'), word_pattern('chatsSourcesUpdating'))
    for n in nodes:
        t = n.label().strip()
        if t in exact or any(p.match(t) for p in pats):
            return n
    return None


def swipe_chips(y, left):
    """One sideways swipe along the filter row at [y]; right starts inside the row (it does not reach the edge)."""
    w, _ = screen_size()
    x1, x2 = (int(w * 0.9), int(w * 0.4)) if left else (int(w * 0.75), int(w * 0.99))
    adb('shell', 'input', 'swipe', str(x1), str(y), str(x2), str(y), '350')
    time.sleep(1)


def reveal_running(y):
    """Swipes the filter row left at [y] until Running shows, at most CHIP_SWIPES times. -> (hits, nodes, swipes)."""
    hits, nodes, swipes = [], [], 0
    while not hits and swipes < CHIP_SWIPES:
        swipe_chips(y, left=True)
        swipes += 1
        nodes = screen()
        hits = running_chip(nodes)
    return hits, nodes, swipes


def running_filter(mine):
    running = word('chatsHomeRunning')
    v, nodes = wait_for('Running filter', 20, running_chip)
    swipes = 0
    if v:
        y = v[0].center[1]
    else:
        anchor = chip_row_anchor(nodes)
        if not anchor:
            raise Fail(f'no "{running}" filter on Conversations')
        y = anchor.center[1]  # kept: the anchor itself scrolls away
        v, nodes, swipes = reveal_running(y)
        if not v:
            raise Fail(f'no "{running}" filter on Conversations after {swipes} swipes along its filter row')
    before = labels(nodes)
    tap(v[0])
    v, nodes = wait_for('filtered', 15, lambda ns: labels(ns) != before)
    if not v:
        raise Fail(f'"{running}" changed nothing on Conversations')
    # Off again: the chip itself, or "Show all conversations" on the empty page it can leave.
    off = find(nodes, word('chatsHomeShowAll')) or running_chip(nodes)
    if not off:
        off, nodes, more = reveal_running(y)
        swipes += more
    if not off:
        raise Fail(f'with "{running}" on there is no way back to every conversation')
    tap(off[0])
    # Back to the row's start: a project name on the project chip is one of the person's texts.
    for _ in range(2 * swipes + 1 if swipes else 0):
        swipe_chips(y, left=False)
    v, nodes = wait_for('all again', 30, lambda ns: home_ready(ns) and mine <= user_texts(ns))
    if not v:
        lost = sorted(mine - user_texts(nodes))
        raise Fail(f'after "{word("chatsHomeRunning")}" off, "{(lost or ["?"])[0][:60]}" did not come back')
    return 'Running on and off'


def needs_you():
    nodes = screen()
    hit = [n for n in nodes if n.label().strip().startswith(word('chatsHomeNeedsYou'))]
    if not hit:
        return f'no "{word("chatsHomeNeedsYou")}" (nothing waits for the person)'
    before = labels(nodes)
    tap(hit[0])
    v, _ = wait_for('needs you', 15, lambda ns: labels(ns) != before)
    if not v:
        raise Fail(f'"{word("chatsHomeNeedsYou")}" opened nothing')
    home_settled(f'"{word("chatsHomeNeedsYou")}"')
    return f'"{word("chatsHomeNeedsYou")}" opened and closed'


def search(mine):
    nodes = screen()
    s = find(nodes, word('kitTopBarSearch'))
    if not s:
        raise Fail(f'no "{word("kitTopBarSearch")}" on Conversations')
    tap(s[0])
    v, nodes = wait_for('search box', 20, lambda ns: [n for n in ns if n.cls.endswith('EditText')])
    if not v:
        raise Fail(f'"{word("kitTopBarSearch")}" opened no search box')
    words = sorted({w for t in mine for w in re.findall(r'[A-Za-z]{4,}', t)})
    if words:
        q = words[0]
        tap(v[0])
        type_text(q)
        hit, _ = wait_for('search hit', 30, lambda ns: [n for n in ns if q.lower() in n.label().lower()
                                                        and not n.cls.endswith('EditText')])
        if not hit:
            raise Fail(f'Search for "{q}", a word of a conversation title, found nothing')
    home_settled(f'"{word("kitTopBarSearch")}"')
    return f'Search found "{words[0]}"' if words else 'Search opened (no title word to look for)'


def all_conversations():
    title = word('chats_all_title')
    nodes = screen()
    link = [n for n in nodes if n.label().strip().startswith(title)]
    if not link:
        raise Fail(f'no "{title}" on Conversations')
    tap(max(link, key=lambda n: n.box[3]))
    v, _ = wait_for(title, 30, lambda ns: find(ns, title) and not home_ready(ns))
    if not v:
        raise Fail(f'"{title}" did not open')
    home_settled(f'"{title}"')
    return f'"{title}" opened and Back came home'


# ---- f  agents hub ----------------------------------------------------------------------------------------------
def agent_names():
    with open(os.path.join(NATIVE, 'engine', 'agents', 'pins', 'agent-pins.json')) as fh:
        return {a['name'] for a in json.load(fh)['agents'] if a.get('name')}


def agent_name(label):
    """The agent's name in a card's label: the text before the first '.', ',' or newline.
    Live label: 'Claude Code. Not installed · 414 MB'."""
    return re.split(r'[.,\n]', label.strip(), maxsplit=1)[0].strip()


def agent_tiles(nodes, names):
    return [n for n in nodes if agent_name(n.label()) in names]


def check_f(ctx):
    launch()
    conversations_screen()
    open_in_settings('settingsHubGroupAgent', 'settingsV3AgentsOnPhone')
    names = agent_names()
    looking, failed = word('agentsChecking'), word('agentsHubAgentsFailed')
    v, nodes = wait_for('agents', 90, lambda ns: find(ns, failed) or (not find(ns, looking) and agent_tiles(ns, names)))
    if find(nodes, failed):
        raise Fail(f'the agents hub says "{failed[:60]}"')
    if not v:
        raise Fail(f'"{word("agentsSectionTitle")}" listed no agent within 90 s')
    v = agent_tiles(nodes, names)
    listed = {agent_name(n.label()) for n in v}
    tile = min(v, key=lambda n: n.box[1])
    name = agent_name(tile.label())
    before = labels(nodes)
    tap(tile)
    opened, _ = wait_for('agent sheet', 20, lambda ns: labels(ns) != before)
    if not opened:
        raise Fail(f'tapping {name} opened nothing')
    back()
    v, nodes = wait_for('hub again', 20,
                        lambda ns: listed <= {agent_name(n.label()) for n in agent_tiles(ns, names)})
    if not v:
        raise Fail(f'Back from {name}\'s sheet did not come back to the agents list')
    home_settled('the agents hub')
    return f'{len(listed)} agent(s) listed; {name}\'s sheet opened and closed'


# ---- g  settings pages ------------------------------------------------------------------------------------------
SETTINGS_WALK = (('settingsHubGroupThisApp', 'e7AppearanceTitle'), ('settingsHubServer', 'settingsV3Servers'),
                 ('settingsHubGroupHelp', 'aboutTitle'))


def check_g(ctx):
    launch()
    conversations_screen()
    for group, row in SETTINGS_WALK:
        before = open_in_settings(group, row)
        page = word(row)
        v, _ = wait_for(page, 30, lambda ns: labels(ns) != before and find(ns, page))
        if not v:
            raise Fail(f'Settings > {word(group)} > {page} did not open')
        home_settled(f'Settings > {page}')
    return 'Appearance, Servers and About opened; Back came home each time with the whole top bar'


# ---- h  force-stop and a cold start -----------------------------------------------------------------------------
def check_h(ctx):
    launch()
    before = user_texts(conversations_screen())
    if not before:
        raise Fail('Conversations shows no conversation to keep across a force-stop')
    shell('am', 'force-stop', PKG)
    time.sleep(2)
    if shell('pidof', PKG).strip():
        raise Fail('the app was still running after am force-stop')
    launch()
    conversations_screen()
    for look in (1, 2):  # two looks in a row: settled, not a first frame that later loses rows
        v, nodes = wait_for('settled', 30, lambda ns: home_ready(ns) and before <= user_texts(ns))
        if not v:
            lost = sorted(before - user_texts(nodes))
            raise Fail(f'after a cold start "{(lost or ["?"])[0][:60]}" was gone (look {look})')
        time.sleep(3)
    gone = missing_chrome(nodes)
    if gone:
        raise Fail(f'after a cold start Conversations has no "{gone[0]}"')
    return f'{len(before)} of the person\'s own texts still there after a force-stop and a cold start'


CHECK_NAMES = {
    'a': 'update over the previous build keeps the conversations',
    'b': "the phone's own server starts",
    'c': 'a prompt gets a reply that stays after reopening',
    'd': 'a permission question is answered and the run goes on',
    'e': 'Conversations scrolls, filters, searches and opens All conversations',
    'f': 'the agents hub lists the agents and an agent sheet opens and closes',
    'g': 'Appearance, Servers and About open and Back comes home',
    'h': 'the conversations survive a force-stop and a cold start',
}
REQUIRED_CHECKS = tuple(sorted(CHECK_NAMES))


# ---- the logcat gate --------------------------------------------------------------------------------------------
_STACK = re.compile(r'(\tat |:\s+at |Caused by:|\.\.\. \d+ more)')
_EXC = re.compile(r'\b((?:[a-z_][\w$]*\.)+[A-Z][\w$]*(?:Exception|Error))\b')


def _own(process):
    return process.startswith(PKG)


def logcat_findings(text):
    """-> [{'kind': 'fatal'|'anr'|'compose', 'what': <exception class, package or marker>}] for the app in [text]. A
    FATAL EXCEPTION counts when its Process line is the app (or it has none); another app's crash is not the app's.
    Only class names and markers are kept, never an exception's message."""
    lines = text.splitlines()
    found = []

    def add(kind, what):
        if {'kind': kind, 'what': what} not in found:
            found.append({'kind': kind, 'what': what})
    for i, ln in enumerate(lines):
        if 'FATAL EXCEPTION' in ln:
            after = lines[i + 1:i + 8]
            proc = next((m.group(1) for m in (re.search(r'Process: ([^\s,]+)', x) for x in after) if m), None)
            exc = next((m.group(1) for m in (_EXC.search(x) for x in after if 'Process:' not in x) if m), 'unknown')
            if proc is None or _own(proc):
                add('fatal', exc)
        m = re.search(r'ANR in (\S+)', ln)
        if m and _own(m.group(1)):
            add('anr', m.group(1))
        if 'IllegalArgumentException' in ln:
            trace = [ln]
            for x in lines[i + 1:i + 60]:
                if not _STACK.search(x):
                    break
                trace.append(x)
            if any('was already used' in x for x in trace):
                add('compose', 'IllegalArgumentException: a lazy list key was already used')
            elif any('LookaheadPassDelegate' in x for x in trace):
                add('compose', 'IllegalArgumentException in LookaheadPassDelegate')
    return found


def _exec(args, timeout=120):
    return subprocess.run([ADB, '-s', SERIAL, *args], capture_output=True, timeout=timeout)


def logcat_clear():
    try:
        return _exec(['logcat', '-c'], 60).returncode == 0
    except (OSError, subprocess.SubprocessError):
        return False


def logcat_gate(cleared):
    """-> {'clean', 'found', 'note'}. A log that could not be cleared or read is never clean."""
    if not cleared:
        return {'clean': False, 'found': [], 'note': 'adb logcat -c failed, so the log cannot prove a clean run'}
    try:
        p = _exec(['logcat', '-d'], 180)
    except (OSError, subprocess.SubprocessError) as e:
        return {'clean': False, 'found': [], 'note': f'adb logcat -d failed: {type(e).__name__}'}
    if p.returncode != 0:
        return {'clean': False, 'found': [], 'note': 'adb logcat -d failed'}
    found = logcat_findings(p.stdout.decode('utf-8', 'replace'))
    if not found:
        return {'clean': True, 'found': [], 'note': 'no crash, ANR or Compose key error of the app'}
    return {'clean': False, 'found': found, 'note': '; '.join(f'{f["kind"]}: {f["what"]}' for f in found)}


# ---- failure dumps ----------------------------------------------------------------------------------------------
def is_emulator():
    props = {p: shell('getprop', p).strip() for p in ('ro.boot.qemu', 'ro.kernel.qemu', 'ro.hardware')}
    return '1' in (props['ro.boot.qemu'], props['ro.kernel.qemu']) or props['ro.hardware'] in ('ranchu', 'goldfish')


def dump_failure(out_dir, key):
    """failure-<key>.xml and, on an emulator, failure-<key>.png. A physical phone is never photographed and its XML
    is kept only when every node on it is the app's (AGENTS.md: only this app's screens, text only)."""
    written = []
    try:
        emulator = is_emulator()
        adb('shell', 'uiautomator', 'dump', DUMP)
        xml = _exec(['exec-out', 'cat', DUMP], 60).stdout
        try:
            pkgs = {e.get('package', '') for e in ET.fromstring(xml.decode('utf-8', 'replace')).iter('node')}
        except ET.ParseError:
            pkgs = set()
        if xml and (emulator or (pkgs and pkgs <= {PKG})):
            path = os.path.join(out_dir, f'failure-{key}.xml')
            with open(path, 'wb') as fh:
                fh.write(xml)
            written.append(path)
        if emulator:
            png = _exec(['exec-out', 'screencap', '-p'], 60).stdout
            if png:
                path = os.path.join(out_dir, f'failure-{key}.png')
                with open(path, 'wb') as fh:
                    fh.write(png)
                written.append(path)
    except Exception as e:  # a dump that fails never changes a check's verdict
        print(f'       could not keep the screen of {key}: {type(e).__name__}')
    return written


def run_checks(plan, out_dir, dump=None):
    """Runs every (key, name, fn) in order (a later check still runs after an earlier one fails); a failed check
    leaves its screen in out_dir. -> {key: {'name', 'pass', 'note'}}."""
    dump = dump or dump_failure
    results = {}
    for key, name, fn in plan:
        try:
            note = fn()
            results[key] = {'name': name, 'pass': True, 'note': note}
            print(f'  PASS {key}  {name}: {note}')
            continue
        except Fail as e:
            results[key] = {'name': name, 'pass': False, 'note': str(e)}
        except Exception as e:  # a tool error is a failed check, never a pass
            results[key] = {'name': name, 'pass': False, 'note': f'{type(e).__name__}: {str(e)[:160]}'}
        print(f'  FAIL {key}  {name}: {results[key]["note"]}')
        for path in dump(out_dir, key):
            print(f'       kept {os.path.basename(path)}')
    return results


def build_result(commit, version_code, model, apk_sha256, time_utc, checks, logcat):
    """The result file: "pass" only when every check a-h is there and passed AND logcat_clean is true."""
    clean = logcat.get('clean') is True
    ok = clean and all((checks.get(k) or {}).get('pass') is True for k in REQUIRED_CHECKS)
    return {'commit': commit, 'version_code': version_code, 'device_model': model, 'apk_sha256': apk_sha256,
            'time_utc': time_utc, 'checks': checks, 'required_checks': list(REQUIRED_CHECKS),
            'logcat_clean': clean, 'logcat': logcat, 'pass': ok}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('--new-apk', required=True)
    ap.add_argument('--previous-apk', default='')
    ap.add_argument('--out', default=os.path.join(NATIVE, 'build', 'release-smoke'))
    ap.add_argument('--commit', default='')
    a = ap.parse_args()
    if not SERIAL:
        die('set OC_SMOKE_SERIAL to the adb serial of the device to test (run `adb devices`); it is never written to a file')
    if not os.path.isfile(a.new_apk):
        die(f'no APK at {a.new_apk}')
    if a.previous_apk and not os.path.isfile(a.previous_apk):
        die(f'no APK at {a.previous_apk}')
    commit = subprocess.run(['git', '-C', REPO, 'rev-parse', '--verify', '--quiet', (a.commit or 'HEAD') + '^{commit}'],
                            capture_output=True, text=True).stdout.strip()
    if not re.fullmatch(r'[0-9a-f]{40}', commit):
        die(f'could not read the commit {a.commit or "HEAD"} in this repository (fetch it, or pass --commit <sha>)')
    if adb('get-state').stdout.strip() != 'device':
        die('the device in OC_SMOKE_SERIAL is not online (adb get-state)')
    model = shell('getprop', 'ro.product.model').strip() or 'unknown'
    print(f'release smoke: commit {commit[:10]}, device model {model}')
    os.makedirs(a.out, exist_ok=True)
    ctx = {}
    cleared = logcat_clear()
    plan = [(k, CHECK_NAMES[k], fn) for k, fn in (
        ('a', lambda: check_a(a.new_apk, a.previous_apk, ctx)), ('b', lambda: check_b(ctx)),
        ('c', lambda: check_c(ctx)), ('d', lambda: check_d(ctx)), ('e', lambda: check_e(ctx)),
        ('f', lambda: check_f(ctx)), ('g', lambda: check_g(ctx)), ('h', lambda: check_h(ctx)))]
    results = run_checks(plan, a.out)
    gate = logcat_gate(cleared)
    print(f'  {"PASS" if gate["clean"] else "FAIL"} logcat  {gate["note"]}')
    sha = hashlib.sha256(open(a.new_apk, 'rb').read()).hexdigest()
    out = build_result(commit, ctx.get('version_code') or installed_code(), model, sha,
                       datetime.datetime.now(datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ'), results, gate)
    path = os.path.join(a.out, f'smoke-{commit}.json')
    with open(path, 'w') as fh:
        json.dump(out, fh, indent=2)
    print(f'release smoke: {"PASS" if out["pass"] else "FAIL"}; result file {path}')
    sys.exit(0 if out['pass'] else 1)


if __name__ == '__main__':
    main()
