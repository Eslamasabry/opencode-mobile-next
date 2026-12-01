package io.github.eslamasabry.oc.feature.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * split-chat-renders-task (no catalog row; the job names it): the capture-only suites named *Renders and
 * *RendersTest under desktopTest write pictures for a person to look at and assert nothing, and they took most of a
 * plain desktopTest run. A default run now leaves them out; -Poc.runRenders=true or a --tests filter asks for them.
 * build.gradle.kts tells this test what it decided through the system properties oc.renders.* (as oc.goldens.* does
 * for the goldens), so on a build script that does not decide this fails.
 */
class CaptureSuitesScopeTest {
    @Test
    fun `the capture suites are left out exactly when nothing asked for them`() {
        val byProperty =
            flag("oc.renders.property") ?: fail("desktopTest does not say whether a property asked for the suites")
        val byFilter =
            flag("oc.renders.filter") ?: fail("desktopTest does not say whether a filter asked for the suites")
        val excludes = System.getProperty("oc.renders.excludes").orEmpty().split(',').filter { it.isNotBlank() }
        val leftOut = CAPTURE_PATTERNS.all { it in excludes }
        assertEquals(
            !(byProperty || byFilter),
            leftOut,
            "property asked: $byProperty, filter asked: $byFilter, ${excludes.size} patterns leave tests out",
        )
    }

    private fun flag(name: String): Boolean? = System.getProperty(name)?.let { it == "true" }

    private companion object {
        val CAPTURE_PATTERNS = listOf("*Renders", "*RendersTest")
    }
}
