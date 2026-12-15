package io.github.eslamasabry.opencode_mobile.desktop

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopWorkspaceTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun bindsOnlyRealProjectFolders() {
        val project = files.newFolder("projects", "my app")
        val outside = files.newFolder("private")
        Files.createSymbolicLink(File(project, "link").toPath(), outside.toPath())
        fun resolve(path: String) = DesktopWorkspace.resolve(files.root, "/root/projects/$path")
        assertEquals(project, resolve("my app"))
        for (path in listOf("", "../private", "my app/link", "my app/..", "my app:/root", "missing")) {
            assertThrows(IllegalArgumentException::class.java) { resolve(path) }
        }
    }
}
