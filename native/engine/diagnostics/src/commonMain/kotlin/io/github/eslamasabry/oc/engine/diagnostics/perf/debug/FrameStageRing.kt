package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

/**
 * One frame's stage durations in nanoseconds, as the platform's frame metrics give them. [gpuNs] is null where the
 * platform does not measure it (before Android 12).
 */
public data class FrameStages(
    val totalNs: Long,
    val deadlineNs: Long,
    val inputNs: Long = 0,
    val animationNs: Long = 0,
    val layoutMeasureNs: Long = 0,
    val drawNs: Long = 0,
    val syncNs: Long = 0,
    val commandIssueNs: Long = 0,
    val swapBuffersNs: Long = 0,
    val gpuNs: Long? = null,
) {
    /** Past its deadline: the only frames the ring keeps. */
    public val late: Boolean
        get() = deadlineNs > 0 && totalNs > deadlineNs
}

/** Where a late frame spent most of its time. */
public enum class FrameStageKind(public val wire: String) {
    /** Measure, layout and the UI thread's draw: composition and layout work. */
    CpuLayoutDraw("CPU_LAYOUT_DRAW"),

    /** Sync, command issue, buffer swap and the GPU itself: render-thread and GPU work. */
    GpuSync("GPU_SYNC"),

    /** Input handling and animation callbacks. */
    InputAnim("INPUT_ANIM"),
    ;

    public companion object {
        /** The stage group with the most time; a tie goes to the earlier group in declaration order. */
        public fun of(stages: FrameStages): FrameStageKind {
            val cpu = stages.layoutMeasureNs + stages.drawNs
            val gpu = stages.syncNs + stages.commandIssueNs + stages.swapBuffersNs + (stages.gpuNs ?: 0)
            val input = stages.inputNs + stages.animationNs
            return when {
                cpu >= gpu && cpu >= input -> CpuLayoutDraw
                gpu >= input -> GpuSync
                else -> InputAnim
            }
        }
    }
}

/** One late frame, when ([atMs], monotonic) and where the person was. */
public data class FrameStageEntry(
    val atMs: Long,
    val stages: FrameStages,
    val kind: FrameStageKind,
    val tag: FrameTagSnapshot,
)

/** The newest [CAPACITY] late frames with their stages. Frames on time are never kept. */
public class FrameStageRing(capacity: Int = CAPACITY) {
    private val ring = DebugRing<FrameStageEntry>(capacity)

    /** Keeps [stages] when the frame was late; true when it was kept. */
    public fun offer(stages: FrameStages, tag: FrameTagSnapshot, atMs: Long): Boolean {
        if (!stages.late) return false
        ring.add(FrameStageEntry(atMs, stages, FrameStageKind.of(stages), tag))
        return true
    }

    public fun entries(): List<FrameStageEntry> = ring.entries()

    public fun clear() {
        ring.clear()
    }

    public companion object {
        public const val CAPACITY: Int = 128
    }
}
