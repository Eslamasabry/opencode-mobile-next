@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.eslamasabry.oc.feature.phonesetup

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.engine.runtime.setup.SetupComponent
import io.github.eslamasabry.oc.engine.runtime.setup.SetupDeviceInfo
import io.github.eslamasabry.oc.engine.runtime.setup.SetupProgress
import io.github.eslamasabry.oc.engine.runtime.setup.SetupState
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SetupJourneySource
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SetupJourneyViewModel
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SetupOptions
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.PhoneSetupRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SetupJourneyStartGuardTest {
    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    private class RunningSource : SetupJourneySource {
        override val progress =
            MutableStateFlow(SetupProgress(SetupState.Running, emptyList(), 0.4, jobId = "setup-live"))
        override val toolsChanged = MutableStateFlow(0)
        override val selection = MutableStateFlow(setOf("python"))
        var runCalls = 0
        var resumeCalls = 0

        private val available =
            SetupOptions(
                components =
                    listOf(
                        SetupComponent("linux", "Linux", "Linux", "", "", required = true),
                        SetupComponent("python", "Python", "Python", "", "", required = false, defaultOn = true),
                    ),
                installed = emptySet(),
                device = SetupDeviceInfo(listOf("arm64-v8a"), 8_192, 4_000_000_000L),
            )

        override fun details(progress: SetupProgress): Redacted? = null

        override suspend fun restore(): Outcome<Unit> = Outcome.Ok(Unit)

        override suspend fun options(adding: Boolean): Outcome<SetupOptions> = Outcome.Ok(available)

        override suspend fun choose(ids: Set<String>): Outcome<Unit> = Outcome.Ok(Unit)

        override suspend fun run(ids: Set<String>, adding: Boolean): Outcome<Unit> {
            runCalls++
            return Outcome.Ok(Unit)
        }

        override suspend fun resume(): Outcome<Unit> {
            resumeCalls++
            return Outcome.Ok(Unit)
        }

        override suspend fun cancel(jobId: String): Outcome<Unit> = Outcome.Ok(Unit)

        override suspend fun removeVoice(): Outcome<Unit> = Outcome.Ok(Unit)

        override fun openStorage(): Boolean = true
    }

    private class Nav : AppNavigator {
        override val top: StateFlow<AppRoute?> = MutableStateFlow(null)

        override fun open(route: AppRoute) {
            error("unexpected open($route)")
        }

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) {
            error("unexpected openChat($ref)")
        }

        override fun land() {
            error("unexpected land()")
        }

        override fun replaceRoot(root: AppRoute) {
            error("unexpected replaceRoot($root)")
        }

        override fun back() {
            error("unexpected back()")
        }
    }

    @Test
    fun `B-SETUP-JOIN-007 SetupJourneyViewModel start, accept and continueSetup do nothing while a job runs`() {
        val source = RunningSource()
        val setupVm = SetupJourneyViewModel(PhoneSetupRoute.Setup, source, Nav())
        assertFalse(setupVm.state.value.canConfirm, "canConfirm must be false while a setup job runs")
        setupVm.start()
        setupVm.continueSetup()
        assertEquals(0, source.runCalls, "start() must not run a second setup while running")
        assertEquals(0, source.resumeCalls, "continueSetup() must not resume while running")
        assertNull(setupVm.state.value.failure)

        val addVm = SetupJourneyViewModel(PhoneSetupRoute.Customize(adding = true), source, Nav())
        addVm.toggle("python", true)
        assertFalse(addVm.state.value.canConfirm, "add-tools canConfirm must be false while a setup job runs")
        addVm.accept()
        assertEquals(0, source.runCalls, "accept() for adding tools must not run while a setup job runs")
    }
}
