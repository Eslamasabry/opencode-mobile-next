package io.github.eslamasabry.opencode_mobile.graph

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.android.platform.MainThreadHiccupSampler
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.data.kv.GateNotOpen
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameInteraction
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameStages
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebug
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebugRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The developer performance recorder's Android half. The persisted switch `oc.dev.perfDebug` (app-wide, default off)
 * is read once the stored answers are adopted and followed through the preferences' changes; it sets
 * [PerfDebug.recorder]'s switch and starts or stops the main-thread hiccup sampler. Off, no thread exists and the
 * frame listener is attached only for the usage meter, as before.
 */
@SingleIn(AppScope::class)
@Inject
class PerfDebugWiring(private val stores: PreviewStores, appScope: AppCoroutineScope) {
    private val scope = CoroutineScope(appScope.coroutineContext)
    private val recorder = PerfDebug.recorder
    private val mutableOn = MutableStateFlow(false)
    private var started = false

    /** The switch as last read. */
    val on: StateFlow<Boolean> = mutableOn.asStateFlow()

    private val sampler by lazy {
        val main = Handler(Looper.getMainLooper())
        MainThreadHiccupSampler(
            isOn = { recorder.switch.on },
            onHiccup = recorder::hiccup,
            postToMain = { main.post(it) },
            mainStack = { Looper.getMainLooper().thread.stackTrace },
            nowMs = SystemClock::uptimeMillis,
        )
    }

    fun start() {
        if (started) return
        started = true
        follow(read())
        scope.launch { stores.prefs.changes.collect { keys -> if (PerfDebug.PREF_KEY in keys) follow(read()) } }
    }

    private fun read(): Boolean =
        try {
            (stores.prefs.get(PerfDebug.PREF_KEY) as? PrefValue.Bool)?.value == true
        } catch (_: GateNotOpen) {
            false
        }

    private fun follow(on: Boolean) {
        recorder.switch.set(on)
        // Never built while the switch has stayed off.
        if (on || mutableOn.value) sampler.sync()
        mutableOn.value = on
    }
}

/**
 * Keeps a late frame's stages when the recorder is on: read only past the deadline, so a frame on time costs the
 * deadline comparison alone. [interaction] is the chat's interaction word at that moment.
 */
internal fun recordFrameStages(
    recorder: PerfDebugRecorder,
    metrics: FrameMetrics,
    totalNs: Long,
    deadlineNs: Long,
    interaction: () -> String,
) {
    if (!recorder.switch.on || deadlineNs <= 0 || totalNs <= deadlineNs) return
    recorder.tags.interaction = FrameInteraction.ofWord(interaction())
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
    perf ?: return errorLog
    val log =
        try {
            Json.parseToJsonElement(errorLog) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    val merged = log?.let { JsonObject(it + ("perfDebug" to perf)) }
        ?: return "$errorLog\n\n${PERF_DEBUG_JSON.encodeToString(JsonObject.serializer(), perf)}"
    return PERF_DEBUG_JSON.encodeToString(JsonObject.serializer(), merged)
}

/** The timing report: the recorder's report after the trace; unchanged when it has none. */
internal fun withPerfDebugText(report: String, perf: JsonObject?): String {
    perf ?: return report
    return "$report\n\nPerformance recorder (${PerfDebug.PREF_KEY})\n" +
        PERF_DEBUG_JSON.encodeToString(JsonObject.serializer(), perf)
}
