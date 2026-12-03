package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import io.github.eslamasabry.oc.core.security.Redactor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The developer performance recorder (`oc.dev.perfDebug`): slow frames by stage, main-thread hiccups and
 * recomposition bursts, all stamped with the screen and what the person was doing, and nothing at all while it is off.
 */
class PerfDebugRecorderTest {
    private var now = 1_000L

    private fun recorder(on: Boolean = true): PerfDebugRecorder =
        PerfDebugRecorder(nowMs = { now }).also { it.switch.set(on) }

    private fun lateFrame(
        layout: Long = 0,
        draw: Long = 0,
        sync: Long = 0,
        swap: Long = 0,
        gpu: Long? = null,
        input: Long = 0,
        animation: Long = 0,
    ) = FrameStages(
        totalNs = 40_000_000,
        deadlineNs = 16_600_000,
        inputNs = input,
        animationNs = animation,
        layoutMeasureNs = layout,
        drawNs = draw,
        syncNs = sync,
        swapBuffersNs = swap,
        gpuNs = gpu,
    )

    @Test
    fun `B-PERFDBG-001 the slow-frame ring keeps the newest 128 late frames and skips frames on time`() {
        val ring = FrameStageRing()
        val tag = FrameTagSnapshot.Unknown
        assertFalse(ring.offer(FrameStages(totalNs = 10_000_000, deadlineNs = 16_600_000), tag, atMs = 0))
        repeat(200) { i -> assertTrue(ring.offer(lateFrame(layout = 30_000_000), tag, atMs = i.toLong())) }
        assertEquals(128, FrameStageRing.CAPACITY)
        assertEquals(128, ring.entries().size)
        assertEquals(72L, ring.entries().first().atMs, "the oldest frames leave first")
        assertEquals(199L, ring.entries().last().atMs)
    }

    @Test
    fun `B-PERFDBG-002 a slow frame is classed by its dominant stage`() {
        assertEquals(FrameStageKind.CpuLayoutDraw, FrameStageKind.of(lateFrame(layout = 12_000_000, draw = 14_000_000)))
        val gpuBound = lateFrame(draw = 2_000_000, sync = 9_000_000, gpu = 20_000_000)
        assertEquals(FrameStageKind.GpuSync, FrameStageKind.of(gpuBound))
        assertEquals(FrameStageKind.GpuSync, FrameStageKind.of(lateFrame(draw = 3_000_000, swap = 8_000_000)))
        val inputBound = lateFrame(draw = 1_000_000, input = 6_000_000, animation = 9_000_000)
        assertEquals(FrameStageKind.InputAnim, FrameStageKind.of(inputBound))
        assertEquals("CPU_LAYOUT_DRAW", FrameStageKind.CpuLayoutDraw.wire)
        assertEquals("GPU_SYNC", FrameStageKind.GpuSync.wire)
        assertEquals("INPUT_ANIM", FrameStageKind.InputAnim.wire)
    }

    @Test
    fun `B-PERFDBG-003 every entry carries the screen, the interaction and the surface style`() {
        val recorder = recorder()
        recorder.tags.route = "chat"
        recorder.tags.interaction = FrameInteraction.ofWord("scrolling")
        recorder.tags.surfaceStyle = "glass"
        assertTrue(recorder.frame(lateFrame(draw = 30_000_000)))
        recorder.hiccup(stallMs = 120, frames = listOf("a.B.c:1"))
        val tag = FrameTagSnapshot("chat", FrameInteraction.Scrolling, "glass")
        assertEquals(tag, recorder.frames.entries().single().tag)
        assertEquals(tag, recorder.hiccups.entries().single().tag)
        assertEquals(FrameInteraction.KeyboardUp, FrameInteraction.ofWord("keyboard"))
        assertEquals(FrameInteraction.SheetOpen, FrameInteraction.ofWord("menu"))
        assertEquals(FrameInteraction.Streaming, FrameInteraction.ofWord("streaming"))
        assertEquals(FrameInteraction.Idle, FrameInteraction.ofWord("anything else"))
    }

    @Test
    fun `B-PERFDBG-004 the hiccup ring keeps the newest 64 stalls with at most 20 sanitized frames each`() {
        val recorder = recorder()
        val deep = (1..30).map { HiccupFrames.frame("com.example.Deep\$Inner", "run", it) }
        repeat(70) { i -> recorder.hiccup(stallMs = 60L + i, frames = deep) }
        assertEquals(64, HiccupFrames.CAPACITY)
        assertEquals(64, recorder.hiccups.entries().size)
        assertEquals(66L, recorder.hiccups.entries().first().stallMs)
        assertEquals(HiccupFrames.MAX_FRAMES, recorder.hiccups.entries().last().frames.size)
        assertEquals("com.example.Deep\$Inner.run:1", deep.first())
        // Only the class, the method and the line, in name characters: spaces, quotes and `=` never pass.
        val odd = HiccupFrames.frame("a.B \"said: password=x\"", "lambda\$0(y)", 7)
        assertTrue(Regex("[A-Za-z0-9_$.<>-]+:7").matches(odd), odd)
        assertEquals("?.?:-2", HiccupFrames.frame("", " ", -2))
    }

    @Test
    fun `B-PERFDBG-005 a surface recomposed more than 30 times in a second is a burst, 30 is not`() {
        val recorder = recorder()
        repeat(31) { recorder.recomposed("chat.transcript") }
        repeat(30) { recorder.recomposed("chats.recent") }
        now += 1_000
        recorder.recomposed("chat.transcript")
        recorder.recomposed("chats.recent")
        val bursts = recorder.recomps.bursts()
        assertEquals(1, bursts.size)
        assertEquals("chat.transcript", bursts.single().surface)
        assertEquals(31, bursts.single().perSecond)
        assertEquals(31, RecompBurstCounter.THRESHOLD_PER_SECOND + 1)
    }

    @Test
    fun `B-PERFDBG-006 a burst still running when the report is taken is in the report`() {
        val recorder = recorder()
        repeat(45) { recorder.recomposed("chat.turnWork") }
        val json = recorder.reportJson(Redactor())!!
        val burst = json["recompBursts"]!!.jsonArray.single().jsonObject
        assertEquals("chat.turnWork", burst["surface"]!!.jsonPrimitive.content)
        assertEquals(45, burst["perSecond"]!!.jsonPrimitive.int)
    }

    @Test
    fun `B-PERFDBG-007 while the switch is off nothing is counted, sampled or kept`() {
        val recorder = recorder(on = false)
        assertFalse(recorder.frame(lateFrame(draw = 30_000_000)))
        recorder.hiccup(stallMs = 500, frames = listOf("a.B.c:1"))
        repeat(100) { recorder.recomposed("chat.transcript") }
        now += 2_000
        recorder.recomposed("chat.transcript")
        assertEquals(0, recorder.frames.entries().size)
        assertEquals(0, recorder.hiccups.entries().size)
        assertEquals(0, recorder.recomps.trackedSurfaces, "no per-surface window is even opened")
        assertTrue(recorder.recomps.bursts().isEmpty())
        assertTrue(recorder.isEmpty())
        assertNull(recorder.reportJson(Redactor()))
    }

    @Test
    fun `B-PERFDBG-008 the report is redacted JSON with slow frames, hiccups and bursts`() {
        val redactor = Redactor()
        redactor.registerSecret("hunter2-fake-secret")
        val recorder = recorder()
        recorder.tags.route = "chat hunter2-fake-secret"
        recorder.tags.surfaceStyle = "solid"
        recorder.frame(lateFrame(sync = 5_000_000, gpu = 25_000_000))
        recorder.hiccup(stallMs = 95, frames = listOf(HiccupFrames.frame("hunter2-fake-secret.Owner", "draw", 12)))
        repeat(40) { recorder.recomposed("chats.rightNow") }
        val json: JsonObject = recorder.reportJson(redactor)!!
        val text = json.toString()
        assertFalse("hunter2-fake-secret" in text, text)
        assertEquals("redacted-app-local", json["privacy"]!!.jsonPrimitive.content)
        val frame = json["slowFrames"]!!.jsonArray.single().jsonObject
        assertEquals("GPU_SYNC", frame["stage"]!!.jsonPrimitive.content)
        assertEquals("solid", frame["surfaceStyle"]!!.jsonPrimitive.content)
        assertEquals("idle", frame["interaction"]!!.jsonPrimitive.content)
        assertTrue("gpuMs" in frame)
        val hiccup = json["hiccups"]!!.jsonArray.single().jsonObject
        assertEquals(95L, hiccup["stallMs"]!!.jsonPrimitive.long)
        assertTrue(hiccup["frames"]!!.jsonArray.single().jsonPrimitive.content.endsWith(".Owner.draw:12"))
        assertEquals(1, json["recompBursts"]!!.jsonArray.size)
        recorder.clear()
        assertTrue(recorder.isEmpty())
    }
}
