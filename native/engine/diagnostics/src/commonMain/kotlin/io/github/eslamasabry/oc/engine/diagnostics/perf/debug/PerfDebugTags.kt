package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.Volatile

/**
 * The developer switch `oc.dev.perfDebug` (off by default). Every recorder reads it first and does nothing more while
 * it is off: one volatile read, no allocation, no thread.
 */
public class PerfDebugSwitch {
    @Volatile private var value: Boolean = false
    private val mutableState = MutableStateFlow(false)

    public val on: Boolean
        get() = value

    /** The switch for observers (the frame listener's attach rule); hot paths read [on]. */
    public val state: StateFlow<Boolean> = mutableState.asStateFlow()

    public fun set(on: Boolean) {
        value = on
        mutableState.value = on
    }
}

/** What the person was doing when a frame ran late, as one fixed word. */
public enum class FrameInteraction(public val wire: String) {
    Idle("idle"),
    Scrolling("scrolling"),
    Streaming("streaming"),
    KeyboardUp("keyboardUp"),
    SheetOpen("sheetOpen"),
    ;

    public companion object {
        /** The chat's interaction word (`ChatInteraction.word`): a menu or sheet holding the focus is [SheetOpen]. */
        public fun ofWord(word: String): FrameInteraction =
            when (word) {
                "scrolling" -> Scrolling
                "streaming" -> Streaming
                "keyboard", "keyboardUp" -> KeyboardUp
                "menu", "sheetOpen" -> SheetOpen
                else -> Idle
            }
    }
}

/** The screen, the interaction and the surface style stamped on every recorded entry. Fixed words only. */
public data class FrameTagSnapshot(val route: String, val interaction: FrameInteraction, val surfaceStyle: String) {
    public companion object {
        public const val UNKNOWN: String = "unknown"
        public val Unknown: FrameTagSnapshot = FrameTagSnapshot(UNKNOWN, FrameInteraction.Idle, UNKNOWN)
    }
}

/**
 * Lock-free tags: each part is one volatile field, written by whoever knows it (the navigator, the frame thread, the
 * style setting) with no allocation, and read together as a [FrameTagSnapshot] only when an entry is recorded.
 */
public class FrameTags {
    @Volatile public var route: String = FrameTagSnapshot.UNKNOWN

    @Volatile public var interaction: FrameInteraction = FrameInteraction.Idle

    @Volatile public var surfaceStyle: String = FrameTagSnapshot.UNKNOWN

    public fun snapshot(): FrameTagSnapshot = FrameTagSnapshot(route, interaction, surfaceStyle)
}
