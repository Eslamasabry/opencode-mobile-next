package io.github.eslamasabry.oc.spike.acpsdk

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.util.jar.JarFile
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertTrue

class AcpSdkSpikeTest {
    @Test
    fun `ACP SDK 0_35_0 model and client resolve on the desktop JVM`() {
        val components = System.getProperty("acp.spike.components").orEmpty().split(',')
        assertContains(components, "acp-model:0.35.0", "ACP model missing from the desktop runtime")
        assertContains(components, "acp-ktor-client:0.35.0", "ACP client missing from the desktop runtime")
    }

    @Test
    fun `SDK resolves the app library pins and both POMs declare Apache 2_0`() {
        val versions = System.getProperty("acp.spike.versions").orEmpty()
        val licences = sdkLicences()
        val modelType = sdkClasses().firstOrNull { it.endsWith(".SessionUpdate") }
        val libraryPins = mapOf("kotlin-stdlib" to "2.4.21", "kotlinx-serialization" to "1.12.0", "ktor-" to "3.6.1")
        val matchingVersions = libraryPins.all { (library, pin) ->
            val edges = versions.split(',').filter { it.substringAfter(" -> ").startsWith(library) }
            edges.isNotEmpty() && edges.all { it.endsWith(" -> $pin") }
        }
        val apachePoms = licences.size == 2 && licences.values.all { tags ->
            tags.any { it.contains("apache.org/licenses/LICENSE-2.0") || it.contains("Apache-2.0") }
        }
        assertTrue(matchingVersions && apachePoms, "versions=$versions; licence=$licences; model=$modelType")
    }

    @Test
    fun `SDK model retains a future update and still decodes the next known update`() {
        val classes = sdkClasses()
        val metadata = "versions=${System.getProperty("acp.spike.versions")}; licence=${sdkLicences()}"
        val entryPoints = classes.filter { name ->
            name.substringAfterLast('.') in setOf("Client", "ClientSession", "SessionUpdate", "KtorClient", "Logger") ||
                name.endsWith("Transport")
        }
        val decoders = classes
            .filter { it.substringAfterLast('.') == "SessionUpdate" }
            .mapNotNull(::updateSerializer)
        val evidence = "$metadata; API=$entryPoints"
        assertTrue(decoders.isNotEmpty(), "No SessionUpdate serializer discovered; $evidence")
        val results = decoders.map(::probeUpdate)
        assertTrue(results.any { it.futureRetained && it.nextKnownDecoded }, "$results; $evidence")
    }

    private fun sdkClasses() = sdkFiles("jars").flatMap { file ->
        JarFile(file).use { jar ->
            jar.entries().asSequence()
                .map { it.name }
                .filter { it.endsWith(".class") && !it.startsWith("META-INF/") }
                .map { it.removeSuffix(".class").replace('/', '.') }
                .toList()
        }
    }.distinct()

    private fun sdkLicences() = sdkFiles("poms").associate { file ->
        val factory = DocumentBuilderFactory.newDefaultInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val document = factory.newDocumentBuilder().parse(file)
        val licences = document.getElementsByTagName("license")
        file.name to (0 until licences.length).map { licences.item(it).textContent.trim().replace(WHITESPACE, " ") }
    }

    private fun sdkFiles(property: String) = System.getProperty("acp.spike.$property").orEmpty()
        .split(File.pathSeparator)
        .filter(String::isNotBlank)
        .map(::File)

    // The same generated serializer decodes and re-encodes each synthetic value.
    @Suppress("UNCHECKED_CAST")
    private fun updateSerializer(className: String): KSerializer<Any?>? {
        val type = Class.forName(className)
        val companion = type.fields.firstOrNull { it.name == "Companion" }?.get(null) ?: return null
        val method = companion.javaClass.methods.firstOrNull { it.name == "serializer" && it.parameterCount == 0 }
        return method?.invoke(companion) as? KSerializer<Any?>
    }

    private fun probeUpdate(serializer: KSerializer<Any?>): UpdateProbe {
        val json = Json { ignoreUnknownKeys = true }
        val future = """{"sessionUpdate":"vendor_future","nested":{"steps":[{"n":1},{"deep":null}],"flag":true}}"""
        val known = """{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Synthetic follow-up"}}"""
        val before = json.roundTrip(serializer, known)
        val unknown = json.roundTrip(serializer, future)
        val after = json.roundTrip(serializer, known)
        return UpdateProbe(
            serializer.descriptor.serialName,
            before != null,
            unknown != null,
            unknown == json.parseToJsonElement(future),
            after != null,
        )
    }

    private fun Json.roundTrip(serializer: KSerializer<Any?>, payload: String) = try {
        encodeToJsonElement(serializer, decodeFromString(serializer, payload))
    } catch (_: SerializationException) {
        null
    }

    private data class UpdateProbe(
        val type: String,
        val knownDecoded: Boolean,
        val futureDecoded: Boolean,
        val futureRetained: Boolean,
        val nextKnownDecoded: Boolean,
    )

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
