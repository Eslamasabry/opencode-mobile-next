package io.github.eslamasabry.oc.feature.files

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.model.FileNode
import io.github.eslamasabry.oc.engine.files.FileBody
import io.github.eslamasabry.oc.feature.files.presentation.FileActions
import io.github.eslamasabry.oc.feature.files.presentation.FilePhase
import io.github.eslamasabry.oc.feature.files.presentation.FileUi
import io.github.eslamasabry.oc.feature.files.presentation.FolderActions
import io.github.eslamasabry.oc.feature.files.presentation.FolderPhase
import io.github.eslamasabry.oc.feature.files.presentation.FolderUi
import io.github.eslamasabry.oc.feature.files.ui.FileScreen
import io.github.eslamasabry.oc.feature.files.ui.FolderScreen
import java.io.File
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class LooksCaptureTest {
    private val code = """
package io.github.eslamasabry.oc.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where the app sends a person after sign-in. */
class LoginRedirect(private val session: SessionStore) {
    private val target = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> get() = target

    fun remember(route: String) {
        // Never remember the login page itself, or sign-in loops forever.
        if (route.startsWith("/login")) return
        target.value = route
    }

    suspend fun afterSignIn(): String {
        val next = target.value ?: "/chats"
        target.value = null
        check(session.isSignedIn()) { "redirect before sign-in" }
        return next
    }
}
""".trimIndent()

    private class FileCalls : FileActions {
        val calls = mutableListOf<String>()

        override fun openLink(url: String) {
            calls += "openLink"
        }

        override fun confirmLink() {
            calls += "confirmLink"
        }

        override fun cancelLink() {
            calls += "cancelLink"
        }

        override fun back() {
            calls += "back"
        }

        override fun retry() {
            calls += "retry"
        }

        override fun ask() {
            calls += "ask"
        }

        override fun openWith() {
            calls += "openWith"
        }

        override fun save() {
            calls += "save"
        }

        override fun shareOnWifi() {
            calls += "share"
        }

        override fun stopSharing() {
            calls += "stop"
        }

        override fun closeShare() {
            calls += "close"
        }

        override fun dismissNotice() {}

        override fun pdfPage(index: Int) {}
    }

    @Test
    fun viewer() {
        val ui = FileUi(
            path = "src/main/kotlin/auth/LoginRedirect.kt",
            phase = FilePhase.Ready,
            body = FileBody.Code(code, "kotlin", truncated = false, line = null),
            canShare = true,
            canOpenWith = true,
            canSave = true,
            canAttach = true,
            canChooseWrap = true,
        )
        Looks.shoot("native-07-file-viewer") { FileScreen(ui, FileCalls()) }
    }

    private val bigApk =
        FileUi(
            path = "app/build/outputs/apk/release/app-release.apk",
            phase = FilePhase.Failed,
            failure = Failure.Media(MediaProblem.FileTooBig),
            canOpenLocal = true,
            canInstall = true,
        )

    /** Issue 166's pictures also go to the module's build folder, where the review pulls renders from. */
    private fun keep(vararg names: String) {
        val pictures = File("build/i166-save-and-add-phone").also { it.mkdirs() }
        for (name in names) for (tone in listOf("light", "dark")) {
            File(Looks.out, "$name-$tone.png").copyTo(File(pictures, "$name-$tone.png"), overwrite = true)
        }
    }

    /** Issue 166 (a): a too-big APK on this phone, before (Open with only) and after (Save to phone). */
    @Test
    fun saveToPhone() {
        Looks.shoot("i166-file-too-big-before") { FileScreen(bigApk, FileCalls()) }
        Looks.shoot("i166-file-too-big-after") {
            FileScreen(bigApk.copy(canSaveLocal = true), FileCalls())
        }
        Looks.shoot(
            "i166-file-too-big-menu-after",
            setup = { onNodeWithContentDescription("More actions").performClick() },
        ) { FileScreen(bigApk.copy(canSaveLocal = true), FileCalls()) }
        keep("i166-file-too-big-before", "i166-file-too-big-after", "i166-file-too-big-menu-after")
    }

    private object FolderCalls : FolderActions {
        override fun back() = Unit

        override fun retry() = Unit

        override fun open(node: FileNode) = Unit

        override fun toggleSourceFirst() = Unit

        override fun toggleHidden() = Unit

        override fun search(query: String) = Unit
    }

    private val folder =
        FolderUi(
            path = "",
            phase = FolderPhase.Ready,
            projectName = "my-app",
            entries =
                persistentListOf(
                    FileNode("app", "app", true),
                    FileNode("gradle", "gradle", true),
                    FileNode("README.md", "README.md", false),
                    FileNode("build.gradle.kts", "build.gradle.kts", false),
                ),
        )

    /** Issue 166 (b): the folder's ⋯ menu before and after Add from phone, then the added file's notice. */
    @Test
    fun addFromPhone() {
        val open: ComposeUiTest.() -> Unit = { onNodeWithContentDescription("More actions").performClick() }
        Looks.shoot("i166-folder-menu-before", setup = open) { FolderScreen(folder, FolderCalls) }
        Looks.shoot("i166-folder-menu-after", setup = open) {
            FolderScreen(folder.copy(canImportFromPhone = true), FolderCalls)
        }
        Looks.shoot("i166-folder-added-after") {
            FolderScreen(
                folder.copy(
                    canImportFromPhone = true,
                    addedFromPhone = "photo.jpg",
                    entries = folder.entries.toPersistentList().add(FileNode("photo.jpg", "photo.jpg", false)),
                ),
                FolderCalls,
            )
        }
        keep("i166-folder-menu-before", "i166-folder-menu-after", "i166-folder-added-after")
    }
}
