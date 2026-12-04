package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoiceEngine
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateDecision
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateGroup
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateItem
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateOffer
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateStep
import io.github.eslamasabry.oc.engine.runtime.setup.SetupProgress
import io.github.eslamasabry.oc.engine.runtime.setup.SetupState
import io.github.eslamasabry.oc.engine.voice.models.SetupNetwork
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadKind
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadPhase
import io.github.eslamasabry.oc.feature.chats.presentation.HomeHeldAgents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneDownloadsRetryTest {
    @Test
    fun `B-DL-434 Home can approve a failed agent again on mobile data`() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val graphAuto = groupedUpdateAuto(app)
        val phones = graphAuto.updateField<AppPhoneAgents>("phones")
        val status = graphAuto.updateField<PhoneAgentUpdateStatus>("status")
        val engine = status.choices.updateField<AgentUpdateChoiceEngine>("engine")
        val offers = engine.updateField<MutableStateFlow<AgentUpdateOffer?>>("state")
        val setup = graphAuto.updateField<NativePhoneSetup>("setup")
        val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
        val scope = AppCoroutineScope(backgroundScope.coroutineContext)
        val downloads = PhoneDownloads(app, setup, phones, status, dispatchers, scope)
        val auto = PhoneAgentAutoUpdate(
            app, phones, graphAuto.updateField("helper"), graphAuto.updateField("runtime"), setup,
            graphAuto.updateField("leases"), dispatchers, status, scope, downloads,
        )
        val failed = AgentId.CLAUDE
        val next = AgentId("codex")
        val batch = AgentUpdateOffer(
            "1", listOf(choice(AgentId.OPENCODE, 130), choice(failed, 360), choice(next, 180)),
            AgentUpdateNetwork.Metered, null, false, false, true,
        )
        downloads.liveNetwork.value = SetupNetwork.Metered
        offers.value = batch
        runCurrent()

        downloads.downloadNow(HomeDownloadKind.OpenCode)
        assertTrue(engine.mobile.covers(failed))
        assertTrue(engine.mobile.covers(next))
        engine.mobile.spend(AgentId.OPENCODE)
        offers.value = batch.copy(items = batch.items.filterNot { it.id == AgentId.OPENCODE })
        engine.mobile.spend(failed)
        status.set(AgentUpdateDecision(AgentUpdateStep.Updating, failed))
        auto.afterTry(failed, started = true, short = false)
        runCurrent()
        assertFalse(downloads.facts.value.any { it.phase is HomeDownloadPhase.AgentsWaiting })

        // The runner ended without an install record. Keep the phone read from starting a real version probe.
        AppPhoneAgents::class.java.getDeclaredField("needsRestart").apply { isAccessible = true }
            .setBoolean(phones, true)
        setup.updateField<MutableStateFlow<SetupProgress>>("shown").value =
            SetupProgress.Idle.copy(state = SetupState.Failed)
        advanceTimeBy(5.seconds)
        runCurrent()
        status.set(AgentUpdateDecision(AgentUpdateStep.Failed, failed))
        runCurrent()

        assertEquals(
            listOf(HomeDownloadPhase.AgentsWaiting(HomeHeldAgents(1, 360))),
            downloads.facts.value.map { it.phase }.filterIsInstance<HomeDownloadPhase.AgentsWaiting>(),
        )
        assertFalse(engine.mobile.covers(failed))
        downloads.downloadHeldAgents()
        runCurrent()
        assertTrue(engine.mobile.covers(failed))
        assertTrue(engine.mobile.covers(next))
        assertFalse(downloads.facts.value.any { it.phase is HomeDownloadPhase.AgentsWaiting })
    }

    private fun choice(id: AgentId, megabytes: Long) = AgentUpdateItem(
        id = id, name = id.raw, fromVersion = "1.0.0", toVersion = "2.0.0",
        downloadBytes = megabytes * 1_000_000, installedBytes = null, group = AgentUpdateGroup.Optional,
        keepAllowed = true, removeAllowed = false, notKeptReason = null, choice = AgentUpdateChoice.Update,
        neededWhen = null,
    )
}
