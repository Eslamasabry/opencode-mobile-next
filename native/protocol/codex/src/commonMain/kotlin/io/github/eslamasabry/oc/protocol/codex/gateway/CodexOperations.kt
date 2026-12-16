package io.github.eslamasabry.oc.protocol.codex.gateway

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.domain.ServerOperationsGateway
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelRef

/**
 * The Codex half of the gateway pair's operations: the model sheet's catalog and the starting model, both read fresh
 * from the app-server's `model/list` through [gateway] (its folder, lane and bounds). Everything else keeps the
 * interface defaults (Failure.Unavailable naming its capability): Codex offers no Project tab tools (B-AGENT-068).
 */
public class CodexOperations(private val gateway: CodexGateway) : ServerOperationsGateway {
    override suspend fun catalog(): Outcome<CatalogSnapshot> =
        when (val read = gateway.providers()) {
            is Outcome.Failed -> read
            is Outcome.Ok -> Outcome.Ok(codexCatalog(read.value))
        }

    /** The model the server marks default, when it marks a visible one; never a guessed model or effort. */
    override suspend fun chatDefaults(): Outcome<ChatDefaults> =
        when (val read = gateway.providers()) {
            is Outcome.Failed -> read
            is Outcome.Ok -> Outcome.Ok(
                ChatDefaults(model = read.value.defaultModelId?.let { ModelRef(CODEX_PROVIDER, it) }, agent = null),
            )
        }
}
