package io.github.eslamasabry.oc.engine.analytics

import io.github.eslamasabry.oc.engine.analytics.PropSpec.Companion.choice
import io.github.eslamasabry.oc.engine.analytics.product.ProductScreen
import io.github.eslamasabry.oc.engine.analytics.product.ProductValue
import io.github.eslamasabry.oc.engine.analytics.product.productValueIsSafe

/*
 * The always-on signals (owner, 2026-12-09): stutter, stuck work and wrong sizes, for every person, with no switch,
 * sent only to our own Umami server. BASIC tier. Every value is one fixed word or range below: never chat text, a
 * file name, a path, an address, a server or model name, error text or an id (nothing of [NeverCollected]).
 * PRIVACY.md ("Always-on app health signals"), the in-app policy and "What we collect" name each event and field;
 * `PrivacyNoticeSyncTest` keeps them in step with [AnalyticsSchema.ownServer].
 */

/** The step of [entries] for [value]: how many of the ascending [edges] it reached. */
private fun <T> step(entries: List<T>, edges: LongArray, value: Long): T = entries[edges.count { value >= it }]

/** The share of a screen visit's frames that were slow, in percent. */
public enum class SlowShare(override val wire: String) : ProductValue {
    Under1("under_1"),
    From1To5("1_to_5"),
    From5To15("5_to_15"),
    From15To30("15_to_30"),
    Over30("over_30"),
    ;

    public companion object {
        private val EDGES = longArrayOf(1, 5, 15, 30)

        /** [slow] of [total] frames; no frames is [Under1]. */
        public fun of(slow: Int, total: Int): SlowShare =
            step(entries, EDGES, if (total <= 0) 0 else slow.coerceAtLeast(0).toLong() * PERCENT / total)
    }
}

/** Frames that took 700 ms or more during one screen visit. */
public enum class FrozenFrames(override val wire: String) : ProductValue {
    None("none"),
    From1To2("1_to_2"),
    From3To10("3_to_10"),
    Over10("over_10"),
    ;

    public companion object {
        private val EDGES = longArrayOf(1, 3, 11)

        public fun of(count: Int): FrozenFrames = step(entries, EDGES, count.toLong())
    }
}

/** Main-thread time for one agent event, in milliseconds. */
public enum class MainThreadCost(override val wire: String) : ProductValue {
    Under1("under_1"),
    From1To4("1_to_4"),
    From4To8("4_to_8"),
    From8To16("8_to_16"),
    Over16("over_16"),
    ;

    public companion object {
        private val EDGES = longArrayOf(1_000, 4_000, 8_000, 16_000)

        public fun ofMicros(micros: Long): MainThreadCost = step(entries, EDGES, micros)
    }
}

/** Which list was rebuilt. */
public enum class SignalList(override val wire: String) : ProductValue {
    Home("home"),
    Chat("chat"),
}

/** How many times one change rebuilt a list (the most in one visit). */
public enum class RebuildsPerChange(override val wire: String) : ProductValue {
    One("1"),
    Two("2"),
    From3To5("3_to_5"),
    Over5("over_5"),
    ;

    public companion object {
        private val EDGES = longArrayOf(2, 3, 6)

        public fun of(builds: Int): RebuildsPerChange = step(entries, EDGES, builds.toLong())
    }
}

/** Work the app started that has not settled. */
public enum class StuckWork(override val wire: String) : ProductValue {
    /** A message still showing Sending. */
    Send("send"),

    /** A server connection still connecting. */
    Connection("connection"),

    /** A setup step still running. */
    SetupStep("setup_step"),

    /** A reply still not ended. */
    ReplyTurn("reply_turn"),
}

/** How long the work has been unsettled when it is counted: once at 2 minutes, once at 5. */
public enum class StuckFor(override val wire: String) : ProductValue {
    TwoMinutes("2_min"),
    FiveMinutes("5_min"),
    ;

    /** The unsettled time at which this is counted. */
    public val afterMs: Long get() = AFTER_MS[ordinal]

    public companion object {
        private val AFTER_MS = longArrayOf(2 * 60_000L, 5 * 60_000L)

        /** The steps [elapsedMs] has reached beyond the first [counted] ones (each step is counted once). */
        public fun reached(elapsedMs: Long, counted: Int): List<StuckFor> =
            entries.drop(counted.coerceAtLeast(0)).takeWhile { elapsedMs >= it.afterMs }
    }
}

/** Which side of a context size is the smaller one: what the app shows, or what the server reports. */
public enum class ShownSize(override val wire: String) : ProductValue {
    Smaller("smaller"),
    Larger("larger"),
}

/** How far the shown context size is from the reported one, in percent of the reported one. */
public enum class SizeGap(override val wire: String) : ProductValue {
    Under10("under_10"),
    From10To50("10_to_50"),
    Over50("over_50"),
    ;

    public companion object {
        private val EDGES = longArrayOf(10, 50)

        public fun of(shown: Long, reported: Long): SizeGap =
            step(entries, EDGES, if (reported <= 0) PERCENT else kotlin.math.abs(shown - reported) * PERCENT / reported)
    }
}

private const val PERCENT = 100L

/** One screen visit's smoothness, sent once when the visit ends. */
public data class ScreenSmoothness(val screen: ProductScreen, val slow: SlowShare, val frozen: FrozenFrames) :
    AnalyticsEvent {
    override val spec: EventSpec get() = SPEC

    override fun props(): Map<String, PropValue> =
        mapOf(
            "screen" to PropValue.Choice(screen),
            "slow_pct_range" to PropValue.Choice(slow),
            "frozen_range" to PropValue.Choice(frozen),
        )

    public companion object {
        public val SPEC: EventSpec =
            EventSpec(
                "screen_smoothness", AnalyticsTier.Basic, EventTrigger.ScreenVisitEnded,
                listOf(
                    choice("screen", ProductScreen.entries),
                    choice("slow_pct_range", SlowShare.entries),
                    choice("frozen_range", FrozenFrames.entries),
                ),
            )
    }
}

/** Main-thread time per agent event during one screen visit: the usual one and the slowest one. */
public data class AgentEventCost(val screen: ProductScreen, val typical: MainThreadCost, val worst: MainThreadCost) :
    AnalyticsEvent {
    override val spec: EventSpec get() = SPEC

    override fun props(): Map<String, PropValue> =
        mapOf(
            "screen" to PropValue.Choice(screen),
            "typical_ms_range" to PropValue.Choice(typical),
            "worst_ms_range" to PropValue.Choice(worst),
        )

    public companion object {
        public val SPEC: EventSpec =
            EventSpec(
                "agent_event_cost", AnalyticsTier.Basic, EventTrigger.ScreenVisitEnded,
                listOf(
                    choice("screen", ProductScreen.entries),
                    choice("typical_ms_range", MainThreadCost.entries),
                    choice("worst_ms_range", MainThreadCost.entries),
                ),
            )
    }
}

/** How many times one change rebuilt a list during one screen visit (the most), sent when the visit ends. */
public data class ListRebuilds(val list: SignalList, val perChange: RebuildsPerChange) : AnalyticsEvent {
    override val spec: EventSpec get() = SPEC

    override fun props(): Map<String, PropValue> =
        mapOf("list" to PropValue.Choice(list), "per_change_range" to PropValue.Choice(perChange))

    public companion object {
        public val SPEC: EventSpec =
            EventSpec(
                "list_rebuilds", AnalyticsTier.Basic, EventTrigger.ScreenVisitEnded,
                listOf(choice("list", SignalList.entries), choice("per_change_range", RebuildsPerChange.entries)),
            )
    }
}

/** Work the app started is still unsettled after 2 or 5 minutes. */
public data class WorkStuck(val work: StuckWork, val after: StuckFor) : AnalyticsEvent {
    override val spec: EventSpec get() = SPEC

    override fun props(): Map<String, PropValue> =
        mapOf("work" to PropValue.Choice(work), "after" to PropValue.Choice(after))

    public companion object {
        public val SPEC: EventSpec =
            EventSpec(
                "work_stuck", AnalyticsTier.Basic, EventTrigger.WorkUnsettled,
                listOf(choice("work", StuckWork.entries), choice("after", StuckFor.entries)),
            )
    }
}

/** The context size the app shows differs from the one the server reports. */
public data class ContextSizeMismatch(val shown: ShownSize, val gap: SizeGap) : AnalyticsEvent {
    override val spec: EventSpec get() = SPEC

    override fun props(): Map<String, PropValue> =
        mapOf("shown" to PropValue.Choice(shown), "gap_pct_range" to PropValue.Choice(gap))

    public companion object {
        public val SPEC: EventSpec =
            EventSpec(
                "context_size_mismatch", AnalyticsTier.Basic, EventTrigger.SizesDisagree,
                listOf(choice("shown", ShownSize.entries), choice("gap_pct_range", SizeGap.entries)),
            )
    }
}

/** Where the always-on signals go: the always-on sender to our own server, or nowhere. */
public fun interface BasicSignalSink {
    /** [props] are already checked: listed keys with listed words. Must not throw or block. */
    public fun send(name: String, props: Map<String, String>)

    public companion object {
        /** A build without our own server: nothing is kept or sent. */
        public val None: BasicSignalSink = BasicSignalSink { _, _ -> Unit }
    }
}

/** The one check every always-on signal passes before it may leave: listed, BASIC, typed and safe words only. */
public object BasicSignals {
    /** The event's wire words, or null when it is not one of [AnalyticsSchema.ownServer] or a value is not listed. */
    public fun wire(event: AnalyticsEvent): Map<String, String>? {
        val spec = event.spec
        val listed = spec.tier == AnalyticsTier.Basic && AnalyticsSchema.ownServer.any { it === spec } &&
            PrivacyScrubber.checkTyped(event) == ScrubVerdict.Clean
        if (!listed) return null
        val values = event.props()
        return spec.props.associate { it.key to values.getValue(it.key).wire }.takeIf { accepts(spec.name, it) }
    }

    /** Whether [name] with [props] is exactly one listed signal with listed words (checks stored and sent data). */
    public fun accepts(name: String, props: Map<String, String>): Boolean {
        val spec = AnalyticsSchema.ownServer.firstOrNull { it.name == name }
        return spec != null && props.keys == spec.props.map { it.key }.toSet() &&
            spec.props.all { prop ->
                val word = props.getValue(prop.key)
                prop.permits(word) && productValueIsSafe(word) && LeakDetector.detect(word) == null
            }
    }
}
