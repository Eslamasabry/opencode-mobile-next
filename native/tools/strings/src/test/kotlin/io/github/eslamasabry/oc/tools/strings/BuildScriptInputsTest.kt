package io.github.eslamasabry.oc.tools.strings

import java.io.File
import java.nio.file.Files
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * `:tools:strings:test` reads the repository through system properties, outside `src/`, and Gradle fingerprinted only
 * `src/`: an edited `strings_*.xml` or ARB left the task UP-TO-DATE and a broken translation reached CI. The build
 * script must declare what the tests read as inputs of `tasks.test`. Reads it as text.
 */
class BuildScriptInputsTest {
    private val toolDir = File(requireNotNull(System.getProperty("strings.toolDir")) { "run through Gradle" })
    private val repoRoot = File(requireNotNull(System.getProperty("strings.repoRoot")) { "run through Gradle" })
    private val nativeRoot = File(requireNotNull(System.getProperty("strings.nativeRoot")) { "run through Gradle" })

    /**
     * Folders the tests read outside `src/`, from the repository root, and the only files in them that matter: the
     * committed `:ui:words` XML, and the frozen ARB and Android res the drift check converts again (frozen/README.md).
     * The `values-ja` XML is one tree instead: see the japanese-spacing test below.
     */
    private val readOutsideSrc = listOf(
        "native/ui/words/src/commonMain/composeResources" to "values*/*.xml",
        "native/tools/strings/frozen/arb" to "*.arb",
        "native/tools/strings/frozen/android-res" to "values*/*.xml",
    )

    /** What the japanese-spacing test (TranslationQualityTest) takes under `native/`, and what it leaves out. */
    private val valuesJaXml = "**/values-ja/*.xml"
    private val valuesJaSkips = listOf("**/build/**", "tools/strings/src/test/resources/golden/**")

    /** `tasks.test { ... }` without its `//` comments: a path in a comment is not an input. */
    private val testTask: String by lazy {
        val code = File(toolDir, "build.gradle.kts").readLines().joinToString("\n") { it.substringBefore("//") }
        val open = code.indexOf("tasks.test {")
        require(open >= 0) { "build.gradle.kts has no `tasks.test {` block" }
        var depth = 0
        for (i in open until code.length) {
            if (code[i] == '{') depth++
            if (code[i] == '}' && --depth == 0) return@lazy code.substring(open, i + 1)
        }
        fail("`tasks.test {` is never closed")
    }

    /** One `inputs.files(...)` call of the test task: what it takes, and the `.with…()` chain that follows it. */
    private class Declared(val arguments: String, val chain: String)

    private val declared: List<Declared> by lazy {
        val starts = Regex("""inputs\.files\(""").findAll(testTask).map { it.range.first }.toList()
        starts.map { start ->
            var depth = 1
            var close = start + "inputs.files(".length
            while (close < testTask.length && depth > 0) {
                if (testTask[close] == '(') depth++
                if (testTask[close] == ')') depth--
                close++
            }
            Declared(testTask.substring(start, close), chainAfter(close))
        }
    }

    /** What follows a call up to the first line that does not continue its chain (a line that starts with `.`). */
    private fun chainAfter(close: Int): String {
        var lineStart = close
        var end = testTask.indexOf('\n', lineStart)
        while (end >= 0 && testTask.substring(end + 1).trimStart().startsWith(".")) {
            lineStart = end + 1
            end = testTask.indexOf('\n', lineStart)
        }
        return if (end < 0) testTask.substring(close) else testTask.substring(close, end)
    }

    /**
     * The chain after an `inputs.files(...)` call: its paths count relative to the input's root, and an empty folder is
     * no input.
     */
    private fun assertRelativeToItsRoot(call: Declared, what: String) {
        assertTrue(
            "withPathSensitivity(PathSensitivity.RELATIVE)" in call.chain,
            "the input $what must be relative to its root: ${call.chain}",
        )
        assertTrue(
            "ignoreEmptyDirectories()" in call.chain,
            "the input $what must ignore empty folders: ${call.chain}",
        )
    }

    /** The `values-ja` XML under `native/` the japanese-spacing test reads: not under `build/`, not the golden. */
    private fun walkedValuesJaXml(): List<String> =
        nativeRoot.walkTopDown()
            .filter { it.isDirectory && it.name == "values-ja" }
            .filter { dir ->
                val rel = dir.relativeTo(nativeRoot).invariantSeparatorsPath
                "/build/" !in "/$rel/" && !rel.startsWith("tools/strings/src/test/resources/golden")
            }
            .flatMap { dir -> dir.listFiles().orEmpty().filter { it.extension == "xml" } }
            .map { it.relativeTo(nativeRoot).invariantSeparatorsPath }
            .toList()

    @Test
    fun `the test task declares what the tests read outside src as its input, by relative path`() {
        for ((path, pattern) in readOutsideSrc) {
            val calls = declared.filter { "\"$path\"" in it.arguments }
            val found = declared.joinToString("\n") { it.arguments }
            assertEquals(1, calls.size, "tasks.test must declare inputs.files for $path once:\n$found")
            val call = calls[0]
            assertTrue("\"$pattern\"" in call.arguments, "only $pattern under $path may be an input: ${call.arguments}")
            assertRelativeToItsRoot(call, path)
        }
    }

    @Test
    fun `every declared folder exists and holds a file its pattern names`() {
        for ((path, pattern) in readOutsideSrc) {
            val root = File(repoRoot, path).toPath()
            assertTrue(root.isDirectory(), "$path is gone: build.gradle.kts declares an input that matches nothing")
            val names = Files.walk(root).use { s ->
                s.filter { it.isRegularFile() }.map { root.relativize(it).invariantSeparatorsPathString }.toList()
            }
            assertTrue(names.any { glob(pattern).matches(it) }, "$path holds no $pattern file: ${names.take(5)}")
        }
    }

    @Test
    fun `the values-ja XML the japanese-spacing test walks is one input, minus what the test skips`() {
        val calls = declared.filter { "\"$valuesJaXml\"" in it.arguments }
        val found = declared.joinToString("\n") { it.arguments }
        assertEquals(1, calls.size, "tasks.test must declare inputs.files for $valuesJaXml once:\n$found")
        val call = calls[0]
        assertTrue("fileTree(nativeRoot)" in call.arguments, "the tree is walked from native/: ${call.arguments}")
        for (skip in valuesJaSkips) {
            assertTrue("\"$skip\"" in call.arguments, "the tree must skip $skip, as the test does: ${call.arguments}")
        }
        assertRelativeToItsRoot(call, valuesJaXml)
        val walked = walkedValuesJaXml()
        assertTrue(walked.isNotEmpty(), "no values-ja XML is left under native/: the tree matches nothing")
        val beyondWords = walked.filterNot { it.startsWith("ui/words/src/commonMain/composeResources/") }
        assertTrue(beyondWords.isNotEmpty(), "the tree adds nothing over the words XML input, drop it: $walked")
    }

    /** The pattern with `*` as any run that is not a slash, over the paths under a folder. */
    private fun glob(pattern: String): Regex =
        Regex(pattern.map { if (it == '*') "[^/]*" else Regex.escape(it.toString()) }.joinToString(""))
}
