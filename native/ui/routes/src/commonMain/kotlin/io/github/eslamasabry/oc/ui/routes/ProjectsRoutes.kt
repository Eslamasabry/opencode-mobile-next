package io.github.eslamasabry.oc.ui.routes

import io.github.eslamasabry.oc.core.common.ids.ProfileId
import kotlinx.serialization.Serializable

/**
 * Owned by the :feature:projects agent (P12). The projects picker and one project's page. A project
 * is a folder on the server, named by its absolute path (plan 07 §2.2 `ProjectDir`; held as a
 * String until that value class lands in :core:model).
 */
@Serializable
public sealed interface ProjectsRoute : AppRoute {
    /**
     * "Projects": New project, Open a folder, Opened before, then this server's projects. Null =
     * active server. [browsePhone] (issue 187): the home's granted Phone storage row opens the page on This phone's
     * folder browser, once, only when [profile] is live and can open this phone's folders. Saved routes without it
     * decode as before (off).
     */
    @Serializable
    public data class Picker(val profile: ProfileId? = null, val browsePhone: Boolean = false) : ProjectsRoute

    /**
     * B-182 "Open a project" from the home's project chip: where the project is (each connected server), that
     * server's projects, then its folders, with New folder, Clone a repository and Type a path.
     */
    @Serializable public data object Open : ProjectsRoute

    /** One project: New conversation here, its conversations, and "In other projects". */
    @Serializable
    public data class Project(
        val profile: ProfileId,
        val directory: String,
        val initialTask: String = "",
        val autoStartIsolated: Boolean = false,
        val taskProvider: String? = null,
        val taskModel: String? = null,
        val taskAgent: String? = null,
        val initialWorkspace: Boolean = false,
    ) : ProjectsRoute
}
