package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlin.concurrent.atomics.AtomicReference

/**
 * A bounded, thread-safe ring that keeps the newest [capacity] items. Building one allocates only this holder and its
 * atomic reference; it points at the shared empty list until the first [add], so its storage grows only once the
 * recorder is switched on and something is kept.
 */
public class DebugRing<T : Any>(public val capacity: Int) {
    private val items = AtomicReference<PersistentList<T>>(persistentListOf())

    public val size: Int
        get() = items.load().size

    public fun add(item: T) {
        while (true) {
            val current = items.load()
            var next = current.add(item)
            if (next.size > capacity) next = next.removeAt(0)
            if (items.compareAndSet(current, next)) return
        }
    }

    /** Oldest first. */
    public fun entries(): List<T> = items.load()

    public fun clear() {
        items.store(persistentListOf())
    }
}
