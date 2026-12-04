package io.github.eslamasabry.oc.feature.voice

import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.engine.voice.prefs.VoicePause
import io.github.eslamasabry.oc.engine.voice.state.VoiceEnd
import io.github.eslamasabry.oc.engine.voice.state.VoiceMode
import io.github.eslamasabry.oc.engine.voice.state.VoiceState
import io.github.eslamasabry.oc.feature.voice.presentation.ComposerVoicePresenter
import io.github.eslamasabry.oc.feature.voice.presentation.MicPhase
import io.github.eslamasabry.oc.feature.voice.presentation.VoiceNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class ComposerVoicePresenterTest {
    private class Rig(scope: TestScope, autoSend: Boolean = false, unavailable: Boolean = false) {
        val hub = FakeHub(models = FakeModels(autoSend), unavailable = unavailable)
        val field = FakeField()
        var settingsOpened = 0
        val presenter = ComposerVoicePresenter(hub, SchedulerClock(scope), scope.backgroundScope) { settingsOpened++ }
        val dictation get() = hub.dictation

        init {
            presenter.attach(field)
        }

        fun listening(words: String, partial: String = "") {
            dictation.state.value =
                VoiceState.Listening(Instant.fromEpochMilliseconds(0), VoiceMode.Tap, 0, words, partial)
        }
    }

    @Test
    fun `B-MEDIA-017 auto-send is off by default so a tap never stops on a pause and a hold never does`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        assertEquals(VoiceMode.Tap, rig.dictation.starts.single().mode)
        assertFalse(rig.dictation.starts.single().stopOnSilence)

        val on = Rig(this, autoSend = true)
        runCurrent()
        on.presenter.tapMic()
        runCurrent()
        assertTrue(on.dictation.starts.single().stopOnSilence, "with the setting on, a tap stops after the pause")
        on.dictation.state.value = VoiceState.Idle
        val hold = Rig(this, autoSend = true)
        runCurrent()
        hold.presenter.holdStart()
        runCurrent()
        assertEquals(VoiceMode.Hold, hold.dictation.starts.single().mode)
        assertFalse(hold.dictation.starts.single().stopOnSilence, "holding the mic never sends by itself")
    }

    @Test
    fun `B-MEDIA-015 a tap asks for the chosen pause length`() = runTest {
        val rig = Rig(this, autoSend = true)
        rig.hub.models.state.update { it.copy(pause = VoicePause.Long) }
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        val tap = rig.dictation.starts.single()
        assertTrue(tap.stopOnSilence)
        assertEquals(5.seconds, tap.silence)

        val hold = Rig(this, autoSend = true)
        hold.hub.models.state.update { it.copy(pause = VoicePause.Long) }
        runCurrent()
        hold.presenter.holdStart()
        runCurrent()
        assertFalse(hold.dictation.starts.single().stopOnSilence)
    }

    @Test
    fun `B-MEDIA-010 the live transcript shows while listening and lands in the field on Done`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        assertEquals(MicPhase.Starting, rig.presenter.state.value.phase)
        rig.listening("hello")
        runCurrent()
        assertEquals(MicPhase.Listening, rig.presenter.state.value.phase)
        assertEquals("hello", rig.presenter.state.value.words)
        rig.listening("hello there")
        runCurrent()
        assertEquals("hello there", rig.presenter.state.value.words)
        rig.presenter.done()
        runCurrent()
        assertEquals(1, rig.dictation.finishes)
        rig.dictation.state.value = VoiceState.Writing("hello there")
        runCurrent()
        assertEquals(MicPhase.Writing, rig.presenter.state.value.phase)
        rig.dictation.state.value = VoiceState.Done("hello there", VoiceEnd.Person)
        runCurrent()
        assertEquals("hello there", rig.field.value)
        assertEquals(MicPhase.Idle, rig.presenter.state.value.phase)
        assertTrue(rig.field.sent.isEmpty(), "Done never sends")
    }

    @Test
    fun `B-MEDIA-024 dictated words merge around the field's selection`() = runTest {
        val rig = Rig(this)
        rig.field.value = "fix the bug"
        rig.field.sel = 8..11 // "bug"
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("crash")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("crash", VoiceEnd.Person)
        runCurrent()
        assertEquals("fix the crash", rig.field.value)
    }

    // The pause countdown and its Send now / Don't send were removed on the owner's order
    // (efaaaaab0, "Keep dictated words in the box instead of sending them"); released Flutter 2.1.4
    // never auto-sends dictation either. These rows now pin that a pause never sends.
    @Test
    fun `B-MEDIA-017 a pause with the setting on stops, keeps the words in the box and says why without sending`() =
        runTest {
            val rig = Rig(this, autoSend = true)
            runCurrent()
            rig.presenter.tapMic()
            runCurrent()
            rig.listening("run the tests")
            runCurrent()
            rig.dictation.state.value = VoiceState.Done("run the tests", VoiceEnd.Silence)
            runCurrent()
            advanceTimeBy(5_000)
            runCurrent()
            val ui = rig.presenter.state.value
            assertEquals(MicPhase.Idle, ui.phase)
            assertEquals(VoiceNote.StoppedAfterPause, ui.note)
            assertEquals("run the tests", rig.field.value)
            assertTrue(rig.field.sent.isEmpty())
        }

    @Test
    fun `B-MEDIA-016 a spoken slash command is never auto-sent and the pause is explained`() = runTest {
        val rig = Rig(this, autoSend = true)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("/undo")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("/undo", VoiceEnd.Silence)
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(rig.field.sent.isEmpty())
        assertEquals("/undo", rig.field.value)
        assertEquals(VoiceNote.StoppedAfterPause, rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-016 a rejected transcript never auto-sends the draft already in the box`() = runTest {
        val rig = Rig(this, autoSend = true)
        rig.field.value = "Please refactor the parser"
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("a")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("a", VoiceEnd.Silence)
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(rig.field.sent.isEmpty())
        assertEquals(VoiceNote.StoppedAfterPause, rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-023 sliding away and letting go of a held mic throws the words away`() = runTest {
        val rig = Rig(this)
        rig.field.value = "draft"
        runCurrent()
        rig.presenter.holdStart()
        runCurrent()
        assertTrue(rig.presenter.state.value.holding)
        rig.listening("never mind")
        runCurrent()
        advanceTimeBy(2_000)
        rig.presenter.holdArmed(true)
        assertTrue(rig.presenter.state.value.cancelArmed)
        rig.presenter.holdEnd(cancelled = true)
        runCurrent()
        assertEquals(listOf(false), rig.dictation.cancels)
        assertEquals("draft", rig.field.value)
        assertEquals(MicPhase.Idle, rig.presenter.state.value.phase)
        assertNull(rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-023 a held touch shorter than 400 ms is a slip, not a message`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.presenter.holdStart()
        runCurrent()
        rig.listening("")
        runCurrent()
        advanceTimeBy(200)
        rig.presenter.holdEnd(cancelled = false)
        runCurrent()
        assertEquals(listOf(false), rig.dictation.cancels)
        assertEquals(0, rig.dictation.finishes)
    }

    @Test
    fun `B-MEDIA-023 letting go of a held mic after speaking writes the words down`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.presenter.holdStart()
        runCurrent()
        rig.listening("add a test")
        runCurrent()
        advanceTimeBy(1_500)
        rig.presenter.holdEnd(cancelled = false)
        runCurrent()
        assertEquals(1, rig.dictation.finishes)
        rig.dictation.state.value = VoiceState.Done("add a test", VoiceEnd.Person)
        runCurrent()
        assertEquals("add a test", rig.field.value)
        assertTrue(rig.field.sent.isEmpty(), "a hold never sends by itself")
    }

    @Test
    fun `B-MEDIA-023 letting go while the microphone is still starting acts once it listens`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.presenter.holdStart()
        runCurrent()
        rig.presenter.holdEnd(cancelled = true)
        rig.listening("")
        runCurrent()
        assertEquals(listOf(false), rig.dictation.cancels)
    }

    @Test
    fun `B-MEDIA-023 a stale result from an earlier recording never becomes a draft`() = runTest {
        val rig = Rig(this)
        rig.dictation.state.value = VoiceState.Done("old words", VoiceEnd.Person)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        // The fake moved to Starting; a replayed Done before any listening is ignored.
        assertEquals("", rig.field.value)
        assertEquals(MicPhase.Starting, rig.presenter.state.value.phase)
    }

    @Test
    fun `voice mode nothing heard leaves the field as it was and says so`() = runTest {
        val rig = Rig(this)
        rig.field.value = "keep"
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("", VoiceEnd.Person)
        runCurrent()
        assertEquals("keep", rig.field.value)
        assertEquals(VoiceNote.NothingHeard, rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-032 a refused microphone asks again or opens Android settings when blocked`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.dictation.startResult = mediaFailure(MediaProblem.MicDenied)
        rig.presenter.tapMic()
        runCurrent()
        assertEquals(VoiceNote.MicNeeded(blocked = false), rig.presenter.state.value.note)
        rig.presenter.allowMic()
        runCurrent()
        assertEquals(2, rig.dictation.starts.size, "Allow microphone asks again")

        rig.dictation.startResult = mediaFailure(MediaProblem.MicDeniedForever)
        rig.presenter.tapMic()
        runCurrent()
        assertEquals(VoiceNote.MicNeeded(blocked = true), rig.presenter.state.value.note)
        rig.presenter.allowMic()
        assertEquals(1, rig.hub.settingsOpened)
    }

    @Test
    fun `a missing offline model points to Voice settings`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.dictation.startResult = mediaFailure(MediaProblem.SpeechModelMissing)
        rig.presenter.tapMic()
        runCurrent()
        assertEquals(VoiceNote.NeedsModel, rig.presenter.state.value.note)
        rig.presenter.openSettings()
        assertEquals(1, rig.settingsOpened)
        assertNull(rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-023 an error mid-recording keeps the words written so far and shows a plain note`() = runTest {
        val rig = Rig(this)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("first part")
        runCurrent()
        rig.dictation.state.value = VoiceState.Failed(MediaProblem.RecordingInterrupted, "first part")
        runCurrent()
        assertEquals("first part", rig.field.value)
        assertEquals(VoiceNote.Failed(MediaProblem.RecordingInterrupted), rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-032 where voice cannot start the mic is absent, never dead`() = runTest {
        val rig = Rig(this, unavailable = true)
        runCurrent()
        assertFalse(rig.presenter.state.value.available)
        rig.presenter.tapMic()
        runCurrent()
        assertTrue(rig.dictation.starts.isEmpty())
    }

    @Test
    fun `leaving the app after a pause sends nothing and tells the recognizer`() = runTest {
        val rig = Rig(this, autoSend = true)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("later")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("send later", VoiceEnd.Silence)
        runCurrent()
        rig.presenter.hostChanged(inForeground = false)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(rig.field.sent.isEmpty())
        assertTrue(rig.dictation.hosts.isNotEmpty())
    }

    // S31 story 4: the note under the box (here "Stopped after a pause") stayed until "Not now", well past 30 s.
    // Flutter keeps the composer note only until the next words: typing anything new dismisses it, and the words
    // the note came with do not.
    @Test
    fun `B-MEDIA-050 a voice note stays until new words are typed, as Flutter's composer note`() = runTest {
        val rig = Rig(this, autoSend = true)
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("run the tests")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("run the tests", VoiceEnd.Silence)
        runCurrent()
        assertEquals(VoiceNote.StoppedAfterPause, rig.presenter.state.value.note)
        // The box reporting the words the note came with keeps it.
        rig.presenter.fieldChanged(rig.field.value)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(VoiceNote.StoppedAfterPause, rig.presenter.state.value.note)
        // The next words dismiss it.
        rig.field.value = "run the tests now"
        rig.presenter.fieldChanged(rig.field.value)
        assertNull(rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-051 Nothing was heard goes away once the person types instead`() = runTest {
        val rig = Rig(this)
        rig.field.value = "draft"
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("")
        runCurrent()
        rig.dictation.state.value = VoiceState.Done("", VoiceEnd.Person)
        runCurrent()
        assertEquals(VoiceNote.NothingHeard, rig.presenter.state.value.note)
        rig.field.value = "draft!"
        rig.presenter.fieldChanged(rig.field.value)
        assertNull(rig.presenter.state.value.note)
    }

    @Test
    fun `B-MEDIA-063 the box's Send while listening writes the words down and sends them once`() =
        runTest {
            val rig = Rig(this)
            runCurrent()
            rig.presenter.tapMic()
            runCurrent()
            rig.listening("ship it")
            runCurrent()
            rig.presenter.doneAndSend()
            rig.presenter.doneAndSend()
            runCurrent()
            assertEquals(1, rig.dictation.finishes, "a second press before the words are written is the same request")
            rig.dictation.state.value = VoiceState.Writing("ship it")
            runCurrent()
            rig.presenter.doneAndSend()
            runCurrent()
            assertEquals(1, rig.dictation.finishes, "a press while writing asks nothing more")
            rig.dictation.state.value = VoiceState.Done("ship it", VoiceEnd.Person)
            runCurrent()
            assertEquals(listOf("ship it"), rig.field.sent, "the words go once")
            assertEquals(MicPhase.Idle, rig.presenter.state.value.phase)
        }

    @Test
    fun `B-MEDIA-061 discard puts the box back as it was and sends nothing`() = runTest {
        val rig = Rig(this)
        rig.field.value = "Whats next"
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("and the tests")
        runCurrent()
        rig.presenter.cancel()
        runCurrent()
        assertEquals(listOf(false), rig.dictation.cancels)
        assertEquals("Whats next", rig.field.value)
        assertTrue(rig.field.sent.isEmpty(), "nothing is sent on discard")
    }

    private fun TestScope.streaming(): Rig {
        val rig = Rig(this)
        rig.field.value = "Whats next"
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        return rig
    }

    @Test
    fun `B-MEDIA-072 words still forming appear in the box while listening, after the text typed before`() =
        runTest {
        val rig = streaming()
        rig.listening("", partial = "hel")
        runCurrent()
        assertEquals("Whats next hel", rig.field.value)
        assertEquals(11..13, rig.presenter.state.value.unconfirmed, "the forming words are marked to draw quieter")
        rig.listening("", partial = "hello wor")
        runCurrent()
        assertEquals("Whats next hello wor", rig.field.value)
        assertEquals(11..19, rig.presenter.state.value.unconfirmed, "all of it is still forming")
    }

    @Test
    fun `B-MEDIA-073 confirmed words replace the forming ones in the box`() = runTest {
        val rig = streaming()
        rig.listening("", partial = "hello wor")
        runCurrent()
        rig.listening("hello world", partial = "")
        runCurrent()
        assertEquals("Whats next hello world", rig.field.value)
        assertNull(rig.presenter.state.value.unconfirmed, "nothing is unconfirmed any more")
        rig.listening("hello world", partial = "and")
        runCurrent()
        assertEquals("Whats next hello world and", rig.field.value)
        assertEquals(23..25, rig.presenter.state.value.unconfirmed)
    }

    @Test
    fun `B-MEDIA-075 discard removes only what this dictation added and keeps the text typed before`() = runTest {
        val rig = streaming()
        rig.listening("hello", partial = "wor")
        runCurrent()
        assertEquals("Whats next hello wor", rig.field.value)
        rig.presenter.cancel()
        runCurrent()
        assertEquals("Whats next", rig.field.value)
        assertNull(rig.presenter.state.value.unconfirmed)
        assertTrue(rig.field.sent.isEmpty())
    }

    @Test
    fun `B-MEDIA-076 use the words ends listening and keeps the text already in the box`() = runTest {
        val rig = streaming()
        rig.listening("hello", partial = "wor")
        runCurrent()
        rig.presenter.done()
        runCurrent()
        assertEquals(1, rig.dictation.finishes, "✓ ends listening")
        rig.dictation.state.value = VoiceState.Done("hello world", VoiceEnd.Person)
        runCurrent()
        assertEquals("Whats next hello world", rig.field.value)
        assertNull(rig.presenter.state.value.unconfirmed)
        assertTrue(rig.field.sent.isEmpty(), "✓ never sends")
    }

    @Test
    fun `B-MEDIA-077 with an engine that streams nothing the final text lands as before`() = runTest {
        val rig = streaming()
        rig.listening("")
        runCurrent()
        assertEquals("Whats next", rig.field.value)
        assertNull(rig.presenter.state.value.unconfirmed)
        rig.dictation.state.value = VoiceState.Done("hello", VoiceEnd.Person)
        runCurrent()
        assertEquals("Whats next hello", rig.field.value)
    }

    @Test
    fun `B-MEDIA-078 a replacement swaps only the dictated words, typed text and the cursor stay right`() = runTest {
        val rig = Rig(this)
        // Typed text on both sides of the cursor: the words go in after "Whats next".
        rig.field.value = "Whats next? Thanks"
        rig.field.sel = 10..10
        runCurrent()
        rig.presenter.tapMic()
        runCurrent()
        rig.listening("hello wrld")
        runCurrent()
        assertEquals("Whats next hello wrld ? Thanks", rig.field.value)
        assertEquals(21, rig.field.cursor, "the cursor sits after the dictated words")
        // The engine swaps "wrld" for its polished "world" (HeardChange.Replaced): only the dictated words change.
        rig.listening("hello world", partial = "and")
        runCurrent()
        assertEquals("Whats next hello world and ? Thanks", rig.field.value)
        val kept = rig.field.value.startsWith("Whats next ") && rig.field.value.endsWith(" ? Thanks")
        assertTrue(kept, "typed text kept")
        assertEquals(26, rig.field.cursor, "the cursor stays after the dictated words")
        assertEquals(23..25, rig.presenter.state.value.unconfirmed)
    }
}
