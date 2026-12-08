package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * B-CHAT-059: a picture a phone agent saves outside the project folder and names in its reply is listed and read
 * through the agents' helper; anything else outside the project stays unread.
 */
class ChatPhonePicturesTest {
    /** The phone agents' helper: the project is /root/projects; every check and read is recorded. */
    private class PhoneWorld(helper: Boolean = true) : FakeChatWorld() {
        override val serverIsAgentHelper: Boolean = helper
        override val directory: String = "/root/projects"
        var picture: Outcome<ByteArray> = Outcome.Ok(byteArrayOf(1, 2, 3))

        override suspend fun readPicture(path: String): Outcome<ByteArray> {
            calls += "read $path"
            return picture
        }
    }

    private fun PhoneWorld.rows(vararg rows: TranscriptRow): PhoneWorld = apply { transcript.value = stateOf(*rows) }

    private fun presenter(world: PhoneWorld) = ChatPresenter(world, RecordingNavigator(), Immediate)

    /** What the world was asked about files: checks and reads only. */
    private fun PhoneWorld.fileCalls(): List<String> =
        calls.filter { it.startsWith("exists ") || it.startsWith("read ") }

    private fun named(path: String) = block("u1", "a1", "p", 0, "Here it is: ![Image]($path)")

    @Test
    fun `B-CHAT-059 the phone agent's outside picture its reply names is confirmed on the helper`() {
        val world = PhoneWorld().rows(prompt("u1", "take a screenshot"), named(SHOT), footer("u1"))
        world.serverFiles += SHOT
        val p = presenter(world)
        p.checkPaths(listOf(SHOT))
        assertTrue(SHOT in p.current().confirmedPaths, "the reply's own picture is confirmed")
        assertEquals(listOf("exists $SHOT"), world.fileCalls(), "asked by its absolute path")
    }

    @Test
    fun `B-CHAT-059 the phone agent's outside picture its reply names is read for its thumbnail`() = runTest {
        val world = PhoneWorld().rows(prompt("u1", "take a screenshot"), named(SHOT), footer("u1"))
        val p = presenter(world)
        val bytes = assertNotNull(p.readPicture(SHOT), "the picture's bytes")
        assertContentEquals(byteArrayOf(1, 2, 3), bytes)
        assertEquals(listOf("read $SHOT"), world.fileCalls())
    }

    @Test
    fun `B-CHAT-059 the phone agent's outside picture its reply names opens in the viewer`() {
        val world = PhoneWorld().rows(prompt("u1", "take a screenshot"), named(SHOT), footer("u1"))
        val p = presenter(world)
        p.openPicture(SHOT, SHOT_NAME)
        val shown = assertNotNull(p.current().picture)
        assertFalse(shown.failed, "the picture was read")
        assertEquals(3, shown.bytes?.size)
    }

    @Test
    fun `B-CHAT-059 a relative path that climbs out with dot-dot is not read`() = runTest {
        val climbing = "../shots/$SHOT_NAME"
        val world = PhoneWorld().rows(prompt("u1", "take a screenshot"), named(climbing), footer("u1"))
        world.serverFiles += climbing
        val p = presenter(world)
        p.checkPaths(listOf(climbing))
        assertNull(p.readPicture(climbing))
        assertEquals(emptyList(), world.fileCalls())
    }

    // ---- Guards: these hold today and must keep holding.

    @Test
    fun `B-CHAT-059 a non-picture outside the project named in a reply is neither listed nor read`() = runTest {
        val secret = "/tmp/secret.txt"
        val reply = block("u1", "a1", "p", 0, "Saved to $secret")
        val world = PhoneWorld().rows(prompt("u1", "save it"), reply, footer("u1"))
        world.serverFiles += secret
        val p = presenter(world)
        p.checkPaths(listOf(secret))
        assertNull(p.readPicture(secret))
        p.openPicture(secret, "secret.txt")
        assertTrue(p.current().picture!!.failed)
        assertTrue(secret !in p.current().confirmedPaths)
        assertEquals(emptyList(), world.fileCalls())
    }

    @Test
    fun `B-CHAT-059 an outside picture only the person or a thought named is neither listed nor read`() = runTest {
        val world =
            PhoneWorld()
                .rows(
                    prompt("u1", "look at ![Image]($SHOT)"),
                    thought("u1", "a1", "t", "maybe $SHOT"),
                    block("u1", "a1", "p", 0, "I looked."),
                    footer("u1"),
                )
        world.serverFiles += SHOT
        assertNotRead(world, SHOT)
    }

    @Test
    fun `B-CHAT-059 an outside picture nobody named is neither listed nor read`() = runTest {
        val world = PhoneWorld().rows(prompt("u1", "hi"), block("u1", "a1", "p", 0, "Hello."), footer("u1"))
        world.serverFiles += SHOT
        assertNotRead(world, SHOT)
    }

    @Test
    fun `B-CHAT-059 an outside picture whose path climbs with dot-dot is neither listed nor read`() = runTest {
        val climbing = "/tmp/shots/../shots/$SHOT_NAME"
        val world = PhoneWorld().rows(prompt("u1", "take a screenshot"), named(climbing), footer("u1"))
        world.serverFiles += climbing
        assertNotRead(world, climbing)
    }

    @Test
    fun `B-CHAT-059 an outside picture on a server that is not the agents' helper is neither listed nor read`() =
        runTest {
            val world = PhoneWorld(helper = false).rows(prompt("u1", "take a screenshot"), named(SHOT), footer("u1"))
            world.serverFiles += SHOT
            assertNotRead(world, SHOT)
        }

    @Test
    fun `B-CHAT-059 a picture inside the project is still read by its place there`() = runTest {
        val inside = "/root/projects/out/plot.png"
        val world = PhoneWorld(helper = false).rows(prompt("u1", "plot"), named(inside), footer("u1"))
        world.serverFiles += "out/plot.png"
        val p = presenter(world)
        p.checkPaths(listOf(inside))
        assertTrue(inside in p.current().confirmedPaths)
        assertNotNull(p.readPicture(inside))
        assertEquals(listOf("exists out/plot.png", "read out/plot.png"), world.fileCalls())
    }

    private suspend fun assertNotRead(world: PhoneWorld, path: String) {
        val p = presenter(world)
        p.checkPaths(listOf(path))
        assertNull(p.readPicture(path), "not read")
        p.openPicture(path, path.substringAfterLast('/'))
        assertTrue(p.current().picture!!.failed, "the viewer says it cannot show it")
        assertTrue(path !in p.current().confirmedPaths, "not confirmed")
        assertEquals(emptyList(), world.fileCalls(), "the server was asked nothing")
    }

    private companion object {
        val SHOT_NAME = "0123456789abcdef".repeat(4) + ".png"
        val SHOT = "/tmp/shots/$SHOT_NAME"
    }
}
