package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.model.ModelDisplayName

/** Safe catalog projection: never retain raw provider configuration in presentation. */
public data class ComposerModel(
    val providerId: String,
    val modelId: String,
    val label: String,
    val supportsAttachments: Boolean,
    /** The model's thinking levels (catalog variant ids, disabled ones left out). */
    val variants: List<String> = emptyList(),
    /** B3 (QA wave 1): the provider's display name, so equal model names can be told apart. */
    val providerName: String = "",
    val enabled: Boolean = true,
    val contextLimit: Int = 0,
    val outputLimit: Int = 0,
    val reasoning: Boolean = false,
    val tools: Boolean = false,
    val inputCost: Double? = null,
    val outputCost: Double? = null,
    val releasedAtMs: Long? = null,
    val status: String = "",
    val isNew: Boolean = false,
    val defaultVariantId: String? = null,
    val fast: Boolean = false,
    val variantLabels: Map<String, String> = emptyMap(),
    val variantEfforts: Map<String, String> = emptyMap(),
    val upstreamModelId: String? = null,
)

/**
 * B3: the models picked lately in this app run, newest first, per server (memory only, never a
 * preference).
 */
public class RecentModels(
    private val max: Int = 5,
    private val backing: RecentModelsBacking? = null,
) {
    private val byProfile = HashMap<String, ArrayDeque<Pair<String, String>>>()

    public fun record(profile: String, providerId: String, modelId: String) {
        val list = listOf(profile, keep = true)
        list.remove(providerId to modelId)
        list.addFirst(providerId to modelId)
        while (list.size > max) list.removeLast()
        backing?.save(profile, list.toList())
    }

    public fun of(profile: String): List<Pair<String, String>> =
        listOf(profile, keep = false).toList()

    public fun session(profile: String, session: String): SavedSessionModel? =
        backing?.session(profile, session)

    public suspend fun rememberSession(
        profile: String,
        session: String,
        choice: SavedSessionModel?,
    ): Outcome<Unit> = backing?.rememberSession(profile, session, choice) ?: Unit.ok()

    public fun favorites(profile: String): List<Pair<String, String>> =
        backing?.favorites(profile).orEmpty()

    public suspend fun toggleFavorite(
        profile: String,
        provider: String,
        model: String,
    ): Outcome<Unit> =
        backing?.toggleFavorite(profile, provider, model)
            ?: Outcome.Failed(Failure.Unavailable(FeatureId("modelFavorites")))

    public suspend fun prune(profile: String, available: Set<Pair<String, String>>) {
        if (backing?.prune(profile, available) is Outcome.Ok) byProfile.remove(profile)
    }

    /**
     * The saved list is read once per server; a store that cannot answer yet is asked again next
     * time.
     */
    private fun listOf(profile: String, keep: Boolean): ArrayDeque<Pair<String, String>> {
        byProfile[profile]?.let {
            return it
        }
        if (backing == null) return byProfile.getOrPut(profile) { ArrayDeque() }
        val saved = backing.load(profile)
        // Not readable yet: a read asks again later; a pick starts this run's list (and saves it).
        if (saved == null)
            return if (keep) ArrayDeque<Pair<String, String>>().also { byProfile[profile] = it }
            else ArrayDeque()
        return ArrayDeque(saved.distinct().take(max)).also { byProfile[profile] = it }
    }
}

/**
 * B-STATE-032: where the recent picks persist across restarts, per server (the app binds
 * `:engine:agents`' `ModelStore`, the Flutter `oc.modelLibrary.<profileId>` format). [load] answers
 * null while the store cannot be read yet; [save] never blocks the pick. No binding keeps the picks
 * for this app run only.
 */
/**
 * P-005: a model named before the catalog has loaded never shows its raw id: "crouton-alpha-free" reads "Crouton
 * Alpha Free" (the catalog's own name replaces it once loaded). The one rule for that, Flutter's `modelNameFromId`,
 * lives in `:core:model` [ModelDisplayName] (this was a third, cruder copy: "gpt-5" read "Gpt 5").
 */
public object ModelNames {
    public fun fromId(modelId: String): String = ModelDisplayName.fromId(modelId)
}

public data class SavedSessionModel(
    val providerId: String,
    val modelId: String,
    val variant: String = "",
)

public interface RecentModelsBacking {
    /** Newest first as (providerId, modelId). */
    public fun load(profile: String): List<Pair<String, String>>?

    public fun save(profile: String, recent: List<Pair<String, String>>)

    public fun session(profile: String, session: String): SavedSessionModel? = null

    public suspend fun rememberSession(
        profile: String,
        session: String,
        choice: SavedSessionModel?,
    ): Outcome<Unit> = Unit.ok()

    public fun favorites(profile: String): List<Pair<String, String>> = emptyList()

    public suspend fun toggleFavorite(
        profile: String,
        provider: String,
        model: String,
    ): Outcome<Unit> = Outcome.Failed(Failure.Unavailable(FeatureId("modelFavorites")))

    public suspend fun prune(profile: String, available: Set<Pair<String, String>>): Outcome<Unit> =
        Unit.ok()
}

/** A primary agent the conversation can run as (hidden agents and subagents are left out). */
public data class ComposerAgent(val id: String, val description: String? = null)

/** A stale session or server-default model replaced with a listed one before sending. */
public data class ReplacedModel(val oldLabel: String, val newLabel: String)

public data class ComposerModels(
    val choices: List<ComposerModel> = emptyList(),
    val selected: ComposerModel? = null,
    val loading: Boolean = false,
    val failure: Failure? = null,
    /** The session's thinking level; "" is the model's default. */
    val variant: String = "",
    val agents: List<ComposerAgent> = emptyList(),
    /** E04-S01: visible sub-agents the `@` strip offers; empty where the server takes no agent mentions. */
    val subagents: List<ComposerAgent> = emptyList(),
    /** The session's agent; null = the server's default. */
    val agent: String? = null,
    /** The session names no model: the server default applies. */
    val usesDefault: Boolean = false,
    /** The model the server resolves "Server default" to, when it says (one of [choices]). */
    val serverDefault: ComposerModel? = null,
    /** B3: models picked lately on this server, newest first (from [choices]). */
    val recent: List<ComposerModel> = emptyList(),
    val favorites: List<ComposerModel> = emptyList(),
    /** A restart preview never rides a send or overwrites server metadata. */
    val displayOnly: Boolean = false,
    /** Non-null when loadModels replaced a gone choice with a listed fallback before sending. */
    val replaced: ReplacedModel? = null,
    /**
     * ROUTE-07: a missing OpenRouter route (`:floor` or `:nitro`) may be registered for this conversation: its server
     * is this phone's own app-managed OpenCode 2 with a route writer now. False everywhere else (remote, desktop,
     * the agents' helper). Running work is checked again when the person asks.
     */
    val canRegisterOpenRouterRoute: Boolean = false,
    /** ROUTE-07: changes with every verified or remote selection; a consent names the one the person saw. */
    val selectionRevision: Long = 0,
    /** ROUTE-07: where the last route registration of this conversation stands. */
    val routeStatus: PhoneRouteStatus = PhoneRouteStatus.Idle,
)

/**
 * ROUTE-07: the person's explicit yes to one OpenRouter route for one conversation, bound to what they saw: the
 * conversation (session and server), the listed model it extends, its upstream id, the route, the thinking level to
 * keep and the selection revision. [confirmed] false is no consent; nothing is ever assumed.
 */
public data class PhoneRouteConsent(
    val ref: io.github.eslamasabry.oc.core.common.ids.ConversationRef,
    val baseCatalogId: String,
    val upstream: String,
    val route: io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRoute,
    val variant: String,
    val selectionRevision: Long,
    val confirmed: Boolean,
)

/** ROUTE-07: the step a route registration is on. */
public enum class PhoneRouteStage {
    Checking,
    Registering,
    Restarting,
    Verifying,
    Selecting,
}

/** ROUTE-07: why a route registration stopped before the route was selected. */
public enum class PhoneRouteProblem {
    NoConsent,
    /** Not this phone's own app-managed OpenCode 2 now (remote, desktop, the helper, another owner). */
    Unavailable,
    Offline,
    /** Work runs in this conversation, or a message is on its way: nothing is interrupted. */
    Busy,
    /** Another registration of this conversation runs: the tap did nothing. */
    AlreadyRunning,
    /** The conversation, its connection, its server's owner or its selection changed since the person agreed. */
    Stale,
    CatalogUnavailable,
    /** The list has no OpenRouter models yet: nothing can be verified. */
    CatalogCold,
    BaseMissing,
    UpstreamMismatch,
    /** The model does not offer the thinking level to keep. */
    VariantUnsupported,
    /** The route id is another entry, listed twice, switched off, or routes another model. */
    Conflict,
    /** The route writer refused ([PhoneRouteStatus.Failed.refusal] says why); nothing was written. */
    Refused,
    RestartFailed,
    /** The bounded wait ended before the server listed the route. */
    NotListed,
    SelectFailed,
    Cancelled,
}

/** ROUTE-07: a route registration's state, as the picker reads it. */
public sealed interface PhoneRouteStatus {
    public data object Idle : PhoneRouteStatus

    public data class Working(val stage: PhoneRouteStage) : PhoneRouteStatus

    /** The route is listed, verified and now the conversation's model at [variant]. */
    public data class Selected(val catalogId: String, val variant: String) : PhoneRouteStatus

    /** Written on this phone but not selected: the choice the conversation had stays. */
    public data class Pending(val catalogId: String, val problem: PhoneRouteProblem) : PhoneRouteStatus

    /** Nothing was written and nothing was selected. */
    public data class Failed(
        val problem: PhoneRouteProblem,
        val refusal: io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteRefusal? = null,
    ) : PhoneRouteStatus
}

/** One server slash command, safe for display. */
public data class ComposerCommand(val name: String, val description: String? = null)
