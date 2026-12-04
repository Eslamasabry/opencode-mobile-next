package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentNeedRule
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoiceEngine
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateGroup
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateItem
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateOffer
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import io.github.eslamasabry.oc.engine.voice.models.SetupNetwork
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadKind
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneDownloadsTest {
    @Test
    fun `B-DL-434 one Home approval covers the full batch as its jobs finish`() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val auto = groupedUpdateAuto(app)
        val phones = auto.updateField<AppPhoneAgents>("phones")
        val status = auto.updateField<PhoneAgentUpdateStatus>("status")
        val engine = status.choices.updateField<AgentUpdateChoiceEngine>("engine")
        val offers = engine.updateField<MutableStateFlow<AgentUpdateOffer?>>("state")
        val downloads = PhoneDownloads(
            app, auto.updateField("setup"), phones, status,
            TestDispatchers(StandardTestDispatcher(testScheduler)), AppCoroutineScope(backgroundScope.coroutineContext),
        )
        val openCode = choice(AgentId.OPENCODE, 130)
        val helper = choice(AgentId("agent-paseo"), 330).copy(
            group = AgentUpdateGroup.Needed, choice = null, neededWhen = AgentNeedRule.WithAnyUpdate,
        )
        val agents = listOf(choice(AgentId.CLAUDE, 360), choice(AgentId("codex"), 180))
        val batch = AgentUpdateOffer(
            "1", listOf(helper, openCode) + agents, AgentUpdateNetwork.Metered, null, false, false, true,
        )
        downloads.liveNetwork.value = SetupNetwork.Metered
        offers.value = batch
        runCurrent()

        val pending = downloads.facts.value.single { it.phase == HomeDownloadPhase.Waiting }
        assertEquals(1_000, pending.consentMegabytes)

        downloads.downloadNow(HomeDownloadKind.OpenCode)
        runCurrent()
        assertTrue((listOf(openCode) + agents).all { engine.mobile.covers(it.id) })
        assertTrue(downloads.facts.value.none { it.phase == HomeDownloadPhase.Waiting })

        // Feed the real Home projection the rows left after each serial setup job reports completion.
        val finished = mutableSetOf<AgentId>()
        for (row in listOf(helper, openCode) + agents) {
            finished += row.id
            engine.mobile.spend(row.id)
            offers.value = batch.copy(items = batch.items.filterNot { it.id in finished })
            runCurrent()
            assertTrue(downloads.facts.value.none {
                it.phase == HomeDownloadPhase.Waiting || it.phase is HomeDownloadPhase.AgentsWaiting
            })
        }
    }

    private fun choice(id: AgentId, megabytes: Long) = AgentUpdateItem(
        id = id, name = id.raw, fromVersion = "1.0.0", toVersion = "2.0.0",
        downloadBytes = megabytes * 1_000_000, installedBytes = null, group = AgentUpdateGroup.Optional,
        keepAllowed = true, removeAllowed = false, notKeptReason = null, choice = AgentUpdateChoice.Update,
        neededWhen = null,
    )
}

internal fun groupedUpdateAuto(app: Application): PhoneAgentAutoUpdate {
    val build = AppBuildInfo("3.0.5", 10180, Channel.Preview, debuggable = true)
    val graph = createGraphFactory<AndroidAppGraph.Factory>()
        .create(app, build, Redactor(), LaunchMode.Normal, NoReporting)
    return (graph as PhoneAgentAutoUpdateAccessors).phoneAgentAutoUpdate
}

internal inline fun <reified T> Any.updateField(name: String): T =
    javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
