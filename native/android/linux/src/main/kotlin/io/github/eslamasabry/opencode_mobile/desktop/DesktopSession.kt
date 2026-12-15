package io.github.eslamasabry.opencode_mobile.desktop

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import io.github.eslamasabry.opencode_mobile.BuiltinDnsConfig
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One foreground session, owned by its activity. The agent root and installer journal are never touched. */
public class DesktopSession(
    context: Context,
    private val project: String?,
    private val geometry: String,
    private val report: (Phase, Int) -> Unit,
    private val draw: (Int, Int, IntArray) -> Unit,
) : Closeable {
    public enum class Phase { DOWNLOAD, UNPACK, INSTALL, START, RUNNING, BUSY, BLOCKED, STORAGE, FOLDER, FAILED, CLOSED }

    private val app = context.applicationContext
    private val linux = BuiltinLinux.get(app)
    private val stopped = AtomicBoolean()
    private val commands = ArrayBlockingQueue<(DesktopRfb) -> Unit>(512)
    @Volatile private var channel: LocalSocket? = null
    @Volatile private var child: Process? = null
    private var phase = Phase.START

    private fun enter(value: Phase) {
        phase = value
        report(value, -1)
    }

    public fun start() {
        require(geometry in listOf("960x600", "1280x800", "1600x900"))
        Thread({ runSession() }, "desktop-session").start()
    }

    private fun runSession() {
        if (!active.compareAndSet(false, true)) return enter(Phase.BUSY)
        var result = Phase.CLOSED
        try {
            if (linux.prootIsConfined) {
                result = Phase.BLOCKED
                return
            }
            val root = File(app.filesDir, ROOT)
            if (!installed(app)) {
                if (app.filesDir.usableSpace < MIN_SPACE) {
                    result = Phase.STORAGE
                    return
                }
                setup(root)
            }
            if (stopped.get()) return
            val folder = project?.let {
                try {
                    DesktopWorkspace.resolve(app.filesDir, it)
                } catch (_: Exception) {
                    result = Phase.FOLDER
                    return
                }
            }
            enter(Phase.START)
            BuiltinDnsConfig.sync(app, root)
            val socket = File(root, "tmp/desk.sock")
            check(socket.parentFile?.canonicalFile == File(root.canonicalFile, "tmp"))
            Files.deleteIfExists(socket.toPath())
            val process = launch(root, folder, "session")
            val connection = connect(socket, process)
            channel = connection
            if (stopped.get()) return
            var first = true
            val remote = DesktopRfb(connection.inputStream, connection.outputStream) { width, height, pixels ->
                if (first) {
                    first = false
                    enter(Phase.RUNNING)
                }
                draw(width, height, pixels)
            }
            val writer = Thread({ send(remote) }, "desktop-input")
            writer.start()
            try {
                remote.run()
            } finally {
                writer.interrupt()
            }
        } catch (_: Exception) {
            if (!stopped.get()) result = Phase.FAILED
        } finally {
            try {
                channel?.close()
            } catch (_: IOException) {
                // Reader already ended.
            }
            try {
                stopChild()
            } finally {
                active.set(false)
                report(result, phase.ordinal)
            }
        }
    }

    private fun setup(root: File) {
        val staging = File(app.filesDir, "desktop-installing")
        enter(Phase.DOWNLOAD)
        discard(staging)
        check(staging.mkdir())
        linux.unpackDesktopBase(staging, object : BuiltinLinux.InstallProgress {
            override val cancelled: Boolean get() = stopped.get()
            override fun stage(which: BuiltinLinux.InstallStage) = enter(Phase.UNPACK)
            override fun bytes(done: Long, total: Long) {
                if (total > 0) report(phase, (done * 100 / total).toInt().coerceIn(0, 100))
            }
        })
        check(!stopped.get())
        enter(Phase.INSTALL)
        BuiltinDnsConfig.sync(app, staging)
        File(staging, "root/Workspace").mkdirs()
        val process = launch(staging, null, "install")
        check(process.waitFor(35, TimeUnit.MINUTES) && process.exitValue() == 0 && !stopped.get())
        child = null
        File(staging, READY).writeText(BuiltinLinux.desktopImage().sha256)
        check(!root.exists() && staging.renameTo(root))
    }

    private fun discard(file: File) {
        if (Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            file.listFiles()?.forEach { discard(it) }
        }
        Files.deleteIfExists(file.toPath())
    }

    private fun launch(root: File, folder: File?, name: String): Process {
        val script = app.assets.open("desktop/$name.sh").bufferedReader().use { it.readText() }
        check(!stopped.get())
        val process = linux.startDesktop(root, folder, script, geometry)
        child = process
        check(!stopped.get())
        process.outputStream.close()
        // Never persist guest output, terminal text, file names or environment values.
        Thread({
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    var packages = 0
                    lines.forEach { if (name == "install" && it.startsWith("Unpacking ")) report(Phase.INSTALL, ++packages) }
                }
            } catch (_: IOException) {
                // Closed by stop.
            }
        }, "desktop-output").start()
        return process
    }

    private fun connect(file: File, process: Process): LocalSocket {
        val address = LocalSocketAddress(file.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM)
        repeat(300) {
            check(process.isAlive && !stopped.get())
            if (file.exists()) {
                val socket = LocalSocket()
                try {
                    socket.connect(address)
                    return socket
                } catch (_: IOException) {
                    socket.close()
                }
            }
            Thread.sleep(100)
        }
        throw IOException("Display unavailable")
    }

    private fun send(remote: DesktopRfb) {
        try {
            while (!stopped.get()) commands.take()(remote)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: IOException) {
            close()
        }
    }

    public fun key(symbol: Int, down: Boolean) {
        if (!commands.offer { it.key(symbol, down) }) close()
    }

    public fun pointer(x: Int, y: Int, mask: Int) {
        if (!commands.offer { it.pointer(x, y, mask) }) close()
    }

    @Synchronized
    private fun stopChild() {
        child?.let { BuiltinLinux.stopTree(it) }
        child = null
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        Thread({
            try {
                channel?.close()
            } catch (_: IOException) {
                // Closed by the reader.
            }
            stopChild()
        }, "desktop-stop").start()
    }

    public companion object {
        private const val ROOT = "desktop-v1"
        private const val READY = ".desktop-ready"
        private const val MIN_SPACE = 2_000_000_000L
        private val active = AtomicBoolean()
        public fun installed(context: Context): Boolean = File(File(context.filesDir, ROOT), READY).isFile
    }
}
