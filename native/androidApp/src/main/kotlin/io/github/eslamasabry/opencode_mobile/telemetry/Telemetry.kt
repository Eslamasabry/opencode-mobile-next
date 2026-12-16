package io.github.eslamasabry.opencode_mobile.telemetry

import android.content.Context
import android.os.Build
import io.github.eslamasabry.opencode_mobile.BuildConfig
import io.github.eslamasabry.oc.engine.analytics.umami.FileUmamiStore
import io.github.eslamasabry.oc.engine.analytics.DeviceClass
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiBuild
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiDevice
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiFacts
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiField
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiHttp
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiInstallId
import io.github.eslamasabry.oc.engine.analytics.BasicSignalSink
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiList
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiSender
import io.github.eslamasabry.oc.engine.analytics.umami.UsageTelemetryVendor
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import io.github.eslamasabry.oc.engine.analytics.health.AppTelemetry
import io.github.eslamasabry.oc.engine.analytics.health.NoOpTelemetryVendor
import io.github.eslamasabry.oc.engine.analytics.health.TelemetryConsent
import io.github.eslamasabry.oc.engine.analytics.health.TelemetryService
import io.github.eslamasabry.oc.engine.analytics.health.TelemetryVendor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The process-wide [TelemetryService], built first thing in `OcApplication.onCreate` so even the earliest crash of a
 * person who agreed can be reported. The vendor is chosen here: a Google-configured build uses deferred Firebase,
 * paired with the plain-HTTP Umami sender when its public build settings are configured. Builds without the private
 * Google config (including ordinary forks and F-Droid) send no usage or crash reports and offer no switches. The
 * always-on signals ([signalSender]) go to our own Umami server whenever its public build settings are configured.
 *
 * Consent is off until the person turns it on, in every flavour. The answers live under Flutter 2.1.5's keys in the
 * adopted preferences (`HealthConsentStore`, read once the migration gate opens); this file keeps only an early copy
 * in app-private preferences so a crash before that point still follows the last answer. The early copy is never
 * applied to the vendor: Firebase keeps its own last setting until the stored answers are adopted.
 */
internal object Telemetry {
    private const val PREFS = "oc.telemetry"
    private const val EARLY_USAGE = "early.usage"
    private const val EARLY_CRASHES = "early.crashes"

    @Volatile private var current: TelemetryService? = null

    val service: TelemetryService
        get() = checkNotNull(current) { "Telemetry.init was not called" }

    /** True when reports can actually leave this build (the vendor config is present). */
    val vendorAvailable: Boolean
        get() = current?.available ?: false

    @Synchronized
    fun init(context: Context): TelemetryService {
        current?.let { return it }
        val app = context.applicationContext ?: context
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Gap 3: the Firebase singletons are built on a background thread on first use, not here on the main thread.
        val vendor: TelemetryVendor? =
            if (DeferredFirebaseTelemetryVendor.Config.present(app)) {
                val build = UmamiBuild(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString())
                val phoneFacts = UmamiPhoneFacts(app, System::currentTimeMillis)
                // Our own random install id: it exists only while usage reports are on (the sender tells it).
                val installId = UmamiInstallId(File(app.filesDir, "native/usage/install-id"))
                val device = {
                    // Only the Android MAJOR version, the class (phone or tablet) and the fixed words of
                    // `UmamiField` (the model name and our own random install id included): never the maker, the
                    // resolution, the time zone, an Android id or Google's id (a guard test reads this block).
                    val osMajor = Build.VERSION.RELEASE.substringBefore('.').toIntOrNull() ?: 0
                    val tablet = app.resources.configuration.smallestScreenWidthDp >= 600
                    val modelClass = if (tablet) "Android Tablet" else "Android Phone"
                    val mobile = if (tablet) "" else " Mobile"
                    UmamiDevice(
                        Locale.getDefault().toLanguageTag(),
                        "Mozilla/5.0 (Linux; Android $osMajor; $modelClass) AppleWebKit/537.36 (KHTML, like Gecko) " +
                            "Chrome/131.0.0.0$mobile Safari/537.36",
                        osMajor,
                        if (tablet) DeviceClass.Tablet else DeviceClass.Phone,
                        // Fixed words and ranges only (the phone's own facts, then the app's live ones: style, theme,
                        // kinds of connection and agent); each is checked against the one field list before it is sent.
                        facts = phoneFacts.read() + UmamiFacts.snapshot() + installFacts(installId.current()),
                    )
                }
                val configured = UmamiHttp.configured(BuildConfig.UMAMI_URL, BuildConfig.UMAMI_WEBSITE)
                val sender = UmamiSender(
                        website = BuildConfig.UMAMI_WEBSITE,
                        build = build,
                        device = device,
                        now = System::currentTimeMillis,
                        store = FileUmamiStore(File(app.filesDir, "native/usage/outbox.json")),
                        transport = if (configured) UmamiHttp(BuildConfig.UMAMI_URL) { device().userAgent } else null,
                    )
                UsageTelemetryVendor(DeferredFirebaseTelemetryVendor(app), sender, build, installId)
            } else null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val early = TelemetryConsent(prefs.getBoolean(EARLY_USAGE, false), prefs.getBoolean(EARLY_CRASHES, false))
        val signals = signalSender(app)
        val service =
            TelemetryService(
                vendor = vendor ?: NoOpTelemetryVendor,
                available = vendor != null,
                early = early,
                scope = scope,
                basic = BasicSignalSink { name, props -> signals?.event(name, props) },
            )
        // The early copy follows every later answer.
        scope.launch {
            combine(service.usage, service.crashes) { u, c -> u to c }
                .drop(1)
                .collect { (u, c) -> prefs.edit().putBoolean(EARLY_USAGE, u).putBoolean(EARLY_CRASHES, c).apply() }
        }
        AppTelemetry.install(service)
        current = service
        return service
    }
}

/**
 * The app's log lines (already through the app's redacting writer) into the telemetry ring, as Flutter routes
 * `debugPrint` into `AppLogRing`. The ring never leaves the phone by itself: only a problem report the person
 * previewed and sent carries it, redacted again.
 */
internal object TelemetryRingSink : io.github.eslamasabry.oc.core.common.LogSink {
    override fun write(entry: io.github.eslamasabry.oc.core.common.LogEntry) {
        val ring = runCatching { Telemetry.service.ring }.getOrNull() ?: return
        val level = entry.severity.name.first()
        ring.add("$level ${entry.tag}: ${entry.message}" + (entry.error?.let { " (${it.type})" } ?: ""))
    }
}

/**
 * The always-on signals (owner 2026-12-09: stutter, stuck work, wrong sizes) for every person, with no switch: a
 * second sender to the same Umami server, with its own outbox. It knows only the build, the Android MAJOR version,
 * phone or tablet and the language: no install id, no phone model and no other envelope fact (its device carries
 * none, and the body guard drops them for these events). Null when the build has no Umami settings.
 */
private fun signalSender(app: Context): UmamiSender? {
    if (!UmamiHttp.configured(BuildConfig.UMAMI_URL, BuildConfig.UMAMI_WEBSITE)) return null
    val kind = {
        val major = Build.VERSION.RELEASE.substringBefore('.').toIntOrNull() ?: 0
        val tablet = app.resources.configuration.smallestScreenWidthDp >= TABLET_MIN_DP
        val agent = "Mozilla/5.0 (Linux; Android $major; ${if (tablet) "Android Tablet" else "Android Phone"}) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0${if (tablet) "" else " Mobile"} Safari/537.36"
        val deviceClass = if (tablet) DeviceClass.Tablet else DeviceClass.Phone
        UmamiDevice(Locale.getDefault().toLanguageTag(), agent, major, deviceClass)
    }
    return UmamiSender(
        website = BuildConfig.UMAMI_WEBSITE,
        build = UmamiBuild(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()),
        device = kind,
        now = System::currentTimeMillis,
        store = FileUmamiStore(File(app.filesDir, "native/usage/signals-outbox.json")),
        transport = UmamiHttp(BuildConfig.UMAMI_URL) { kind().userAgent },
        executor = Executors.newSingleThreadExecutor { r -> Thread(r, "oc-signals").apply { isDaemon = true } },
    ).apply {
        list = UmamiList.Basic
        // Always on: no switch governs this list (owner 2026-12-09).
        setUsage(true)
    }
}

private const val TABLET_MIN_DP = 600

/** The install id as an envelope fact, or nothing while usage reports are off. */
private fun installFacts(id: String?): Map<String, String> =
    id?.let { mapOf(UmamiField.InstallId.wire to it) }.orEmpty()
