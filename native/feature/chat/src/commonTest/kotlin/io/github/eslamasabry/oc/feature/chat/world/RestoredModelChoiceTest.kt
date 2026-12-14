package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.model.ModelRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RestoredModelChoiceTest {
    private fun choice(provider: String, id: String, enabled: Boolean = true, variants: List<String> = emptyList()) =
        ComposerModel(provider, id, id, supportsAttachments = true, variants = variants, enabled = enabled)

    private val choices =
        listOf(
            choice("openrouter", "plain"),
            choice("openrouter", "low", variants = listOf("high")),
            choice("openrouter", "off", enabled = false, variants = listOf("high")),
            choice("anthropic", "sonnet", variants = listOf("high")),
        )

    @Test
    fun `B-ROUTE-04-06 only an explicit OpenRouter choice the list cannot serve is blocked`() {
        val usable = RestoredModelChoice.Verdict.Usable
        assertEquals(usable, RestoredModelChoice.judge(ModelRef("openrouter", "low"), "high", choices))
        assertEquals(usable, RestoredModelChoice.judge(ModelRef("openrouter", "low"), " default ", choices))
        assertEquals(usable, RestoredModelChoice.judge(ModelRef("openrouter", "plain"), "", choices))
        // No session model (the server default) and other providers keep their own rules.
        assertEquals(usable, RestoredModelChoice.judge(null, "high", choices))
        assertEquals(usable, RestoredModelChoice.judge(ModelRef("anthropic", "gone"), "high", choices))
        // An empty list is still filling: nothing is judged yet.
        assertEquals(
            RestoredModelChoice.Verdict.Warming,
            RestoredModelChoice.judge(ModelRef("openrouter", "gone"), "high", emptyList()),
        )

        for ((id, level) in listOf("gone" to "high", "off" to "high", "plain" to "high", "low" to "ultra")) {
            val blocked =
                assertIs<RestoredModelChoice.Verdict.Blocked>(
                    RestoredModelChoice.judge(ModelRef("openrouter", id), level, choices)
                )
            assertEquals(BlockedRoute(ModelRef("openrouter", id), level), blocked.route)
            assertEquals(Failure.Refused(RefusalReason.StaleScope), blocked.route.failure)
        }
    }
}
