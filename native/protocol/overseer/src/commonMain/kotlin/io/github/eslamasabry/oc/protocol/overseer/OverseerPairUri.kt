package io.github.eslamasabry.oc.protocol.overseer

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.security.AddressRules
import io.ktor.http.URLDecodeException
import io.ktor.http.decodeURLQueryComponent

/**
 * Where an Overseer answers: its origin plus an optional path prefix (no trailing slash), e.g. a reverse proxy's
 * `/overseer`. Every API path is appended to [baseUrl].
 */
public data class OverseerEndpoint(val origin: ServerOrigin, val basePath: String = "") {
    public val baseUrl: String
        get() = "$origin$basePath"
}

/** Why a pair link was refused. Each becomes one plain sentence when the pairing screen exists. */
public enum class OverseerLinkProblem {
    /** Not `overseer://pair?…`, too long, or its query could not be read. */
    NotAPairLink,

    /** `v` is missing or is not `1`. */
    UnsupportedVersion,

    /** A field appears twice, so which one is meant is unclear. */
    RepeatedField,

    /** No `url`. */
    MissingAddress,

    /** `url` is not an http or https base URL with a host (file:, javascript:, a query or fragment, …). */
    BadAddress,

    /** `url` carries a user name or password. */
    CredentialsInAddress,

    /** `http://` to a host on the public internet: only this device, a LAN or Tailscale may use plain HTTP. */
    NeedsHttps,

    /** No `token`. */
    MissingToken,

    /** `token` holds characters a bearer token cannot carry. */
    BadToken,
}

/** The verdict on a scanned or pasted pair link. */
public sealed interface OverseerLinkResult {
    public class Paired(public val pairing: OverseerPairing) : OverseerLinkResult {
        override fun equals(other: Any?): Boolean = other is Paired && other.pairing == pairing

        override fun hashCode(): Int = pairing.hashCode()

        override fun toString(): String = "Paired(pairing=$pairing)"
    }

    public data class Refused(val problem: OverseerLinkProblem) : OverseerLinkResult
}

/**
 * Reads `overseer://pair?v=1&url=<percent-encoded base URL>&token=<bearer token>` (Overseer API v1). Pure: it opens
 * nothing and logs nothing. Unknown fields are ignored so a later server may add some; `v` must be exactly `1`.
 */
public object OverseerPairLink {
    private const val PREFIX = "overseer://pair"

    /** The longest link read at all; a longer one is refused before any parsing. */
    public const val MAX_LINK_LENGTH: Int = 8192
    private val PATH = Regex("""^(/[A-Za-z0-9\-._~!$&'()*+,;=:@%]*)*$""")
    private val BAD_SEGMENTS = setOf("", ".", "..")

    public fun parse(link: String): OverseerLinkResult {
        val text = link.trim()
        if (text.length > MAX_LINK_LENGTH) return OverseerLinkResult.Refused(OverseerLinkProblem.NotAPairLink)
        val query = extractQuery(text)
        val fields = query?.let(::readQuery)
        return when {
            fields == null -> OverseerLinkResult.Refused(OverseerLinkProblem.NotAPairLink)
            hasRepeatedField(fields) -> OverseerLinkResult.Refused(OverseerLinkProblem.RepeatedField)
            else -> validateFields(fields.toMap())
        }
    }

    private fun extractQuery(text: String): String? {
        if (!text.startsWith(PREFIX, ignoreCase = true)) return null
        val rest = text.substring(PREFIX.length).removePrefix("/")
        return if (rest.startsWith("?") && '#' !in rest) rest.substring(1) else null
    }

    private fun hasRepeatedField(fields: List<Pair<String, String>>): Boolean =
        fields.groupBy { it.first }.any { it.value.size > 1 }

    private fun validateFields(byName: Map<String, String>): OverseerLinkResult {
        val url = byName["url"]?.takeIf { it.isNotEmpty() }
        val rawToken = byName["token"]?.takeIf { it.isNotEmpty() }
        return when {
            byName["v"] != "1" -> OverseerLinkResult.Refused(OverseerLinkProblem.UnsupportedVersion)
            url == null -> OverseerLinkResult.Refused(OverseerLinkProblem.MissingAddress)
            else -> buildPairing(url, rawToken)
        }
    }

    private fun buildPairing(url: String, rawToken: String?): OverseerLinkResult =
        when (val read = parseEndpoint(url)) {
            is EndpointRead.Bad -> OverseerLinkResult.Refused(read.problem)
            is EndpointRead.Ok -> {
                val token = rawToken?.let(OverseerToken::of)
                when {
                    rawToken == null -> OverseerLinkResult.Refused(OverseerLinkProblem.MissingToken)
                    token == null -> OverseerLinkResult.Refused(OverseerLinkProblem.BadToken)
                    else -> OverseerLinkResult.Paired(OverseerPairing(read.endpoint, token))
                }
            }
        }

    private sealed interface EndpointRead {
        data class Ok(val endpoint: OverseerEndpoint) : EndpointRead

        data class Bad(val problem: OverseerLinkProblem) : EndpointRead
    }

    private fun parseEndpoint(url: String): EndpointRead {
        val hasControl = url.any { it.isWhitespace() || it.isISOControl() }
        if (hasControl) return EndpointRead.Bad(OverseerLinkProblem.BadAddress)
        return when (val checked = AddressRules.origin(url)) {
            is Outcome.Failed -> EndpointRead.Bad(originProblem(checked.failure))
            is Outcome.Ok -> checkOriginAndPath(url, checked.value)
        }
    }

    private fun originProblem(failure: Failure): OverseerLinkProblem =
        if ((failure as? Failure.Refused)?.reason == RefusalReason.CredentialsInUrl) {
            OverseerLinkProblem.CredentialsInAddress
        } else {
            OverseerLinkProblem.BadAddress
        }

    private fun checkOriginAndPath(url: String, origin: ServerOrigin): EndpointRead {
        val afterScheme = url.substringAfter("://")
        val slash = afterScheme.indexOf('/')
        val path = if (slash < 0) "" else afterScheme.substring(slash).trimEnd('/')
        return when {
            AddressRules.cleartextNeedsHttps(origin) -> EndpointRead.Bad(OverseerLinkProblem.NeedsHttps)
            !isValidBasePath(path) -> EndpointRead.Bad(OverseerLinkProblem.BadAddress)
            else -> EndpointRead.Ok(OverseerEndpoint(origin, path))
        }
    }

    private fun isValidBasePath(path: String): Boolean =
        PATH.matches(path) && path.split('/').drop(1).none { it in BAD_SEGMENTS }

    /** `name=value` pairs, decoded as a form query (`+` is a space); null when a part cannot be decoded. */
    private fun readQuery(query: String): List<Pair<String, String>>? =
        try {
            query.split('&').filter { it.isNotEmpty() }.map { part ->
                val name = part.substringBefore('=')
                val value = part.substringAfter('=', missingDelimiterValue = "")
                name.decodeURLQueryComponent(plusIsSpace = true) to value.decodeURLQueryComponent(plusIsSpace = true)
            }
        } catch (_: URLDecodeException) {
            null
        }
}
