package io.github.eslamasabry.oc.engine.integrations.catalog

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the route writer reported (its exit status is the whole protocol; its output is never read). */
public enum class OpenRouterRouteWrite(public val code: Int) {
    /** The one entry was added. */
    Added(code = 0),
    /** The settings folder or the system Python is missing: OpenCode on this phone is not set up. */
    NotSetUp(code = 20),
    /** Not one JSON (or JSON with comments) object, a duplicate key, a block of the wrong type, or over 1 MiB. */
    Unreadable(code = 21),
    /** A symlink, a foreign owner, a folder others can write, or a wrong file type on the way. */
    Unsafe(code = 22),
    /** Another settings change holds a lock. */
    Busy(code = 23),
    /** The alias is another entry, another alias routes this model, or a required entry is absent. */
    Conflict(code = 24),
    /** A hand-kept `opencode.jsonc` sits beside it; the app leaves hand-kept settings alone. */
    HandManaged(code = 25),
    /** The input was refused, or the write itself failed (the old file stays). */
    Failed(code = 26),
    /** The file changed while the writer worked; the other change is kept and nothing is written. */
    Changed(code = 28),
    /** The exact entry is already there; nothing is written. */
    AlreadyRegistered(code = 29),
    ;

    public companion object {
        /** Any other status (a time-out, a missing shell) is [Failed]. */
        public fun ofExitCode(code: Int): OpenRouterRouteWrite = entries.firstOrNull { it.code == code } ?: Failed
    }
}

/**
 * The fixed script that adds one `providers.openrouter.models.<alias>` entry (`name` and `modelID` both the upstream
 * id with its route suffix) to this phone's OpenCode 2 settings file, the folder [CustomProviderScript] writes, run
 * the same way: as the engine's own (proot) root through the built-in Linux run path, the route on stdin
 * ([input]), the Python program fixed text in single quotes ([PROGRAM] has none), every output thrown away.
 *
 * Unlike the provider writer it never re-serialises the file: it parses JSON with comments and trailing commas,
 * inserts the one member as a single run of text, and re-parses the result to prove that the only change is that
 * entry. Every other byte, comment, trailing comma and the file's permissions are kept. Guards (the provider
 * writer's): every ancestor checked for symlinks, owner and others' write; `O_NOFOLLOW` reads under 1 MiB; both
 * writers' locks; a hand-kept `opencode.jsonc` refused; temp file, fsync, atomic replace. Before the replace the file
 * is read again and compared (inode, size, time and bytes): a change by a hand that does not take the lock wins.
 * A run killed mid-write can leave a `.oc-route-` temp file in the folder; the settings file itself stays whole.
 */
public object OpenRouterRegistrationScript {
    /** The run's stdin for one route; the ids travel here only, never on a command line. */
    public fun input(mapping: OpenRouterRouteMapping, requireExisting: Boolean): String =
        buildJsonObject {
                put("op", "register")
                put("alias", mapping.catalogId)
                put("modelID", mapping.modelId)
                put("requireExisting", requireExisting)
            }
            .toString()

    public fun script(): String =
        "set -eu\n" +
            "umask 077\n" +
            "# Python is a system executable, never a provider- or agent-owned runtime. The route arrives on stdin.\n" +
            "[ -x /usr/bin/python3 ] || exit 20\n" +
            "exec /usr/bin/python3 -I -c '" +
            PROGRAM +
            "' '" +
            CustomProviderScript.CONFIG_DIR +
            "' '" +
            CustomProviderScript.CARDS_DIR +
            "' 0 >/dev/null 2>&1\n"

    /**
     * argv: settings folder, card installer folder, the engine's uid. stdin: `{"op": "register", "alias": …,
     * "modelID": …, "requireExisting": bool}` and nothing else. `requireExisting` (the server already lists the
     * alias) accepts only the exact entry already in the file.
     */
    internal const val FILE_HELPERS: String =
        """import os, sys, json, stat, pathlib, tempfile, fcntl, re, copy
class Stop(Exception):
    def __init__(self, code): self.code = code
def fail(code): raise Stop(code)
LIMIT = 1048576
OWNER = 0
DEPTH = 64
BASE = re.compile(r"[a-z0-9][a-z0-9._-]{0,127}(/[a-z0-9][a-z0-9._-]{0,127}){1,3}")
UPSTREAM = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}/[a-z0-9][a-z0-9._-]{0,127}")
SCALAR = re.compile(r"-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][-+]?[0-9]+)?|true|false|null")
ROUTES = (":floor", ":nitro")
PATH = ("providers", "openrouter", "models")
def checked(path, folder):
    path = pathlib.Path(path)
    for part in [*reversed(path.parents), path]:
        try: info = os.lstat(part)
        except FileNotFoundError: return False
        if stat.S_ISLNK(info.st_mode) or info.st_uid != OWNER or info.st_mode & 0o022: fail(22)
        if part != path or folder:
            if not stat.S_ISDIR(info.st_mode): fail(22)
        elif not stat.S_ISREG(info.st_mode): fail(22)
    return True
def hold(path):
    checked(path, False)
    try: handle = os.open(path, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    except OSError: fail(22)
    try: fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError: fail(23)
    return handle
def read(path):
    if not checked(path, False): return None, None
    try: handle = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
    except OSError: fail(22)
    with os.fdopen(handle, "rb") as stream:
        info = os.fstat(stream.fileno())
        raw = stream.read(LIMIT + 1)
    if len(raw) > LIMIT: fail(21)
    return raw, info
class Node:
    def __init__(self, value):
        self.value, self.members, self.close = value, None, None
        self.last_key, self.last_end, self.comma = None, None, None
class Doc:
    def __init__(self, text): self.text, self.at = text, 0
    def blank(self):
        text = self.text
        while self.at < len(text):
            if text[self.at] in " \t\r\n": self.at += 1
            elif text.startswith("//", self.at):
                end = text.find("\n", self.at)
                self.at = len(text) if end < 0 else end
            elif text.startswith("/*", self.at):
                end = text.find("*/", self.at + 2)
                if end < 0: fail(21)
                self.at = end + 2
            else: return
    def peek(self):
        self.blank()
        if self.at >= len(self.text): fail(21)
        return self.text[self.at]
    def value(self, depth):
        if depth > DEPTH: fail(21)
        head = self.peek()
        if head == "{": return self.object(depth)
        if head == "[": return self.array(depth)
        if head == "\"": return Node(self.string())
        found = SCALAR.match(self.text, self.at)
        if not found: fail(21)
        self.at = found.end()
        return Node(json.loads(found.group(0)))
    def string(self):
        text, start = self.text, self.at
        at = start + 1
        while at < len(text) and text[at] != "\"":
            at += 2 if text[at] == "\\" else 1
        if at >= len(text): fail(21)
        self.at = at + 1
        try: return json.loads(text[start:self.at])
        except ValueError: fail(21)
    def object(self, depth):
        node = Node({})
        node.members = {}
        self.at += 1
        while self.peek() != "}":
            if self.peek() != "\"": fail(21)
            key_at = self.at
            key = self.string()
            if key in node.members: fail(21)
            if self.peek() != ":": fail(21)
            self.at += 1
            child = self.value(depth + 1)
            node.members[key], node.value[key] = child, child.value
            node.last_key, node.last_end, node.comma = key_at, self.at, None
            if self.peek() == ",":
                node.comma = self.at
                self.at += 1
            elif self.peek() != "}": fail(21)
        node.close = self.at
        self.at += 1
        return node
    def array(self, depth):
        node = Node([])
        self.at += 1
        while self.peek() != "]":
            node.value.append(self.value(depth + 1).value)
            if self.peek() == ",": self.at += 1
            elif self.peek() != "]": fail(21)
        self.at += 1
        return node
def parsed(text):
    doc = Doc(text)
    root = doc.value(0)
    doc.blank()
    if doc.at != len(text) or root.members is None: fail(21)
    return root
def inserted(text, node, key, value):
    entry = json.dumps(key) + ": " + json.dumps(value, separators=(", ", ": "))
    if node.last_key is None: return text[:node.close] + entry + text[node.close:]
    line = text.rfind("\n", 0, node.last_key) + 1
    indent = text[line:node.last_key]
    gap = " " if indent.strip() else "\n" + indent
    if node.comma is not None:
        at = node.comma + 1
        return text[:at] + gap + entry + "," + text[at:]
    return text[:node.last_end] + "," + gap + entry + text[node.last_end:]
def edited(text, alias, entry, need):
    root = parsed(text)
    node, missing = root, list(PATH)
    while missing and missing[0] in node.members:
        node = node.members[missing.pop(0)]
        if node.members is None: fail(21)
    if not missing and alias in node.value:
        if node.value[alias] == entry: return None
        fail(24)
    if need: fail(24)
    routed = [other.get("modelID") for other in node.value.values() if isinstance(other, dict)]
    if not missing and entry["modelID"] in routed: fail(24)
    keys = missing + [alias]
    value = entry
    for key in reversed(keys[1:]): value = {key: value}
    result = inserted(text, node, keys[0], value)
    expected = copy.deepcopy(root.value)
    place = expected
    for key in PATH: place = place.setdefault(key, {})
    place[alias] = entry
    if parsed(result).value != expected: fail(26)
    return result
def same(path, raw, info):
    try: handle = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
    except FileNotFoundError: return raw is None
    except OSError: return False
    with os.fdopen(handle, "rb") as stream:
        now = os.fstat(stream.fileno())
        if raw is None or not stat.S_ISREG(now.st_mode): return False
        mark = lambda found: (found.st_dev, found.st_ino, found.st_size, found.st_mtime_ns)
        if mark(now) != mark(info): return False
        return stream.read(LIMIT + 1) == raw
def replace(folder, path, data, mode, raw, info):
    handle, temporary = tempfile.mkstemp(prefix=".oc-route-", dir=folder)
    try:
        with os.fdopen(handle, "wb") as stream:
            os.fchmod(stream.fileno(), mode)
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        if not same(path, raw, info): fail(28)
        os.replace(temporary, path)
    finally:
        if os.path.lexists(temporary): os.unlink(temporary)
    try:
        directory = os.open(folder, os.O_RDONLY)
        try: os.fsync(directory)
        finally: os.close(directory)
    except OSError: pass
"""

    public const val PROGRAM: String = FILE_HELPERS + """def register(folder, cards, payload):
    alias, model, need = payload.get("alias"), payload.get("modelID"), payload.get("requireExisting")
    if set(payload) != {"op", "alias", "modelID", "requireExisting"} or not isinstance(need, bool): fail(26)
    if not isinstance(alias, str) or not isinstance(model, str) or ":" not in model: fail(26)
    suffix = model[model.rindex(":"):]
    if suffix not in ROUTES or not alias.endswith(suffix): fail(26)
    if not UPSTREAM.fullmatch(model[:-len(suffix)]) or not BASE.fullmatch(alias[:-len(suffix)]): fail(26)
    entry = {"name": model, "modelID": model}
    if not checked(folder, True): fail(20)
    locks = [hold(folder + "/.oc-provider.lock")]
    if checked(cards, True): locks.append(hold(cards + "/lock"))
    if os.path.lexists(folder + "/opencode.jsonc"): fail(25)
    path = folder + "/opencode.json"
    raw, info = read(path)
    try: text = "" if raw is None else raw.decode("utf-8")
    except UnicodeDecodeError: fail(21)
    if text.strip(): result = edited(text, alias, entry, need)
    elif need: fail(24)
    else: result = json.dumps({"providers": {"openrouter": {"models": {alias: entry}}}}, indent=2) + "\n"
    if result is None: return 29
    data = result.encode()
    if len(data) > LIMIT: fail(21)
    mode = 0o600 if info is None else stat.S_IMODE(info.st_mode)
    try: replace(folder, path, data, mode, raw, info)
    except Stop: raise
    except Exception: fail(26)
    return 0
def main():
    global OWNER
    folder, cards, OWNER = sys.argv[1], sys.argv[2], int(sys.argv[3])
    if os.getuid() != OWNER: fail(22)
    raw = sys.stdin.buffer.read(4097)
    if len(raw) > 4096: fail(26)
    try: payload = json.loads(raw)
    except ValueError: fail(26)
    if not isinstance(payload, dict) or payload.get("op") != "register": fail(26)
    return register(folder, cards, payload)
try: code = main()
except Stop as stop: code = stop.code
except Exception: code = 26
sys.exit(code)
"""
}
