package io.github.eslamasabry.oc.protocol.codex.gateway

import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.CatalogVariant
import io.github.eslamasabry.oc.core.model.ProvidersResponse
import io.github.eslamasabry.oc.protocol.codex.boolOrNull
import io.github.eslamasabry.oc.protocol.codex.stringOrNull
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The direct Codex model catalog: app-server `model/list` entries in the shared catalog contract
 * (ProviderInfo.modelData, then CatalogSnapshot), the shape Paseo's thinking options use. Only bounded, safe fields
 * cross: the exact wire model id, a display name, the model's own default flag and its advertised reasoning efforts
 * (ids verbatim, in server order, the default only when it is one of them). Descriptions, upgrade hints and every
 * other server field stay behind; no model name or effort is known in advance.
 */

/** The one provider row a Codex app-server's models sit under. */
internal const val CODEX_PROVIDER: String = "codex"

private const val MAX_EFFORTS = 32
private const val MAX_NAME = 256
private val EFFORT_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
private val NAME_CONTROL = Regex("[\\x00-\\x1f\\x7f]")
private val DEFAULT_OPTION = JsonObject(mapOf("isDefault" to JsonPrimitive(true)))
private val NO_OPTIONS = JsonObject(emptyMap())

/** One visible `model/list` entry's safe data; [id] is its exact wire model id. Bad optional fields drop alone. */
internal fun codexModelData(id: String, model: JsonObject): JsonObject {
    val fields = linkedMapOf<String, JsonElement>(
        "id" to JsonPrimitive(id),
        "name" to JsonPrimitive(codexModelName(id, model)),
    )
    if (model["isDefault"].boolOrNull() == true) fields["isDefault"] = JsonPrimitive(true)
    val variants = codexEffortVariants(model)
    if (variants.isNotEmpty()) {
        fields["variants"] = JsonObject(variants)
        fields["capabilities"] = JsonObject(mapOf("reasoning" to JsonPrimitive(true)))
    }
    return JsonObject(fields)
}

private fun codexModelName(id: String, model: JsonObject): String =
    model["displayName"].stringOrNull()?.trim()
        ?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME && !NAME_CONTROL.containsMatchIn(it) }
        ?: id

/** The advertised efforts in server order, each once; only an advertised default is marked. */
private fun codexEffortVariants(model: JsonObject): Map<String, JsonObject> {
    val listed = model["supportedReasoningEfforts"] as? JsonArray ?: return emptyMap()
    val ids = LinkedHashSet<String>()
    for (raw in listed.take(MAX_EFFORTS)) {
        val effort = (raw as? JsonObject)?.get("reasoningEffort").stringOrNull() ?: continue
        if (EFFORT_ID.matches(effort)) ids += effort
    }
    val default = model["defaultReasoningEffort"].stringOrNull()?.takeIf { it in ids }
    return ids.associateWith { if (it == default) DEFAULT_OPTION else NO_OPTIONS }
}

/** The model sheet's catalog of what [CodexGateway.providers] read: names, reasoning and thinking levels. */
internal fun codexCatalog(providers: ProvidersResponse): CatalogSnapshot =
    CatalogSnapshot(
        providers = providers.providers
            .map { CatalogProvider(it.id, it.name, enabled = true, integrationId = null) }
            .toImmutableList(),
        models = providers.providers
            .flatMap { provider ->
                provider.modelIds.map { id -> codexCatalogModel(provider.id, id, provider.modelData[id]) }
            }
            .toImmutableList(),
        agents = persistentListOf(),
    )

private fun codexCatalogModel(providerId: String, id: String, data: JsonObject?): CatalogModel {
    val variants = (data?.get("variants") as? JsonObject).orEmpty()
    return CatalogModel(
        id = id,
        providerId = providerId,
        name = data?.get("name").stringOrNull() ?: id,
        family = null,
        enabled = true,
        status = "unknown",
        contextLimit = 0,
        outputLimit = 0,
        reasoning = (data?.get("capabilities") as? JsonObject)?.get("reasoning").boolOrNull() == true,
        attachments = false,
        tools = true,
        variants = variants.mapNotNull { (effort, options) ->
            (options as? JsonObject)?.let { CatalogVariant(effort, disabled = false, options = it) }
        }.toImmutableList(),
        cost = null,
        releasedAtMs = null,
    )
}
