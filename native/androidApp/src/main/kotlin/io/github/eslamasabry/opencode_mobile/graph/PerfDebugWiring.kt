package io.github.eslamasabry.opencode_mobile.graph

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.android.platform.HiccupSink
import io.github.eslamasabry.oc.android.platform.MainThreadHiccupSampler
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.data.kv.GateNotOpen
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameStages
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameTagSnapshot
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebug
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebugRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@ContributesTo(AppScope::class)
interface PerfDebugAccessors {
    val perfDebug: PerfDebugWiring
}

/**
 * The developer performance recorder's Android half, started once from OcApplication. The persisted switch
 * `oc.dev.perfDebug` (app-wide, default off) is read once the preference file is warm and followed through the
 * preferences' changes; it sets [PerfDebug.recorder]'s switch (the frame listener follows it, AppTelemetryHealth) and
 * starts or stops the main-thread hiccup sampler. The surface style tag and the app's redactor are handed to the
 * recorder here too. What off costs: the recorder object (empty rings, a StateFlow, a clock mark) is built at start,
 * and two coroutines follow the switch and the style for the app's life; no thread is started, nothing is sampled,
 * and the frame listener is attached only for the usage meter, as before.
 */
@SingleIn(AppScope::class)
@Inject
class PerfDebugWiring(
    private val stores: PreviewStores,
    private val preferences: AppPreferences,
    private val redactor: Redactor,
    appScope: AppCoroutineScope,
) {
    private val scope = CoroutineScope(appScope.coroutineContext)
    private val recorder = PerfDebug.recorder
    private var started = false
    private var samplerBuilt = false

    private val sampler by lazy {
        samplerBuilt = true
        val main = Handler(Looper.getMainLooper())
        MainThreadHiccupSampler(
            isOn = { recorder.switch.on },
            onHiccup =
                object : HiccupSink {
                    override fun hiccup(stallMs: Long, frames: List<String>, tag: FrameTagSnapshot) =
                        recorder.hiccup(stallMs, frames, tag)

                    override fun tagNow(): FrameTagSnapshot = recorder.tagNow()
                },
            postToMain = { main.post(it) },
            mainStack = { Looper.getMainLooper().thread.stackTrace },
            nowMs = SystemClock::uptimeMillis,
        )
    }

    fun start() {
        if (started) return
        started = true
        PerfDebug.redactor = redactor
        scope.launch {
            if (stores.warm() is Outcome.Failed) return@launch
            followPerfSwitch(stores.prefs.changes, ::read, ::follow)
        }
        // The surface style stamped on entries: a fixed word, a field write, nothing allocated.
        scope.launch { preferences.value.collect { recorder.tags.surfaceStyle = it.effects.surfaceStyle.wire } }
    }

    private fun read(): Boolean =
        try {
            (stores.prefs.get(PerfDebug.PREF_KEY) as? PrefValue.Bool)?.value == true
        } catch (_: GateNotOpen) {
            false
        }

    private fun follow(on: Boolean) {
        recorder.switch.set(on)
        // The sampler is never built while the switch has stayed off.
        if (on || samplerBuilt) sampler.sync()
    }
}

/**
 * Follows the switch from its first read on: the preference changes are subscribed to before the stored value is
 * read, so a write landing between the two (an OFF during startup) is still seen. Never returns.
 */
internal suspend fun followPerfSwitch(
    changes: SharedFlow<Set<String>>,
    read: () -> Boolean,
    follow: (Boolean) -> Unit,
) {
    changes.onSubscription { follow(read()) }.collect { keys -> if (PerfDebug.PREF_KEY in keys) follow(read()) }
}

/** The deadline a frame is judged against: Android's own when it gave a positive one, else the refresh period. */
internal fun frameDeadlineNs(deadlineNs: Long?, periodNs: Long): Long = deadlineNs?.takeIf { it > 0 } ?: periodNs

/**
 * Keeps a late frame's stages when the recorder is on: read only past the deadline, so a frame on time costs the
 * deadline comparison alone. The recorder stamps the interaction word itself ([PerfDebugRecorder.interactionWord]).
 */
internal fun recordFrameStages(recorder: PerfDebugRecorder, metrics: FrameMetrics, totalNs: Long, deadlineNs: Long) {
    if (!recorder.switch.on || deadlineNs <= 0 || totalNs <= deadlineNs) return
    recorder.frame(
        FrameStages(
            totalNs = totalNs,
            deadlineNs = deadlineNs,
            inputNs = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION),
            animationNs = metrics.getMetric(FrameMetrics.ANIMATION_DURATION),
            layoutMeasureNs = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
            drawNs = metrics.getMetric(FrameMetrics.DRAW_DURATION),
            syncNs = metrics.getMetric(FrameMetrics.SYNC_DURATION),
            commandIssueNs = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION),
            swapBuffersNs = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION),
            gpuNs =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) metrics.getMetric(FrameMetrics.GPU_DURATION)
                else null,
        )
    )
}

private val PERF_DEBUG_JSON = Json { prettyPrint = true }

/** Copy error log: the recorder's report under `perfDebug` beside the errors; unchanged when it has none. */
internal fun withPerfDebugJson(errorLog: String, perf: JsonObject?): String {
    if (perf == null) return errorLog
    val log = jsonObjectOrNull(errorLog)
    return if (log == null) "$errorLog\n\n${pretty(perf)}" else pretty(JsonObject(log + ("perfDebug" to perf)))
}

private fun jsonObjectOrNull(text: String): JsonObject? =
    try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

private fun pretty(json: JsonObject): String = PERF_DEBUG_JSON.encodeToString(JsonObject.serializer(), json)

/** The timing report: the recorder's report after the trace; unchanged when it has none. */
internal fun withPerfDebugText(report: String, perf: JsonObject?): String {
    perf ?: return report
    return "$report\n\nPerformance recorder (${PerfDebug.PREF_KEY})\n${pretty(perf)}"
}
