package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import io.github.eslamasabry.oc.core.security.Redactor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/**
 * The developer performance recorder behind `oc.dev.perfDebug`: late frames by stage ([frames]), main-thread stalls
 * ([hiccups]) and recomposition bursts ([recomps]), each stamped with [tags]. Everything stays in memory on this phone
 * and leaves it only when the person copies a report. While [switch] is off every entry point returns at once.
 */
public class PerfDebugRecorder(
    public val switch: PerfDebugSwitch = PerfDebugSwitch(),
    private val nowMs: () -> Long = monotonicMs(),
) {
    public val tags: FrameTags = FrameTags()
    public val frames: FrameStageRing = FrameStageRing()
    public val hiccups: DebugRing<HiccupEntry> = DebugRing(HiccupFrames.CAPACITY)
    public val recomps: RecompBurstCounter = RecompBurstCounter(switch, nowMs, ::stamp)

    /**
     * The app's interaction word (the chat's `ChatInteraction.word`), read each time an entry is stamped, so a hiccup
     * or a burst carries what the person was doing at that moment. Null uses [FrameTags.interaction] as set.
     */
    @Volatile public var interactionWord: (() -> String)? = null

    /** Keeps a late frame; true when kept. A frame on time, or the switch off, costs nothing. */
    public fun frame(stages: FrameStages): Boolean {
        if (!switch.on || !stages.late) return false
        return frames.offer(stages, stamp(), nowMs())
    }

    /**
     * Keeps a main-thread stall of [stallMs] with its top frames (already written by [HiccupFrames.frame]) and the
     * [tag] taken during the stall ([tagNow], with the stack); without one, the tags of this moment.
     */
    public fun hiccup(stallMs: Long, frames: List<String>, tag: FrameTagSnapshot? = null) {
        if (!switch.on) return
        hiccups.add(HiccupEntry(nowMs(), stallMs, frames.take(HiccupFrames.MAX_FRAMES), tag ?: stamp()))
    }

    /** The tags at this moment, the interaction read afresh: for the hiccup sampler, taken with a stalled stack. */
    public fun tagNow(): FrameTagSnapshot = stamp()

    /** One composition of a hot surface. */
    public fun recomposed(surface: String) {
        recomps.recomposed(surface)
    }

    /** Nothing kept (a burst still running counts as kept). Reading closes no window. */
    public fun isEmpty(): Boolean =
        frames.entries().isEmpty() && hiccups.size == 0 && recomps.burstsWithOpen().isEmpty()

    /**
     * The tags for one entry, built from the interaction observed for that entry. Nothing shared is written: the
     * sampler and the frame lane stamp at once, and a shared field written by one could be read back by the other.
     */
    private fun stamp(): FrameTagSnapshot {
        val observed = interactionWord?.let { FrameInteraction.ofWord(it()) } ?: tags.interaction
        return FrameTagSnapshot(tags.route, observed, tags.surfaceStyle)
    }

    public fun clear() {
        frames.clear()
        hiccups.clear()
        recomps.clear()
    }

    /**
     * The kept entries as JSON for Copy error log and the timing report, or null when nothing is kept. Tags pass the
     * redactor; frames are `class.method:line` only and have the app's registered secrets masked.
     */
    public fun reportJson(redactor: Redactor): JsonObject? {
        if (isEmpty()) return null
        return buildJsonObject {
            put("privacy", "redacted-app-local")
            put("switch", PerfDebug.PREF_KEY)
            putJsonArray("slowFrames") {
                for (entry in frames.entries()) addJsonObject { frameFields(entry, redactor) }
            }
            putJsonArray("hiccups") {
                for (entry in hiccups.entries()) addJsonObject { hiccupFields(entry, redactor) }
            }
            putJsonArray("recompBursts") {
                for (burst in recomps.burstsWithOpen()) addJsonObject { burstFields(burst, redactor) }
            }
        }
    }

    private companion object {
        fun monotonicMs(): () -> Long {
            val start = TimeSource.Monotonic.markNow()
            return { start.elapsedNow().inWholeMilliseconds }
        }
    }
}

// ---- the report's fields (file-private, so the recorder holds only its own behaviour)

private const val NANOS_PER_TENTH_MS = 100_000L
private const val TENTHS_PER_MS = 10.0

/** Milliseconds to one decimal. */
private fun ms(ns: Long): Double = (ns / NANOS_PER_TENTH_MS) / TENTHS_PER_MS

private fun JsonObjectBuilder.frameFields(entry: FrameStageEntry, redactor: Redactor) {
    val s = entry.stages
    put("atMs", entry.atMs)
    put("stage", entry.kind.wire)
    put("totalMs", ms(s.totalNs))
    put("deadlineMs", ms(s.deadlineNs))
    put("inputMs", ms(s.inputNs))
    put("animationMs", ms(s.animationNs))
    put("layoutMeasureMs", ms(s.layoutMeasureNs))
    put("drawMs", ms(s.drawNs))
    put("syncMs", ms(s.syncNs))
    put("commandIssueMs", ms(s.commandIssueNs))
    put("swapBuffersMs", ms(s.swapBuffersNs))
    s.gpuNs?.let { put("gpuMs", ms(it)) }
    tagFields(entry.tag, redactor)
}

private fun JsonObjectBuilder.hiccupFields(entry: HiccupEntry, redactor: Redactor) {
    put("atMs", entry.atMs)
    put("stallMs", entry.stallMs)
    putJsonArray("frames") { for (frame in entry.frames) add(redactor.maskKnown(frame)) }
    tagFields(entry.tag, redactor)
}

private fun JsonObjectBuilder.burstFields(burst: RecompBurst, redactor: Redactor) {
    put("atMs", burst.atMs)
    put("surface", redactor.redact(burst.surface))
    put("perSecond", burst.perSecond)
    tagFields(burst.tag, redactor)
}

private fun JsonObjectBuilder.tagFields(tag: FrameTagSnapshot, redactor: Redactor) {
    put("route", redactor.redact(tag.route))
    put("interaction", tag.interaction.wire)
    put("surfaceStyle", redactor.redact(tag.surfaceStyle))
}

/**
 * The app-wide recorder. Hot surfaces call [recomposed] in their composition: while the switch is off that is one
 * volatile read and a return.
 */
public object PerfDebug {
    /** The persisted developer switch (app-wide, not per profile; default off). */
    public const val PREF_KEY: String = "oc.dev.perfDebug"

    public val recorder: PerfDebugRecorder = PerfDebugRecorder()

    /** The app's redactor (its registered secrets), set by the app when it starts the recorder. */
    @Volatile public var redactor: Redactor = Redactor()

    public fun recomposed(surface: String) {
        if (recorder.switch.on) recorder.recomposed(surface)
    }

    /** [PerfDebugRecorder.reportJson] through the app's [redactor]; null when nothing is kept. */
    public fun reportJson(): JsonObject? = recorder.reportJson(redactor)
}
