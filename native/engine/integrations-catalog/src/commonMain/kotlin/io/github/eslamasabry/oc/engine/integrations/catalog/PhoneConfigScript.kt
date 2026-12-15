package io.github.eslamasabry.oc.engine.integrations.catalog

/** One fixed phone location. Only reads return content, framed below the runtime's 64 KiB output cap. */
public object PhoneConfigScript {
    public fun script(): String =
        "set -eu\numask 077\n[ -x /usr/bin/python3 ] || exit 20\n" +
            "exec /usr/bin/python3 -I -c '" + OpenRouterRegistrationScript.FILE_HELPERS + EDIT +
            "' '" + CustomProviderScript.CONFIG_DIR + "' '" + CustomProviderScript.CARDS_DIR + "' 0 2>/dev/null\n"

    private const val EDIT = """
import hashlib, base64
MAX = 40960
def main():
    global OWNER
    folder, cards, OWNER = sys.argv[1], sys.argv[2], int(sys.argv[3])
    if os.getuid() != OWNER or not checked(folder, True): fail(20)
    request = sys.stdin.buffer.read(MAX + 128)
    locks = [hold(folder + "/.oc-provider.lock")]
    if checked(cards, True): locks.append(hold(cards + "/lock"))
    plain = folder + "/opencode.json"
    commented = plain + "c"
    exists = checked(plain, False)
    has_comments = checked(commented, False)
    if exists and has_comments: fail(25)
    path = commented if has_comments else plain
    raw, info = read(path)
    if info and info.st_nlink != 1: fail(22)
    if raw is not None and len(raw) > MAX: fail(27)
    token = hashlib.sha256(path.encode() + (b"missing" if raw is None else b"file" + raw)).hexdigest()
    if request == b"read":
        data = b"{}" if raw is None else raw
        data.decode("utf-8")
        print("OCFILE|" + os.path.basename(path) + "|" + token + "|" + base64.b64encode(data).decode())
        return 0
    op, expected, data = request.split(b"|", 2)
    if op != b"save" or expected != token.encode(): fail(28)
    if len(data) > MAX: fail(27)
    parsed(data.decode("utf-8"))
    if os.path.lexists(plain if has_comments else commented): fail(28)
    replace(folder, path, data, 0o600, raw, info)
    return 0
try: code = main()
except Stop as stop: code = stop.code
except Exception: code = 26
sys.exit(code)
"""
}
