package io.github.eslamasabry.oc.engine.runtime.install

import io.github.eslamasabry.oc.engine.runtime.bridge.BuiltinScriptTexts
import io.github.eslamasabry.oc.engine.runtime.components.SetupPrelude
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The engine's shell text follows the released Flutter app (2.1.4+62), so both apps run the same scripts on the
 * phone: the install job's setup text is the shared [SetupPrelude.SCRIPT] (with the #164 dpkg rights fix), and the
 * other texts are the release's own constants. Read from the release's verbatim twins (`resources/flutter-2.1.4`,
 * checked against git when the clone has the release): the working tree's lib/ is not that release, and CI clones
 * have no history.
 */
class VerbatimScriptsTest {
    @Test
    fun `B-LINUX-111 InstallPrelude is the shared setup prelude and the other texts are Flutter's`() {
        assertEquals(SetupPrelude.SCRIPT, InstallPrelude.SETUP)
        assertEquals(
            Sh.releasedDartRaw("lib/builtin/setup/component_updates.dart", "componentUpdatePrelude"),
            InstallPrelude.COMPONENT_UPDATE,
        )
        assertEquals(
            Sh.releasedDartRaw("lib/termux/opencode_ubuntu_setup.dart", "openCodeUbuntuSetupScript"),
            BuiltinScriptTexts.UBUNTU_SETUP,
        )
    }
}
