package io.github.eslamasabry.oc.feature.settings

import io.github.eslamasabry.oc.engine.analytics.AnalyticsSchema
import io.github.eslamasabry.oc.engine.analytics.AnalyticsTier
import io.github.eslamasabry.oc.engine.analytics.ConsentState
import io.github.eslamasabry.oc.engine.analytics.DeviceClass
import io.github.eslamasabry.oc.engine.analytics.EventSpec
import io.github.eslamasabry.oc.engine.analytics.LeakDetector
import io.github.eslamasabry.oc.engine.analytics.NeverCollected
import io.github.eslamasabry.oc.engine.analytics.NoOpSink
import io.github.eslamasabry.oc.engine.analytics.WhatWeCollectSource
import io.github.eslamasabry.oc.engine.analytics.product.ProductEvent
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiBodyGuard
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiBuild
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiDevice
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiField
import io.github.eslamasabry.oc.engine.analytics.umami.UmamiSource
import io.github.eslamasabry.oc.engine.analytics.umami.umamiBasicEvent
import io.github.eslamasabry.oc.feature.settings.presentation.AppLanguage
import io.github.eslamasabry.oc.feature.settings.presentation.CollectGroup
import io.github.eslamasabry.oc.feature.settings.presentation.CollectItem
import io.github.eslamasabry.oc.feature.settings.presentation.HealthContract
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * B-ANLY-017 (owner 2026-12-09): the always-on list carries nothing personal. Every key of every always-on signal
 * passes our own server's body guard holding only its listed words or ranges; anything else, and every field that can
 * single out a phone (install id, phone model) or name a [NeverCollected] thing, is dropped before it leaves; and
 * "What we collect", PRIVACY.md and the in-app policy in every offered language name each event and each field.
 */
class AlwaysSignalsPrivacyTest {
    private val repo: File = run {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null && !(File(d, "PRIVACY.md").isFile && File(d, "native").isDirectory)) d = d.parentFile
        checkNotNull(d) { "repository root not found" }
    }

    private fun has(text: String, word: String): Boolean =
        Regex("""(?<![A-Za-z0-9_])${Regex.escape(word)}(?![A-Za-z0-9_])""").containsMatchIn(text)

    private fun xmlString(file: File, key: String): String? =
        Regex("""<string name="$key">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())
            ?.groupValues
            ?.get(1)

    /** Words that would name something the app never collects, as a key or a value. */
    private val neverWords =
        listOf(
            "name", "path", "file", "address", "host", "url", "id", "text", "message", "prompt", "error", "stack",
            "model", "provider", "server", "token", "key", "password", "account", "contact", "email",
        )

    private val installId = "8a1f3c2e-1b2d-4c3e-9f4a-0123456789ab"

    private val device =
        UmamiDevice(
            "ar-EG", "browser", 16, DeviceClass.Phone,
            facts =
                mapOf(
                    UmamiField.InstallId.wire to installId,
                    UmamiField.PhoneModel.wire to "Pixel 8",
                    UmamiField.Style.wire to "glass",
                ),
        )
    private val source = UmamiSource("00000000-0000-4000-8000-000000000001", UmamiBuild("3.0.4", "10200"), device)

    @Test
    fun `B-ANLY-017 every always-on key passes the body guard with listed words only, and every notice lists it`() {
        val specs = AnalyticsSchema.ownServer
        assertEquals(
            setOf("screen_smoothness", "agent_event_cost", "list_rebuilds", "work_stuck", "context_size_mismatch"),
            specs.map { it.name }.toSet(),
        )
        for (spec in specs) {
            onlyListedWords(spec)
            plantedFieldsAreDropped(spec)
        }
        whatWeCollectListsEach(specs)
        privacyMdListsEach(specs)
        everyPolicyAndPageNamesEach(specs)
    }

    /** Every listed word of every key, sent with the first word of the others, passes the guard whole. */
    private fun onlyListedWords(spec: EventSpec) {
        assertEquals(AnalyticsTier.Basic, spec.tier, spec.name)
        assertTrue(spec.name !in ProductEvent.entries.map { it.wire }, "${spec.name} shares a name with a usage event")
        for (prop in spec.props) {
            val key = prop.key
            assertTrue(neverWords.none { it in key.split('_') }, "${spec.name}.$key names a never-collected thing")
            assertTrue(prop.allowed.isNotEmpty(), "${spec.name}.$key has a closed list")
            for (word in prop.allowed) {
                assertNull(LeakDetector.detect(word), "${spec.name}.$key=$word looks like content")
                assertTrue(neverWords.none { it in word.split('_') }, "${spec.name}.$key=$word")
                val props = spec.props.associate { it.key to it.allowed.first() } + (key to word)
                val event = assertNotNull(umamiBasicEvent(spec.name, props, source, 1_000), "${spec.name}.$key=$word")
                val data = event.payload.data
                assertNull(data[UmamiField.InstallId.wire], "no install id on the always-on list")
                assertNull(data[UmamiField.PhoneModel.wire], "no phone model on the always-on list")
                assertNull(data[UmamiField.Style.wire], "no envelope facts on the always-on list")
                val guarded = UmamiBodyGuard.check(listOf(event))
                assertEquals(listOf(0), guarded.kept, "${spec.name}.$key=$word is withheld")
                assertEquals(emptySet(), guarded.dropped, "${spec.name}.$key=$word")
                val sent = Json.parseToJsonElement(guarded.body!!).jsonObject.getValue("payload").jsonObject
                val sentData = sent.getValue("data") as JsonObject
                assertEquals(props.keys + setOf("version", "build", "os_major", "device_class"), sentData.keys)
                assertEquals(spec.name, (sent.getValue("name") as JsonPrimitive).content)
            }
        }
    }

    /** A word not on the list, an unlisted key and a planted install id or phone model never leave. */
    private fun plantedFieldsAreDropped(spec: EventSpec) {
        val good = spec.props.associate { it.key to it.allowed.first() }
        val first = spec.props.first().key
        assertNull(umamiBasicEvent(spec.name, good + (first to "planted_word"), source, 1_000))
        assertNull(umamiBasicEvent(spec.name, good + ("chat_text" to "hello"), source, 1_000))
        val event = umamiBasicEvent(spec.name, good, source, 1_000)!!
        val planted =
            mapOf(
                UmamiField.InstallId.wire to installId,
                UmamiField.PhoneModel.wire to "Pixel 8",
                "file_path" to "notes",
                first to "planted_word",
            )
        val tampered = event.copy(payload = event.payload.copy(data = event.payload.data + planted))
        val guarded = UmamiBodyGuard.check(listOf(tampered))
        for (dropped in listOf("install_id", "phone_model", "file_path", first)) {
            assertTrue("data.$dropped" in guarded.dropped, "${spec.name}: $dropped must be dropped")
        }
    }

    /** "What we collect": the schema source and the page's own contract. */
    private fun whatWeCollectListsEach(specs: List<EventSpec>) {
        val listed = WhatWeCollectSource.build(ConsentState(), NoOpSink).basicEvents.map { it.name }.toSet()
        val page = HealthContract.items.getValue(CollectGroup.Always)
        val names = page.flatMap { HealthContract.contractEvents.getValue(it) }.toSet()
        assertEquals(listOf(CollectItem.Signals), page)
        for (spec in specs) {
            assertTrue(spec.name in listed, "What we collect (schema) lists ${spec.name}")
            assertTrue(spec.name in names, "What we collect (page) lists ${spec.name}")
        }
    }

    /** PRIVACY.md: one row per signal naming every field and every value, and no other row. */
    private fun privacyMdListsEach(specs: List<EventSpec>) {
        val md = File(repo, "PRIVACY.md").readText()
        val always = md.substringAfter("## Always-on app health signals", "").substringBefore("\n## ")
        assertTrue(always.isNotBlank(), "PRIVACY.md has the always-on section")
        val rows =
            always.lines().filter { it.startsWith("| `") }.associate { line ->
                line.trim().trim('|').split('|', limit = 2)[0].trim().trim('`') to line
            }
        for (spec in specs) {
            val row = assertNotNull(rows[spec.name], "PRIVACY.md has a row for ${spec.name}")
            for (prop in spec.props) {
                assertTrue("`${prop.key}`" in row, "PRIVACY.md ${spec.name} names `${prop.key}`")
                for (word in prop.allowed) assertTrue(has(row, word), "PRIVACY.md ${spec.name}.${prop.key} lists $word")
            }
        }
        assertEquals(specs.map { it.name }.toSet(), rows.keys, "PRIVACY.md lists no other always-on event")
    }

    /** The in-app policy and the page's words, in every offered language. */
    private fun everyPolicyAndPageNamesEach(specs: List<EventSpec>) {
        val resources = File(repo, "native/ui/words/src/commonMain/composeResources")
        for (tag in AppLanguage.entries.mapNotNull { it.tag }) {
            val dir = File(resources, if (tag == "en") "values" else "values-$tag")
            val policy = assertNotNull(xmlString(File(dir, "strings_native_privacy.xml"), "nativeBundledPrivacy"))
            for (spec in specs) {
                assertTrue(has(policy, spec.name), "$tag policy names ${spec.name}")
                for (prop in spec.props) assertTrue(has(policy, prop.key), "$tag policy names ${spec.name}.${prop.key}")
            }
            val words = File(dir, "strings_s28_privacy.xml")
            for (key in listOf("collectAlwaysLabel", "collectSignalsLead", "collectSignals")) {
                assertTrue(!xmlString(words, key).isNullOrBlank(), "$tag What we collect has $key")
            }
        }
    }
}
