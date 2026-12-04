package io.github.eslamasabry.oc.feature.servers.presentation

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.connection.SavedServer
import io.github.eslamasabry.oc.feature.servers.pairing.PairingCheck
import io.github.eslamasabry.oc.feature.servers.pairing.PairingFill
import io.github.eslamasabry.oc.feature.servers.pairing.PairingProblem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Credentials and editable field values deliberately never enter observable screen state. */
public data class ServersUi(
    val servers: ImmutableList<SavedServer> = persistentListOf(),
    val rows: ServerRowsState = ServerRowsState(),
    val busy: Boolean = false,
    val connectionCheckAvailable: Boolean = false,
    val connectionCheck: ConnectionCheckUi? = null,
    val lastChecks: Map<ProfileId, ServerLastCheck> = emptyMap(),
    val readSharing: Map<ProfileId, ServerReadSharingUi> = emptyMap(),
    val monitoring: Map<ProfileId, ServerMonitorUi> = emptyMap(),
    val newConversation: Boolean = false,
    val cleartextAllowed: Boolean = false,
    val issue: ServerIssue? = null,
    val failure: Failure? = null,
    /** s23-oc1move: the saved server whose connect said it runs OpenCode 1; the notice offers its update guide. */
    val openCode1: ProfileId? = null,
    /** The server whose saved password or token was refused or could not be read: its form is the way forward. */
    val signIn: ProfileId? = null,
    /** App-authored validation fact only; no input or credentials are retained. */
    val addressProblem: io.github.eslamasabry.oc.engine.runtime.messages.SetupMessage.Known? = null,
    val savedGeneration: Int = 0,
    /**
     * Ticks when a pairing code or share link waits in the inbox (PREVIEW-QR); the form takes it
     * once.
     */
    val pairingArrival: Int = 0,
    val pairingProblem: PairingProblem? = null,
    val pairingChecks: ImmutableList<PairingCheck> = persistentListOf(),
) {
    public fun lastCheckFor(server: SavedServer): ServerLastCheck? =
        lastChecks[server.id]?.takeIf { it.address == server.address }
}

public enum class ServerIssue {
    InputRequired,
    SaveFailed,
    ConnectFailed,
    CreateFailed,
    RemoveFailed,
    Connected,
    /** B-177: plain HTTP to a public address; the person must use HTTPS. */
    HttpsRequired,
}

public interface ServersActions {
    public fun setReadSharing(id: ProfileId, enabled: Boolean) {}

    public fun checkConnection(id: ProfileId) {}

    public fun closeConnectionCheck() {}

    public fun openAccount(id: ProfileId) {}

    public fun moveQueued(id: ProfileId) {}

    public fun edit(id: ProfileId?) {}

    public fun settings(id: ProfileId) {}

    /**
     * Opt in to background monitoring from the server row (ANDR-2). Wi-Fi only and check-in are
     * shared rules in Settings › Notifications, as in Flutter (`SharedNotifyRules.applyTo`).
     */
    public fun monitor(id: ProfileId, enabled: Boolean) {}

    public fun back()

    public fun allowCleartext(allowed: Boolean, address: String)

    public fun save(name: String, address: String, username: String, password: String)

    public fun connect(id: ProfileId)

    public fun create(id: ProfileId)

    public fun remove(id: ProfileId)

    /** Settings › Agents (agents on this phone and on Paseo computers). */
    public fun openAgents() {}

    /** Report a problem from the root page's ⋯ (Dart servers_state.dart:100-105), where Settings is not reachable yet. */
    public fun reportProblem() {}

    /** Opens the pairing scanner (PREVIEW-QR). */
    public fun scanPairing() {}

    /**
     * Pasted text: a pairing code or a share link fills the form; anything else is a plain problem.
     */
    public fun pastePairing(text: String?) {}

    /** The waiting pairing, once; it carries the password, so it never enters [ServersUi]. */
    public fun takePairing(): PairingFill? = null

    /**
     * The unsaved password, kept in memory only while the form is under another page (never saved
     * state).
     */
    public fun holdPassword(text: String) {}

    /** What [holdPassword] kept; empty when nothing was typed. */
    public fun heldPassword(): String = ""

    /** The server's scheduled prompts (:feature:schedules). */
    public fun openSchedules(id: ProfileId) {}

    /** Usage and cost this connected server reports (unit P12-SEARCH-USAGE). */
    public fun openUsage(id: ProfileId) {}

    /** Usage › Plans across every connection (:feature:plans, unit P12-BUILD-INTEGRATIONS-B). */
    public fun openPlans() {}

    public fun openSetup(id: ProfileId) {}

    /** s23-oc1move: the guided update of a computer still on OpenCode 1 (SetupRoute.UpdateComputer). */
    public fun openUpdateGuide(id: ProfileId) {}

    /** STATE: the setup inspection page (SetupRoute.Home). */
    public fun openStateSetup(id: ProfileId) {}

    /** STATE: the offline demo conversation. */
    public fun tryOffline() {}

    public fun openConnectorCatalog(id: ProfileId) {}

    public fun openSetupReview(id: ProfileId) {}

    public fun openAgentTools(id: ProfileId) {}

    public fun openMonitor(id: ProfileId) {}

    public fun openCodexProbe() {}
}

/** Visible only on a host that can close a live saved connection. */
public interface ServerDisconnectActions {
    public val disconnectSupported: Boolean

    public fun disconnect(id: ProfileId)
}
