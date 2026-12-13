package io.github.eslamasabry.opencode_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeProcessTreeTest {
    // The emulator case of build 2400: terminal proot 12489 runs bash 12493;
    // `(python3 -m http.server 8765 &)` left python 12603 with parent 1,
    // still traced by 12489.
    private val parents = mapOf(12489 to 12037, 12493 to 12489, 12603 to 1, 900 to 1, 12700 to 12603)

    @Test fun anOrphanTracedByTheRootIsBelowIt() {
        val tracers = mapOf(12493 to 12489, 12603 to 12489, 12700 to 12489)
        assertEquals(listOf(12493, 12603, 12700),
            NativeProcessTree.descendants(12489, parents, tracers).sorted())
    }

    @Test fun anOrphanTracedByAChildIsBelowTheRootToo() {
        val tracers = mapOf(12603 to 12493)
        assertEquals(listOf(12493, 12603, 12700),
            NativeProcessTree.descendants(12489, parents, tracers).sorted())
    }

    @Test fun anOrphanOfAnotherTracerOrNoneIsNotAdopted() {
        // 900 is a system daemon under init: no tracer, or a stranger's.
        assertEquals(listOf(12493), NativeProcessTree.descendants(12489, parents, emptyMap()))
        assertEquals(listOf(12493),
            NativeProcessTree.descendants(12489, parents, mapOf(900 to 4242, 12603 to 1)))
    }

    @Test fun theRootIsNeverItsOwnDescendant() {
        val cyclic = mapOf(5 to 6, 6 to 5)
        assertEquals(listOf(6), NativeProcessTree.descendants(5, cyclic, mapOf(5 to 6)))
    }

    @Test fun tracerIsReadFromStatus() {
        assertEquals(12489, NativeProcessTree.tracerOf("Name:\tpython3\nPPid:\t1\nTracerPid:\t12489\nUid:\t0\n"))
        assertNull(NativeProcessTree.tracerOf("Name:\tbash\nTracerPid:\t0\n"))
        assertNull(NativeProcessTree.tracerOf("Name:\tbash\n"))
        assertNull(NativeProcessTree.tracerOf("TracerPid:\tx\n"))
    }

    // Issue #176: AI Team's step 3 said restart_required right after step 2 had stopped OpenCode and the terminals.

    @Test fun `issue 184 only the app's own live unconfined children are stopped before the phone engine starts`() {
        val children = listOf("installer-unconfined", "agent-confined", "ended-unconfined", "unknown")
        val alive =
            mapOf(
                "installer-unconfined" to true,
                "agent-confined" to true,
                "ended-unconfined" to false,
                "unknown" to true,
            )
        val confined =
            mapOf("installer-unconfined" to false, "agent-confined" to true, "ended-unconfined" to false)
        assertEquals(
            listOf("installer-unconfined", "unknown"),
            PhoneEngineGate.unconfinedToStop(children, { alive.getValue(it) }, { confined[it] }),
        )
        assertEquals(emptyList<String>(), PhoneEngineGate.unconfinedToStop(listOf("a"), { true }, { true }))
    }

    @Test fun `B-LINUX-620 a zombie or ended child is no stray that blocks the phone engine`() {
        assertEquals('Z', PhoneEngineGate.procState("4242 (bash) Z 1 4242 4242 0 -1"))
        // comm may hold spaces and parens: the state follows the last one.
        assertEquals('S', PhoneEngineGate.procState("77 (a) b (c)) S 1 77 77 0 -1"))
        assertNull(PhoneEngineGate.procState("77"))
        assertEquals(true, PhoneEngineGate.procGone('Z'))
        assertEquals(true, PhoneEngineGate.procGone('X'))
        assertEquals(false, PhoneEngineGate.procGone('S'))
        assertEquals(false, PhoneEngineGate.procGone('R'))
        // Unreadable state: not proven gone, so it still counts.
        assertEquals(false, PhoneEngineGate.procGone(null))
    }

    @Test fun `B-LINUX-620 the real uid comes from status when the folder looks root-owned`() {
        assertEquals(10234, PhoneEngineGate.statusRealUid("Name:\tnode\nState:\tS\nUid:\t10234\t10234\t10234\t10234\n"))
        assertNull(PhoneEngineGate.statusRealUid("Name:\tnode\n"))
        assertNull(PhoneEngineGate.statusRealUid("Uid:\tx\n"))
    }

    @Test fun `B-LINUX-620 a root-owned process whose status cannot be read is not the app's`() {
        val app = 10234
        // SELinux refuses /proc/1/status (init) and other system processes: never a stray of the app.
        assertEquals(false, PhoneEngineGate.runsAsApp(0, app) { null })
        // A non-dumpable app process looks root-owned; its status still names the app.
        assertEquals(true, PhoneEngineGate.runsAsApp(0, app) { app })
        assertEquals(false, PhoneEngineGate.runsAsApp(0, app) { 1000 })
        assertEquals(true, PhoneEngineGate.runsAsApp(app, app) { null })
        assertEquals(false, PhoneEngineGate.runsAsApp(1000, app) { app })
    }

    @Test fun `B-LINUX-620 a server or terminal still exiting clears within the bounded wait`() {
        var clock = 0L
        val pauses = mutableListOf<Long>()
        var left = 2
        val blocker =
            PhoneEngineGate.awaitNoBlocker(1_500L, 100L, { clock }, { clock += it; pauses += it }) {
                if (left-- > 0) "server" else null
            }
        assertNull(blocker)
        assertEquals(listOf(100L, 100L), pauses)
    }

    @Test fun `B-LINUX-620 a real blocker is named once the bounded wait is over`() {
        var clock = 0L
        var pauses = 0
        val blocker =
            PhoneEngineGate.awaitNoBlocker(1_500L, 100L, { clock }, { clock += it; pauses++ }) { "terminal" }
        assertEquals("terminal", blocker)
        assertEquals(15, pauses)
    }

    @Test fun `B-LINUX-620 nothing blocking starts at once, without a wait`() {
        var pauses = 0
        assertNull(PhoneEngineGate.awaitNoBlocker(1_500L, 100L, { 0L }, { pauses++ }) { null })
        assertEquals(0, pauses)
    }
}
