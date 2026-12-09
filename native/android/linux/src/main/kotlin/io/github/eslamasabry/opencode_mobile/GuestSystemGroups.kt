package io.github.eslamasabry.opencode_mobile

import java.io.File

/**
 * Names the `_ssh` system group in the guest's /etc/group and /etc/gshadow when it is missing (issue #164). On a
 * phone where the setup shell is not root, OpenSSH's package cannot add that group itself, so its install fails;
 * seeding it up front lets the install go on. Runs on every guest launch; idempotent and best effort.
 */
object GuestSystemGroups {
    private const val NAME = "_ssh"
    private const val FIRST_SYSTEM_GID = 100
    private const val LAST_SYSTEM_GID = 999

    /**
     * [groupFile] with an `_ssh` line at the lowest free system group id, or null when the group is already named
     * (or no system id is free). Keeps a last line that lacks its newline from swallowing the new one.
     */
    fun merged(groupFile: String): String? {
        if (named(groupFile)) return null
        val used = groupFile.lineSequence().mapNotNull { it.split(':').getOrNull(2)?.toIntOrNull() }.toSet()
        return (FIRST_SYSTEM_GID..LAST_SYSTEM_GID).firstOrNull { it !in used }
            ?.let { appended(groupFile, "$NAME:x:$it:\n") }
    }

    /** [gshadowFile] with an `_ssh` line, or null when it already has one. */
    fun shadowMerged(gshadowFile: String): String? =
        if (named(gshadowFile)) null else appended(gshadowFile, "$NAME:!::\n")

    /** Best effort: a failure here must never stop a shell from starting. */
    fun apply(rootfs: File) {
        try {
            val group = File(rootfs, "etc/group")
            if (!group.isFile) return
            merged(group.readText())?.let { replace(group, it) }
            val gshadow = File(rootfs, "etc/gshadow")
            if (gshadow.isFile) shadowMerged(gshadow.readText())?.let { replace(gshadow, it) }
        } catch (_: Exception) {
            // Best effort: the guest keeps its files as they were.
        }
    }

    private fun named(file: String): Boolean = file.lineSequence().any { it.substringBefore(':') == NAME }

    private fun appended(file: String, line: String): String {
        val lead = if (file.isEmpty() || file.endsWith("\n")) "" else "\n"
        return file + lead + line
    }

    private fun replace(file: File, updated: String) {
        val staged = File(file.parentFile, "${file.name}.oc-new")
        staged.writeText(updated)
        if (!staged.renameTo(file)) {
            staged.delete()
            file.writeText(updated)
        }
    }
}
