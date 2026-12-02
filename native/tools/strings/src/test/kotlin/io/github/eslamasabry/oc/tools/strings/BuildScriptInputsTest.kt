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
 * `:tools:strings:test` reads the committed `:ui:words` XML through system properties, outside `src/`, and Gradle
 * fingerprinted only `src/`: an edited `strings_*.xml` left the task UP-TO-DATE and a broken translation reached CI.
 * The build script must declare what the tests read as an input of `tasks.test`. Reads it as text.
 */
class BuildScriptInputsTest {
    private val toolDir = File(requireNotNull(System.getProperty("strings.toolDir")) { "run through Gradle" })
    private val repoRoot = File(requireNotNull(System.getProperty("strings.repoRoot")) { "run through Gradle" })

    /** What the tests read outside `src/` (from the repository root) and the only files in it that matter. */
    private val readOutsideSrc = listOf("native/ui/words/src/commonMain/composeResources" to "values*/*.xml")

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

    @Test
    fun `the test task declares what the tests read outside src as its input, by relative path`() {
        for ((path, pattern) in readOutsideSrc) {
            val calls = declared.filter { "\"$path\"" in it.arguments }
            val found = declared.joinToString("\n") { it.arguments }
            assertEquals(1, calls.size, "tasks.test must declare inputs.files for $path once:\n$found")
            val call = calls[0]
            assertTrue("\"$pattern\"" in call.arguments, "only $pattern under $path may be an input: ${call.arguments}")
            assertTrue(
                "withPathSensitivity(PathSensitivity.RELATIVE)" in call.chain,
                "the input under $path must be relative to its root: ${call.chain}",
            )
            assertTrue(
                "ignoreEmptyDirectories()" in call.chain,
                "the input under $path must ignore empty folders: ${call.chain}",
            )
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

    /** The pattern with `*` as any run that is not a slash, over the paths under a folder. */
    private fun glob(pattern: String): Regex =
        Regex(pattern.map { if (it == '*') "[^/]*" else Regex.escape(it.toString()) }.joinToString(""))
}
