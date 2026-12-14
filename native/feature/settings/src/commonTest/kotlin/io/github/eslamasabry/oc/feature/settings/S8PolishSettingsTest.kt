package io.github.eslamasabry.oc.feature.settings

import androidx.compose.foundation.Indication
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.engine.settings.walkthrough.AppearanceQuestion
import io.github.eslamasabry.oc.feature.settings.presentation.PersonalPrefs
import io.github.eslamasabry.oc.feature.settings.presentation.ServerLocalFacts
import io.github.eslamasabry.oc.feature.settings.presentation.ServerModelChoice
import io.github.eslamasabry.oc.feature.settings.presentation.ServerSettingsActions
import io.github.eslamasabry.oc.feature.settings.presentation.ServerSettingsFacts
import io.github.eslamasabry.oc.feature.settings.presentation.ServerSettingsUi
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPresenter
import io.github.eslamasabry.oc.feature.settings.presentation.UpdateFacts
import io.github.eslamasabry.oc.feature.settings.presentation.serverModelLabel
import io.github.eslamasabry.oc.feature.settings.presentation.tidyModelId
import io.github.eslamasabry.oc.feature.settings.ui.ServerSettingsScreen
import io.github.eslamasabry.oc.ui.design.effects.FrostSpec
import io.github.eslamasabry.oc.ui.design.motion.KitHaptic
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.foundation.KitFillIndication
import io.github.eslamasabry.oc.ui.kit.platform.KitPlatform
import io.github.eslamasabry.oc.ui.kit.platform.KitPlatformFamily
import io.github.eslamasabry.oc.ui.kit.platform.KitSystemSignals
import io.github.eslamasabry.oc.ui.routes.ServerIntegrationPage
import io.github.eslamasabry.oc.ui.routes.ServerSettingsPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** S8 settings polish: the logic behind P-020, P-022 and P-027. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class S8PolishSettingsTest {
    private val crouton = ModelRef("opencode", "crouton-alpha-free")

    @Test
    fun `P-020 the model row names the model from the catalog, never provider slash id`() {
        val choices =
            listOf(ServerModelChoice(crouton, "Crouton Alpha", "OpenCode Zen", persistentListOf("high")))
        assertEquals("Crouton Alpha · OpenCode Zen", serverModelLabel(crouton, "", choices))
        assertEquals("Crouton Alpha · high · OpenCode Zen", serverModelLabel(crouton, "high", choices))
    }

    @Test
    fun `P-020 without the catalog the ids are tidied into words`() {
        val label = serverModelLabel(crouton, "", emptyList())
        assertEquals("Crouton Alpha Free · OpenCode", label)
        assertFalse("/" in label)
        assertEquals("Claude Opus 4.5 · Anthropic", serverModelLabel(ModelRef("anthropic", "claude-opus-4-5"), "", emptyList()))
        assertEquals("Llama · Groq", serverModelLabel(ModelRef("groq", "meta/llama"), "", emptyList()))
    }

    @Test
    fun `P-020 tidy ids read like Flutter's`() {
        assertEquals("GPT-6.1 Sol", tidyModelId("gpt-6.1-sol"))
        assertEquals("Claude Opus 4.5", tidyModelId("claude-opus-4-5"))
        assertEquals("GLM-4.6", tidyModelId("glm-4.6"))
        assertEquals("Model 20250101", tidyModelId("model-20250101"))
    }

    @Test
    fun `P-027 Back from one Appearance question returns to all groups before leaving the page`() = runTest {
        val p =
            SettingsPresenter(
                scope = backgroundScope,
                facts = MutableStateFlow(phoneFacts()),
                choices = FakeChoices(PersonalPrefs()),
                openers = RecordingOpeners(),
                analytics = FakeAnalytics(),
                notifications = FakeNotifications(),
                updates = FakeUpdates(UpdateFacts(current = "3.0.0", build = "10001")),
            )
        runCurrent()
        p.onOpen(SettingsPage.Appearance); runCurrent()
        p.onAppearanceQuestion(AppearanceQuestion.Theme); runCurrent()
        assertEquals(AppearanceQuestion.Theme, p.state.value.appearance.question)
        assertTrue(p.onBack()); runCurrent()
        assertEquals(SettingsPage.Appearance, p.state.value.page)
        assertNull(p.state.value.appearance.question)
        assertTrue(p.onBack()); runCurrent()
        assertEquals(SettingsPage.Hub, p.state.value.page)
    }

    // ---- ASTRA-08: the server's thinking level reads as the thinking panel says it; the choice keeps its id ----

    private object TestPlatform : KitPlatform {
        override val name: String = "test"
        override val family: KitPlatformFamily = KitPlatformFamily.Desktop
        override val signals: StateFlow<KitSystemSignals> = MutableStateFlow(KitSystemSignals())

        override fun pressIndication(ink: Color): Indication = KitFillIndication(ink)

        override fun haptic(kind: KitHaptic) = Unit

        override fun frostEffect(spec: FrostSpec, density: Float): RenderEffect? = null
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) =
        KitTheme(platform = TestPlatform, localeTag = "en", stillFrame = true, content = content)

    /** Records only the model choice; every other action is out of this test's scope. */
    private class ServerCalls : ServerSettingsActions {
        val picked = mutableListOf<Pair<ModelRef?, String>>()

        override fun selectModel(model: ModelRef?, variant: String) {
            picked += model to variant
        }

        override fun back() = Unit
        override fun refresh() = Unit
        override fun edit() = Unit
        override fun connect() = Unit
        override fun checkConnection() = Unit
        override fun showShells() = Unit
        override fun selectShell(value: String) = Unit
        override fun showCapabilities() = Unit
        override fun savedPermissions() = Unit
        override fun computerTools() = Unit
        override fun reachHelp() = Unit
        override fun askRemove() = Unit
        override fun showModels() = Unit
        override fun watching(enabled: Boolean) = Unit
        override fun notifications(enabled: Boolean) = Unit
        override fun shareRead(enabled: Boolean) = Unit
        override fun resetDefaults() = Unit
        override fun askDisconnect() = Unit
        override fun cancelDisconnect() = Unit
        override fun disconnect() = Unit
        override fun recheckAgents() = Unit
        override fun integration(page: ServerIntegrationPage) = Unit
        override fun refreshAutomations() = Unit
        override fun openAutomation(id: String) = Unit
        override fun closeAutomation() = Unit
        override fun pauseAutomation(id: String) = Unit
        override fun resumeAutomation(id: String) = Unit
        override fun askDeleteAutomation(id: String) = Unit
        override fun cancelDeleteAutomation() = Unit
        override fun confirmDeleteAutomation() = Unit
        override fun askStopAllAutomations() = Unit
        override fun cancelStopAllAutomations() = Unit
        override fun confirmStopAllAutomations() = Unit
    }

    private val gpt = ModelRef("openai", "gpt-9")
    private val gemini = ModelRef("google", "gemini-3.8-flash-high")
    private val serverChoices =
        persistentListOf(
            ServerModelChoice(gpt, "GPT 9", "OpenAI", persistentListOf("ultra", "persistent", "turbo-x")),
            ServerModelChoice(gemini, "Gemini 3.8 Flash (High)", "Google", persistentListOf("high")),
            ServerModelChoice(ModelRef("acme", "plain"), "Plain", "Acme", persistentListOf()),
        )

    private fun server(page: ServerSettingsPage, model: ModelRef?, variant: String) =
        ServerSettingsUi(
            page = page,
            loading = false,
            facts =
                ServerSettingsFacts(
                    name = "Laptop",
                    address = "http://127.0.0.1:4096",
                    connected = true,
                    hasSecret = true,
                    lastVersion = "2.2.5",
                    canCheck = true,
                    capabilities = ServerCapabilities(),
                ),
            local =
                ServerLocalFacts(
                    model = model,
                    watching = true,
                    notifications = true,
                    monitorSupported = true,
                    sharingRead = false,
                    sharingDefault = false,
                    sharingSaving = false,
                    variant = variant,
                ),
            modelChoices = serverChoices,
        )

    @Test
    fun `B-SET-EFFORT-1 the server summary says the level as the thinking panel does, unknown ids as they are`() =
        runComposeUiTest {
            var state by mutableStateOf(server(ServerSettingsPage.Home, gpt, "ultra"))
            setContent { Themed { ServerSettingsScreen(state, ServerCalls()) } }
            val cases =
                listOf(
                    Triple(gpt, "ultra", "GPT 9 · Ultra · OpenAI"),
                    Triple(gpt, "persistent", "GPT 9 · Persistent · OpenAI"),
                    Triple(gpt, "turbo-x", "GPT 9 · turbo-x · OpenAI"),
                    Triple(gpt, "", "GPT 9 · OpenAI"),
                    Triple(gemini, "high", "Gemini 3.8 Flash (High) · Google"),
                )
            for ((model, variant, words) in cases) {
                state = server(ServerSettingsPage.Home, model, variant)
                waitForIdle()
                onNodeWithText(words, useUnmergedTree = true).assertExists("the summary for <$variant> says $words")
            }
        }

    @Test
    fun `B-SET-EFFORT-2 the server picker names each level in words, says a carried level once and returns the id`() =
        runComposeUiTest {
            val calls = ServerCalls()
            setContent { Themed { ServerSettingsScreen(server(ServerSettingsPage.Model, gpt, "ultra"), calls) } }
            onNodeWithText("GPT 9 · Ultra", useUnmergedTree = true).assertExists()
            onNodeWithText("GPT 9 · turbo-x", useUnmergedTree = true).assertExists()
            assertEquals(
                0,
                onAllNodesWithText("Gemini 3.8 Flash (High) · High", ignoreCase = true, useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .size,
                "a name that carries its level does not say it again (its base row says Default, B-SET-EFFORT-3)",
            )
            onNodeWithText("GPT 9 · Persistent").performClick()
            waitForIdle()
            assertEquals(listOf<Pair<ModelRef?, String>>(gpt to "persistent"), calls.picked, "the choice keeps its id")
        }

    @Test
    fun `B-SET-EFFORT-3 a model with levels has a Default row that reads apart from its level row, taps keep ids`() =
        runComposeUiTest {
            val calls = ServerCalls()
            setContent { Themed { ServerSettingsScreen(server(ServerSettingsPage.Model, gpt, "ultra"), calls) } }
            val name = "Gemini 3.8 Flash (High)"
            val rows =
                onAllNodes(hasText(name, substring = true)).fetchSemanticsNodes().map { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" | ") { it.text }
                }
            assertEquals(2, rows.size, "the model row and its high row: $rows")
            assertEquals(2, rows.toSet().size, "the two rows must not read alike: $rows")
            onNode(hasText(name, substring = true) and hasText("Default", substring = true)).performClick()
            waitForIdle()
            onNode(hasText(name, substring = true) and !hasText("Default", substring = true)).performClick()
            waitForIdle()
            assertEquals(
                listOf<Pair<ModelRef?, String>>(gemini to "", gemini to "high"),
                calls.picked,
                "the Default row sends no level and the other sends high",
            )
            val plain =
                onAllNodes(hasText("Plain", substring = true)).fetchSemanticsNodes().flatMap { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                }
            assertTrue("Plain" in plain && plain.none { "Default" in it }, "no levels, one plain row: $plain")
        }
}
