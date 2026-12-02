package io.github.eslamasabry.oc.protocol.overseer

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.security.AddressRules
import io.ktor.http.URLDecodeException
import io.ktor.http.decodeURLQueryComponent

/**
 * The mobile bearer token an Overseer pair link carries. It is sent as `Authorization: Bearer <token>` with no
 * exchange step, and the server can revoke it on its own. [toString] never shows it, so a pairing that reaches a log,
 * a crash report or a test failure message carries no secret.
 */
public class OverseerToken private constructor(
    /** The raw token, for the Authorization header and for the (later) secret store only. */
    public val secret: String,
) {
    override fun equals(other: Any?): Boolean = other is OverseerToken && other.secret == secret

    override fun hashCode(): Int = secret.hashCode()

    override fun toString(): String = "OverseerToken(redacted)"

    public companion object {
        /** RFC 6750 token68: the only characters a bearer token may carry, so it can never split a header. */
        private val TOKEN68 = Regex("""^[A-Za-z0-9\-._~+/]+=*$""")
        private const val MAX_LENGTH = 4096

        /** A token that may go into a header, or null. */
        public fun of(raw: String): OverseerToken? =
            raw.takeIf { it.length <= MAX_LENGTH && TOKEN68.matches(it) }?.let(::OverseerToken)
    }
}

/**
 * Where an Overseer answers: its origin plus an optional path prefix (no trailing slash), e.g. a reverse proxy's
 * `/overseer`. Every API path is appended to [baseUrl].
 */
public data class OverseerEndpoint(val origin: ServerOrigin, val basePath: String = "") {
    public val baseUrl: String get() = "$origin$basePath"
}

/** One paired Overseer: where it is and the token it gave this phone. */
public data class OverseerPairing(val endpoint: OverseerEndpoint, val token: OverseerToken)

/** Why a pair link was refused. Each becomes one plain sentence when the pairing screen exists. */
public enum class OverseerLinkProblem {
    /** Not `overseer://pair?…`, or its query could not be read. */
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
    public data class Paired(val pairing: OverseerPairing) : OverseerLinkResult

    public data class Refused(val problem: OverseerLinkProblem) : OverseerLinkResult
}

/**
 * Reads `overseer://pair?v=1&url=<percent-encoded base URL>&token=<bearer token>` (Overseer API v1). Pure: it opens
 * nothing and logs nothing. Unknown fields are ignored so a later server may add some; `v` must be exactly `1`.
 */
public object OverseerPairLink {
    private const val PREFIX = "overseer://pair"
    private val PATH = Regex("""^(/[A-Za-z0-9\-._~!$&'()*+,;=:@%]*)*$""")

    public fun parse(link: String): OverseerLinkResult {
        val text = link.trim()
        if (!text.startsWith(PREFIX, ignoreCase = true)) return refused(OverseerLinkProblem.NotAPairLink)
        val rest = text.substring(PREFIX.length).removePrefix("/")
        if (!rest.startsWith("?") || '#' in rest) return refused(OverseerLinkProblem.NotAPairLink)
        val fields = readQuery(rest.substring(1)) ?: return refused(OverseerLinkProblem.NotAPairLink)
        if (listOf("v", "url", "token").any { name -> fields.count { it.first == name } > 1 }) {
            return refused(OverseerLinkProblem.RepeatedField)
        }
        val byName = fields.toMap()
        if (byName["v"] != "1") return refused(OverseerLinkProblem.UnsupportedVersion)
        val url = byName["url"]?.takeIf { it.isNotEmpty() } ?: return refused(OverseerLinkProblem.MissingAddress)
        val endpoint =
            when (val read = endpoint(url)) {
                is EndpointRead.Ok -> read.endpoint
                is EndpointRead.Bad -> return refused(read.problem)
            }
        val raw = byName["token"]?.takeIf { it.isNotEmpty() } ?: return refused(OverseerLinkProblem.MissingToken)
        val token = OverseerToken.of(raw) ?: return refused(OverseerLinkProblem.BadToken)
        return OverseerLinkResult.Paired(OverseerPairing(endpoint, token))
    }

    private sealed interface EndpointRead {
        data class Ok(val endpoint: OverseerEndpoint) : EndpointRead

        data class Bad(val problem: OverseerLinkProblem) : EndpointRead
    }

    private fun endpoint(url: String): EndpointRead {
        if (url.any { it.isWhitespace() || it.isISOControl() }) return EndpointRead.Bad(OverseerLinkProblem.BadAddress)
        val origin =
            when (val checked = AddressRules.origin(url)) {
                is Outcome.Ok -> checked.value
                is Outcome.Failed -> {
                    val credentials = (checked.failure as? Failure.Refused)?.reason == RefusalReason.CredentialsInUrl
                    return EndpointRead.Bad(
                        if (credentials) OverseerLinkProblem.CredentialsInAddress else OverseerLinkProblem.BadAddress
                    )
                }
            }
        if (AddressRules.cleartextNeedsHttps(origin)) return EndpointRead.Bad(OverseerLinkProblem.NeedsHttps)
        // origin() refused a query and a fragment, so what follows the authority is the path alone.
        val afterScheme = url.substringAfter("://")
        val path = afterScheme.indexOf('/').let { if (it < 0) "" else afterScheme.substring(it) }.trimEnd('/')
        val segments = path.split('/').drop(1)
        if (!PATH.matches(path) || segments.any { it == "." || it == ".." || it.isEmpty() }) {
            return EndpointRead.Bad(OverseerLinkProblem.BadAddress)
        }
        return EndpointRead.Ok(OverseerEndpoint(origin, path))
    }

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

    private fun refused(problem: OverseerLinkProblem): OverseerLinkResult = OverseerLinkResult.Refused(problem)
}
