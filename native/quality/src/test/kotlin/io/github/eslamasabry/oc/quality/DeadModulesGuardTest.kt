package io.github.eslamasabry.oc.quality

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Three modules nothing depended on (:engine:linuxtools, :feature:manage-space, :feature:widget-panels) were deleted,
 * with the route file only :feature:manage-space installed. They and their stale references stay gone.
 */
class DeadModulesGuardTest {
    private val repo = File(System.getProperty("oc.root")).parentFile

    @Test
    fun `B-BUILD-033 the dead modules and their route file are gone`() {
        val kept = GONE_PATHS.filter { File(repo, it).exists() }
        assertEquals(emptyList<String>(), kept)
    }

    @Test
    fun `B-BUILD-033 no bookkeeping still names the dead modules`() {
        val kept = STALE_NAMES.filter { (file, needle) -> File(repo, file).readText().contains(needle) }
        assertEquals(emptyList<Pair<String, String>>(), kept)
    }

    private companion object {
        const val ROUTES = "native/ui/routes/src/commonMain/kotlin/io/github/eslamasabry/oc/ui/routes"
        const val DETEKT = "native/config/detekt/baseline"
        const val OWNERS = "native/MODULE_OWNERS"
        const val K1 = "native/quality/config/rule-baseline/K1-kit-only.txt"
        const val CACHE_FIRST = "native/quality/src/test/kotlin/io/github/eslamasabry/oc/quality/CacheFirstGate.kt"
        const val PROFILE = "native/androidApp/src/main/baseline-prof.txt"
        const val STARTUP_PROFILE = "native/androidApp/src/main/baselineProfiles/startup-prof.txt"

        val GONE_PATHS = listOf(
            "native/engine/linuxtools/build.gradle.kts",
            "native/feature/manage-space/build.gradle.kts",
            "native/feature/widget-panels/build.gradle.kts",
            "$ROUTES/ManageSpaceRoutes.kt",
            "$DETEKT/engine-linuxtools.xml",
            "$DETEKT/feature-manage-space.xml",
            "$DETEKT/feature-widget-panels.xml",
        )

        val STALE_NAMES = listOf(
            OWNERS to ":engine:linuxtools",
            OWNERS to ":feature:manage-space",
            OWNERS to ":feature:widget-panels",
            K1 to "/managespace/",
            K1 to "/widgetpanels/",
            CACHE_FIRST to "f(\"manage-space\"",
            "$DETEKT/ui-routes.xml" to "ManageSpaceRoutes.kt",
            PROFILE to "ManageSpaceRoute",
            STARTUP_PROFILE to "ManageSpaceRoute",
        )
    }
}
