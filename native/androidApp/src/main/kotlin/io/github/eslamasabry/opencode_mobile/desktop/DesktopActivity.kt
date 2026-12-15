package io.github.eslamasabry.opencode_mobile.desktop

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.os.Bundle
import android.provider.Settings
import android.view.InputDevice
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowTrailing
import io.github.eslamasabry.oc.ui.kit.KitScreen
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.AndroidKitPlatform
import io.github.eslamasabry.oc.ui.kit.platform.LocalKitPlatform
import io.github.eslamasabry.opencode_mobile.R
import io.github.eslamasabry.opencode_mobile.desktop.DesktopSession.Phase
import io.github.eslamasabry.opencode_mobile.graph.AppLocale
import io.github.eslamasabry.opencode_mobile.graph.SettingsAppGraph
import io.github.eslamasabry.opencode_mobile.graph.appGraph

class DesktopActivity : ComponentActivity(), InputManager.InputDeviceListener {
    private val devices by lazy { getSystemService(InputManager::class.java)!! }
    private var keyboard by mutableStateOf(false)
    private var mouse by mutableStateOf(false)
    private val sizes = listOf("960x600", "1280x800", "1600x900")
    private var size by mutableStateOf(0)
    private var status by mutableStateOf("")
    private var session by mutableStateOf<DesktopSession?>(null)
    private var running by mutableStateOf(false)
    private lateinit var canvas: DesktopCanvas

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                        if (running) viewer() else setup()
                    }
                }
            }
        }
    }

    @Composable
    private fun setup() {
        val folder = intent.getStringExtra("project")
        val installed = DesktopSession.installed(this)
        KitScreen(stringResource(R.string.desk_title), stringResource(R.string.desk_back), ::leave) {
            KitText(if (folder == null) stringResource(R.string.desk_home) else stringResource(R.string.desk_folder, folder))
            if (status.isNotEmpty()) KitText(status)
            if (session == null) {
                if (!installed) KitText(stringResource(R.string.desk_download))
                KitButton(stringResource(if (installed) R.string.desktop_entry_title else R.string.desk_install), { launch(folder) })
                KitRow(
                    title = stringResource(R.string.desk_size),
                    supporting = sizes[size],
                    trailing = KitRowTrailing.Chevron,
                    onClick = { size = (size + 1) % sizes.size },
                )
            } else {
                KitButton(stringResource(android.R.string.cancel), ::leave, role = KitButtonRole.Secondary)
            }
            KitRow(
                title = stringResource(R.string.desk_pair),
                supporting = stringResource(R.string.desk_devices, availability(keyboard), availability(mouse)),
                supportingMaxLines = 4,
                trailing = KitRowTrailing.Chevron,
                onClick = { settings(Settings.ACTION_BLUETOOTH_SETTINGS) },
            )
            KitRow(
                title = stringResource(R.string.desk_layout),
                supporting = stringResource(R.string.desk_usb),
                supportingMaxLines = 3,
                trailing = KitRowTrailing.Chevron,
                onClick = { settings(Settings.ACTION_HARD_KEYBOARD_SETTINGS) },
            )
            KitText(stringResource(R.string.desk_touch))
        }
    }

    private fun availability(present: Boolean) = getString(if (present) R.string.desk_yes else R.string.desk_no)

    private fun settings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.desk_unavailable, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.desk_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    @Composable
    private fun viewer() {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            AndroidView(factory = { canvas }, modifier = Modifier.weight(1f).fillMaxWidth())
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KitButton(stringResource(R.string.desk_keys), canvas::showKeyboard, role = KitButtonRole.Secondary)
                KitButton(stringResource(R.string.desk_esc), { stroke(0xff1b) }, role = KitButtonRole.Secondary)
                KitButton(stringResource(R.string.desk_tab), { stroke(0xff09) }, role = KitButtonRole.Secondary)
                KitButton(stringResource(R.string.desk_stop), ::leave, role = KitButtonRole.Secondary)
                KitButton(stringResource(R.string.desk_copy), { stroke(99, true) }, role = KitButtonRole.Secondary)
                KitButton(stringResource(R.string.desk_paste), { stroke(118, true) }, role = KitButtonRole.Secondary)
            }
        }
    }

    private fun stroke(symbol: Int, ctrl: Boolean = false) {
        canvas.requestFocus()
        session?.apply {
            if (ctrl) key(0xffe3, true)
            key(symbol, true)
            key(symbol, false)
            if (ctrl) key(0xffe3, false)
        }
    }

    private fun launch(folder: String?) {
        if (session != null) return
        canvas = DesktopCanvas(this, { key, down -> session?.key(key, down) }, { x, y, mask -> session?.pointer(x, y, mask) })
        canvas.contentDescription = getString(R.string.desk_title)
        status = ""
        val next = DesktopSession(this, folder, sizes[size], { phase, count ->
            runOnUiThread { if (!isDestroyed && !isFinishing) progress(phase, count) }
        }, canvas::frame)
        session = next
        next.start()
    }

    private fun progress(phase: Phase, count: Int) {
        val label = when (phase) {
            Phase.DOWNLOAD -> R.string.desk_downloading
            Phase.UNPACK -> R.string.desk_unpack
            Phase.INSTALL -> R.string.desk_installing
            Phase.START -> R.string.desk_start
            Phase.RUNNING -> {
                running = true
                canvas.post { canvas.requestFocus() }
                return
            }
            else -> {
                session = null
                running = false
                when (phase) {
                    Phase.BUSY -> R.string.desk_busy
                    Phase.BLOCKED -> R.string.desk_blocked
                    Phase.STORAGE -> R.string.desk_space
                    Phase.FOLDER -> R.string.desk_missing
                    Phase.CLOSED -> R.string.desk_closed
                    else -> if (count <= Phase.INSTALL.ordinal) R.string.desk_failed_install else R.string.desk_failed
                }
            }
        }
        status = when {
            count < 0 -> getString(label)
            phase == Phase.INSTALL -> getString(R.string.desk_packages, count)
            phase == Phase.DOWNLOAD || phase == Phase.UNPACK -> getString(R.string.desk_percent, getString(label), count)
            else -> getString(label)
        }
    }

    private fun leave() {
        if (session == null) return finish()
        AlertDialog.Builder(this)
            .setMessage(if (running) R.string.desk_confirm else R.string.desk_cancel)
            .setPositiveButton(R.string.desk_stop) { _, _ -> session?.close(); finish() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onDestroy() {
        session?.close()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        devices.registerInputDeviceListener(this, null)
        refresh()
    }

    override fun onStop() {
        devices.unregisterInputDeviceListener(this)
        super.onStop()
    }

    override fun onInputDeviceAdded(deviceId: Int) = refresh()
    override fun onInputDeviceRemoved(deviceId: Int) = refresh()
    override fun onInputDeviceChanged(deviceId: Int) = refresh()

    private fun refresh() {
        val inputs = devices.inputDeviceIds.asList().mapNotNull { devices.getInputDevice(it) }.filterNot { it.isVirtual }
        keyboard = inputs.any { it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC }
        mouse = inputs.any { it.supportsSource(InputDevice.SOURCE_MOUSE) || it.supportsSource(InputDevice.SOURCE_TOUCHPAD) }
    }
}
