package io.github.eslamasabry.oc.quality

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The leftover screens, view models and wiring that nothing opens were deleted. This guard keeps them gone: every path
 * of [GONE_FILES] must be absent under native/ (the `oc.root` the source gates read) and no file of [ABSENT_TEXTS] may
 * still name what was removed from it.
 */
class DeadUiRemovedTest {
    private val root = File(System.getProperty("oc.root"))

    @Test
    fun `DEAD-GATE-1 the dead widget, agent-feature, gate, preview and setup-engine files are gone`() {
        val kept = GONE_FILES.filter { File(root, it).exists() }
        assertEquals(emptyList<String>(), kept, "nothing opens these files: delete them")
    }

    @Test
    fun `DEAD-GATE-2 no kept file still names the deleted sheet, screen and preference keys`() {
        val offenders =
            ABSENT_TEXTS.mapNotNull { (path, needle) ->
                val file = File(root, path)
                if (file.exists() && file.readText().contains(needle)) "$path still names $needle" else null
            }
        assertEquals(emptyList<String>(), offenders, "delete the leftover name")
    }

    private companion object {
        const val KOTLIN = "src/commonMain/kotlin/io/github/eslamasabry/oc/"
        const val SHELL = "ui/shell/$KOTLIN"
        const val CHAT = "feature/chat/$KOTLIN"
        const val ONBOARDING = "feature/onboarding/$KOTLIN"
        const val SETTINGS = "feature/settings/$KOTLIN"
        const val UPDATES = "feature/updates/$KOTLIN"
        const val RUNTIME = "engine/runtime/$KOTLIN"
        const val PREFS = "engine/settings/$KOTLIN"
        const val APP = "androidApp/src/main/kotlin/io/github/eslamasabry/opencode_mobile/graph/"
        const val WIDGETS = "android/widgets/src/main/kotlin/io/github/eslamasabry/oc/android/widgets/"
        const val QUALITY = "quality/src/test/kotlin/io/github/eslamasabry/oc/quality/"

        val GONE_FILES =
            listOf(
                "$SHELL/ui/shell/widgets/presentation/WidgetComposeViewModel.kt",
                "$SHELL/ui/shell/widgets/presentation/WidgetPanelViewModel.kt",
                "$SHELL/ui/shell/widgets/ui/WidgetComposeScreen.kt",
                "$SHELL/ui/shell/widgets/ui/WidgetPanelScreen.kt",
                "$APP/WidgetPanelWiring.kt",
                "$WIDGETS/WidgetComposeBridge.kt",
                "$CHAT/feature/chat/agentfeatures/presentation/AgentFeaturesViewModel.kt",
                "$CHAT/feature/chat/agentfeatures/presentation/AgentFeaturesKept.kt",
                "$CHAT/feature/chat/agentfeatures/ui/AgentFeaturesScreen.kt",
                "$ONBOARDING/feature/onboarding/presentation/OpeningGate.kt",
                "$ONBOARDING/feature/onboarding/ui/OpeningGateScreen.kt",
                "$SETTINGS/feature/settings/ui/ThemePreviewSheet.kt",
                "$RUNTIME/engine/runtime/setup/jobs/SetupJobEngine.kt",
            )

        val ABSENT_TEXTS =
            listOf(
                "$APP/LastKnownWiringAgent.kt" to "AgentFeatures",
                "$QUALITY/CacheFirstGate.kt" to "agentfeatures",
                "$CHAT/feature/chat/ui/ChatContextSheet.kt" to "SessionContextDetailsSheet",
                "$UPDATES/feature/updates/ui/UpdatePrompts.kt" to "UpdateOfferSheet",
                "$PREFS/engine/settings/prefs/PreferenceKeys.kt" to "GLOW_COLOURS",
                "$PREFS/engine/settings/prefs/PreferenceKeys.kt" to "GLOW_SPEED",
            )
    }
}
