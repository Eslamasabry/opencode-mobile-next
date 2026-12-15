package io.github.eslamasabry.oc.feature.linux.presentation

import io.github.eslamasabry.oc.engine.runtime.storage.LinuxLocalStorage

/** Optional platform action. A null project always opens the desktop with its own home only. */
public interface LinuxDesktopEntry {
    public val title: String
    public val detail: String
    public val folderTitle: String

    public fun open(project: String? = null)
}

/** UI eligibility only. The native receiver must verify the actual directory before binding it. */
public fun isDesktopProject(path: String): Boolean =
    path.startsWith("${LinuxLocalStorage.PROJECTS}/") &&
        path == LinuxLocalStorage.normalize(path) &&
        ':' !in path &&
        path.split('/').none { it.startsWith('.') }
