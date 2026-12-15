package io.github.eslamasabry.opencode_mobile.desktop

import java.io.File
import java.nio.file.Files

/** Bind a single existing project, never the guest home, a symlink or a PRoot option. */
internal object DesktopWorkspace {
    fun resolve(files: File, guest: String): File {
        val prefix = "/root/projects/"
        require(guest.startsWith(prefix))
        val parts = guest.removePrefix(prefix).split('/')
        val projects = File(files, "projects")
        require(!Files.isSymbolicLink(projects.toPath()))
        var at = projects
        for (part in parts) {
            require(part.isNotEmpty() && !part.startsWith('.') && part.none { it == ':' || it == '\\' || it.isISOControl() })
            at = File(at, part)
            require(!Files.isSymbolicLink(at.toPath()) && at.isDirectory)
        }
        require(at.canonicalFile.toPath().startsWith(projects.canonicalFile.toPath()))
        return at
    }
}
