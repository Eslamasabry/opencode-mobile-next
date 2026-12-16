package io.github.eslamasabry.opencode_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The guest's etc/group names the `_ssh` system group that OpenSSH's package needs, once (issue #164). */
class GuestSystemGroupsTest {
    @Test fun `B-SETUP-047 the guest gets the _ssh system group once`() {
        val merged = GuestSystemGroups.merged("root:x:0:\nusers:x:100:\nsystemd-journal:x:101:")
        assertEquals("root:x:0:\nusers:x:100:\nsystemd-journal:x:101:\n_ssh:x:102:\n", merged)
        assertNull("not idempotent", GuestSystemGroups.merged(merged!!))
        assertNull(GuestSystemGroups.merged("root:x:0:\n_ssh:x:120:\n"))
        assertEquals("root:*::\n_ssh:!::\n", GuestSystemGroups.shadowMerged("root:*::\n"))
        assertNull(GuestSystemGroups.shadowMerged("_ssh:!::\n"))

        val rootfs = Files.createTempDirectory("rootfs").toFile()
        try {
            File(rootfs, "etc").mkdirs()
            File(rootfs, "etc/group").writeText("root:x:0:\n")
            File(rootfs, "etc/gshadow").writeText("root:*::\n")
            GuestSystemGroups.apply(rootfs)
            GuestSystemGroups.apply(rootfs)
            val group = File(rootfs, "etc/group").readLines().filter { it.startsWith("_ssh:") }
            assertEquals(listOf("_ssh:x:100:"), group)
            val shadow = File(rootfs, "etc/gshadow").readLines().filter { it.startsWith("_ssh:") }
            assertEquals(listOf("_ssh:!::"), shadow)
            assertFalse(File(rootfs, "etc/group.oc-new").exists())
            assertFalse(File(rootfs, "etc/gshadow.oc-new").exists())
            // No guest there yet: nothing happens and nothing throws.
            GuestSystemGroups.apply(File(rootfs, "missing"))
            assertFalse(File(rootfs, "missing").exists())
        } finally {
            rootfs.deleteRecursively()
        }
    }
}
