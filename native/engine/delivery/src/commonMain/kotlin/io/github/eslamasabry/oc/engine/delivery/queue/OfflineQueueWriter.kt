package io.github.eslamasabry.oc.engine.delivery.queue

import io.github.eslamasabry.oc.core.data.kv.KeyValueStore
import kotlin.concurrent.atomics.AtomicReference
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.sync.Mutex

/**
 * B-500: the one serialized writer of one storage's saved queue. Every [OfflineQueue] and [OfflineQueueStore] over
 * the same key-value store takes its changes through the same writer, so a second queue over the saved queue (the
 * app's disconnected one beside a server's own, or a page's discard) can never commit between another's read and its
 * write: one writer's change is refused or waits, never based on a blob another changed meanwhile.
 *
 * - [changes] is taken by a queue around one whole change: read, decide, write (never a network call).
 * - [order] is taken by a store around one commit.
 *
 * One writer per key-value store for the life of the process.
 */
internal class OfflineQueueWriter private constructor() {
    val changes: Mutex = Mutex()
    val order: Mutex = Mutex()

    companion object {
        private val writers =
            AtomicReference<PersistentMap<KeyValueStore, OfflineQueueWriter>>(persistentMapOf())

        /** The writer every queue and store over [store] shares. */
        fun of(store: KeyValueStore): OfflineQueueWriter {
            while (true) {
                val current = writers.load()
                current[store]?.let { return it }
                val writer = OfflineQueueWriter()
                if (writers.compareAndSet(current, current.put(store, writer))) return writer
            }
        }
    }
}
