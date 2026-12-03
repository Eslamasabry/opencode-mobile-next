package io.github.eslamasabry.oc.feature.search

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.eslamasabry.oc.core.model.LanguageServiceHealth
import io.github.eslamasabry.oc.feature.search.presentation.ProjectHealthActions
import io.github.eslamasabry.oc.feature.search.presentation.ProjectHealthSnapshot
import io.github.eslamasabry.oc.feature.search.presentation.ProjectHealthUi
import io.github.eslamasabry.oc.feature.search.ui.ProjectHealthScreen
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import kotlin.test.Test
import kotlinx.collections.immutable.persistentListOf

@OptIn(ExperimentalTestApi::class)
class ProjectHealthRowsTest {
    private object Actions : ProjectHealthActions {
        override fun back() = Unit

        override fun refresh() = Unit
    }

    @Test
    fun `B-NAV-081 project health shows both roots of a language service with a repeated ID`() = runComposeUiTest {
        val languages =
            persistentListOf(
                LanguageServiceHealth("typescript", "TypeScript", "/work/client", "ready"),
                LanguageServiceHealth("typescript", "TypeScript", "/work/server", "ready"),
            )
        val snapshot = ProjectHealthSnapshot(languages = languages, languagesAvailable = true)
        setContent {
            KitTheme(platform = DesktopKitPlatform(), localeTag = "en", stillFrame = true) {
                SharedTransitionLayout { ProjectHealthScreen(ProjectHealthUi("/work", snapshot = snapshot), Actions) }
            }
        }
        onNodeWithText("/work/client").assertExists()
        onNodeWithText("/work/server").assertExists()
    }
}
