package io.github.eslamasabry.opencode_mobile.graph

import android.content.Context
import android.os.Bundle
import android.util.Base64
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import io.github.eslamasabry.oc.core.common.CommonBindings
import io.github.eslamasabry.oc.engine.integrations.catalog.PhoneConfigScript
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.KitScreen
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitField
import io.github.eslamasabry.oc.ui.kit.input.KitFieldKind
import io.github.eslamasabry.oc.ui.kit.platform.AndroidKitPlatform
import io.github.eslamasabry.oc.ui.kit.platform.LocalKitPlatform
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The draft stays here only. Never put it in a saved state, intent, log, or diagnostics. */
class PhoneConfigActivity : ComponentActivity() {
    private var field by mutableStateOf<TextFieldState?>(null)
    private var original = ""
    private var revision = ""
    private var name = ""
    private var message by mutableStateOf(0)
    private var discard by mutableStateOf(false)
    private val busy get() = message == R.string.config_busy

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val graph = appGraph
        val settings = graph as SettingsAppGraph
        val platform = AndroidKitPlatform(window.decorView, window)
        setContent {
            graph.kitChatEnvironment.Provide {
                val appearance by settings.appPreferences.appearance.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalKitPlatform provides platform) {
                    KitTheme(appearance = appearance, platform = platform, localeTag = AppLocale.applied ?: "en") {
                        BackHandler { leave() }
                        KitScreen(stringResource(R.string.config_edit), stringResource(android.R.string.cancel), ::leave) {
                            content()
                        }
                    }
                }
            }
        }
    }

    private fun leave() {
        if (busy) return
        if (discard) discard = false
        else if (field?.text?.toString()?.let { it != original } == true) discard = true
        else finish()
    }

    @Composable
    private fun content() {
        val draft = field
        if (message != 0) KitText(stringResource(message))
        when {
            busy -> Unit
            discard -> {
                KitText(stringResource(R.string.config_discard))
                KitButton(stringResource(R.string.config_keep), { discard = false })
                KitButton(stringResource(R.string.config_leave), { finish() }, role = KitButtonRole.Secondary)
            }
            message == R.string.config_saved -> KitButton(stringResource(R.string.config_done), { finish() })
            draft == null -> {
                KitText(stringResource(R.string.config_warn))
                KitButton(stringResource(R.string.config_show), { submit(null) })
            }
            else -> {
                KitField(state = draft, label = name, kind = KitFieldKind.Multiline, multilineLines = 6..16)
                if (draft.text.toString() != original) {
                    KitButton(stringResource(R.string.config_save), { submit(draft.text.toString()) })
                }
            }
        }
    }

    private fun submit(edit: String?) {
        if (busy) return
        if (edit != null && edit.encodeToByteArray().size > 40960) {
            message = R.string.config_large
            return
        }
        message = R.string.config_busy
        lifecycleScope.launch {
            try {
                val result = withContext(CommonBindings.dispatchers().io) {
                    BuiltinLinux.get(applicationContext).run(
                        PhoneConfigScript.script(), timeoutSeconds = 30, logOutput = false,
                        stdin = if (edit == null) "read" else "save|$revision|$edit",
                    )
                }
                message = when (result.exitCode) {
                    0 -> if (edit == null) showFile(result.output) else {
                        field = null
                        original = ""
                        R.string.config_saved
                    }
                    21 -> R.string.config_invalid
                    23 -> R.string.config_locked
                    25 -> R.string.config_both
                    27 -> R.string.config_large
                    28 -> R.string.config_changed
                    else -> R.string.config_failed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.config_failed
            }
        }
    }

    private fun showFile(output: String): Int {
        val parts = output.trim().split('|')
        if (parts.size != 4 || parts[0] != "OCFILE" || parts[1] !in listOf("opencode.json", "opencode.jsonc") ||
            !Regex("[0-9a-f]{64}").matches(parts[2])) return R.string.config_failed
        name = parts[1]
        revision = parts[2]
        original = Base64.decode(parts[3], Base64.NO_WRAP).decodeToString(throwOnInvalidSequence = true)
        field = TextFieldState(original)
        return 0
    }
}
