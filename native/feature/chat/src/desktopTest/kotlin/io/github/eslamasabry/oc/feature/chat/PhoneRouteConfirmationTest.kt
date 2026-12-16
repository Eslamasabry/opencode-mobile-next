package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRoute as PhoneRoute
import io.github.eslamasabry.oc.feature.chat.composer.LocalPhoneRouteRef
import io.github.eslamasabry.oc.feature.chat.composer.ModelSheet
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteConsent
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteProblem
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStage
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStatus
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred

/**
 * ROUTE-08: in "Choose a model" on this phone's own server, a missing Lowest price or Fastest route for the chosen
 * OpenRouter model may be added, only after the person's explicit "Add and restart". The screen sends one consent
 * bound to what the person saw and never writes settings, restarts or selects by itself: the fake actions record
 * what would be sent. Synthetic catalogs only, no network, no account, no settings, no restart and no device.
 */
@OptIn(ExperimentalTestApi::class)
class PhoneRouteConfirmationTest {
    private class Actions(
        private val answer: suspend (PhoneRouteConsent) -> PhoneRouteStatus = {
            PhoneRouteStatus.Failed(PhoneRouteProblem.Busy)
        }
    ) : BasicComposerActions {
        val selections = mutableListOf<Pair<ComposerModel?, String>>()
        val consents = mutableListOf<PhoneRouteConsent>()

        override fun draftChanged(text: String) = Unit

        override suspend fun send(text: String): Boolean = true

        override suspend fun selectModel(choice: ComposerModel?, variant: String): Boolean {
            selections += choice to variant
            return true
        }

        override suspend fun registerOpenRouterRoute(consent: PhoneRouteConsent): PhoneRouteStatus {
            consents += consent
            return answer(consent)
        }
    }

    private val levels = listOf("low", "high")

    private fun router(id: String, label: String) =
        ComposerModel(
            providerId = "openrouter",
            modelId = id,
            label = label,
            supportsAttachments = true,
            variants = levels,
            providerName = "OpenRouter",
            upstreamModelId = id,
        )

    private val base = router("anthropic/claude-sonnet-4.5", "Claude Sonnet 4.5")
    private val floor = router("anthropic/claude-sonnet-4.5:floor", "Claude Sonnet 4.5 (floor)")
    private val nitro = router("anthropic/claude-sonnet-4.5:nitro", "Claude Sonnet 4.5 (nitro)")
    private val direct =
        ComposerModel("anthropic", "claude-sonnet-4-5", "Claude Sonnet 4.5", true, levels, providerName = "Anthropic")
    private val fillers =
        (1..3).map {
            ComposerModel("anthropic", "claude-extra-$it", "Claude Extra $it", true, providerName = "Anthropic")
        }

    /** The phone's own server: OpenRouter beside Anthropic; Fastest is not listed yet. */
    private val catalog = listOf(base, floor, direct) + fillers

    private fun phone(status: PhoneRouteStatus = PhoneRouteStatus.Idle) =
        ComposerModels(
            catalog,
            selected = base,
            variant = "high",
            canRegisterOpenRouterRoute = true,
            selectionRevision = REVISION,
            routeStatus = status,
        )

    /** What the person agrees to when they add Fastest to [base] at High. */
    private val fastestConsent =
        PhoneRouteConsent(
            ref = REF,
            baseCatalogId = base.modelId,
            upstream = base.modelId,
            route = PhoneRoute.Nitro,
            variant = "high",
            selectionRevision = REVISION,
            confirmed = true,
        )

    private data class Look(
        val density: Float = 1f,
        val scale: Float = 1f,
        val mode: AppearanceMode = AppearanceMode.Dark,
        val localeTag: String = "en",
    )

    /** Where the sheet is mounted: the conversation it is for, open or closed, and its conversation key. */
    private data class Host(val ref: ConversationRef? = REF, val visible: Boolean = true, val key: String = "p/s")

    @Composable
    private fun Sheet(
        models: ComposerModels,
        actions: Actions,
        look: Look = Look(),
        host: Host = Host(),
        onDismiss: () -> Unit = {},
    ) {
        CompositionLocalProvider(LocalDensity provides Density(look.density, look.scale)) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(mode = look.mode, motion = MotionLevel.Off),
                stillFrame = true,
                localeTag = look.localeTag,
            ) {
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                    CompositionLocalProvider(LocalPhoneRouteRef provides host.ref) {
                        KitSheetHost { ModelSheet(host.visible, host.key, models, actions, onDismiss = onDismiss) }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.tap(route: String) {
        onNodeWithContentDescription("$ROUTING: $route").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.press(words: String) {
        onNodeWithText(words).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.shows(words: String) {
        onAllNodesWithText(words, useUnmergedTree = true).onFirst().assertIsDisplayed()
    }

    private fun ComposeUiTest.asks(expected: Boolean) {
        onAllNodesWithTag(CONFIRM_TITLE, useUnmergedTree = true).assertCountEquals(if (expected) 1 else 0)
    }

    private fun ComposeUiTest.keepsDefault() {
        onNodeWithContentDescription("$ROUTING: $DEFAULT").assertIsSelected()
        onNodeWithContentDescription("$ROUTING: $FASTEST").assertIsNotSelected()
    }

    @Test
    fun `B-ROUTE-08-02 listed routes and other servers keep their choices and send no registration`() {
        // A listed route on this phone is chosen as before: the listed model itself, no question.
        val listed = Actions()
        kitUiTest(360, 800) {
            setContent { Sheet(phone(), listed) }
            waitForIdle()
            tap(LOWEST)
            asks(false)
        }
        assertEquals(listOf<Pair<ComposerModel?, String>>(floor to "high"), listed.selections)
        // A remote server, or a conversation the screen cannot name, keeps ROUTE-01's refusal.
        val remote = phone().copy(canRegisterOpenRouterRoute = false)
        for ((models, ref) in listOf(remote to REF, phone() to null)) {
            val actions = Actions()
            kitUiTest(360, 800, allow = NOTICE_MOVES) {
                setContent { Sheet(models, actions, host = Host(ref = ref)) }
                waitForIdle()
                tap(FASTEST)
                asks(false)
                shows("This server doesn't offer $FASTEST for this model. $STAYS")
                keepsDefault()
            }
            assertEquals(emptyList(), actions.consents, "no registration from a refused route")
            assertEquals(emptyList(), actions.selections)
        }
    }

    @Test
    fun `B-ROUTE-08-03 a missing route on this phone asks first, naming model, route, settings entry and restart`() {
        val actions = Actions()
        kitUiTest(360, 800) {
            setContent { Sheet(phone(), actions) }
            waitForIdle()
            tap(FASTEST)
            asks(true)
            shows(TITLE)
            shows(BODY)
            onNodeWithText(ADD).assertIsDisplayed()
            onNodeWithText(CANCEL).assertIsDisplayed()
            assertEquals(emptyList(), actions.consents, "nothing is sent before the person answers")
            press(CANCEL)
            asks(false)
            keepsDefault()
        }
        assertEquals(emptyList(), actions.consents, "Cancel sends nothing")
        assertEquals(emptyList(), actions.selections, "Cancel changes nothing")
        // Right to left at 360 dp with large text: both answers stay whole; Cancel still sends nothing.
        val arabic = Actions()
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar"))
        try {
            kitUiTest(1080, 2400) {
                setContent { Sheet(phone(), arabic, Look(3f, 1.3f, localeTag = "ar")) }
                waitForIdle()
                onNodeWithContentDescription("$AR_ROUTING: $AR_FASTEST").performClick()
                waitForIdle()
                for (answer in listOf(AR_ADD, AR_CANCEL)) {
                    val b = onNodeWithText(answer).fetchSemanticsNode().boundsInRoot
                    assertTrue(b.left >= 0f && b.right <= 1080f, "'$answer' is whole inside 360 dp: $b")
                }
                press(AR_CANCEL)
                asks(false)
            }
        } finally {
            Locale.setDefault(before)
        }
        assertEquals(emptyList(), arabic.consents)
    }

    @Test
    fun `B-ROUTE-08-04 a changed conversation, a stale choice or a running registration sends nothing`() {
        // The selection changed while the question was open: the question goes, nothing is sent.
        val changed = Actions()
        kitUiTest(360, 800) {
            var models by mutableStateOf(phone())
            setContent { Sheet(models, changed) }
            waitForIdle()
            tap(FASTEST)
            asks(true)
            models = phone().copy(selectionRevision = REVISION + 1)
            waitForIdle()
            asks(false)
        }
        assertEquals(emptyList(), changed.consents, "a changed conversation sends nothing")
        // The chosen model left the list: its routes are not offered from a stale choice.
        val stale = Actions()
        kitUiTest(360, 800, allow = NOTICE_MOVES) {
            setContent { Sheet(phone().copy(choices = listOf(floor, direct) + fillers), stale) }
            waitForIdle()
            tap(FASTEST)
            asks(false)
            shows("Routing isn't available for this model right now. $STAYS")
        }
        assertEquals(emptyList(), stale.consents, "a stale choice sends nothing")
        // A registration already runs for this conversation: a tap asks nothing and sends nothing.
        val busy = Actions()
        kitUiTest(360, 800) {
            setContent { Sheet(phone(PhoneRouteStatus.Working(PhoneRouteStage.Restarting)), busy) }
            waitForIdle()
            shows(RESTARTING)
            tap(FASTEST)
            asks(false)
            keepsDefault()
        }
        assertEquals(emptyList(), busy.consents, "a running registration sends nothing more")
    }

    @Test
    fun `B-ROUTE-08-05 the affirmative tap sends the exact consent once`() {
        val gate = CompletableDeferred<PhoneRouteStatus>()
        val actions = Actions { gate.await() }
        kitUiTest(360, 800, allow = NOTICE_MOVES) {
            setContent { Sheet(phone(), actions) }
            waitForIdle()
            tap(FASTEST)
            press(ADD)
            asks(false)
            assertEquals(listOf(fastestConsent), actions.consents, "the exact intent the person saw, confirmed")
            shows(CHECKING)
            keepsDefault()
            // A second tap while it runs neither asks again nor sends again.
            tap(FASTEST)
            asks(false)
            gate.complete(PhoneRouteStatus.Failed(PhoneRouteProblem.Busy))
            waitForIdle()
            shows(BUSY)
        }
        assertEquals(1, actions.consents.size, "one consent, no retry: ${actions.consents}")
        assertEquals(emptyList(), actions.selections, "the screen never selects by itself")
    }

    @Test
    fun `B-ROUTE-08-06 pending and failure say where it stopped, keep the choice and never retry`() {
        val answers =
            listOf(
                PhoneRouteStatus.Pending(nitro.modelId, PhoneRouteProblem.RestartFailed) to PENDING,
                PhoneRouteStatus.Failed(PhoneRouteProblem.Busy) to BUSY,
                PhoneRouteStatus.Failed(PhoneRouteProblem.Stale) to CHANGED,
                PhoneRouteStatus.Failed(PhoneRouteProblem.CatalogCold) to NOT_READY,
                PhoneRouteStatus.Failed(PhoneRouteProblem.Refused) to FAILED,
            )
        for ((answer, words) in answers) {
            val actions = Actions { answer }
            var closed = 0
            kitUiTest(360, 800, allow = NOTICE_MOVES) {
                setContent { Sheet(phone(), actions, onDismiss = { closed++ }) }
                waitForIdle()
                tap(FASTEST)
                press(ADD)
                shows(words)
                keepsDefault()
            }
            assertEquals(0, closed, "the sheet stays open: $answer")
            assertEquals(1, actions.consents.size, "no automatic retry: $answer")
            assertEquals(emptyList(), actions.selections, "the previous choice stays: $answer")
        }
        // After a rotation the conversation's own status stands; nothing is sent again.
        val rotated = Actions()
        kitUiTest(360, 800) {
            val pending = PhoneRouteStatus.Pending(nitro.modelId, PhoneRouteProblem.NotListed)
            setContent { Sheet(phone(pending), rotated) }
            waitForIdle()
            shows(PENDING)
            asks(false)
            keepsDefault()
        }
        assertEquals(emptyList(), rotated.consents, "nothing is replayed")
    }

    @Test
    fun `B-ROUTE-08-07 only a verified selection closes the sheet and the screen never selects by itself`() {
        val selected = Actions { PhoneRouteStatus.Selected(nitro.modelId, "high") }
        var closed = 0
        kitUiTest(360, 800, allow = NOTICE_MOVES) {
            setContent { Sheet(phone(), selected, onDismiss = { closed++ }) }
            waitForIdle()
            tap(FASTEST)
            press(ADD)
        }
        assertEquals(1, closed, "a verified selection closes the sheet, as a chosen route does")
        assertEquals(listOf(fastestConsent), selected.consents)
        assertEquals(emptyList(), selected.selections, "the world selected it; the screen wrote nothing")
        // Every step says what it waits for and none of them reads as chosen. Each step is its own scene: a real
        // step lasts seconds (a restart, catalog reads), never the few frames a stepped test would give it.
        for ((stage, words) in STAGES) {
            val steps = Actions()
            var stepClosed = 0
            kitUiTest(360, 800) {
                setContent { Sheet(phone(PhoneRouteStatus.Working(stage)), steps, onDismiss = { stepClosed++ }) }
                waitForIdle()
                shows(words)
                keepsDefault()
            }
            assertEquals(0, stepClosed, "no step closes the sheet: $stage")
            assertEquals(emptyList(), steps.consents, "a step sends nothing: $stage")
        }
    }

    @Test
    fun `B-ROUTE-08-10 a failure the conversation published stands after a rotation and sends nothing`() {
        // A fresh sheet (as after a rotation) reads the conversation's own status: the failure is said again.
        val rotated = Actions()
        kitUiTest(360, 800) {
            setContent { Sheet(phone(PhoneRouteStatus.Failed(PhoneRouteProblem.Busy)), rotated) }
            waitForIdle()
            shows(BUSY)
            asks(false)
            keepsDefault()
        }
        assertEquals(emptyList(), rotated.consents, "nothing is replayed")
        assertEquals(emptyList(), rotated.selections)
    }

    @Test
    fun `B-ROUTE-08-11 a saved route's pending note goes once the list offers the route`() {
        val actions = Actions { PhoneRouteStatus.Pending(nitro.modelId, PhoneRouteProblem.RestartFailed) }
        kitUiTest(360, 800, allow = NOTICE_MOVES) {
            var models by mutableStateOf(phone())
            setContent { Sheet(models, actions) }
            waitForIdle()
            tap(FASTEST)
            press(ADD)
            shows(PENDING)
            // A note stands for as long as the person reads it before the list changes (not two frames).
            mainClock.advanceTimeBy(HOLD_MS)
            models = phone().copy(choices = catalog + nitro)
            waitForIdle()
            onAllNodesWithText(PENDING, useUnmergedTree = true).assertCountEquals(0)
        }
        assertEquals(1, actions.consents.size, "no retry: ${actions.consents}")
    }

    @Test
    fun `B-ROUTE-08-12 a failure goes when the thinking level or the selection changes`() {
        val changes =
            listOf(phone().copy(variant = "low"), phone().copy(selectionRevision = REVISION + 1))
        for (changed in changes) {
            val actions = Actions()
            kitUiTest(360, 800, allow = NOTICE_MOVES) {
                var models by mutableStateOf(phone())
                setContent { Sheet(models, actions) }
                waitForIdle()
                tap(FASTEST)
                press(ADD)
                shows(BUSY)
                mainClock.advanceTimeBy(HOLD_MS)
                models = changed
                waitForIdle()
                onAllNodesWithText(BUSY, useUnmergedTree = true).assertCountEquals(0)
            }
            assertEquals(1, actions.consents.size, "no retry after a change: ${actions.consents}")
        }
    }

    /**
     * The composer always starts with the sheet closed (after a recreation, on a return to the chat): a pending or
     * failed route the conversation published waits for the person to open the sheet. Only their own close puts it
     * away; another conversation never shows it; nothing is ever sent again.
     */
    @Test
    fun `B-ROUTE-08-13 a published pending or failure waits for the sheet to open after recreation or chat return`() {
        val statuses =
            listOf(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Busy) to BUSY,
                PhoneRouteStatus.Pending(nitro.modelId, PhoneRouteProblem.NotListed) to PENDING,
            )
        for ((status, words) in statuses) {
            val recreated = Actions()
            kitUiTest(360, 800) {
                var open by mutableStateOf(false)
                setContent { Sheet(phone(status), recreated, host = Host(visible = open)) }
                waitForIdle()
                open = true
                waitForIdle()
                shows(words)
                keepsDefault()
                // The person's own close puts it away; opening again does not bring it back.
                open = false
                waitForIdle()
                mainClock.advanceTimeBy(HOLD_MS)
                open = true
                waitForIdle()
                onAllNodesWithText(words, useUnmergedTree = true).assertCountEquals(0)
            }
            assertEquals(emptyList(), recreated.consents, "no write or restart again: $status")
            val returned = Actions()
            kitUiTest(360, 800) {
                var open by mutableStateOf(false)
                var key by mutableStateOf("p/other")
                var models by mutableStateOf(phone())
                setContent { Sheet(models, returned, host = Host(visible = open, key = key)) }
                waitForIdle()
                // Another conversation shows nothing of this one's route.
                open = true
                waitForIdle()
                onAllNodesWithText(words, useUnmergedTree = true).assertCountEquals(0)
                open = false
                waitForIdle()
                mainClock.advanceTimeBy(HOLD_MS)
                // Back in this conversation, the sheet closed; the person opens it.
                key = "p/s"
                models = phone(status)
                waitForIdle()
                open = true
                waitForIdle()
                shows(words)
                keepsDefault()
            }
            assertEquals(emptyList(), returned.consents, "no write or restart on a chat return: $status")
            assertEquals(emptyList(), returned.selections)
        }
    }

    /**
     * Matched phone and desktop pictures of the sheet opened after a recreation, with a published failure or pending
     * route. A picture is `before` when the opened sheet does not say it (the hidden mount put it away), else `after`.
     */
    @Test
    fun `B-ROUTE-08-14 render the sheet opened after a recreation for review`() {
        val scenes =
            listOf(
                Triple("failed", PhoneRouteStatus.Failed(PhoneRouteProblem.Busy), BUSY),
                Triple("pending", PhoneRouteStatus.Pending(nitro.modelId, PhoneRouteProblem.NotListed), PENDING),
            )
        for (shot in SHOTS.filter { it.locale == "en" }) {
            for ((scene, status, words) in scenes) renderReopened(shot, scene, phone(status), words)
        }
    }

    private fun renderReopened(shot: Shot, scene: String, models: ComposerModels, words: String) {
        val size = (shot.widthDp * shot.density).toInt() to (shot.heightDp * shot.density).toInt()
        kitUiTest(size.first, size.second) {
            var open by mutableStateOf(false)
            setContent { Sheet(models, Actions(), Look(shot.density, shot.scale, shot.mode), Host(visible = open)) }
            waitForIdle()
            open = true
            waitForIdle()
            val says = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
            val phase = if (says) "after" else "before"
            val file = File("build/renders/route-08-$phase-${shot.name}-reopened-$scene.png")
            file.parentFile.mkdirs()
            ImageIO.write(image, "png", file)
        }
    }

    /** The after pictures: the question, then Cancel; the same scene and catalog as the before pictures. */
    @Test
    fun `B-ROUTE-08-08 render the confirmation and cancel for review`() {
        for (shot in SHOTS) {
            render(shot, "tapfastest", phone()) { tapSpoken(it.fastest) }
            render(shot, "cancel", phone()) {
                tapSpoken(it.fastest)
                press(it.cancel)
            }
        }
    }

    private class Words(val fastest: String, val cancel: String)

    private fun render(shot: Shot, scene: String, models: ComposerModels, steps: ComposeUiTest.(Words) -> Unit) {
        val before = Locale.getDefault()
        val arabic = shot.locale == "ar"
        if (arabic) Locale.setDefault(Locale.forLanguageTag("ar"))
        val words =
            if (arabic) Words("$AR_ROUTING: $AR_FASTEST", AR_CANCEL) else Words("$ROUTING: $FASTEST", CANCEL)
        try {
            val size = (shot.widthDp * shot.density).toInt() to (shot.heightDp * shot.density).toInt()
            kitUiTest(size.first, size.second, allow = NOTICE_MOVES) {
                setContent { Sheet(models, Actions(), Look(shot.density, shot.scale, shot.mode, shot.locale)) }
                waitForIdle()
                steps(words)
                val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                val file = File("build/renders/route-08-after-${shot.name}-$scene.png")
                file.parentFile.mkdirs()
                ImageIO.write(image, "png", file)
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun ComposeUiTest.tapSpoken(spoken: String) {
        onNodeWithContentDescription(spoken).performClick()
        waitForIdle()
    }

    private data class Shot(
        val name: String,
        val widthDp: Int,
        val heightDp: Int,
        val density: Float,
        val scale: Float,
        val mode: AppearanceMode,
        val locale: String = "en",
    )

    private companion object {
        const val REVISION = 7L

        /** How long a status note stands before the test changes the list: past the gate's one-second return window. */
        const val HOLD_MS = 1_200L
        val REF = ConversationRef(ProfileId("p"), SessionId("s"))
        const val CONFIRM_TITLE = "kit-confirm-title"
        const val ROUTING = "Routing"
        const val DEFAULT = "Default"
        const val LOWEST = "Lowest price"
        const val FASTEST = "Fastest"
        const val STAYS = "Your model stays the same."
        const val TITLE = "Add Fastest for Claude Sonnet 4.5 on this phone?"
        const val BODY =
            "This adds one entry to this phone's OpenCode settings and restarts this phone's server. " +
                "Other conversations on this phone can be interrupted."
        const val ADD = "Add and restart"
        const val CANCEL = "Cancel"
        const val CHECKING = "Checking this phone's server…"
        const val ADDING = "Adding the route to this phone's settings…"
        const val RESTARTING = "Restarting this phone's server…"
        const val VERIFYING = "Waiting for this phone's server to list the route…"
        const val SELECTING = "Switching to the route…"
        const val PENDING =
            "The route is saved on this phone but isn't ready yet. Your model stays the same; " +
                "choose the route again later."
        const val BUSY =
            "Something is running on this phone's server, so nothing was changed. Try again when it's done."
        const val CHANGED = "The conversation changed before the route was added, so nothing was changed."
        const val NOT_READY = "This phone's server isn't ready, so nothing was changed. Try again in a moment."
        const val FAILED = "The route couldn't be added on this phone. Nothing was changed; your model stays the same."
        const val AR_ROUTING = "التوجيه"
        const val AR_FASTEST = "الأسرع"
        const val AR_ADD = "إضافة وإعادة التشغيل"
        const val AR_CANCEL = "إلغاء"
        const val NOTICE_WHY = "the refusal notice appears under Routing on the person's tap and moves the list down"

        val STAGES =
            listOf(
                PhoneRouteStage.Checking to CHECKING,
                PhoneRouteStage.Registering to ADDING,
                PhoneRouteStage.Restarting to RESTARTING,
                PhoneRouteStage.Verifying to VERIFYING,
                PhoneRouteStage.Selecting to SELECTING,
            )

        /** The one intended motion, as ROUTE-01 names it: a notice shown on the person's tap moves what is under it. */
        val NOTICE_MOVES =
            setOf(
                Allow.jump("#chat-model-tabs", NOTICE_WHY),
                Allow.jump("#chat-model-list", NOTICE_WHY),
                Allow.jump("#chat-model-search", NOTICE_WHY),
                Allow.jump("#chat-model-default", NOTICE_WHY),
            )

        val SHOTS =
            listOf(
                Shot("phone438-text085-light", 438, 900, 2.5f, 0.85f, AppearanceMode.Light),
                Shot("phone438-text085-dark", 438, 900, 2.5f, 0.85f, AppearanceMode.Dark),
                Shot("desktop1280-light", 1280, 800, 1f, 1f, AppearanceMode.Light),
                Shot("desktop1280-dark", 1280, 800, 1f, 1f, AppearanceMode.Dark),
                Shot("phone360-text13-light-ar", 360, 800, 3f, 1.3f, AppearanceMode.Light, "ar"),
                Shot("phone360-text13-dark-ar", 360, 800, 3f, 1.3f, AppearanceMode.Dark, "ar"),
            )
    }
}
