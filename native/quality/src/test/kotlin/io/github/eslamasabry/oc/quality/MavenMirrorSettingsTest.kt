package io.github.eslamasabry.oc.quality

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Maven Central mirror in `native/settings.gradle.kts`: Google's GCS copy of Maven Central comes right before
 * `mavenCentral()` in both repository lists, so CI runners stop hitting repo.maven.apache.org HTTP 429 limits, and
 * `mavenCentral()` stays as the fallback. Every other repository stays as it was.
 */
class MavenMirrorSettingsTest {
    private val settings = File(File(System.getProperty("oc.root")), "settings.gradle.kts").readText()

    /** The code lines (comments and blank lines left out) of `repositories { ... }` inside the [outer] block. */
    private fun repositories(outer: String): List<String> {
        val outerStart = settings.indexOf("$outer {")
        assertTrue(outerStart >= 0, "settings.gradle.kts has no '$outer {' block")
        val open = settings.indexOf("repositories {", outerStart) + "repositories ".length
        var depth = 0
        var end = open
        do {
            when (settings[end]) {
                '{' -> depth++
                '}' -> depth--
            }
            end++
        } while (depth > 0)
        return settings.substring(open + 1, end - 1).lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("//") }
    }

    @Test
    fun `pluginManagement lists the GCS mirror right before mavenCentral and keeps the other repositories`() {
        assertEquals(listOf("google()", MIRROR, "mavenCentral()", "gradlePluginPortal()"), repositories(PLUGINS))
    }

    @Test
    fun `dependencyResolutionManagement lists the GCS mirror right before mavenCentral`() {
        val lines = repositories(DEPENDENCIES)
        assertEquals(listOf("google()", MIRROR, "mavenCentral()"), lines.take(3))
    }

    @Test
    fun `dependencyResolutionManagement keeps JitPack and the local third_party maven rules unchanged`() {
        val rest = repositories(DEPENDENCIES).drop(3)
        assertEquals(DEPENDENCY_RULES, rest)
    }

    @Test
    fun `the mirror and mavenCentral each appear exactly twice`() {
        assertEquals(2, Regex(Regex.escape(MIRROR)).findAll(settings).count(), "mirror lines")
        assertEquals(2, Regex(Regex.escape("mavenCentral()")).findAll(settings).count(), "mavenCentral() lines")
    }

    private companion object {
        const val PLUGINS = "pluginManagement"
        const val DEPENDENCIES = "dependencyResolutionManagement"
        const val MIRROR = """maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }"""
        val DEPENDENCY_RULES = listOf(
            "exclusiveContent {",
            """forRepository { maven { url = uri("https://jitpack.io") } }""",
            """filter { includeGroup("com.github.termux.termux-app") }""",
            "}",
            "exclusiveContent {",
            "forRepository {",
            "maven {",
            """url = settingsDir.resolve("third_party/maven").toURI()""",
            "metadataSources {",
            "mavenPom()",
            "artifact()",
            "}",
            "}",
            "}",
            """filter { includeGroup("com.k2fsa.sherpa.onnx") }""",
            "}",
        )
    }
}
