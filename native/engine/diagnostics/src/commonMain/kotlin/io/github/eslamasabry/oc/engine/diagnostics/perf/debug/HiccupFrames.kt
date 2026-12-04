package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

/** One main-thread stall: how long the main thread did not answer, its top frames, and where the person was. */
public data class HiccupEntry(
    val atMs: Long,
    val stallMs: Long,
    val frames: List<String>,
    val tag: FrameTagSnapshot,
)

/**
 * The hiccup rules, and the one way a stack frame is written down: `class.method:line`, in name characters only, the
 * same parts the crash sanitizer keeps. No file name, no message, no argument can reach a frame.
 */
public object HiccupFrames {
    /** A main thread that has not answered for longer than this is a hiccup. */
    public const val THRESHOLD_MS: Long = 60

    /** The frames kept per hiccup, from the top of the stack. */
    public const val MAX_FRAMES: Int = 20

    /** The hiccups kept. */
    public const val CAPACITY: Int = 64

    private const val NAME_LIMIT = 160
    private const val NAME_MARKS = "_\$.<>-"

    public fun frame(className: String, methodName: String, line: Int): String =
        "${clean(className)}.${clean(methodName)}:$line"

    private fun clean(name: String): String =
        name.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in NAME_MARKS }
            .take(NAME_LIMIT)
            .ifEmpty { "?" }
}
