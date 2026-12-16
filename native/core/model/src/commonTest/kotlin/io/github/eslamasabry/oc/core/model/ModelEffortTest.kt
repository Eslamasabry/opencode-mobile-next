package io.github.eslamasabry.oc.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The model chip said the effort twice ("Gemini 3.8 Flash (High) · high", owner, build 10073): said once now. */
class ModelEffortTest {
    @Test
    fun `B-CHAT-EFFORT-1 a name that carries the effort gets no suffix, whatever the case`() {
        assertEquals("Gemini 3.8 Flash (High)", ModelEffort.label("Gemini 3.8 Flash (High)", "high", "High"))
        assertEquals("Gemini 3.8 Flash (High)", ModelEffort.label("Gemini 3.8 Flash (High)", "high", "high"))
        assertEquals("Gemini 3.8 Flash (HIGH)", ModelEffort.label("Gemini 3.8 Flash (HIGH)", "high", "High"))
        assertEquals("Gemini 3.8 Pro (Low)", ModelEffort.label("Gemini 3.8 Pro (Low)", "low", "Low"))
        assertEquals("Claude Sonnet (Thinking)", ModelEffort.label("Claude Sonnet (Thinking)", "thinking", "thinking"))
        assertEquals("gemini-3.8-flash-high", ModelEffort.label("gemini-3.8-flash-high", "high", "High"))
        assertEquals("GPT-6 Sol Max", ModelEffort.label("GPT-6 Sol Max", "max", "Max"))
        // "Extra high" is the words of the id xhigh; a name that ends either way already says it.
        assertEquals("Sol (Extra high)", ModelEffort.label("Sol (Extra high)", "xhigh", "Extra high"))
        assertEquals("sol-xhigh", ModelEffort.label("sol-xhigh", "xhigh", "Extra high"))
    }

    @Test
    fun `B-CHAT-EFFORT-2 a name that does not carry the effort gets it after a dot`() {
        assertEquals("Gemini 4 · High", ModelEffort.label("Gemini 4", "high", "High"))
        assertEquals("Sonnet 5 · Extra high", ModelEffort.label("Sonnet 5", "xhigh", "Extra high"))
        assertEquals("Sonnet 5 · high", ModelEffort.label("Sonnet 5", "high"))
        // A bracket that is not an effort word is not the effort.
        assertEquals("Sonnet 5 (beta) · High", ModelEffort.label("Sonnet 5 (beta)", "high", "High"))
        assertEquals("Highland 2 · Low", ModelEffort.label("Highland 2", "low", "Low"))
    }

    @Test
    fun `B-CHAT-EFFORT-3 no effort chosen leaves the name alone`() {
        assertEquals("Gemini 4", ModelEffort.label("Gemini 4", null))
        assertEquals("Gemini 4", ModelEffort.label("Gemini 4", ""))
        assertEquals("Gemini 4 (High)", ModelEffort.label("Gemini 4 (High)", ""))
    }

    @Test
    fun `B-CHAT-EFFORT-4 a name that carries a different effort than the chosen one says both`() {
        assertEquals("Gemini 3.8 Flash (Low) · High", ModelEffort.label("Gemini 3.8 Flash (Low)", "high", "High"))
        assertEquals("Claude Sonnet (Thinking) · High", ModelEffort.label("Claude Sonnet (Thinking)", "high", "High"))
        assertEquals("sol-high · Low", ModelEffort.label("sol-high", "low", "Low"))
    }

    @Test
    fun `B-CHAT-EFFORT-5 the effort control is offered only where the name does not carry it`() {
        assertFalse(ModelEffort.offersChoice("Gemini 3.8 Flash (High)"))
        assertFalse(ModelEffort.offersChoice("gemini-3.8-flash-low"))
        assertTrue(ModelEffort.offersChoice("Gemini 4"))
        assertTrue(ModelEffort.offersChoice("Sonnet 5 (beta)"))
        assertEquals("High", ModelEffort.carried("Gemini 3.8 Flash (High)"))
        assertNull(ModelEffort.carried("Gemini 4"))
    }

    @Test
    fun `B-CHAT-EFFORT-15 a name that ends with the chosen level says it once, even in translated words`() {
        assertEquals("Sol (Extra high)", ModelEffort.label("Sol (Extra high)", "xhigh", "مرتفع جدًا"))
        assertEquals("Sol (Ultra)", ModelEffort.label("Sol (Ultra)", "ultra", "Ultra"))
        assertEquals("Astra (Persistent)", ModelEffort.label("Astra (Persistent)", "persistent", "متواصل"))
    }

    @Test
    fun `B-CHAT-EFFORT-16 mixed case, every delimiter and the xhigh alias say the level once`() {
        assertEquals("SOL (ULTRA)", ModelEffort.label("SOL (ULTRA)", "ultra", "فائق"))
        assertEquals("astra (persistent)", ModelEffort.label("astra (persistent)", "Persistent", "Persistent"))
        assertEquals("sol-ultra", ModelEffort.label("sol-ultra", "ultra", "فائق"))
        assertEquals("astra_persistent", ModelEffort.label("astra_persistent", "persistent", "متواصل"))
        assertEquals("Neon Ultra", ModelEffort.label("Neon Ultra", "ultra", "Ultra"))
        assertEquals("Sol (extra-high)", ModelEffort.label("Sol (extra-high)", "xhigh", "مرتفع جدًا"))
        assertEquals("sol-extra-high", ModelEffort.label("sol-extra-high", "xhigh", "Très élevé"))
        assertEquals("Sol Extra High", ModelEffort.label("Sol Extra High", "XHIGH", "مرتفع جدًا"))
        assertEquals("Sol (XHigh)", ModelEffort.label("Sol (XHigh)", null, "Extra high"))
    }

    @Test
    fun `B-CHAT-EFFORT-17 a different level, an unknown word or a partial word keeps its old display`() {
        assertEquals("Sol (Ultra) · High", ModelEffort.label("Sol (Ultra)", "high", "High"))
        assertEquals("Astra (Persistent) · مرتفع جدًا", ModelEffort.label("Astra (Persistent)", "xhigh", "مرتفع جدًا"))
        assertEquals("Sol (Extra high) · مرتفع", ModelEffort.label("Sol (Extra high)", "high", "مرتفع"))
        assertEquals("Sol (Ultra) · متواصل", ModelEffort.label("Sol (Ultra)", "persistent", "متواصل"))
        assertEquals("Sol (Turbo) · Turbo", ModelEffort.label("Sol (Turbo)", "turbo", "Turbo"))
        assertEquals("Sol (Ultrafast) · Ultra", ModelEffort.label("Sol (Ultrafast)", "ultra", "Ultra"))
        assertEquals("Neon Ultraviolet · Ultra", ModelEffort.label("Neon Ultraviolet", "ultra", "Ultra"))
        assertEquals("Persistently Astra · متواصل", ModelEffort.label("Persistently Astra", "persistent", "متواصل"))
        assertEquals("Sol (Ultra)", ModelEffort.label("Sol (Ultra)", null))
        assertEquals("Astra (Persistent)", ModelEffort.label("Astra (Persistent)", " ", " "))
    }

    @Test
    fun `B-CHAT-EFFORT-18 names that end with Ultra or Persistent still offer the effort choice`() {
        assertTrue(ModelEffort.offersChoice("Neon Ultra"))
        assertTrue(ModelEffort.offersChoice("Codex (Ultra)"))
        assertTrue(ModelEffort.offersChoice("Astra (Persistent)"))
        assertNull(ModelEffort.carried("Neon Ultra"))
        assertNull(ModelEffort.carried("Codex (Ultra)"))
        assertNull(ModelEffort.carried("Astra (Persistent)"))
        assertFalse(ModelEffort.offersChoice("Sol (Extra high)"))
        assertFalse(ModelEffort.offersChoice("gemini-3.8-flash-high"))
        assertEquals("Extra high", ModelEffort.carried("Sol (Extra high)"))
        assertEquals("low", ModelEffort.carried("gemini-3.8-flash-low"))
    }
}
