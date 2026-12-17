package io.github.eslamasabry.oc.quality.sec

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Evidence tests for `RepositoryHygiene.trackedFiles` (B-SEC-150):
 * reads `.oc-git-ls-files.z` when `.git` is absent (build-server copy), keeps using `git` when `.git` exists,
 * and fails clearly naming both sources when neither is present.
 */
class RepositoryHygieneEvidenceTest {
    @Test
    fun `B-SEC-150 trackedFiles reads NUL-separated list when dot-git is absent`() {
        val dir = createTempDirectory("hygiene-list-only").toFile()
        try {
            val expected = listOf("README.md", "native/settings.gradle.kts", "docs/path with spaces.md")
            File(dir, ".oc-git-ls-files.z").writeBytes(
                expected.joinToString("\u0000", postfix = "\u0000").toByteArray(Charsets.UTF_8),
            )
            assertEquals(expected, RepositoryHygiene.trackedFiles(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `B-SEC-150 trackedFiles prefers git over list file when dot-git exists`() {
        val dir = createTempDirectory("hygiene-real-git").toFile()
        try {
            runGit(dir, "init")
            File(dir, "tracked.txt").writeText("ok\n")
            File(dir, "sub/nested.kt").apply { parentFile.mkdirs() }.writeText("package x\n")
            File(dir, "untracked.txt").writeText("ignored\n")
            runGit(dir, "add", "tracked.txt", "sub/nested.kt")
            File(dir, ".oc-git-ls-files.z").writeBytes(
                listOf("stale-from-list.txt", "other.txt")
                    .joinToString("\u0000", postfix = "\u0000")
                    .toByteArray(Charsets.UTF_8),
            )
            assertEquals(listOf("sub/nested.kt", "tracked.txt"), RepositoryHygiene.trackedFiles(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `B-SEC-150 trackedFiles fails clearly naming both sources when neither exists`() {
        val dir = createTempDirectory("hygiene-no-evidence").toFile()
        try {
            File(dir, "README.md").writeText("hi\n")
            val failure = assertFailsWith<IllegalStateException> { RepositoryHygiene.trackedFiles(dir) }
            val message = failure.message.orEmpty()
            assertTrue(".git" in message, "failure must name .git, got: $message")
            assertTrue(".oc-git-ls-files.z" in message, "failure must name .oc-git-ls-files.z, got: $message")
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun runGit(dir: File, vararg args: String) {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(dir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed:\n$output" }
    }
}
