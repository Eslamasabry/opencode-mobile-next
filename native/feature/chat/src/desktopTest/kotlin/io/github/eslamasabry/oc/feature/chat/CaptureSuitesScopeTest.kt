package io.github.eslamasabry.oc.feature.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * split-chat-renders-task (no catalog row; the job names it): the capture-only suites under desktopTest write pictures
 * for a person to look at and assert nothing of the app, and they took most of a plain desktopTest run. A default run
 * now leaves out exactly those suites, by name, and keeps the two that assert: B605ChatAutomationLabelRendersTest is
 * B-AUTO-017's only proof in native/, and DemoOwnQuestionRenders asserts B-428. -Poc.runRenders=true or a --tests
 * filter asks for the suites. build.gradle.kts tells this test what it decided through the system properties
 * oc.renders.* (as oc.goldens.* does for the goldens), so on a build script that does not decide this fails.
 */
class CaptureSuitesScopeTest {
    @Test
    fun `by default the asserting suites stay in and a capture-only suite is left out`() {
        val byDefault =
            patterns("oc.renders.defaultExcludes")
                ?: fail("desktopTest does not name the suites it leaves out by default")
        ASSERTING_SUITES.forEach {
            assertFalse(leftOut(it, byDefault), "$it asserts behaviour and must run by default")
        }
        assertTrue(
            leftOut(CAPTURE_ONLY_SUITE, byDefault),
            "$CAPTURE_ONLY_SUITE only writes pictures and must be left out by default",
        )
    }

    @Test
    fun `the capture suites are left out exactly when nothing asked for them`() {
        val byProperty =
            flag("oc.renders.property") ?: fail("desktopTest does not say whether a property asked for the suites")
        val byFilter =
            flag("oc.renders.filter") ?: fail("desktopTest does not say whether a filter asked for the suites")
        val byDefault =
            patterns("oc.renders.defaultExcludes")
                ?: fail("desktopTest does not name the suites it leaves out by default")
        val actual =
            patterns("oc.renders.excludes")
                ?: fail("desktopTest does not say which suites its filter leaves out")
        val expected = if (byProperty || byFilter) emptySet() else byDefault.toSet()
        assertEquals(
            expected,
            actual.toSet(),
            "property asked: $byProperty, filter asked: $byFilter",
        )
    }

    private fun patterns(name: String): List<String>? = System.getProperty(name)?.split(',')?.filter { it.isNotBlank() }

    private fun flag(name: String): Boolean? = System.getProperty(name)?.let { it == "true" }

    /** Whether Gradle's test filter takes `suite` (a class of this package) out under these exclude patterns. */
    private fun leftOut(suite: String, patterns: List<String>): Boolean =
        patterns.any { matchesFromTheEnd(it.split('.'), "$PACKAGE.$suite".split('.')) }

    /** Gradle matches a pattern's segments against the last segments of a class name. */
    private fun matchesFromTheEnd(wanted: List<String>, name: List<String>): Boolean {
        if (wanted.size > name.size) return false
        val first = name.size - wanted.size
        return wanted.indices.all { i -> segmentMatches(wanted[i], name[first + i]) }
    }

    /** One pattern segment against one class-name segment: a leading `*` stands for any prefix. */
    private fun segmentMatches(wanted: String, name: String): Boolean =
        if (wanted.startsWith("*")) name.endsWith(wanted.substring(1)) else wanted == name

    private companion object {
        const val PACKAGE = "io.github.eslamasabry.oc.feature.chat"
        val ASSERTING_SUITES = listOf("B605ChatAutomationLabelRendersTest", "DemoOwnQuestionRenders")
        const val CAPTURE_ONLY_SUITE = "StatusInCapsuleRenders"
    }
}
