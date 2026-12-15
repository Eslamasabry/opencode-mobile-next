package io.github.eslamasabry.oc.feature.linux.presentation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinuxDesktopEntryTest {
    @Test
    fun `B-LINUX-016 desktop sharing is offered only for a specific project folder`() {
        assertTrue(isDesktopProject("/root/projects/My work"))
        assertTrue(isDesktopProject("/root/projects/example/src"))
        for (
            path in
                listOf(
                    "/",
                    "/root",
                    "/root/projects",
                    "/root/projects/",
                    "/root/projects-private/example",
                    "/root/projects/../.config",
                    "/root/projects//example",
                    "/root/projects/./example",
                    "/root/projects/.secrets",
                    "/root/projects/repo:other",
                    "/root/projects/name\n",
                    "projects/example",
                )
        ) {
            assertFalse(isDesktopProject(path), path)
        }
    }
}
