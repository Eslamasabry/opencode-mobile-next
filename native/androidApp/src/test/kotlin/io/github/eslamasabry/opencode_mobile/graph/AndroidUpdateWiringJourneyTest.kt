package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentChoiceHost
import io.github.eslamasabry.oc.engine.agents.install.AgentNeedRule
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoiceEngine
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoices
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateGroup
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateInventory
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateItem
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.removal.RemovalResult
import io.github.eslamasabry.oc.engine.agents.store.AgentPrefs
import io.github.eslamasabry.oc.engine.agents.store.AgentPrefsEdit
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import io.github.eslamasabry.oc.engine.voice.models.SetupNetwork
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateSheetModel
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdatesViewModel
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsViewModel
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadPhase
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The Android half of the Level 1 journey gate (J1, AppJourneyGateTest in :quality): the desktop journey graph binds
 * the engines itself, so this proves the phone graph's own bindings (PhoneDownloads, PhoneUpdateChoices,
 * PhoneAgentAutoUpdate, PhoneOpenCodeAutoUpdate) are one batch path: one choice engine, one downloads line, one yes.
 * Only the phone's Linux (the disk read of versions and the installer slot) and the prefs file are stood in for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AndroidUpdateWiringJourneyTest {
    @Test
    fun `B-JRN-010 the phone graph wires downloads, choices and both auto updaters to one batch`() {
        val graph = phoneGraph(RuntimeEnvironment.getApplication())
        val agents = (graph as PhoneAgentAutoUpdateAccessors).phoneAgentAutoUpdate
        val openCode = (graph as PhoneOpenCodeAutoUpdateAccessors).phoneOpenCodeAutoUpdate
        val downloads = agents.updateField<PhoneDownloads>("downloads")
        assertSame(downloads, openCode.updateField<PhoneDownloads>("downloads"))

        val choices = agents.updateField<PhoneAgentUpdateStatus>("status").choices
        assertSame(choices, downloads.updateField<PhoneAgentUpdateStatus>("agentStatus").choices)
        assertSame(choices, openCode.updateField<UpdaterGates>("gates").choices)
        val engine = choices.updateField<AgentUpdateChoiceEngine>("engine")
        assertSame(engine.offer, choices.offer)
        assertSame(engine.mobile, choices.mobile)
    }

    @Test
    fun `B-JRN-012 Home's line and the update sheet read the same bound downloads and choices`() {
        val graph = phoneGraph(RuntimeEnvironment.getApplication())
        val agents = (graph as PhoneAgentAutoUpdateAccessors).phoneAgentAutoUpdate
        val downloads = agents.updateField<PhoneDownloads>("downloads")
        val choices = agents.updateField<PhoneAgentUpdateStatus>("status").choices

        val sheet = graph.metroViewModelFactory.create(AgentUpdatesViewModel::class, CreationExtras.Empty)
        val model = sheet.updateField<AgentUpdateSheetModel>("model")
        assertSame<AgentUpdateChoices?>(choices, model.updateField<AgentUpdateChoices?>("choices"))
        val home = graph.metroViewModelFactory.create(ChatsViewModel::class, CreationExtras.Empty)
        assertSame<HomeDownloads>(downloads, home.updateField<HomeDownloads>("downloads"))
    }

    @Test
    fun `B-JRN-011 one Update all on mobile data drains OpenCode, the helper and two agents with no second ask`() =
        runTest {
            val app = RuntimeEnvironment.getApplication()
            val agents = (phoneGraph(app) as PhoneAgentAutoUpdateAccessors).phoneAgentAutoUpdate
            val status = agents.updateField<PhoneAgentUpdateStatus>("status")
            val choices = status.choices
            val engine = choices.updateField<AgentUpdateChoiceEngine>("engine")
            val disk = BatchDisk(listOf(HELPER, OPEN_CODE, CLAUDE, CODEX))
            engine.standIn(disk)
            val downloads = PhoneDownloads(
                app, agents.updateField("setup"), agents.updateField("phones"), status,
                TestDispatchers(StandardTestDispatcher(testScheduler)),
                AppCoroutineScope(backgroundScope.coroutineContext),
            )
            downloads.liveNetwork.value = SetupNetwork.Metered
            engine.refresh()
            assertTrue(choices.offer.value?.sheetDue == true, "the sheet asks once, on mobile data")

            // The one yes: Update all with Wi-Fi only turned off, through the bound AgentUpdateChoices.
            val all = OPTIONAL.associate { it.id to AgentUpdateChoice.Update }
            assertIs<Outcome.Ok<*>>(choices.decide(all, waitForWifi = false))
            runCurrent()
            assertTrue(OPTIONAL.all { choices.mobile.covers(it.id) }, "the yes covers OpenCode and both agents")
            assertNoSecondAsk(downloads)

            drain(engine, choices, disk, downloads)
            assertTrue(choices.offer.value?.items.orEmpty().isEmpty(), "nothing is left behind for a second wave")
        }

    /** The helper first (once), then OpenCode and each agent from that one yes; Home never asks again. */
    private suspend fun TestScope.drain(
        engine: AgentUpdateChoiceEngine,
        choices: PhoneUpdateChoices,
        disk: BatchDisk,
        downloads: PhoneDownloads,
    ) {
        assertFalse(choices.startIfChosen(AgentId.OPENCODE) { true }, "OpenCode waits for the shared parts")
        var sharedJobs = 0
        assertTrue(engine.startShared(meteredAllowed = false) { sharedJobs++ == 0 })
        assertFalse(engine.startShared(meteredAllowed = false) { true }, "the shared job starts once")
        assertEquals(1, sharedJobs)
        disk.finish(HELPER.id)
        engine.refresh()
        runCurrent()
        assertNoSecondAsk(downloads)

        val started = mutableListOf<AgentId>()
        for (row in OPTIONAL) {
            assertTrue(choices.startIfChosen(row.id) { started.add(row.id) }, "${row.id.raw} starts from the one yes")
            choices.mobile.spend(row.id)
            runCurrent()
            assertNoSecondAsk(downloads)
            disk.finish(row.id)
            engine.refresh()
            runCurrent()
            assertNoSecondAsk(downloads)
        }
        assertEquals(OPTIONAL.map { it.id }, started)
    }

    private fun assertNoSecondAsk(downloads: PhoneDownloads) {
        val asks = downloads.facts.value.filter {
            it.phase == HomeDownloadPhase.Waiting || it.phase is HomeDownloadPhase.AgentsWaiting
        }
        assertTrue(asks.isEmpty(), "Home asks again: $asks")
    }

    private companion object {
        val HELPER = row(AgentId("agent-paseo"), 330).copy(
            group = AgentUpdateGroup.Needed, neededWhen = AgentNeedRule.WithAnyUpdate,
        )
        val OPEN_CODE = row(AgentId.OPENCODE, 130)
        val CLAUDE = row(AgentId.CLAUDE, 360)
        val CODEX = row(AgentId("codex"), 180)
        val OPTIONAL = listOf(OPEN_CODE, CLAUDE, CODEX)

        fun row(id: AgentId, megabytes: Long) = AgentUpdateItem(
            id = id, name = id.raw, fromVersion = "1.0.0", toVersion = "2.0.0",
            downloadBytes = megabytes * 1_000_000, installedBytes = null, group = AgentUpdateGroup.Optional,
            keepAllowed = true, removeAllowed = false, notKeptReason = null, choice = null, neededWhen = null,
        )
    }
}

private fun phoneGraph(app: Application): AndroidAppGraph =
    createGraphFactory<AndroidAppGraph.Factory>().create(
        app, AppBuildInfo("3.0.5", 10180, Channel.Preview, debuggable = true), Redactor(), LaunchMode.Normal,
        NoReporting,
    )

/**
 * Stands in for the phone's Linux under the bound engine: the version read (what is still behind, on mobile data)
 * and a free installer slot. The prefs file waits for the day-1 migration gate in a fresh graph, so the engine's
 * answers are kept in memory instead; every rule that reads them is the engine's own.
 */
private fun AgentUpdateChoiceEngine.standIn(disk: AgentChoiceHost) {
    setField("host", disk)
    val appKey = updateField<String>("appKey")
    val decisions = Class.forName("io.github.eslamasabry.oc.engine.agents.install.ChoiceDecisions")
        .getDeclaredConstructor(String::class.java, AgentPrefs::class.java)
        .apply { isAccessible = true }
        .newInstance(appKey, MemoryAgentPrefs())
    setField("decisions", decisions)
}

private fun Any.setField(name: String, value: Any) {
    javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
}

private class BatchDisk(rows: List<AgentUpdateItem>) : AgentChoiceHost {
    @Volatile private var behind = rows

    fun finish(id: AgentId) {
        behind = behind.filterNot { it.id == id }
    }

    override suspend fun inventory() = AgentUpdateInventory(behind, AgentUpdateNetwork.Metered, null)

    override suspend fun hasRoom(id: AgentId) = true

    override suspend fun busy() = false

    override suspend fun remove(id: AgentId): Outcome<RemovalResult> = Outcome.Failed(Failure.Unexpected())
}

private class MemoryAgentPrefs : AgentPrefs {
    private val values = mutableMapOf<String, Any>()
    private val changed = MutableSharedFlow<Set<String>>(extraBufferCapacity = 64)

    override fun string(key: String): String? = synchronized(values) { values[key] as? String }

    override fun bool(key: String): Boolean? = synchronized(values) { values[key] as? Boolean }

    override fun stringList(key: String): List<String>? =
        synchronized(values) { (values[key] as? List<*>)?.filterIsInstance<String>() }

    override fun keys(prefix: String): Set<String> =
        synchronized(values) { values.keys.filter { it.startsWith(prefix) }.toSet() }

    override val changes: Flow<Set<String>> get() = changed

    override suspend fun commit(edit: AgentPrefsEdit.() -> Unit): Outcome<Unit> {
        val pending = mutableMapOf<String, Any?>()
        MemoryEdit(pending).edit()
        synchronized(values) {
            pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
        changed.tryEmit(pending.keys.toSet())
        return Outcome.Ok(Unit)
    }
}

private class MemoryEdit(private val pending: MutableMap<String, Any?>) : AgentPrefsEdit {
    override fun putString(key: String, value: String) = pending.set(key, value)

    override fun putBool(key: String, value: Boolean) = pending.set(key, value)

    override fun putStringList(key: String, value: List<String>) = pending.set(key, value.toList())

    override fun remove(key: String) = pending.set(key, null)
}
