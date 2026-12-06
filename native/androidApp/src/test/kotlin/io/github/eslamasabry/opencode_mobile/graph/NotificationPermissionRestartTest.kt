package io.github.eslamasabry.opencode_mobile.graph

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.os.Looper
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.android.notifications.AlertKeys
import io.github.eslamasabry.oc.android.notifications.AlertKind
import io.github.eslamasabry.oc.android.notifications.ChannelRegistry
import io.github.eslamasabry.oc.android.notifications.FrozenExtras
import io.github.eslamasabry.oc.android.notifications.NotificationIds
import io.github.eslamasabry.oc.android.notifications.NotifyWords
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.data.kv.string
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.GatewayPair
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.model.ServerLocation
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.FakeGatewayFactory
import io.github.eslamasabry.oc.core.testing.FakeOperationsGateway
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.ChatStatus
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import io.github.eslamasabry.oc.engine.profiles.ProfileDeletion
import io.github.eslamasabry.oc.engine.profiles.SecretEdit
import io.github.eslamasabry.oc.engine.profiles.StoredProfile
import io.github.eslamasabry.oc.feature.background.presentation.BackgroundLiveFacts
import io.github.eslamasabry.oc.feature.background.presentation.PauseFacts
import io.github.eslamasabry.oc.feature.background.presentation.PauseReason
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.opencode_mobile.BackgroundConnectionService
import io.github.eslamasabry.opencode_mobile.CodingActionReceiver
import io.github.eslamasabry.opencode_mobile.release.RepoFiles
import java.util.concurrent.CopyOnWriteArrayList
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowResources
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector
import org.w3c.dom.Element

/**
 * The app's unit tests run without Android resources, so this class reads the shade's English copy from the
 * checked-in values XML (notifications, widgets, background). Every Resources instance gets it, the configuration
 * contexts of NotifyWords and the service included; an id it does not hold goes to the real lookup and fails visibly.
 */
@Implements(Resources::class)
open class EnglishCopyResources : ShadowResources() {
    @RealObject private lateinit var real: Resources

    @Implementation
    protected fun getText(id: Int): CharSequence =
        EnglishCopy.strings[id] ?: reflector(DirectResources::class.java, real).getText(id)

    @Implementation
    protected fun getQuantityText(id: Int, quantity: Int): CharSequence =
        EnglishCopy.plurals[id]?.let { it[if (quantity == 1) "one" else "other"] ?: it["other"] }
            ?: reflector(DirectResources::class.java, real).getQuantityText(id, quantity)
}

@ForType(Resources::class)
interface DirectResources {
    @Direct
    fun getText(id: Int): CharSequence

    @Direct
    fun getQuantityText(id: Int, quantity: Int): CharSequence
}

private object EnglishCopy {
    private val modules =
        listOf(
            "android/notifications" to "io.github.eslamasabry.oc.android.notifications.R",
            "android/widgets" to "io.github.eslamasabry.oc.android.widgets.R",
            "android/background" to "io.github.eslamasabry.oc.android.background.R",
        )
    val strings = mutableMapOf<Int, String>()
    val plurals = mutableMapOf<Int, Map<String, String>>()

    init {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for ((folder, rClass) in modules) {
            val texts = mutableMapOf<String, String>()
            val quantities = mutableMapOf<String, Map<String, String>>()
            val files = RepoFiles.native("$folder/src/main/res/values").listFiles().orEmpty()
            for (file in files.filter { it.name.endsWith(".xml") }) {
                val nodes = parser.parse(file).documentElement.childNodes
                for (index in 0 until nodes.length) {
                    val node = nodes.item(index) as? Element ?: continue
                    val name = node.getAttribute("name")
                    when (node.tagName) {
                        "string" -> texts[name] = unescape(node.textContent)
                        "plurals" -> quantities[name] = items(node)
                    }
                }
            }
            ids(rClass, "string").forEach { (name, id) -> texts[name]?.let { strings[id] = it } }
            ids(rClass, "plurals").forEach { (name, id) -> quantities[name]?.let { plurals[id] = it } }
        }
    }

    private fun items(node: Element): Map<String, String> {
        val items = node.getElementsByTagName("item")
        return (0 until items.length).associate {
            val item = items.item(it) as Element
            item.getAttribute("quantity") to unescape(item.textContent)
        }
    }

    private fun ids(rClass: String, type: String): List<Pair<String, Int>> =
        try {
            Class.forName("$rClass\$$type").fields.map { it.name to it.getInt(null) }
        } catch (_: ClassNotFoundException) {
            emptyList()
        }

    /** Android's own reading of a values string: outer quotes keep spaces, a backslash escapes one character. */
    private fun unescape(raw: String): String {
        val trimmed = raw.trim()
        val text =
            if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed.replace(Regex("\\s+"), " ")
            }
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char == '\\' && index + 1 < text.length) {
                out.append(
                    when (val next = text[index + 1]) {
                        'n' -> '\n'
                        't' -> '\t'
                        else -> next
                    }
                )
                index += 2
            } else {
                out.append(char)
                index++
            }
        }
        return out.toString()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [30],
    application = NotificationPermissionRestartTest.TestApplication::class,
    shadows = [EnglishCopyResources::class],
)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NotificationPermissionRestartTest {
    class TestApplication : Application(), GraphOwner {
        override lateinit var appGraph: AndroidAppGraph
    }

    @Test
    fun `B-AGENT-031 Allow once after process death answers the exact posted permission`() =
        restartAnswer("Allow once", PermissionReply.Once)

    @Test
    fun `B-AGENT-031 Deny after process death answers the exact posted permission`() =
        restartAnswer("Deny", PermissionReply.Reject)

    private fun restartAnswer(label: String, reply: PermissionReply) = phone {
        val original = post().button(label)
        restart()
        tap(original)

        assertEquals(listOf(Read(PROFILE, LOCATION, SESSION), originalReply(reply)), trace)
        assertNull(notification())
    }

    @Test
    fun `B-CHAT-076 a complete read without the original request dismisses it despite another pending request`() =
        phone {
            val original = post().button("Deny")
            restart()
            lookup = { Outcome.Ok(persistentListOf(OTHER)) }
            tap(original)

            assertEquals(listOf<Call>(Read(PROFILE, LOCATION, SESSION)), trace)
            assertNull(notification())
        }

    @Test
    fun `B-CHAT-074 replacing the notification during lookup protects the new post`() = phone {
        val original = post().button("Deny")
        restart()
        lookup = {
            post(OTHER)
            Outcome.Ok(persistentListOf(ORIGINAL))
        }
        tap(original)

        assertEquals(listOf<Call>(Read(PROFILE, LOCATION, SESSION)), trace)
        val current = assertNotNull(notification())
        assertEquals(OTHER.id.raw, current.extras.getString(FrozenExtras.EXTRA_CODING_ALERT_REQUEST_ID))
        assertEquals(listOf("Allow once", "Deny"), current.actions.map { it.title.toString() })
    }

    @Test
    fun `B-CHAT-076 an explicitly settled answer dismisses the matching alert`() = phone {
        val original = post().button("Deny")
        restart()
        replyResult = Outcome.Failed(Failure.Refused(RefusalReason.AlreadyAnswered))
        tap(original)

        assertEquals(listOf(originalReply(PermissionReply.Reject)), trace.filterIsInstance<Write>())
        assertNull(notification())
    }

    @Test
    fun `B-CHAT-076 a failed lookup leaves Open and a second tap sends no answer`() = phone {
        val denied = post().button("Deny")
        restart()
        lookup = { Outcome.Failed(Failure.Network()) }
        tap(denied)
        assertOpenOnly()
        tap(denied)

        assertEquals(listOf<Call>(Read(PROFILE, LOCATION, SESSION)), trace)
    }

    @Test
    fun `B-CHAT-074 uncertain delivery leaves Open and never sends a second answer`() = phone {
        val original = post()
        restart()
        replyResult = Outcome.Failed(Failure.Network())
        tap(original.button("Deny"))
        assertOpenOnly()
        restart()
        tap(original.button("Allow once"))

        assertEquals(listOf(Read(PROFILE, LOCATION, SESSION), originalReply(PermissionReply.Reject)), trace)
    }

    @Test
    fun `B-CHAT-074 opposite taps racing against a cold lookup send at most the first decision`() = phone {
        val original = post()
        restart()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        lookup = {
            entered.complete(Unit)
            release.await()
            Outcome.Ok(persistentListOf(ORIGINAL))
        }
        try {
            assertTrue(tap(original.button("Deny"), join = false), "the first tap must start the foreground attempt")
            entered.await()
            tap(original.button("Allow once"), join = false)
        } finally {
            release.complete(Unit)
        }
        joinAttempts()

        assertEquals(listOf(Read(PROFILE, LOCATION, SESSION), originalReply(PermissionReply.Reject)), trace)
        assertNull(notification())
    }

    @Test
    fun `B-CHAT-074 blank tampered and legacy taps authorize no answer`() = phone {
        val original = post()
        restart()
        val saved = shadowOf(original.button("Allow once")).savedIntent
        broadcast(Intent(saved).putExtra(FrozenExtras.EXTRA_CODING_ALERT_REQUEST_ID, ""))
        broadcast(Intent(saved).putExtra(FrozenExtras.EXTRA_CODING_ALERT_PROFILE_ID, SECOND.raw))
        broadcast(Intent(saved).apply { removeExtra(FrozenExtras.EXTRA_CODING_ALERT_TOKEN) })

        assertTrue(trace.isEmpty())
    }

    @Test
    fun `B-CHAT-074 a new revision under the same request id needs a new tap`() = phone {
        val original = post().button("Allow once")
        restart()
        val changed = ORIGINAL.copy(metadata = JsonObject(mapOf("command" to JsonPrimitive("npm run check"))))
        lookup = { Outcome.Ok(persistentListOf(changed)) }
        tap(original)

        assertEquals(listOf<Call>(Read(PROFILE, LOCATION, SESSION)), trace)
        assertOpenOnly()
    }

    @Test
    fun `B-CHAT-074 a blank or corrupted stored tap record authorizes no answer`() = phone {
        val original = post().button("Deny")
        restart()
        for (unreadable in listOf("", "[{}]")) {
            assertIs<Outcome.Ok<Unit>>(stores.prefs.commit(stores.lanes.forProfile(PROFILE)) {
                putString(tapKey(PROFILE), unreadable)
            })
            tap(original)
        }

        assertTrue(trace.isEmpty())
    }

    @Test
    fun `B-AGENT-031 Allow once cannot answer while the phone is locked`() = phone {
        val original = post().button("Allow once")
        restart()
        lockPhone()
        tap(original)

        assertTrue(trace.isEmpty())
        assertOpenOnly()
    }

    @Test
    fun `B-AGENT-031 Deny still works while the phone is locked`() = phone {
        val original = post().button("Deny")
        restart()
        lockPhone()
        tap(original)

        assertEquals(listOf(Read(PROFILE, LOCATION, SESSION), originalReply(PermissionReply.Reject)), trace)
        assertNull(notification())
    }

    @Test
    fun `B-STATE-060 deleting one profile sweeps its tap records after restart and keeps the other profile`() =
        phone {
            val original = post().button("Deny")
            val other = post(profile = SECOND).button("Deny")
            restart()
            delete(PROFILE)
            restart()

            assertNull(stores.prefs.string(tapKey(PROFILE)))
            assertNotNull(stores.prefs.string(tapKey(SECOND)))
            tap(original)
            assertTrue(trace.isEmpty())
            tap(other)
            val reply = originalReply(PermissionReply.Reject, SECOND)
            assertEquals(listOf(reply), trace.filterIsInstance<Write>())
        }

    @Test
    fun `B-STATE-060 deleting the saved profile during lookup prevents the reply and cannot recreate its key`() =
        phone {
            val original = post().button("Deny")
            restart()
            lookup = {
                delete(PROFILE)
                Outcome.Ok(persistentListOf(ORIGINAL))
            }
            tap(original)
            restart()

            assertEquals(listOf<Call>(Read(PROFILE, LOCATION, SESSION)), trace)
            assertNull(stores.profiles.profile(PROFILE))
            assertNull(stores.prefs.string(tapKey(PROFILE)))
        }

    @Test
    fun `B-AGENT-064 a cold direct Codex tap sends no mutation on a different socket epoch`() = phone {
        val original = post(profile = CODEX).button("Deny")
        restart()
        tap(original)

        assertTrue(trace.filterIsInstance<Write>().isEmpty())
        assertOpenOnly(CODEX)
    }

    @Test
    fun `B-ANDR-048 a cold answer re-arms one watch and the hidden reply finishing posts its alert`() = phone {
        val decision = post().button("Deny")
        assertIs<Outcome.Ok<Unit>>(stores.profiles.setActive(SECOND))
        restart()
        tap(decision)

        assertEquals(listOf(originalReply(PermissionReply.Reject)), trace.filterIsInstance<Write>())
        assertEquals(SECOND, stores.profiles.activeId.value)
        startWatchFromHandoff()
        assertNull(nextWatchStart())
        finishReply()
        val finished = assertNotNull(awaitFinishedNotification())
        assertEquals(AlertKind.Complete.wire, finished.extras.getString(FrozenExtras.EXTRA_CODING_ALERT_KIND))
    }

    @Test
    fun `B-ANDR-040 a tap on a paused app settles the permission without starting a watch`() = phone {
        val decision = post().button("Deny")
        restart()
        val facts = BackgroundLiveFacts(pause = PauseFacts(PauseReason.UserStopped, "3:10 PM"))
        setBackgroundFacts(facts)
        tap(decision)

        assertEquals(listOf(originalReply(PermissionReply.Reject)), trace.filterIsInstance<Write>())
        assertNull(nextWatchStart())
    }

    @Test
    fun `B-ANDR-040 an answer preserves an existing foreground owner and does not restart an expired watch`() = phone {
        val decision = post().button("Deny")
        restart()
        startExistingWatch()
        tap(decision)

        assertEquals(listOf(originalReply(PermissionReply.Reject)), trace.filterIsInstance<Write>())
        assertTrue(watchHoldsService())
        assertNull(nextWatchStart())
        stopWatch()
        assertFalse(watchHoldsService())
        assertNull(nextWatchStart())
    }

    @Test
    fun `B-ANDR-048 a foreground return prevents a cold answer from starting a reply watch`() = phone {
        val decision = post().button("Deny")
        restart()
        returnToForeground()
        tap(decision)

        assertNull(nextWatchStart())
    }

    private fun phone(test: suspend Phone.() -> Unit) = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val phone = Phone()
        try {
            phone.restart()
            phone.save(PROFILE)
            phone.save(SECOND)
            phone.save(CODEX, BackendKind.Codex)
            phone.test()
        } finally {
            phone.close()
            Dispatchers.resetMain()
        }
    }

    private sealed interface Call

    private data class Read(val profile: ProfileId, val location: ServerLocation, val session: SessionId) : Call

    private data class Write(
        val profile: ProfileId,
        val session: SessionId,
        val request: RequestId,
        val decision: PermissionReply,
    ) : Call

    private class Phone {
        private val app = RuntimeEnvironment.getApplication() as TestApplication
        private val manager = app.getSystemService(NotificationManager::class.java)

        init {
            // App unit tests run without the merged manifest: the system's delivery of a decision button reaches the
            // real manifest receiver through the same action and `opencode:` data the manifest entry matches.
            val decisions =
                IntentFilter().apply {
                    for (decision in listOf("allow", "deny")) addAction("${FrozenExtras.ACTION_CODING_ALERT}.$decision")
                    addDataScheme("opencode")
                }
            app.registerReceiver(CodingActionReceiver(), decisions)
        }
        private var graph: AndroidAppGraph? = null
        private var serviceInstance: BackgroundConnectionService? = null
        private val service: BackgroundConnectionService
            get() = serviceInstance ?: Robolectric.buildService(BackgroundConnectionService::class.java)
                .create().get().also { serviceInstance = it }
        private var startId = 0
        private val hub get() = app.platformHub
        val stores get() = hub.field<PreviewStores>("stores")
        val trace = CopyOnWriteArrayList<Call>()
        private val postedRequests = java.util.concurrent.ConcurrentHashMap<ProfileId, PermissionRequest>()
        private val replyStatus = MutableStateFlow<SessionStatus>(SessionStatus.Busy)
        private val settled = java.util.concurrent.ConcurrentHashMap.newKeySet<ProfileId>()
        var lookup: suspend () -> Outcome<ImmutableList<PermissionRequest>> = {
            Outcome.Ok(persistentListOf(ORIGINAL, OTHER))
        }
        var replyResult: Outcome<Unit> = Outcome.Ok(Unit)

        suspend fun restart() {
            close()
            serviceInstance = null
            startId = 0
            val fresh = createGraphFactory<AndroidAppGraph.Factory>().create(
                app, AppBuildInfo("3.0.5", 10180, Channel.Preview, debuggable = true),
                Redactor(), LaunchMode.Normal, NoReporting,
            )
            app.appGraph = fresh
            graph = fresh
            assertTrue(fresh.connections.live.value.isEmpty())
            installTestTransports(fresh)
            assertIs<Outcome.Ok<Unit>>(stores.warm())
            val words = NotifyWords(app) { "en" }
            ChannelRegistry(manager, words).ensure()
        }

        private fun installTestTransports(fresh: AndroidAppGraph) {
            val factories = setOf(factory(BackendKind.OpenCode2), factory(BackendKind.Codex))
            fresh.connections.setField("factories", factories)
            (fresh as AgentWidgetAccessors).agentWidgets.setField("factories", factories)
        }

        private fun factory(kind: BackendKind): GatewayFactory = object : GatewayFactory by FakeGatewayFactory(kind) {
            override suspend fun connect(spec: GatewaySpec): Outcome<GatewayPair> {
                return Outcome.Ok(GatewayPair(gateway(spec), FakeOperationsGateway()))
            }
        }

        private fun gateway(spec: GatewaySpec): ServerGateway {
            val session = Session(SESSION, directory = LOCATION.directory)
            val base = FakeServerGateway(listOf(session)).apply {
                capabilities.value = capabilities.value.copy(permissionRequests = true)
                setLocation(spec.location)
                events.connect()
            }
            return object : ServerGateway by base {
                override suspend fun pendingPermissions(): Outcome<ImmutableList<PermissionRequest>> =
                    if (spec.profile.id in settled) Outcome.Ok(persistentListOf())
                    else Outcome.Ok(persistentListOf(postedRequests[spec.profile.id] ?: ORIGINAL))

                override suspend fun sessionStatuses() = Outcome.Ok(persistentMapOf(SESSION to replyStatus.value))

                override suspend fun sessionPermissions(session: SessionId): Outcome<ImmutableList<PermissionRequest>> {
                    trace += Read(spec.profile.id, location.value, session)
                    return lookup()
                }

                override suspend fun replyPermission(
                    session: SessionId,
                    request: RequestId,
                    reply: PermissionReply,
                    message: String?,
                ): Outcome<Unit> {
                    trace += Write(spec.profile.id, session, request, reply)
                    if (replyResult is Outcome.Ok) settled += spec.profile.id
                    return replyResult
                }
            }
        }

        suspend fun save(profile: ProfileId, kind: BackendKind = BackendKind.OpenCode2) {
            val origin = if (kind == BackendKind.Codex) "ws://127.0.0.1:4098" else "http://127.0.0.1:4096"
            assertIs<Outcome.Ok<*>>(
                stores.profiles.upsert(StoredProfile(profile, profile.raw, origin, kind), SecretEdit.Keep),
            )
        }

        suspend fun post(request: PermissionRequest = ORIGINAL, profile: ProfileId = PROFILE): Notification {
            postedRequests[profile] = request
            val server = assertNotNull(stores.profiles.profile(profile)?.toServerProfile())
            val live = assertIs<Outcome.Ok<*>>(app.appGraph.connections.open(server)).value as ChatGraphAccessors
            live.chatGateway.setLocation(LOCATION)
            val engine = live.chatRequests.engine
            assertIs<Outcome.Ok<Unit>>(engine.refresh())
            assertTrue(engine.pending.value.any { it.id == request.id })
            hub.field<ReplyWatchFlag>("replyWatch").set(true)
            val waiting = app.appGraph.connections.live.value.flatMap { (id, owner) ->
                (owner as ChatGraphAccessors).chatRequests.engine.pending.value.map { Waiting(id, it) }
            }
            hub.publishWaiting(waiting)
            return assertNotNull(notification(profile), "the platform must post a real notification")
        }

        suspend fun delete(profile: ProfileId) {
            val deletion = ProfileDeletion(stores.profiles, stateProfileScope(stores), stores.lanes)
            assertIs<Outcome.Ok<*>>(deletion.delete(profile))
        }

        fun lockPhone() {
            shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
        }

        suspend fun tap(action: PendingIntent, join: Boolean = true): Boolean {
            action.send()
            return deliver(join)
        }

        suspend fun broadcast(intent: Intent) {
            app.sendBroadcast(intent)
            deliver(join = true)
        }

        private suspend fun deliver(join: Boolean): Boolean {
            shadowOf(Looper.getMainLooper()).idle()
            val start = shadowOf(app).nextStartedService
            if (start != null) service.onStartCommand(start, 0, ++startId)
            if (join) joinAttempts()
            return start != null
        }

        suspend fun joinAttempts() {
            if (startId != 0) service.field<Set<Job>>("widgetJobs").toList().joinAll()
        }

        fun notification(profile: ProfileId = PROFILE): Notification? {
            val id = NotificationIds.alert(AlertKeys.input(profile.raw, SESSION.raw))
            return manager.activeNotifications.singleOrNull { it.id == id }?.notification
        }

        fun assertOpenOnly(profile: ProfileId = PROFILE) {
            val alert = assertNotNull(notification(profile))
            assertTrue(alert.actions.orEmpty().none { it.title.toString() in setOf("Allow once", "Deny") })
            assertNotNull(alert.contentIntent)
        }

        fun nextWatchStart(): Intent? = shadowOf(app).nextStartedService

        fun startWatchFromHandoff() {
            val start = assertNotNull(nextWatchStart(), "a watch start must be requested after the answer")
            assertEquals(ReplyWatchHub.ACTION_REPLY_WATCH, start.action)
            service.onStartCommand(start, 0, ++startId)
            assertTrue(watchHoldsService())
        }

        fun startExistingWatch() {
            service.onStartCommand(Intent(ReplyWatchHub.ACTION_REPLY_WATCH), 0, ++startId)
            assertTrue(watchHoldsService())
        }

        fun watchHoldsService() = app.replyWatch.holds(service)

        fun stopWatch() {
            app.replyWatch.body.onTimeout()
        }

        fun returnToForeground() {
            val activity = Robolectric.buildActivity(Activity::class.java).create().get()
            app.replyWatch.onActivityStarted(activity)
        }

        fun setBackgroundFacts(facts: BackgroundLiveFacts) {
            app.backgroundHub.field<MutableStateFlow<BackgroundLiveFacts>>("facts").value = facts
        }

        suspend fun finishReply() {
            val runtime = app.appGraph.previewRuntime
            withTimeout(3_000) { runtime.snapshot.first { it.items.any { row -> row.status == ChatStatus.Running } } }
            val gateway = assertNotNull(app.appGraph.connections.live.value[PROFILE]).session.server
            hub.scope.launch { hub.invokeSuspend("watchFeed") }
            val events = gateway.events as io.github.eslamasabry.oc.core.testing.FakeGatewayEvents
            replyStatus.value = SessionStatus.Idle
            events.emit(GatewayEvent.RunEnded(SESSION, RunOutcome.Succeeded), LOCATION.directory)
            withTimeout(3_000) { runtime.snapshot.first { it.items.any { row -> row.status != ChatStatus.Running } } }
        }

        fun finishedNotification(): Notification? {
            val id = NotificationIds.alert(AlertKeys.status(PROFILE.raw, SESSION.raw))
            return manager.activeNotifications.singleOrNull { it.id == id }?.notification
        }

        /**
         * The finished alert is posted after its bounded excerpt read (up to 5 s), so a slow machine sees it late:
         * it is awaited for a little longer than that bound instead of sampled once.
         */
        suspend fun awaitFinishedNotification(): Notification? =
            withTimeoutOrNull(FINISHED_WAIT_MS) {
                var posted = finishedNotification()
                while (posted == null) {
                    delay(POLL_MS)
                    shadowOf(Looper.getMainLooper()).idle()
                    posted = finishedNotification()
                }
                posted
            }

        suspend fun close() {
            graph?.appScope?.coroutineContext?.get(Job)?.cancelAndJoin()
        }
    }

    private companion object {
        const val FINISHED_WAIT_MS = 8_000L
        const val POLL_MS = 50L
        val PROFILE = ProfileId("reviewed-server")
        val SECOND = ProfileId("other-server")
        val CODEX = ProfileId("codex-server")
        val SESSION = SessionId("reviewed-session")
        val LOCATION = ServerLocation(directory = "/work/other-project")
        val ORIGINAL = PermissionRequest(
            RequestId("reviewed-request"), SESSION, "bash", persistentListOf("npm test"),
            JsonObject(mapOf("command" to JsonPrimitive("npm test"))), persistentListOf(), null, false, null,
        )
        val OTHER = ORIGINAL.copy(id = RequestId("replacement-request"))

        fun originalReply(reply: PermissionReply, profile: ProfileId = PROFILE) =
            Write(profile, SESSION, ORIGINAL.id, reply)

        fun tapKey(profile: ProfileId) = "oc.notificationPermissionTaps.${profile.raw}"

        fun Notification.button(label: String): PendingIntent =
            actions.orEmpty().single { it.title.toString() == label }.actionIntent

        suspend fun PlatformHub.publishWaiting(waiting: List<Waiting>) {
            invokeSuspend("postAlerts", ChatFeedSnapshot(), waiting, false)
        }

        suspend fun PlatformHub.invokeSuspend(name: String, vararg arguments: Any) {
            suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                val method = javaClass.declaredMethods.single { it.name == name }.apply { isAccessible = true }
                if (method.parameterTypes.last() == Continuation::class.java) {
                    method.invoke(this, *arguments, continuation)
                } else {
                    method.invoke(this, *arguments)
                }
            }
        }

        inline fun <reified T> Any.field(name: String): T =
            javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

        fun Any.setField(name: String, value: Any) {
            javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
        }
    }
}
