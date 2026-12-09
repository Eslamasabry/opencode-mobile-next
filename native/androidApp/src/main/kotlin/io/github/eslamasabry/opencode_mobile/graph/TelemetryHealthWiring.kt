package io.github.eslamasabry.opencode_mobile.graph

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentCallbacks2
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.ViewTreeObserver
import android.view.Window
import android.webkit.WebView
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.engine.analytics.health.AppJourneys
import io.github.eslamasabry.oc.engine.analytics.health.AppTelemetry
import io.github.eslamasabry.oc.engine.analytics.health.ApprovalMeter
import io.github.eslamasabry.oc.engine.analytics.health.ChatInteraction
import io.github.eslamasabry.oc.engine.analytics.health.ChatJourney
import io.github.eslamasabry.oc.engine.analytics.health.SetupJourney
import io.github.eslamasabry.oc.engine.analytics.health.FrameJudge
import io.github.eslamasabry.oc.engine.analytics.health.HealthDeviceContext
import io.github.eslamasabry.oc.engine.analytics.health.HealthFlow
import io.github.eslamasabry.oc.engine.analytics.health.HealthExit
import io.github.eslamasabry.oc.engine.analytics.health.HealthExitMarks
import io.github.eslamasabry.oc.engine.analytics.health.HealthPlatform
import io.github.eslamasabry.oc.engine.analytics.health.HealthTelemetry
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.engine.analytics.product.ProductEvent
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiFacts
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiField
import io.github.eslamasabry.oc.engine.analytics.product.ProductFeature
import io.github.eslamasabry.oc.engine.analytics.product.ProductLifecycle
import io.github.eslamasabry.oc.engine.analytics.product.ProductScreen
import io.github.eslamasabry.oc.engine.analytics.product.TelemetryAnswers
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.feature.chat.header.approval.AutoApprovalRecords
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.engine.connection.ServerConnections
import io.github.eslamasabry.oc.engine.diagnostics.exit.ExitHistory
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebug
import io.github.eslamasabry.oc.engine.updates.AppUpdates
import io.github.eslamasabry.oc.protocol.paseo.PaseoFailureKind
import io.github.eslamasabry.oc.protocol.paseo.gateway.PaseoGateway
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.RouteSaving
import io.github.eslamasabry.opencode_mobile.telemetry.Telemetry
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * B-190: the app-level half of the health telemetry (Flutter `TelemetryStartup`, `AnalyticsLifecycle`,
 * `AnalyticsNavigatorObserver`, `HealthChannel.kt`), started once the stored answers are adopted:
 * - `app_open` cold and warm, `session_length`, `update_installed`, `app.*` breadcrumbs;
 * - `screen_view` and `nav.open:<word>` for each page, named by kind only;
 * - `app_start` cold (process start to the first frame, plus the `app_cold_start` trace) and warm;
 * - `jank` from the window's frame metrics, measured only while `usage` is on;
 * - `memory_pressure`, the device context user properties, the custom keys and the last process end.
 * Everything goes through [Telemetry.service], which drops it unless its consent is on.
 */
@SingleIn(AppScope::class)
@Inject
class AppTelemetryHealth(
    private val application: Application,
    private val buildInfo: AppBuildInfo,
    private val exits: ExitHistory,
    private val stores: PreviewStores,
    private val clock: Clock,
    // Lazy: read only once the stored answers are adopted, so building this early changes no start-up order.
    private val connections: Lazy<ServerConnections>,
    private val registry: Lazy<ConnectionRegistry>,
    private val navigator: Lazy<AppNavigator>,
    private val updates: Lazy<AppUpdates>,
    appScope: AppCoroutineScope,
) {
    private val scope = CoroutineScope(appScope.coroutineContext)
    private val telemetry get() = Telemetry.service
    private val main = Handler(Looper.getMainLooper())
    private var started = false

    /** A reply finished arriving (set by the consent question, which waits for it). */
    @Volatile var onReplyFinished: (() -> Unit)? = null

    /** The server says nothing of this app is busy any more: the owed consent question may try again. */
    @Volatile var onQuiet: (() -> Unit)? = null
    private var health: HealthTelemetry? = null
    private val lifecycle by lazy { ProductLifecycle(telemetry, clock) }

    /** What the person is doing in the chat, for the `jank` event's `interaction` (words only, nothing kept). */
    private val chatInteraction =
        ChatInteraction(
            now = { SystemClock.elapsedRealtime() },
            streaming = { AppJourneys.chatOrNull?.anyBusy() == true },
            // A menu, sheet or dialog takes the window's focus; the keyboard does not.
            menuOpen = { resumed.value?.hasWindowFocus() == false },
            keyboardUp = { imeVisible(resumed.value) },
        )

    /** The interaction word the developer recorder stamps on its entries, built once (never per frame). */
    private val interactionWord: () -> String = { chatInteraction.word() }

    /** Device context and process ends, also read by the problem report the person asks for. */
    val platform: HealthPlatform = AndroidHealthPlatform(application, buildInfo, exits) { coldStartMs }

    /** Process start to the first frame, measured once whatever the switches say (two clock reads). */
    @Volatile private var coldStartMs: Long? = null
    private var resumedSince: Long? = null
    private var startedActivities = 0

    fun start(marks: HealthExitMarks) {
        if (started) return
        started = true
        val health =
            HealthTelemetry(
                telemetry = telemetry,
                platform = platform,
                marks = marks,
                scope = scope,
                clock = clock,
                refreshRate = ::refreshRate,
                interaction = chatInteraction::word,
            )
        this.health = health
        lifecycle.beginColdStart()
        // Seed the already-visible page before startup health/journey events, then follow actual route changes.
        followScreens(health)
        health.start()
        // The install-to-first-reply funnel watches the events below, so it is attached before any of them is sent.
        telemetry.attachJourney(PrefsJourneyMemory(TelemetryAnswers(stores.prefs, stores.lanes.app), scope))
        // app_open cold and update_installed (`oc.telemetry.lastVersion`, Flutter's key and value shape).
        scope.launch {
            val answers = TelemetryAnswers(stores.prefs, stores.lanes.app)
            val version = "${buildInfo.versionName}+${buildInfo.versionCode}"
            lifecycle.coldStart(version, answers.lastVersion())?.let { answers.setLastVersion(it) }
        }
        startJourneys()
        followUpdates()
        followConnections(health)
        // agent_start and its trace, from the agent host's create call (the protocol module knows no telemetry).
        PaseoGateway.agentStartObserver = { provider, failure, elapsedMs ->
            HealthFlow().agentStart(provider, ok = failure == null, failKind = agentFailKind(failure), elapsedMs = elapsedMs)
        }
        // The jank meter runs only while `usage` is on, the developer recorder only while `oc.dev.perfDebug` is. Frame
        // metrics are attached to the resumed window for everyone: the always-on `screen_smoothness` (owner
        // 2026-12-09) counts each screen visit's slow and frozen frames whatever the switches say.
        // The recorder reads the chat's interaction word whenever it keeps a frame, a hiccup or a burst.
        PerfDebug.recorder.interactionWord = interactionWord
        scope.launch {
            combine(telemetry.usage, PerfDebug.recorder.switch.state, resumed.asFlow()) { usage, perf, activity ->
                    FramesWanted(activity, usage, usage || perf)
                }
                .distinctUntilChanged()
                .collect { wanted ->
                    jankOn = wanted.jank
                    touchesWatched = wanted.touches
                    withContext(Dispatchers.Main) {
                        attachFrames(wanted.activity)
                        // Frames counted before `usage` went off belong to the meter's last session.
                        if (!wanted.jank) flushFrames.run()
                    }
                }
        }
    }

    private data class FramesWanted(val activity: Activity?, val jank: Boolean, val touches: Boolean)

    /** The jank meter counts frames (`usage` on); the frame listener may be attached for the recorder alone. */
    @Volatile private var jankOn = false

    /** The scroll watch looks at touches only while `usage` or the recorder is on (read on the main thread). */
    @Volatile private var touchesWatched = false

    // ---- journeys: setup funnel, chat journey, approvals ----

    private fun startJourneys() {
        val answers = TelemetryAnswers(stores.prefs, stores.lanes.app)
        val elapsed = { SystemClock.elapsedRealtime() }
        val wall = { clock.now().toEpochMilliseconds() }
        val chat =
            ChatJourney(
                elapsed,
                HealthFlow(),
                PrefsFirstReply(answers, scope),
                onReplyDone = { onReplyFinished?.invoke() },
                onQuiet = { onQuiet?.invoke() },
            )
        val approvals = ApprovalMeter(elapsed, HealthFlow()) { AppJourneys.chatOrNull }
        val setup =
            SetupJourney(
                now = wall,
                memory = PrefsSetupMemory(answers, scope),
                freeGigabytes = {
                    runCatching { StatFs(application.filesDir.path).availableBytes / 1_073_741_824.0 }.getOrNull()
                },
            )
        AppJourneys.install(chat, approvals, setup)
        setup.coldStart()
        // Quiet turns and dropped streams are noticed on a slow tick, not per event.
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(JOURNEY_TICK_MS)
                chat.checkStalls()
                // Always-on `work_stuck`: a setup step or a connection still unsettled at 2 and 5 minutes.
                AppJourneys.setupOrNull?.checkStuck()
                AppTelemetry.stuck.check()
            }
        }
        // Each live connection's pending approvals and questions.
        scope.launch {
            val watched = HashSet<String>()
            registry.value.live.collect { live ->
                for ((id, graph) in live) {
                    if (!watched.add(id.raw)) continue
                    val engine = (graph as? ChatGraphAccessors)?.chatRequests?.engine ?: continue
                    // A saved Auto or "Approve everything" answer is recorded per connection (ids in memory only).
                    val feed =
                        ApprovalFeed(approvals.asSink()) { fact ->
                            AutoApprovalRecords.recent(id, SessionId(fact.sessionId)).any { it.requestId.raw == fact.id }
                        }
                    scope.launch {
                        combine(engine.pending, AutoApprovalRecords.revision) { list, _ -> list }
                            .collect { feed.update(pendingFacts(it)) }
                    }
                }
                watched.retainAll(live.keys.map { it.raw }.toSet())
            }
        }
    }

    // ---- the app's own update: offered, failed, declined ----

    private fun followUpdates() {
        val meter = UpdateMeter()
        scope.launch { updates.value.state.collect { meter.observe(it) } }
    }

    // ---- pages ----

    private fun followScreens(health: HealthTelemetry) {
        fun visible(route: AppRoute) {
            val screen = screenOf(route)
            telemetry.track(ProductEvent.ScreenView, mapOf("screen" to screen))
            // The person chose to connect a computer: the new-server form opened (from any of its entries).
            if (choseToConnectComputer(route)) HealthFlow().connectComputerChosen()
            telemetry.breadcrumb("nav.open:${screen.wire}")
            health.jank.screen(screen)
            // The flush first: frames drawn before this page belong to the visit that ends here.
            flushFrames.run()
            AppTelemetry.visits.enter(screen)
            PerfDebug.recorder.tags.route = screen.wire
            // Opening the review page is the review_open feature (a page change, not a recomposition).
            ProductFeature.openedBy(screen)?.let(telemetry::feature)
        }
        val routes = navigator.value.top
        var previous = routes.value
        previous?.let(::visible)
        scope.launch {
            routes.filterNotNull().collect { route ->
                if (route != previous) {
                    previous = route
                    visible(route)
                }
            }
        }
    }

    // ---- connection facts: the custom keys and the server_kind user property ----

    private fun followConnections(health: HealthTelemetry) {
        scope.launch {
            combine(connections.value.servers, registry.value.live) { servers, live ->
                    val kinds = live.values.map { if (it.profile.managedOnPhone) "phone" else "computer" }.toSet()
                    // For our own server: fixed product names and kinds only, never an address, a name or an id.
                    val links = live.values.map { linkWord(it.profile) }.toSet()
                    val agents = live.values.map { agentWord(it.profile) }.toSet()
                    Seen(servers.size, kinds, live.isNotEmpty(), links, agents)
                }
                .distinctUntilChanged()
                .collect { seen ->
                    val (saved, kinds, anyLive) = seen
                    UmamiFacts.put(UmamiField.ConnectionKind, UmamiField.joined(seen.links))
                    UmamiFacts.put(UmamiField.Agents, UmamiField.joined(seen.agents))
                    val phone = "phone" in kinds
                    health.updateConnection(
                        serverKind = if (phone) "phone" else if (anyLive) "computer" else "none",
                        // The phone's own server answers only while it is up; native reads no finer engine state.
                        engineState = if (phone) "ready" else "stopped",
                        connections = saved,
                        userServerKind =
                            when {
                                kinds.size > 1 -> "both"
                                phone -> "phone"
                                anyLive -> "computer"
                                else -> null
                            },
                    )
                }
        }
    }

    private data class Seen(
        val saved: Int,
        val kinds: Set<String>,
        val anyLive: Boolean,
        val links: Set<String>,
        val agents: Set<String>,
    )

    // ---- activities: first frame, warm start, background ----

    private val resumed = ResumedActivity()

    private val activities =
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                if (startedActivities == 1 && coldStartMs != null) {
                    // Back from the background: a warm start, measured to its first frame.
                    val since = SystemClock.uptimeMillis()
                    onNextFrame(activity) { health?.warmStart(SystemClock.uptimeMillis() - since) }
                    lifecycle.onForeground()
                    AppJourneys.setupOrNull?.onForeground()
                    AppTelemetry.visits.resume()
                }
            }

            override fun onActivityResumed(activity: Activity) {
                resumed.value = activity
                if (coldStartMs == null && resumedSince == null) {
                    resumedSince = SystemClock.uptimeMillis()
                    onNextFrame(activity) {
                        coldStartMs = (SystemClock.uptimeMillis() - Process.getStartUptimeMillis()).coerceAtLeast(0)
                        health?.firstFrame()
                    }
                }
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumed.value === activity) resumed.value = null
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) {
                    // The frames still waiting on the frame lane belong to the session that ends here.
                    flushFrames.run()
                    lifecycle.onBackground(health?.jank)
                    AppJourneys.setupOrNull?.onBackground()
                    AppTelemetry.visits.end()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                if (resumed.value === activity) resumed.value = null
            }
        }

    private fun onNextFrame(activity: Activity, action: () -> Unit) {
        val view = activity.window?.decorView ?: return
        val observer = view.viewTreeObserver
        observer.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnPreDrawListener(this)
                    main.post(action)
                    return true
                }
            }
        )
    }

    // ---- frames ----

    private var framesOn: Pair<Window, Window.OnFrameMetricsAvailableListener>? = null

    // Issue #175: frame metrics arrive on their own thread, not the main looper the frames are drawn on.
    private val frameLane =
        FrameLane(
            open = { HandlerThread("oc-frame-metrics", Process.THREAD_PRIORITY_BACKGROUND).apply { start() } },
            close = { it.quitSafely() },
        )

    /** Frames judged on [frameLane]; the main thread adds them to the meter a few at a time. */
    private val frameTally = FrameTally()

    /** The same frames for the always-on screen visit (counted whatever the switches say). */
    private val visitTally = FrameTally()

    private val flushFrames = Runnable {
        frameTally.drain()?.let { health?.jank?.onFrames(it.total, it.slow, it.frozen, it.judged, it.late, it.hz) }
        visitTally.drain()?.let { AppTelemetry.visits.frames(it.total, it.slow, it.frozen) }
    }

    private fun attachFrames(activity: Activity?) {
        framesOn?.let { (window, listener) -> runCatching { window.removeOnFrameMetricsAvailableListener(listener) } }
        framesOn = null
        val window = activity?.window
        if (window == null) {
            frameLane.release()
            flushFrames.run()
            return
        }
        // A finger scrolling the page (moved past the touch slop, and a moment after it lifts) is the chat's `scrolling`.
        // Once usage and the recorder are both off the watch stays on the window but no longer looks at touches.
        if (window.callback !is ScrollWatch) {
            val slop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
            val feed = ScrollFeed(slop, { touchesWatched }, SystemClock::uptimeMillis) { chatInteraction.scrolled() }
            window.callback = ScrollWatch(window.callback, feed)
        }
        // c2-performance (2026-11-15): the period is read per frame (a phone moves between 60, 90 and 120 Hz), each frame
        // is also judged against its own deadline on Android 12+ (FrameJudge), and a window's first frame is not judged.
        @Suppress("DEPRECATION")
        val display = runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display else activity.windowManager.defaultDisplay }.getOrNull()
        val listener =
            Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                val hz = display?.refreshRate?.toDouble()?.takeIf { it > 0 } ?: 60.0
                val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                val deadlineNs =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) metrics.getMetric(FrameMetrics.DEADLINE)
                    else null
                val periodNs = (NANOS_PER_SECOND / hz).toLong()
                val frame =
                    FrameJudge.of(
                        totalNs = totalNs,
                        deadlineNs = deadlineNs,
                        periodNs = periodNs,
                        firstDraw = metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L,
                    )
                val jankFull = jankOn && frameTally.add(frame)
                if (visitTally.add(frame) || jankFull) main.post(flushFrames)
                recordFrameStages(PerfDebug.recorder, metrics, totalNs, frameDeadlineNs(deadlineNs, periodNs))
            }
        runCatching { window.addOnFrameMetricsAvailableListener(listener, Handler(frameLane.take().looper)) }
            .onSuccess { framesOn = window to listener }
    }

    /** Whether the on-screen keyboard is up in [activity] (Android 11 and later; false before). */
    private fun imeVisible(activity: Activity?): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            activity?.window?.decorView?.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true

    @Suppress("DEPRECATION")
    private fun refreshRate(): Double =
        runCatching {
                val display =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) application.display
                    else (application.getSystemService(android.view.WindowManager::class.java)).defaultDisplay
                display?.refreshRate?.toDouble()
            }
            .getOrNull()
            ?.takeIf { it > 0 } ?: 60.0

    // ---- memory ----

    private val memory =
        object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                val word =
                    when (level) {
                        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> "moderate"
                        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> "low"
                        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "critical"
                        else -> return
                    }
                health?.memoryPressure(word)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        }

    // Declared last: it uses the callbacks above.
    init {
        // Built in Application.onCreate (startProduct), before any activity: the first resume and frame are seen even
        // though [start] waits for the stored answers. Everything sent before then is dropped by consent.
        application.registerActivityLifecycleCallbacks(activities)
        application.registerComponentCallbacks(memory)
    }

    /** The device context for a problem report the person asked for, and the process ends. */
    val healthTelemetry: HealthTelemetry?
        get() = health

    companion object {
        /** How often quiet turns and dropped streams are looked at. */
        private const val JOURNEY_TICK_MS = 30_000L

        /** A refresh rate's frame period comes from this many nanoseconds per second. */
        private const val NANOS_PER_SECOND = 1_000_000_000.0

        /** The contract's `agent_start.fail_kind` for an agent host failure. */
        fun agentFailKind(failure: PaseoFailureKind?): String =
            when (failure) {
                null -> "other"
                PaseoFailureKind.Authentication -> "needs_sign_in"
                PaseoFailureKind.Unavailable -> "not_installed"
                PaseoFailureKind.DeliveryUnknown -> "timeout"
                else -> "other"
            }

        /**
         * The page kind for a route, from its serial name (`io.github...ui.routes.ChatsRoute.Home` becomes
         * `ChatsRoute.Home`): stable under R8 and never an argument of the route.
         */
        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        fun screenOf(route: AppRoute): ProductScreen {
            val name =
                runCatching { RouteSaving.module.getPolymorphic(NavKey::class, route)?.descriptor?.serialName }
                    .getOrNull() ?: return ProductScreen.Other
            return ProductScreen.of(name.split('.').dropWhile { it.firstOrNull()?.isLowerCase() == true }.joinToString("."))
        }
    }
}

/**
 * Passes every touch on to the window's own callback, and feeds it to [feed] for the chat's `scrolling` mark. Once
 * installed it stays on the window; [feed] does nothing while neither the usage meter nor the recorder is on.
 */
internal class ScrollWatch(
    private val delegate: Window.Callback,
    private val feed: ScrollFeed,
    private val reader: TouchReader = TouchReader.Motion,
) : Window.Callback by delegate {
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        // Disabled (usage and the recorder both off): the touch goes on untouched, not even its action is read.
        if (feed.active) feed.touch(reader.action(event), reader.x(event), reader.y(event))
        return delegate.dispatchTouchEvent(event)
    }
}

/** How the scroll watch reads a touch: the action and the position, nothing else. */
internal interface TouchReader {
    fun action(event: android.view.MotionEvent): Int

    fun x(event: android.view.MotionEvent): Float

    fun y(event: android.view.MotionEvent): Float

    companion object {
        val Motion: TouchReader =
            object : TouchReader {
                override fun action(event: android.view.MotionEvent): Int = event.actionMasked

                override fun x(event: android.view.MotionEvent): Float = event.x

                override fun y(event: android.view.MotionEvent): Float = event.y
            }
    }
}

/**
 * Tells [onScroll] while a finger drags past the touch slop, and when it lifts off a drag, but only while [watching]
 * (the usage meter or the developer recorder is on); otherwise a touch is not even looked at. Only the movement is
 * read: no position, no target and nothing else about the touch is kept or sent.
 */
internal class ScrollFeed(
    slop: Int,
    private val watching: () -> Boolean,
    now: () -> Long,
    private val onScroll: () -> Unit,
) {
    private val tracker = ScrollTracker(slop, SCROLL_WRITE_GAP_MS, now)

    /** Touches are looked at (the usage meter or the developer recorder is on); read before any touch is read. */
    val active: Boolean
        get() = watching()

    fun touch(action: Int, x: Float, y: Float) {
        if (!watching()) return
        val mark =
            when (action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    tracker.down(x, y)
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> tracker.move(x, y)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> tracker.up()
                else -> false
            }
        if (mark) onScroll()
    }
}

/**
 * Issue #175: the longest a drag goes unmarked. A 120 Hz screen sends a move every 8 ms; the chat's `scrolling` lasts
 * [io.github.eslamasabry.oc.engine.analytics.health.ChatInteraction.SCROLL_TAIL_MS] after a mark, so this is plenty.
 */
internal const val SCROLL_WRITE_GAP_MS = 100L

/**
 * Whether a touch is a scroll worth marking: a move past [slop] starts a drag, a drag is marked at once and then at
 * most once per [gapMs] of [now], and the lift of a drag is always marked. Only distances are read.
 */
internal class ScrollTracker(private val slop: Int, private val gapMs: Long, private val now: () -> Long) {
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var markedAt: Long? = null

    fun down(x: Float, y: Float) {
        downX = x
        downY = y
        dragging = false
        markedAt = null
    }

    /** True when this move should be marked. */
    fun move(x: Float, y: Float): Boolean {
        if (!dragging) dragging = kotlin.math.abs(x - downX) > slop || kotlin.math.abs(y - downY) > slop
        val at = now()
        val due = dragging && markedAt.let { it == null || at - it >= gapMs }
        if (due) markedAt = at
        return due
    }

    /** True when the finger lifts off a drag. */
    fun up(): Boolean {
        val was = dragging
        dragging = false
        markedAt = null
        return was
    }
}

/**
 * One background thread kept while a window is watched: [take] opens it the first time and hands back the same one
 * after that; [release] closes it once, and the next [take] opens a new one.
 */
internal class FrameLane<T : Any>(private val open: () -> T, private val close: (T) -> Unit) {
    private var current: T? = null

    fun take(): T = current ?: open().also { current = it }

    fun release() {
        current?.let(close)
        current = null
    }
}

/** How many judged frames the frame thread collects before the main thread adds them to the meter. */
private const val FRAME_BATCH = 8

/** Frames counted on the frame thread and taken by the main thread, so the meter is only ever touched on main. */
internal class FrameTally(private val batch: Int = FRAME_BATCH) {
    data class Sum(val total: Int, val slow: Int, val frozen: Int, val judged: Int, val late: Int, val hz: Double)

    private var sum = Sum(0, 0, 0, 0, 0, 0.0)

    /** Adds one frame; true exactly when the batch fills, so one hand-over is asked for per batch. */
    @Synchronized
    fun add(frame: FrameJudge.Frame): Boolean {
        sum =
            Sum(
                total = sum.total + 1,
                slow = sum.slow + frame.slow,
                frozen = sum.frozen + frame.frozen,
                judged = sum.judged + frame.judged,
                late = sum.late + frame.late,
                hz = frame.hz,
            )
        return sum.total == batch
    }

    /** The frames counted since the last call, or null when there are none. */
    @Synchronized
    fun drain(): Sum? = sum.takeIf { it.total > 0 }?.also { sum = Sum(0, 0, 0, 0, 0, 0.0) }
}

/** The resumed activity, as a flow. */
private class ResumedActivity {
    private val state = kotlinx.coroutines.flow.MutableStateFlow<Activity?>(null)
    var value: Activity?
        get() = state.value
        set(v) {
            state.value = v
        }

    fun asFlow(): kotlinx.coroutines.flow.StateFlow<Activity?> = state
}

/** The Android half of [HealthPlatform] (Flutter `HealthChannel.kt`): numbers and fixed words only. */
internal class AndroidHealthPlatform(
    private val app: Application,
    private val buildInfo: AppBuildInfo,
    private val exitHistory: ExitHistory,
    private val coldStart: () -> Long?,
) : HealthPlatform {
    override val appVersion: String
        get() = buildInfo.versionName.substringBefore('-').substringBefore('+')

    override val declaredBuildKind: String? = null

    override val appBuild: String
        get() = buildInfo.versionCode.toString()

    override val osRelease: String
        get() = Build.VERSION.RELEASE.orEmpty()

    override fun coldStartMs(): Long? = coldStart()

    @Suppress("TooGenericExceptionCaught")
    override suspend fun deviceContext(): HealthDeviceContext? =
        withContext(Dispatchers.IO) {
            try {
                val memory = ActivityManager.MemoryInfo()
                app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
                HealthDeviceContext(
                    ramBytes = memory.totalMem,
                    freeBytes = runCatching { StatFs(app.filesDir.path).availableBytes }.getOrDefault(-1L),
                    abi = abiWord(Build.SUPPORTED_ABIS.firstOrNull()),
                    webviewMajor =
                        runCatching {
                                WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull()
                            }
                            .getOrNull(),
                    notificationsAllowed =
                        runCatching { app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() }
                            .getOrNull(),
                    fromStore = installer() in STORES,
                )
            } catch (_: Throwable) {
                null
            }
        }

    @Suppress("DEPRECATION")
    private fun installer(): String? =
        runCatching {
                val pm: PackageManager = app.packageManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pm.getInstallSourceInfo(app.packageName).installingPackageName
                } else {
                    pm.getInstallerPackageName(app.packageName)
                }
            }
            .getOrNull()

    override suspend fun exits(limit: Int): List<HealthExit> {
        val history = exitHistory.history(limit)
        if (!history.supported) return emptyList()
        return history.entries.map {
            HealthExit(it.reason, it.at.toEpochMilliseconds(),
                foreground = it.importance.takeIf { importance -> importance > 0 }?.let { importance ->
                    importance <= io.github.eslamasabry.oc.engine.diagnostics.exit.ExitReason.IMPORTANCE_FOREGROUND
                })
        }.sortedByDescending { it.atMs }
    }

    companion object {
        private val STORES = setOf("com.android.vending") // F: HealthChannel.kt installedFromStore

        fun abiWord(abi: String?): String? =
            when (abi) {
                "arm64-v8a" -> "arm64"
                "armeabi-v7a", "armeabi" -> "arm32"
                "x86_64" -> "x86_64"
                else -> null
            }
    }
}

/** For our own server: the kind of connection as one fixed word, never an address, a name or an id. */
private fun linkWord(profile: ServerProfile): String =
    when {
        profile.managedOnPhone -> "phone"
        profile.backend == BackendKind.Paseo -> "computer"
        else -> "remote"
    }

/** The agent server's product name as one fixed word. */
private fun agentWord(profile: ServerProfile): String =
    when (profile.backend) {
        BackendKind.OpenCode2 -> "opencode"
        BackendKind.Paseo -> "paseo"
        BackendKind.Codex -> "codex"
    }
