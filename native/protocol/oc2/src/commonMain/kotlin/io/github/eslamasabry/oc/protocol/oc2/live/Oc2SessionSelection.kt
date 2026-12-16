package io.github.eslamasabry.oc.protocol.oc2.live

import io.github.eslamasabry.oc.core.model.CatalogAgent
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogVariant
import io.github.eslamasabry.oc.core.model.ModelCost
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ServerLocation
import io.github.eslamasabry.oc.core.model.SessionSelection
import io.github.eslamasabry.oc.protocol.oc2.wire.EmptyObject
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2AgentInfo
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2ModelInfo
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2ModelRef
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2ProviderInfo
import io.github.eslamasabry.oc.protocol.oc2.wire.nonBlank
import io.github.eslamasabry.oc.protocol.oc2.wire.obj
import io.github.eslamasabry.oc.protocol.oc2.wire.str
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Immutable canonical catalog IDs observed for one gateway scope revision, split by enabled state.
 * Only canonical `(providerId, catalogId)` pairs are recorded — never upstream `modelID`, labels,
 * or suffixes.
 */
internal data class CatalogModelEvidence(
    val enabled: ImmutableSet<ModelRef>,
    val disabled: ImmutableSet<ModelRef>,
) {
    fun containsExact(model: ModelRef): Boolean = model in enabled || model in disabled
}

/**
 * Per-gateway holder for [CatalogModelEvidence], scoped to a gateway's `scopeRevision` and
 * location, and guarded against stale or out-of-order catalog completions.
 */
internal class CatalogModelEvidenceStore {
    private data class State(
        val nextSeq: Long = 0L,
        val activeSeq: Long = 0L,
        val scopeRevision: Long? = null,
        val location: ServerLocation? = null,
        val evidence: CatalogModelEvidence? = null,
    )

    private val state = MutableStateFlow(State())

    /** Starts a catalog load, immediately invalidating prior evidence and advancing the active seq. */
    fun beginLoad(scopeRevision: Long, location: ServerLocation): Long =
        state
            .updateAndGet { current ->
                val seq = current.nextSeq + 1
                State(
                    nextSeq = seq,
                    activeSeq = seq,
                    scopeRevision = scopeRevision,
                    location = location,
                    evidence = null,
                )
            }
            .activeSeq

    /** Publishes [models] only when [loadSeq] is still active for the same open scope and location. */
    fun publish(
        loadSeq: Long,
        models: List<CatalogModel>,
        scopeRevision: Long,
        location: ServerLocation,
        closed: Boolean,
    ) {
        if (closed) return
        val evidence = Oc2SessionSelection.catalogModelEvidence(models)
        state.update { current ->
            val matches =
                current.activeSeq == loadSeq &&
                    current.scopeRevision == scopeRevision &&
                    current.location == location
            if (matches) current.copy(evidence = evidence) else current
        }
    }

    /** Invalidates cached evidence and supersedes any in-flight load. */
    fun invalidate() {
        state.update { current ->
            val seq = current.nextSeq + 1
            State(nextSeq = seq, activeSeq = seq)
        }
    }

    /** Current evidence for [scopeRevision] and [location], or null when closed, cold, or mismatched. */
    fun current(
        scopeRevision: Long,
        location: ServerLocation,
        closed: Boolean,
    ): CatalogModelEvidence? =
        if (closed) {
            null
        } else {
            val snapshot = state.value
            val matches = snapshot.scopeRevision == scopeRevision && snapshot.location == location
            if (matches) snapshot.evidence else null
        }
}

/**
 * Session selection and catalog mapping for the stable 2.2.5 contract (ports of the Flutter api2
 * mappers in gateway_mappers.dart). The server stores "no variant" as the string "default"; the
 * app's convention is the empty string, and an empty variant is never sent back on the wire.
 */
internal object Oc2SessionSelection {
    /** null / "" / "default" all mean: no variant (B-PROTO-018). */
    fun variant(wire: String?): String =
        when (wire) {
            null,
            "",
            "default" -> ""
            else -> wire
        }

    /** The variant that rides the wire body, or null when the key must be omitted. */
    fun sendableVariant(variant: String): String? = variant(variant).takeIf { it.isNotEmpty() }

    /**
     * What the conversation will use next, straight from a session read: a session that arrives
     * without a model or agent carries the server's actual default, so both are known even absent.
     */
    fun selection(model: Oc2ModelRef?, agent: String?): SessionSelection =
        SessionSelection(
            model = model?.let { ModelRef(it.providerID, it.id) },
            variant = variant(model?.variant),
            agent = agent,
            modelKnown = true,
            agentKnown = true,
        )

    /** Builds immutable canonical ID evidence from mapped catalog models. */
    fun catalogModelEvidence(models: List<CatalogModel>): CatalogModelEvidence {
        val enabled = mutableSetOf<ModelRef>()
        val all = mutableSetOf<ModelRef>()
        for (model in models) {
            val ref = ModelRef(model.providerId, model.id)
            all += ref
            if (model.enabled) enabled += ref
        }
        return CatalogModelEvidence(
            enabled = enabled.toImmutableSet(),
            disabled = (all - enabled).toImmutableSet(),
        )
    }

    /**
     * Resolves the wire `model.id` for `POST /session/{id}/model`: an exact canonical
     * `(providerId, id)` present in [catalogEvidence] (enabled or disabled) is sent verbatim even
     * when self-prefixed; otherwise a single leading `providerId/` prefix is stripped for legacy
     * compatibility.
     */
    fun resolveWireModelId(model: ModelRef, catalogEvidence: CatalogModelEvidence? = null): String {
        val provider = model.providerId
        val id = model.modelId
        val hasOwnPrefix =
            provider.isNotEmpty() && id.startsWith("$provider/") && id.length > provider.length + 1
        return when {
            !hasOwnPrefix -> id
            catalogEvidence != null && catalogEvidence.containsExact(model) -> id
            else -> id.substring(provider.length + 1)
        }
    }

    /**
     * `POST /session/{id}/model` body: `{model:{id, providerID, variant?}}`, variant omitted when
     * empty.
     */
    fun modelBody(
        model: ModelRef,
        variant: String,
        catalogEvidence: CatalogModelEvidence? = null,
    ): JsonObject = buildJsonObject {
        put(
            "model",
            buildJsonObject {
                put("id", resolveWireModelId(model, catalogEvidence))
                put("providerID", model.providerId)
                sendableVariant(variant)?.let { put("variant", it) }
            },
        )
    }

    /**
     * The id the app selects, sends and compares a model by: the server's own row id, peeled of its
     * own provider prefix.
     */
    fun catalogModelId(model: Oc2ModelInfo): String {
        val provider = model.providerID
        if (
            !provider.isNullOrEmpty() &&
                model.id.startsWith("$provider/") &&
                model.id.length > provider.length + 1
        )
            return model.id.substring(provider.length + 1)
        return model.id
    }

    /**
     * A mode's name, told apart from its base model: "Name · mode" unless the name already carries
     * the mode.
     */
    private fun catalogModelName(model: Oc2ModelInfo): String {
        val id = catalogModelId(model)
        val name = model.name ?: id
        val base = model.modelID ?: return name
        if (base == id || !id.startsWith("$base-")) return name
        val mode = id.substring(base.length + 1)
        return if (name.lowercase().contains(mode.lowercase())) name else "$name · $mode"
    }

    /**
     * Safe display metadata only: no raw provider config is kept or returned (mapApi2CatalogModel).
     */
    fun catalogModel(model: Oc2ModelInfo): CatalogModel =
        CatalogModel(
            id = catalogModelId(model),
            providerId = model.providerID ?: "",
            name = catalogModelName(model),
            family = model.family,
            enabled = model.enabled,
            status = model.status ?: "unknown",
            contextLimit = (model.limit.context ?: 0L).toInt(),
            outputLimit = (model.limit.output ?: 0L).toInt(),
            reasoning = false,
            attachments = model.capabilities.input.any { it != "text" },
            tools = model.capabilities.tools,
            variants = catalogVariants(model).toImmutableList(),
            cost =
                model.baseCost?.let {
                    ModelCost(it.input, it.output, it.cacheRead, it.cacheWrite)
                },
            releasedAtMs = model.released?.takeIf { it > 0 },
            upstreamModelId =
                (if (model.raw.isNotEmpty()) model.raw.nonBlank("modelID") else model.modelID)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
        )

    private fun catalogVariants(model: Oc2ModelInfo): List<CatalogVariant> =
        when (val raw = model.raw["variants"]) {
            is JsonArray ->
                raw.mapNotNull { row ->
                    val obj = row as? JsonObject ?: return@mapNotNull null
                    CatalogVariant(
                        id = obj.str("id") ?: return@mapNotNull null,
                        disabled = false,
                        options = obj.obj("settings") ?: EmptyObject,
                    )
                }
            else -> emptyList()
        }

    fun catalogProvider(provider: Oc2ProviderInfo): CatalogProvider =
        CatalogProvider(
            id = provider.id,
            name = provider.name ?: provider.id,
            enabled = provider.activation != "disabled",
            integrationId = provider.integrationID,
        )

    fun catalogAgent(agent: Oc2AgentInfo): CatalogAgent =
        CatalogAgent(
            id = agent.id,
            mode = agent.mode ?: "primary",
            description = agent.description,
            hidden = agent.hidden,
            maxSteps = null,
            color = agent.color,
            model = agent.model?.let { "${it.providerID}/${it.id}" },
        )

    /**
     * `GET /model/default` row to a bare ref; a row without a provider id names no default. The id
     * is the catalog row's own ([catalogModelId]): a mode row (`gpt-5-high` over base `gpt-5`) is
     * its own choice, so the default must name the row the picker shows, never the base `modelID`.
     */
    fun defaultModelRef(info: Oc2ModelInfo?): ModelRef? {
        if (info == null) return null
        val provider = info.providerID ?: return null
        return ModelRef(provider, catalogModelId(info))
    }
}
