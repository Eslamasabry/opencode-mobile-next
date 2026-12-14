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
)

/** One server slash command, safe for display. */
public data class ComposerCommand(val name: String, val description: String? = null)
