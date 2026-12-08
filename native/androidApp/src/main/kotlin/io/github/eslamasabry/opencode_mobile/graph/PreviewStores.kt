package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.*
import io.github.eslamasabry.oc.core.common.*
import io.github.eslamasabry.oc.core.common.dart.DartJson
import io.github.eslamasabry.oc.core.data.android.AndroidDataStores
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.data.lane.DefaultWriterLanes
import io.github.eslamasabry.oc.core.data.migration.MigrationGate
import io.github.eslamasabry.oc.core.domain.ConnectionCredentials
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.net.HttpClientFactory
import io.github.eslamasabry.oc.core.net.okhttp.OkHttpEngineFactory
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.analytics.reportNetClientCloseFailed
import io.github.eslamasabry.oc.engine.connection.ConnectionCredentialSource
import io.github.eslamasabry.oc.engine.delivery.DeliveryStorage
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import io.github.eslamasabry.oc.engine.profiles.PhoneServerProfile
import io.github.eslamasabry.oc.engine.profiles.ProfileStore
import io.github.eslamasabry.oc.engine.profiles.StoredProfileJson
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The app's stores behind the migration gate (P12: MigrationWiring). On the preview package the
 * gate is open from the start; on the real package it opens when the day-1 migration of the Flutter
 * data has finished.
 */
@SingleIn(AppScope::class)
@Inject
class PreviewStores(
    application: Application,
    dispatchers: AppDispatchers,
    redactor: Redactor,
    private val gate: MigrationGate,
    migration: MigrationWiring,
    build: AppBuildInfo,
) {
    val prefs =
        AndroidDataStores.flutterPrefs(application, gate, dispatchers.io, EarlyReads.policy(build.debuggable))
    val secrets =
        migration.ledgered(AndroidDataStores.secrets(application, gate, redactor, dispatchers.io))
    val lanes = DefaultWriterLanes()
    // This phone's own server is recognised by this build's managed port (the connect path used to build it as a
    // computer, so the AI Team page, Phone files and Plans treated This phone as one).
    val profiles =
        ProfileStore(
            prefs,
            secrets,
            lanes,
            redactor,
            phoneServer = { PhoneServerProfile.managedOnPhone(it, PhoneServerScripts.PORT) },
        )
    val profileScope =
        io.github.eslamasabry.oc.core.data.scope.DefaultProfileScope(prefs, secrets, lanes.app)
    private val warming = Mutex()
    @Volatile private var prepared = false
    private val mutableRead = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** True once the saved connections have been read; before it, an empty list means "not read yet". */
    val savedRead: kotlinx.coroutines.flow.StateFlow<Boolean> = mutableRead

    /** Every synchronous composer read follows both preference warm-up and profile restoration. */
    suspend fun warm(): Outcome<Unit> = warming.withLock {
        if (prepared) return@withLock Unit.ok()
        gate
            .awaitOpen() // nothing reads the adopted file before the migration has finished (plan
                         // 05 §7.3)
        when (
            val result =
                attempt({ Failure.StorageRefused() }) {
                    prefs.warm()
                    profiles.load().map { Unit }
                }
        ) {
            is Outcome.Failed -> result
            is Outcome.Ok -> result.value.also { if (it is Outcome.Ok) { prepared = true; mutableRead.value = true } }
        }
    }

    fun requirePrepared() {
        check(prepared) { "preview stores are not ready" }
    }
}

@BindingContainer
@ContributesTo(AppScope::class)
object PreviewBindings {
    @Provides
    fun preferences(stores: PreviewStores): io.github.eslamasabry.oc.core.data.kv.KeyValueStore =
        stores.prefs

    @Provides
    fun writerLanes(stores: PreviewStores): io.github.eslamasabry.oc.core.data.lane.WriterLanes =
        stores.lanes

    @Provides
    @SingleIn(AppScope::class)
    fun network(application: Application): io.github.eslamasabry.oc.core.model.NetworkStatus =
        io.github.eslamasabry.oc.android.platform.AndroidNetworkStatus(application).also {
            it.start()
        }

    @Provides
    @SingleIn(AppScope::class)
    fun deviceFacts(
        application: Application,
        network: io.github.eslamasabry.oc.core.model.NetworkStatus,
    ): io.github.eslamasabry.oc.core.domain.platform.DeviceFacts =
        io.github.eslamasabry.oc.android.platform.AndroidDeviceFacts(application, network).also {
            it.start()
        }

    @Provides fun profiles(stores: PreviewStores): ProfileStore = stores.profiles

    @Provides
    @IntoSet
    @SingleIn(AppScope::class)
    fun delivery(
        stores: PreviewStores,
        clock: kotlin.time.Clock,
        appScope: io.github.eslamasabry.oc.core.common.AppCoroutineScope,
        dispatchers: io.github.eslamasabry.oc.core.common.AppDispatchers,
    ): DeliveryStorage =
        DeliveryStorage(
            stores.prefs,
            stores.lanes,
            ProfileDirectory { id ->
                val raw = (stores.prefs.get("oc.profiles") as? PrefValue.Str)?.value
                val saved = raw?.let(DartJson::decodeOrNull) as? List<*>
                val decoded = saved?.map { row ->
                    (row as? Map<*, *>)?.let(StoredProfileJson::decode)
                }
                val current = stores.profiles.profile(id)?.profile
                current != null &&
                    decoded != null &&
                    decoded.all { it != null && it.id.raw.isNotEmpty() } &&
                    decoded.map { it?.id }.distinct().size == decoded.size &&
                    decoded.singleOrNull { it?.id == id } == current
            },
        ).also {
            // B-500: the app's one offline queue, made now in the app's scope: every connection shares it, and a
            // chat opened with no connection still queues into it.
            it.openOfflineQueue(clock, appScope, dispatchers)
        }

    @Provides
    @SingleIn(AppScope::class)
    fun http(
        trace: io.github.eslamasabry.oc.engine.diagnostics.perf.PerfTrace,
        reporting: io.github.eslamasabry.oc.engine.analytics.Reporting,
    ): HttpClientFactory =
        HttpClientFactory(
            OkHttpEngineFactory(),
            listOf(io.github.eslamasabry.oc.engine.diagnostics.perf.HttpSpanRecorder(trace, "app")),
            // A connection whose close failed: one non-fatal behind the crash-report switch (net_client_close_failed).
            closeFaults = { reporting.reportNetClientCloseFailed(it) },
        )

    @Provides @SingleIn(AppScope::class) fun random(): Random = SecureRandom().asKotlinRandom()
}

@ContributesIntoSet(AppScope::class, binding = binding<ConnectionCredentialSource>())
@Inject
class PreviewCredentials(private val profiles: ProfileStore) : ConnectionCredentialSource {
    override suspend fun resolve(profile: ServerProfile): Outcome<ConnectionCredentials> {
        val loaded =
            profiles.profile(profile.id)
                ?: return Failure.Refused(RefusalReason.ProfileDeleted).failed()
        if (loaded.toServerProfile() != profile)
            return Failure.Refused(RefusalReason.StaleScope).failed()
        if (loaded.reentry.password || loaded.reentry.agentToken)
            return Failure.SecretUnavailable().failed()
        return when (val secret = profiles.secret(profile.id)) {
            is Outcome.Failed -> secret
            is Outcome.Ok -> ConnectionCredentials(profile.username, secret.value).ok()
        }
    }
}
