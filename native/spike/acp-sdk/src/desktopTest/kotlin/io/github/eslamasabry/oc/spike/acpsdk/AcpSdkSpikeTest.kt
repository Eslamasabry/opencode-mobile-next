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
    fun `SDK resolves the app Kotlin and serialization pins`() {
        assertResolvedVersion("kotlin-stdlib", "2.4.21")
        assertResolvedVersion("kotlinx-serialization", "1.12.0")
    }

    @Test
    fun `SDK resolves the app Ktor pin`() {
        val model = sdkClasses().firstOrNull { it.endsWith(".SessionUpdate") }
        assertResolvedVersion("ktor-", KTOR_PIN, "model=$model")
    }

    @Test
    fun `Desktop runtime carries one Ktor version, the app pin`() {
        val ktor = System.getProperty("acp.spike.ktor").orEmpty().split(',').filter(String::isNotBlank)
        val mixed = ktor.filterNot { it.endsWith(":$KTOR_PIN") }
        evidence("ktor-graph", "runtime=$ktor\nsdk-edges=${System.getProperty("acp.spike.versions")}")
        assertTrue(ktor.isNotEmpty() && mixed.isEmpty(), "off-pin=$mixed; all=$ktor")
    }

    @Test
    fun `SDK Ktor client classes link against the resolved Ktor`() {
        val client = sdkFiles("jars").filter { it.name.startsWith("acp-ktor-client") }
        val names = client.flatMap(::classNames)
        val broken = names.mapNotNull { name ->
            try {
                val type = Class.forName(name, false, javaClass.classLoader)
                type.declaredMethods
                type.declaredFields
                type.declaredConstructors
                null
            } catch (e: LinkageError) {
                "$name: ${e.javaClass.simpleName} ${e.message}"
            } catch (e: TypeNotPresentException) {
                "$name: ${e.javaClass.simpleName} ${e.message}"
            }
        }
        evidence("linkage", "jars=${client.map { it.name }}\nclasses=${names.size}\nbroken=$broken")
        assertTrue(names.isNotEmpty() && broken.isEmpty(), "jars=${client.map { it.name }}; broken=$broken")
    }

    @Test
    fun `SDK writes nothing to the console and logs only through a facade`() {
        val refs = sdkFiles("jars").flatMap { file ->
            JarFile(file).use { jar ->
                jar.entries().asSequence().filter { it.name.endsWith(".class") }.flatMap { entry ->
                    val text = jar.getInputStream(entry).readBytes().toString(Charsets.ISO_8859_1)
                    (CONSOLE + FACADES).filter { text.contains(it) }.map { "${entry.name.substringAfterLast('/')}=$it" }
                }.toList()
            }
        }
        val console = refs.filter { ref -> CONSOLE.any { ref.endsWith("=$it") } }
        val facades = refs.map { it.substringAfter('=') }.filter { it in FACADES }.toSortedSet()
        val deps = System.getProperty("acp.spike.sdkDeps")
        evidence("logging", "console=$console\nfacades=$facades\nrefs=$refs\ndeps=$deps")
        assertTrue(console.isEmpty(), "console=$console; facades=$facades; deps=$deps")
    }

    // A passing check prints nothing, so each probe also leaves its evidence where the render pull collects it.
    private fun evidence(name: String, text: String) {
        val folder = File("build/renders/acp-spike").apply { mkdirs() }
        File(folder, "$name.txt").writeText(text + "\n")
    }

    @Test
    fun `Both SDK Maven POMs declare Apache 2_0`() {
        val licences = sdkLicences()
        val apachePoms = licences.size == 2 && licences.values.all { tags ->
            tags.any { it.contains("apache.org/licenses/LICENSE-2.0") || it.contains("Apache-2.0") }
        }
        assertTrue(apachePoms, "POM licences: $licences")
    }

    private fun assertResolvedVersion(library: String, pin: String, context: String = "") {
        val edges = System.getProperty("acp.spike.versions").orEmpty().split(',')
            .filter { it.substringAfter(" -> ").startsWith(library) }
        val versions = edges.map { it.substringAfter(" -> ").substringAfter(' ') }.toSortedSet()
        assertTrue(edges.isNotEmpty() && edges.all { it.endsWith(" -> $pin") }, "$library $versions $context")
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

    private fun sdkClasses() = sdkFiles("jars").flatMap(::classNames).distinct()

    private fun classNames(file: File) = JarFile(file).use { jar ->
        jar.entries().asSequence()
            .map { it.name }
            .filter { it.endsWith(".class") && !it.startsWith("META-INF/") }
            .map { it.removeSuffix(".class").replace('/', '.') }
            .toList()
    }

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
        const val KTOR_PIN = "3.6.1"
        val CONSOLE = listOf("kotlin/io/ConsoleKt", "java/io/PrintStream", "printStackTrace", "android/util/Log")
        val FACADES = listOf("io/github/oshai/kotlinlogging", "org/slf4j", "co/touchlab/kermit", "java/util/logging")
    }
}
