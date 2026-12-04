package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentNeedRule
import io.github.eslamasabry.oc.engine.agents.install.AgentRemovalFacts
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoices
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateGroup
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateItem
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateOffer
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateStarted
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateSheetModel
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadFact
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadKind
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadPhase
import io.github.eslamasabry.oc.feature.chats.presentation.HomeHeldAgents
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirm
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmSpec
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.phoneDownloadAskBodyOpenCodeHelper
import io.github.eslamasabry.oc.ui.words.res.phoneDownloadAskNow
import io.github.eslamasabry.oc.ui.words.res.phoneDownloadAskTitle
import io.github.eslamasabry.oc.ui.words.res.phoneDownloadAskWait
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

/**
 * Pictures, nothing asserted: Home at 360 dp with an agent's update running (its own status line: the mark at 40 %, the
 * agent's name, Show progress), and the agents' update sheet from the REAL sheet presenter (AgentUpdateSheetModel over
 * a real offer) with its button in three states, light and dark. Writes `build/agent-update-home/<name>.png`.
 */
@OptIn(ExperimentalTestApi::class)
class AgentUpdateHomeRenders {
    private val out = File("build/agent-update-home").also { it.mkdirs() }

    private fun shoot(name: String, state: ChatsUi, dark: Boolean) =
        shootContent(name, dark) { ChatsScreen(state, RecordingChatsActions()) }

    private fun shootContent(name: String, dark: Boolean, content: @Composable () -> Unit) {
        Locale.setDefault(Locale.forLanguageTag("en"))
        val mode = if (dark) AppearanceMode.Dark else AppearanceMode.Light
        kitUiTest(900, 2000) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2.5f, 1f)) {
                    ChatEnvironment {
                        KitTheme(
                            appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                            platform = DesktopKitPlatform(),
                            localeTag = "en",
                            stillFrame = true,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                content()
                            }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
        }
    }

    private class Offered(offer: AgentUpdateOffer) : AgentUpdateChoices {
        override val offer: StateFlow<AgentUpdateOffer?> = MutableStateFlow(offer)

        override suspend fun decide(
            choices: Map<AgentId, AgentUpdateChoice>,
            waitForWifi: Boolean,
        ): Outcome<AgentUpdateStarted> =
            AgentUpdateStarted(emptyList(), emptyList(), emptyList()).ok()

        override suspend fun notNow(): Outcome<Unit> = Unit.ok()

        override fun removalFacts(id: AgentId): AgentRemovalFacts = AgentRemovalFacts(null, true, true)

        override suspend fun review(raise: Boolean): Outcome<Unit> = Unit.ok()
    }

    /** One row of the offer, as the engine reads it from the disk and the pins. */
    private data class Part(
        val id: String,
        val name: String,
        val from: String,
        val to: String,
        val downloadMb: Long,
        val installedMb: Long,
        val group: AgentUpdateGroup = AgentUpdateGroup.Optional,
        val removable: Boolean = false,
    ) {
        fun item() =
            AgentUpdateItem(
                id = AgentId(id),
                name = name,
                fromVersion = from,
                toVersion = to,
                downloadBytes = downloadMb * MB,
                installedBytes = installedMb * MB,
                group = group,
                keepAllowed = group == AgentUpdateGroup.Optional,
                removeAllowed = removable,
                notKeptReason = null,
                choice = null,
                neededWhen = if (group == AgentUpdateGroup.Needed) AgentNeedRule.WithAnyUpdate else null,
            )
    }

    private val offer =
        AgentUpdateOffer(
            appUpdateKey = "10110",
            items =
                listOf(
                    Part("agent-paseo", "Agent helper", "0.15.4", "0.16.1", 330, 330, AgentUpdateGroup.Needed).item(),
                    Part("node", "Node.js", "22.11.0", "22.12.0", 30, 90, AgentUpdateGroup.Needed).item(),
                    Part("claude", "Claude Code", "2.1.325", "2.1.330", 372, 372).item(),
                    Part("codex", "Codex", "0.169.0", "0.172.0", 196, 497, removable = true).item(),
                    Part("antigravity", "Antigravity", "1.5.9", "1.6.2", 91, 253, removable = true).item(),
                    Part("opencode", "OpenCode", "2.2.6", "2.3.1", 130, 260).item(),
                ),
            network = AgentUpdateNetwork.Unmetered,
            freeBytes = 6_000 * MB,
            neededGoesAhead = false,
            sheetDue = true,
            answered = false,
        )

    /** The real presenter over the offer, with the person's picks applied. */
    private fun sheetState(picks: Map<String, AgentUpdateChoice>): ChatsUi {
        val model = AgentUpdateSheetModel(Offered(offer), CoroutineScope(Job()))
        picks.forEach { (id, choice) -> model.choose(AgentId(id), choice) }
        return mixed().copy(agentUpdates = model.current())
    }

    @Test
    fun `renders of Home with the agents' update running and the update sheet, at 360 dp`() {
        val running =
            mixed().copy(
                download =
                    HomeDownloadFact(HomeDownloadKind.Helper, HomeDownloadPhase.Running(40), name = "Claude Code")
            )
        val keep = AgentUpdateChoice.Keep
        val scenes =
            listOf(
                "home-update-running" to running,
                "sheet-update-4-agents" to sheetState(emptyMap()),
                "sheet-update-2-remove-1" to
                    sheetState(mapOf("codex" to AgentUpdateChoice.Remove, "antigravity" to keep)),
                "sheet-keep-these-versions" to
                    sheetState(mapOf("claude" to keep, "codex" to keep, "antigravity" to keep, "opencode" to keep)),
            )
        for ((name, state) in scenes)
            for (dark in listOf(false, true)) shoot("$name-${if (dark) "dark" else "light"}", state, dark)
    }

    @Test
    fun `B-DL-434 renders before and after grouped mobile data confirmation on Home`() {
        val waiting = HomeDownloadFact(
            HomeDownloadKind.OpenCode, HomeDownloadPhase.Waiting, megabytes = 460,
            moreAgents = HomeHeldAgents(2, 540), withHelper = true,
        )
        val after = mixed().copy(download = waiting, downloadAsk = HomeDownloadKind.OpenCode)
        val base = mixed().copy(download = waiting, downloadAsk = null)
        for (dark in listOf(false, true)) {
            val suffix = if (dark) "-dark" else ""
            shootContent("home-grouped-update-ask$suffix-before", dark) {
                // The old ask, drawn by the kit outside the screen: it needs the host the screen's frame then reuses.
                KitSheetHost(Modifier.fillMaxSize()) {
                    ChatsScreen(base, RecordingChatsActions())
                    KitConfirm(
                        spec = KitConfirmSpec(
                            title = stringResource(Res.string.phoneDownloadAskTitle, waiting.megabytes),
                            body = stringResource(Res.string.phoneDownloadAskBodyOpenCodeHelper),
                            confirmLabel = stringResource(Res.string.phoneDownloadAskNow),
                            kind = KitConfirmKind.Neutral,
                            cancelLabel = stringResource(Res.string.phoneDownloadAskWait),
                        ),
                        onConfirm = {},
                        onCancel = {},
                    )
                }
            }
            shoot("home-grouped-update-ask$suffix-after", after, dark)
        }
        shoot("home-grouped-update-ask", after, dark = false)
    }

    private companion object {
        const val MB = 1024L * 1024L
    }
}
