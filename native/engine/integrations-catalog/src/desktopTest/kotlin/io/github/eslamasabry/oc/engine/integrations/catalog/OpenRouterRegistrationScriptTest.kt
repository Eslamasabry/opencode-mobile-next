package io.github.eslamasabry.oc.engine.integrations.catalog

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * ROUTE-02: the real route writer of [OpenRouterRegistrationScript] (the Python text the phone runs, taken out of
 * the shipped script) against a temporary tree, the way `CustomProviderScriptTest` runs the provider writer. Only
 * the host identity is replaced (uid 0 and root-owned folders, as proot reports them); a test may also change the
 * file while the writer works, or make the final rename fail. Never a real settings file. Needs /usr/bin/python3.
 */
class OpenRouterRegistrationScriptTest {
    private val root: File = Files.createTempDirectory("openrouter-route-").toFile().canonicalFile
    private val config = File(root, "config")
    private val cards = File(root, "cards")
    private val file = File(config, "opencode.json")

    @OptIn(ExperimentalSerializationApi::class)
    private val lenient = Json {
        allowComments = true
        allowTrailingComma = true
    }

    private val floorId = "anthropic/claude-sonnet-4.5:floor"
    private val nitroId = "anthropic/claude-sonnet-4.5:nitro"
    private val floor = OpenRouterRouteMapping(floorId, floorId)
    private val nitro = OpenRouterRouteMapping(nitroId, nitroId)

    /** Settings the writer must leave alone: ambiguous, malformed, of the wrong shape or oversized. */
    private val unreadable =
        listOf(
            """{"providers":{},"providers":{}}""",
            """{"providers":{"openrouter":{"models":{"a":{},"a":{}}}}}""",
            """{"providers":""",
            "[1]",
            """{"providers":[]}""",
            """{"providers":{"openrouter":{"models":[]}}}""",
            "{ /* never closed }",
            "\uFEFF{}",
            " ".repeat(1_048_577),
        )

    /** Input that is not one floor or nitro route of a safe id. */
    private val badInputs =
        listOf(
            "not json",
            """{"op":"register","alias":"a/b","modelID":"a/b","requireExisting":false}""",
            """{"op":"register","alias":"a/b:free","modelID":"a/b:free","requireExisting":false}""",
            """{"op":"register","alias":"a/b:floor","modelID":"a/b:nitro","requireExisting":false}""",
            """{"op":"register","alias":"a/b:floor","modelID":"a/b/c:floor","requireExisting":false}""",
            """{"op":"register","alias":"a#b:floor","modelID":"a/b:floor","requireExisting":false}""",
            """{"op":"register","alias":"a/b:floor","modelID":"a/b:floor","requireExisting":"no"}""",
            """{"op":"register","alias":"a/b:floor","modelID":"a/b:floor","requireExisting":false,"apiKey":"x"}""",
            """{"op":"write","alias":"a/b:floor","modelID":"a/b:floor","requireExisting":false}""",
        )

    @AfterTest
    fun clean() {
        root.deleteRecursively()
    }

    /** The program exactly as the shipped script quotes it. */
    private fun program(editor: Boolean): String {
        val script = if (editor) PhoneConfigScript.script() else OpenRouterRegistrationScript.script()
        val start = script.indexOf("-c '") + "-c '".length
        return script.substring(start, script.indexOf("' '", start))
    }

    private fun harness(touch: String, failReplace: Boolean, editor: Boolean): String =
        program(editor)
            .replaceFirst(
                "try: code = main()",
                """
TOUCH = ${JsonPrimitive(touch)}
FAIL_REPLACE = ${if (failReplace) "True" else "False"}
import os as _os, tempfile as _tf
_os.getuid = lambda: 0
_real = _os.lstat
def _lstat(path, *args, **kwargs):
    info = _real(path, *args, **kwargs)
    values = list(info)
    values[4] = 0
    values[0] &= ~0o022
    return _os.stat_result(values)
_os.lstat = _lstat
_mk = _tf.mkstemp
def _mkstemp(*args, **kwargs):
    if TOUCH:
        with open(TOUCH, "ab") as _other: _other.write(b" ")
    return _mk(*args, **kwargs)
_tf.mkstemp = _mkstemp
def _broken(*args, **kwargs): raise OSError("interrupted")
if FAIL_REPLACE: _os.replace = _broken
try: code = main()""",
            )

    /** One run; its exit status and everything it printed (which must be nothing). */
    private fun run(input: String, touch: String = "", failReplace: Boolean = false, editor: Boolean = false): Pair<Int, String> {
        val process =
            ProcessBuilder("/usr/bin/python3", "-I", "-c", harness(touch, failReplace, editor), config.path, cards.path, "0")
                .directory(root)
                .start()
        process.outputStream.use { it.write(input.encodeToByteArray()) }
        val output =
            process.inputStream.readBytes().decodeToString() + process.errorStream.readBytes().decodeToString()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "the writer did not finish" }
        return process.exitValue() to output
    }

    private fun register(mapping: OpenRouterRouteMapping = floor, requireExisting: Boolean = false): Int {
        val (code, output) = run(OpenRouterRegistrationScript.input(mapping, requireExisting))
        assertEquals("", output, "the writer prints nothing, least of all the settings")
        return code
    }

    /** Runs [block] while another process holds an exclusive lock on [lock]. */
    private fun <T> holding(lock: File, block: () -> T): T {
        val holder =
            ProcessBuilder(
                    "/usr/bin/python3",
                    "-I",
                    "-c",
                    "import fcntl, os, sys, time\n" +
                        "fd = os.open(sys.argv[1], os.O_RDWR | os.O_CREAT, 0o600)\n" +
                        "fcntl.flock(fd, fcntl.LOCK_EX)\n" +
                        "print(\"held\", flush=True)\n" +
                        "time.sleep(60)\n",
                    lock.path,
                )
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        try {
            check(holder.inputStream.bufferedReader().readLine() == "held") { "the lock was not taken" }
            return block()
        } finally {
            holder.destroyForcibly()
            holder.waitFor(10, TimeUnit.SECONDS)
        }
    }

    private fun models(): JsonObject =
        lenient
            .parseToJsonElement(file.readText())
            .jsonObject
            .getValue("providers")
            .jsonObject
            .getValue("openrouter")
            .jsonObject
            .getValue("models")
            .jsonObject

    private fun entry(mapping: OpenRouterRouteMapping): JsonObject = buildJsonObject {
        put("name", mapping.modelId)
        put("modelID", mapping.modelId)
    }

    /** The new file is the old one with one run of text added: every old byte is kept, in order. */
    private fun assertInsertedOnly(before: String, after: String) {
        val prefix = before.commonPrefixWith(after).length
        val suffix = before.substring(prefix).commonSuffixWith(after.substring(prefix)).length
        assertEquals(before.length, prefix + suffix, "every byte of the old file is kept, in order")
        assertTrue(after.length > before.length, "something was added")
    }

    private fun assertRefused(code: Int, before: String, attempt: () -> Int) {
        assertEquals(code, attempt())
        assertEquals(before, file.readText(), "a refused run leaves the file byte for byte as it was")
    }

    private fun mode(target: File): String =
        PosixFilePermissions.toString(Files.getPosixFilePermissions(target.toPath()))

    @Test
    fun `B-ROUTE-02-04 the real writer adds only the asked sibling, keeps every setting and key, reruns as a no-op`() {
        config.mkdirs()
        val before =
            """
            |{
            |  "keep": 42,
            |  "mcp": {"servers": {"oc-ui": {"type": "local"}}},
            |  "providers": {
            |    "openrouter": {
            |      "options": {"apiKey": "router-credential-not-real"},
            |      "models": {
            |        "own/model": {"name": "Own", "modelID": "own/model"}
            |      }
            |    },
            |    "anthropic": {"options": {"apiKey": "anthropic-credential-not-real"}}
            |  }
            |}
            |"""
                .trimMargin()
        file.writeText(before)
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-r-----"))
        assertEquals(0, register())
        val first = file.readText()
        assertInsertedOnly(before, first)
        assertEquals(setOf("own/model", floor.catalogId), models().keys)
        assertEquals(entry(floor), models().getValue(floor.catalogId))
        assertTrue("router-credential-not-real" in first && "anthropic-credential-not-real" in first)
        val settings = lenient.parseToJsonElement(first).jsonObject
        assertEquals(setOf("keep", "mcp", "providers"), settings.keys, "no default model or other setting is added")
        val router = settings.getValue("providers").jsonObject.getValue("openrouter").jsonObject
        assertEquals(setOf("options", "models"), router.keys, "the provider's own settings are not touched")
        assertEquals("rw-r-----", mode(file), "the file keeps its permissions")
        // The same route again: the exact mapping is reused and nothing is written.
        assertEquals(OpenRouterRouteWrite.AlreadyRegistered.code, register())
        assertEquals(first, file.readText())
        // The other route is a sibling: both stay, the first untouched.
        assertEquals(0, register(nitro))
        assertInsertedOnly(first, file.readText())
        assertEquals(setOf("own/model", floor.catalogId, nitro.catalogId), models().keys)
        assertEquals(entry(nitro), models().getValue(nitro.catalogId))
        assertEquals("rw-r-----", mode(file))
        assertFalse(root.walk().any { it.name.startsWith(".oc-route-") }, "no temporary file is left")
    }

    @Test
    fun `B-ROUTE-02-05 comments, trailing commas and nested ids survive, and a hand-kept opencode jsonc is refused`() {
        config.mkdirs()
        val jsonc =
            """
            |{
            |  // the person's own note
            |  "model": "openrouter/own/model", /* kept as written */
            |  "providers": {
            |    "openrouter": {
            |      "models": {
            |        "own/model": {"name": "Own", "modelID": "own/model",}, // trailing comma kept
            |      },
            |    },
            |  },
            |}
            |"""
                .trimMargin()
        file.writeText(jsonc)
        val nested = OpenRouterRouteMapping("vendor/sub/model:nitro", "vendor/model:nitro")
        assertEquals(0, register(nested))
        assertInsertedOnly(jsonc, file.readText())
        assertEquals(setOf("own/model", nested.catalogId), models().keys, "a nested id is one key, not a tree")
        assertEquals(entry(nested), models().getValue(nested.catalogId))
        // Settings without any provider block: only the path to the one entry is added, nothing else.
        val bare = "{\"keep\": 1} // tail\n"
        file.writeText(bare)
        assertEquals(0, register())
        assertInsertedOnly(bare, file.readText())
        assertEquals(setOf(floor.catalogId), models().keys)
        val openrouter = lenient.parseToJsonElement(file.readText()).jsonObject.getValue("providers").jsonObject
        assertEquals(setOf("models"), openrouter.getValue("openrouter").jsonObject.keys)
        file.writeText("{}")
        assertEquals(0, register())
        assertEquals(entry(floor), models().getValue(floor.catalogId))
        // A hand-kept opencode.jsonc beside it: refused visibly, and neither file changes.
        val kept = "{\n  // mine\n  \"providers\": {},\n}\n"
        File(config, "opencode.jsonc").writeText(kept)
        val now = file.readText()
        assertRefused(OpenRouterRouteWrite.HandManaged.code, now) { register(nitro) }
        assertEquals(kept, File(config, "opencode.jsonc").readText())
    }

    @Test
    fun `B-ROUTE-02-06 conflicts, bad files, links, locks, concurrent changes and failed writes fail closed`() {
        assertEquals(OpenRouterRouteWrite.NotSetUp.code, register())
        assertFalse(config.exists(), "no settings folder is made")
        config.mkdirs()
        // The alias already maps to another model, or another alias already routes this model.
        file.writeText(
            """{"providers":{"openrouter":{"models":{"${floor.catalogId}":{"name":"x","modelID":"other/m:floor"}}}}}"""
        )
        assertRefused(OpenRouterRouteWrite.Conflict.code, file.readText()) { register() }
        file.writeText("""{"providers":{"openrouter":{"models":{"mine":{"name":"x","modelID":"${floor.modelId}"}}}}}""")
        assertRefused(OpenRouterRouteWrite.Conflict.code, file.readText()) { register() }
        // An id the server already lists: only this app's exact entry is accepted.
        file.writeText("""{"providers":{}}""")
        assertRefused(OpenRouterRouteWrite.Conflict.code, file.readText()) { register(requireExisting = true) }
        // Ambiguous, malformed or oversized settings are left alone.
        for (text in unreadable) {
            file.writeText(text)
            assertRefused(OpenRouterRouteWrite.Unreadable.code, text) { register() }
        }
        // A symlinked file is never followed.
        file.delete()
        val elsewhere = File(root, "elsewhere.json").apply { writeText("{}") }
        Files.createSymbolicLink(file.toPath(), elsewhere.toPath())
        assertEquals(OpenRouterRouteWrite.Unsafe.code, register())
        assertEquals("{}", elsewhere.readText())
        file.delete()
        file.writeText("{\"keep\":1}")
        val before = file.readText()
        // Another settings change holds either lock.
        val providerLock = File(config, ".oc-provider.lock")
        assertRefused(OpenRouterRouteWrite.Busy.code, before) { holding(providerLock) { register() } }
        cards.mkdirs()
        assertRefused(OpenRouterRouteWrite.Busy.code, before) { holding(File(cards, "lock")) { register() } }
        // The file changes while the writer works: its change wins and the writer stops.
        val input = OpenRouterRegistrationScript.input(floor, requireExisting = false)
        assertEquals(OpenRouterRouteWrite.Changed.code, run(input, touch = file.path).first)
        assertEquals("$before ", file.readText())
        // The final rename fails: the old file stays and no temporary file is left.
        val touched = file.readText()
        assertEquals(OpenRouterRouteWrite.Failed.code, run(input, failReplace = true).first)
        assertEquals(touched, file.readText())
        assertFalse(root.walk().any { it.name.startsWith(".oc-route-") }, "no temporary file is left")
        // Input that is not one floor or nitro route of a safe id is refused before the file is read.
        for (text in badInputs) assertRefused(OpenRouterRouteWrite.Failed.code, touched) { run(text).first }
    }

    @Test
    fun `B-ROUTE-02 phone editor keeps comments and refuses conflicts and bad JSON`() {
        config.mkdirs()
        val commented = File(config, "opencode.jsonc")
        commented.writeText("// note\n{}")
        val (code, output) = run("read", editor = true)
        assertEquals(0, code)
        val token = output.trim().split("|")[2]
        fun save(text: String) = run("save|$token|$text", editor = true)
        assertEquals(21 to "", save("{"))
        assertEquals(21 to "", save("""{"a":1,"a":2}"""))
        assertEquals("// note\n{}", commented.readText())
        val edit = """// note
{"providers":{},}"""
        assertEquals(0 to "", save(edit))
        assertEquals(28 to "", save("{}"))
        assertEquals(edit, commented.readText())
        assertFalse(file.exists())
        file.writeText("{}")
        assertEquals(25 to "", run("read", editor = true))
    }

    @Test
    fun `B-ROUTE-02 phone editor creates privately and refuses links`() {
        config.mkdirs()
        val token = run("read", editor = true).second.split("|")[2]
        assertFalse(file.exists())
        assertEquals(0 to "", run("save|$token|{}", editor = true))
        assertEquals("rw-------", mode(file))
        val link = File(config, "opencode.jsonc")
        Files.createSymbolicLink(link.toPath(), file.toPath())
        assertEquals(22 to "", run("read", editor = true))
    }
}
