package io.github.eslamasabry.opencode_mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * B-LINUX-006: the shipped AI Team engine is the Lead-verified build of clean f61ff1e35b (TEAM-07), byte for byte.
 * The expected values are copied from that build's manifest; the test reads only the committed files.
 */
class EngineTeam07PackPinTest {
    private val sourceRevision = "f61ff1e35bf3bc4c75a612ef1681f34ee6a40927"
    private val manifestSha256 = "cbaca157db6e0dfdec16c9fef3052e59bd0ca0fd407e7b56de1babd2f85ea6d9"
    private val librarySha256 = mapOf(
        "arm64-v8a" to mapOf(
            "libaiteam_engine.so" to "da390535cef5ffb9eba498a7c1f523f17c45e1a801b60710f5e60c044d2b2528",
            "libaiteam_sandbox.so" to "6fff880291c5f062aeccf4b17e6a9800bf6076a9b7c6f8a385e3ec48646b9911",
            "libaiteam_boundary_probe.so" to "3ee2f1587c7e293698e436ac60035dbd9e786945215b0ec6a571a6aab9b5a115",
        ),
        "x86_64" to mapOf(
            "libaiteam_engine.so" to "ae23934fe540873e56390e786dbae812693d74fe005dbc9a11835e626f7cc4ce",
            "libaiteam_sandbox.so" to "ff4a5b600fa2045b58ca9c8ff891d825bc3c04c79decc221834b0e9851e02464",
            "libaiteam_boundary_probe.so" to "a93c472f9118f50d99fd02aea04045ec75cd4daef48e60d590e2b6ea4ff0498e",
        ),
    )

    private fun mainDir(): File {
        val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        return File(root, "android/linux/src/main")
    }

    private fun manifestFile() = File(mainDir(), "assets/aiteam-engine-manifest.json")

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    @Test
    fun `B-LINUX-006 every committed engine library matches its manifest entry and the f61ff1e35b build`() {
        val abis = JSONObject(manifestFile().readText()).getJSONObject("abis")
        for ((abi, libraries) in librarySha256) {
            val listed = abis.getJSONObject(abi).getJSONObject("sha256")
            for ((name, expected) in libraries) {
                val actual = sha256(File(mainDir(), "jniLibs/$abi/$name"))
                assertEquals("$abi/$name against the manifest", listed.getString(name), actual)
                assertEquals("$abi/$name against the f61ff1e35b build", expected, actual)
            }
        }
    }

    @Test
    fun `B-LINUX-006 the committed engine manifest is the f61ff1e35b build's manifest byte for byte`() {
        val manifest = JSONObject(manifestFile().readText())
        assertEquals(sourceRevision, manifest.getString("sourceRevision"))
        assertFalse("the engine was built from a dirty tree", manifest.getBoolean("sourceDirty"))
        assertEquals(manifestSha256, sha256(manifestFile()))
    }
}
