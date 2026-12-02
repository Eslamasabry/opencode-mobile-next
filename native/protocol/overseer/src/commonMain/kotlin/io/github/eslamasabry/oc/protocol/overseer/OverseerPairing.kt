package io.github.eslamasabry.oc.protocol.overseer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The mobile bearer token an Overseer pair link carries. It is sent as `Authorization: Bearer <token>` with no
 * exchange step, and the server can revoke it on its own. [toString] never shows it, so a pairing that reaches a log,
 * a crash report or a test failure message carries no secret.
 */
public class OverseerToken private constructor(private val secret: String) {
    /** The raw token, for the Authorization header inside this module only. */
    internal fun raw(): String = secret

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

/** One paired Overseer: where it is and the token it gave this phone. Not a data class so no secret leaks. */
public class OverseerPairing(
    public val endpoint: OverseerEndpoint,
    public val token: OverseerToken,
) {
    override fun equals(other: Any?): Boolean =
        other is OverseerPairing && other.endpoint == endpoint && other.token == token

    override fun hashCode(): Int = 31 * endpoint.hashCode() + token.hashCode()

    override fun toString(): String = "OverseerPairing(endpoint=$endpoint, token=$token)"
}

/**
 * Whether this phone is paired with an Overseer, in memory only. Foundation slice: nothing here is saved to disk or
 * shown, so a fresh holder (and every app start) is unpaired and [isOverseerPaired] is false until a link is accepted.
 */
public class OverseerPairState {
    private val current = MutableStateFlow<OverseerPairing?>(null)

    /** The accepted pairing, or null. */
    public val pairing: StateFlow<OverseerPairing?> = current.asStateFlow()

    /** The feature flag: false until a pair link is accepted, false again after [unpair]. */
    public val isOverseerPaired: Boolean
        get() = current.value != null

    /**
     * Reads [link] and, when it is a valid pair link, replaces any earlier pairing with it. A refused link changes
     * nothing: an existing pairing stays.
     */
    public fun pair(link: String): OverseerLinkResult =
        OverseerPairLink.parse(link).also { result ->
            if (result is OverseerLinkResult.Paired) current.value = result.pairing
        }

    /** Forgets the pairing. The token is revoked on the Overseer itself; this only drops the phone's copy. */
    public fun unpair() {
        current.value = null
    }

    override fun toString(): String = "OverseerPairState(paired=$isOverseerPaired)"
}
