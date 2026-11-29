package io.github.eslamasabry.opencode_mobile

import java.io.File

/**
 * B-486: what one tap on "Try fast mode again" (Settings › Help) may do. Pure: the phone is read elsewhere and the
 * restarts are the app's.
 */
object LinuxFastRetry {
    /** Which of the app's own long-running programs run in compatible mode now. */
    data class Running(val openCodeCompatible: Boolean, val helperCompatible: Boolean)

    /** Nothing runs in compatible mode. */
    val NOTHING = Running(openCodeCompatible = false, helperCompatible = false)

    /**
     * [probe]: fast mode is tested now; false refuses the tap and leaves the saved mode alone. [restartOpenCode] and
     * [restartHelper]: what has to start again before the phone runs in fast mode.
     */
    data class Plan(val probe: Boolean, val restartOpenCode: Boolean, val restartHelper: Boolean)

    /**
     * What runs in compatible mode, read before the saved mode is touched. OpenCode: the kernel shows it without
     * proot's filter ([liveProotMode] "ptrace"), or the kernel does not say and the saved mode ([compatMarker])
     * decides. The agents' helper: always by the saved mode, the only record of how it was started (it keeps that
     * mode until its next start). [left]: what an earlier test that passed left running in compatible mode because
     * its restart had to wait; the saved mode is fast by then, so only this says it still runs the slow way.
     */
    fun running(
        compatMarker: Boolean,
        liveProotMode: String?,
        openCodeRunning: Boolean,
        helperRunning: Boolean,
        left: Running = NOTHING,
    ): Running =
        Running(
            openCodeCompatible =
                openCodeRunning && (compatMarker || liveProotMode == "ptrace" || left.openCodeCompatible),
            helperCompatible = helperRunning && (compatMarker || left.helperCompatible),
        )

    /**
     * Whether a restart is safe. An agent at work is never idle, even when OpenCode itself is stopped. A running
     * OpenCode must also be idle; a stopped one does not block the retry.
     */
    fun phoneIdle(serverRunning: Boolean, serverIdle: Boolean, agentBusy: Boolean): Boolean =
        !agentBusy && (!serverRunning || serverIdle)

    /**
     * Whether OpenCode may be restarted now. Re-checked immediately before the restart: an agent that started
     * working after the plan was made still blocks it, and a server that may not be replaced is left alone.
     */
    fun openCodeRestartAllowed(agentBusy: Boolean, mayUpdate: Boolean): Boolean = !agentBusy && mayUpdate

    /** How long one automatic fast probe blocks the next, unless the app version changes first. */
    const val COOLDOWN_WINDOW_MS: Long = 7L * 24 * 60 * 60 * 1000

    /** One saved automatic fast probe: the app version it ran on, and when. */
    data class Cooldown(val versionName: String, val versionCode: Int, val triedAtEpochMs: Long)

    /**
     * Whether an automatic fast probe may run. A saved attempt blocks another while the version is unchanged and
     * fewer than [COOLDOWN_WINDOW_MS] have passed. A missing record, a new version, or a week since the attempt
     * allows one. The record is on disk, so a process kill does not allow another attempt.
     */
    fun cooldownAllows(saved: Cooldown?, versionName: String, versionCode: Int, nowEpochMs: Long): Boolean {
        val sameVersion = saved != null && saved.versionName == versionName && saved.versionCode == versionCode
        val stillCooling = saved != null && nowEpochMs - saved.triedAtEpochMs < COOLDOWN_WINDOW_MS
        return !(sameVersion && stillCooling)
    }

    /** [text] from [readCooldownText], or null when it is missing or not three fields. */
    fun cooldownOf(text: String?): Cooldown? {
        val parts = text?.split('|')
        val name = parts?.getOrNull(0)
        val code = parts?.getOrNull(1)?.toIntOrNull()
        val at = parts?.getOrNull(2)?.toLongOrNull()
        val extra = parts?.getOrNull(FIELD_EXTRA)
        val wellFormed = name != null && name.isNotEmpty() && code != null && at != null && extra == null
        return if (wellFormed) Cooldown(name, code, at) else null
    }

    /** The on-disk cooldown as `versionName|versionCode|triedAtEpochMs`, or null when it is missing or unreadable. */
    fun readCooldownText(file: File): String? = CooldownFile.read(file)

    /** Writes the cooldown atomically. A symlink is refused so the write cannot leave the app's folder. */
    fun writeCooldown(file: File, versionName: String, versionCode: Int, triedAtEpochMs: Long) {
        CooldownFile.write(file, versionName, versionCode, triedAtEpochMs)
    }

    private const val FIELD_EXTRA = 3

    private object CooldownFile {
        private const val MAX_BYTES = 256L

        fun read(file: File): String? =
            try {
                raw(file)?.takeIf { cooldownOf(it) != null }
            } catch (_: java.io.IOException) {
                null
            } catch (_: SecurityException) {
                null
            }

        fun write(file: File, versionName: String, versionCode: Int, triedAtEpochMs: Long) {
            val parent = file.parentFile
            val nameSafe = versionName.isNotEmpty() && '|' !in versionName && '\n' !in versionName
            if (parent != null && nameSafe) writeAt(file, parent, "$versionName|$versionCode|$triedAtEpochMs")
        }

        private fun raw(file: File): String? {
            val readable = file.isFile && !isLink(file) && file.length() <= MAX_BYTES
            return if (readable) file.readText().trim() else null
        }

        private fun writeAt(file: File, parent: File, text: String) {
            try {
                val tmp = File(parent, "${file.name}.new")
                val ready = !isLink(file) && !isLink(parent) && !isLink(tmp) && (parent.isDirectory || parent.mkdirs())
                if (ready) replace(file, tmp, text)
            } catch (_: java.io.IOException) {
                // A failed write leaves the previous record; the next idle retry can try again.
            } catch (_: SecurityException) {
                // A failed write leaves the previous record; the next idle retry can try again.
            }
        }

        private fun replace(file: File, tmp: File, text: String) {
            tmp.writeText(text)
            if (!tmp.renameTo(file) && !isLink(file)) file.writeText(text)
            if (tmp.exists()) tmp.delete()
        }

        private fun isLink(file: File): Boolean =
            try {
                java.nio.file.Files.isSymbolicLink(file.toPath())
            } catch (_: java.io.IOException) {
                true
            } catch (_: SecurityException) {
                true
            }
    }

    /**
     * Something that runs in compatible mode has to start again, which is safe only while the phone's work is idle
     * ([idle]): a phone that is not idle refuses the tap and nothing is touched. With nothing to restart, fast mode
     * is tested whatever is running.
     */
    fun plan(running: Running, idle: Boolean): Plan {
        val openCode = running.openCodeCompatible
        val helper = running.helperCompatible
        if (!idle && (openCode || helper)) return Plan(probe = false, restartOpenCode = false, restartHelper = false)
        return Plan(probe = true, restartOpenCode = openCode, restartHelper = helper)
    }

    /**
     * Whether the row may read Fast after a test that passed: only when everything that ran in compatible mode
     * started again ([openCodeRestarted], [helperRestarted]); what did not run needs no restart.
     */
    fun fastReached(plan: Plan, openCodeRestarted: Boolean, helperRestarted: Boolean): Boolean =
        plan.probe &&
            (!plan.restartOpenCode || openCodeRestarted) &&
            (!plan.restartHelper || helperRestarted)

    /**
     * B-486: automatic fast-mode retry decision (no user toggle). Decides whether to probe fast mode and/or
     * restart components running in compatible mode when no agent is working. Already fast -> no-op; active
     * work -> defer; [alreadyTriedThisRun] (the on-disk cooldown) -> no new probe.
     */
    fun autoPlan(
        compatMarker: Boolean,
        running: Running,
        fastWaiting: Boolean,
        idle: Boolean,
        alreadyTriedThisRun: Boolean,
    ): Plan {
        val openCode = running.openCodeCompatible
        val helper = running.helperCompatible
        val anyRunning = openCode || helper
        return when {
            !compatMarker && !anyRunning -> Plan(probe = false, restartOpenCode = false, restartHelper = false)
            fastWaiting && !compatMarker ->
                if (idle) Plan(probe = false, restartOpenCode = openCode, restartHelper = helper)
                else Plan(probe = false, restartOpenCode = false, restartHelper = false)
            alreadyTriedThisRun -> Plan(probe = false, restartOpenCode = false, restartHelper = false)
            anyRunning && !idle -> Plan(probe = false, restartOpenCode = false, restartHelper = false)
            else -> Plan(probe = true, restartOpenCode = openCode, restartHelper = helper)
        }
    }
}
