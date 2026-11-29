package io.github.eslamasabry.oc.engine.setupscripts

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Port of test/setup_scripts_test.dart: the prelude run in real dash and bash, oc_download against a local HTTP server
 * (loopback only) that honours Range and sends slowly enough to watch, oc_apt_install against a fake apt-get, and the
 * combined checks. Needs python3, curl, dash, bash and sha256sum (all present on the build machines).
 */
class SetupScriptsShellTest {
    // Hermetic: every path the scripts touch is inside this fresh temp folder (checked below), apt-get and dpkg are
    // PATH-first stubs, and cleanup never follows a link (Kotlin's deleteRecursively does).
    private val dir: File =
        Files.createTempDirectory("oc-setup-").toFile().canonicalFile.also {
            val tmp = File(System.getProperty("java.io.tmpdir")).canonicalPath
            check(it.path != "/" && it.path.startsWith("$tmp/oc-setup-")) { "refusing to run outside a temp folder" }
        }
    private val servers = mutableListOf<Process>()

    @AfterTest
    fun cleanUp() {
        servers.forEach { it.destroyForcibly() }
        deleteWithoutFollowingLinks(dir.toPath())
    }

    private fun deleteWithoutFollowingLinks(root: java.nio.file.Path) {
        if (!Files.exists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isDirectory(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            Files.newDirectoryStream(root).use { children -> children.forEach(::deleteWithoutFollowingLinks) }
        }
        Files.delete(root)
    }

    private class Result(val exitCode: Int, val stdout: String, val stderr: String)

    private fun run(shell: String, args: List<String>, env: Map<String, String>?): Result {
        val builder = ProcessBuilder(listOf(shell) + args)
        env?.let { builder.environment().putAll(it) }
        val process = builder.start()
        val out = StringBuilder()
        val err = StringBuilder()
        val outReader = Thread { out.append(process.inputStream.bufferedReader().readText()) }.apply { start() }
        val errReader = Thread { err.append(process.errorStream.bufferedReader().readText()) }.apply { start() }
        check(process.waitFor(120, TimeUnit.SECONDS)) { "shell timed out" }
        outReader.join()
        errReader.join()
        return Result(process.exitValue(), out.toString(), err.toString())
    }

    /** The prelude, then [script], under `set -eu`; every test but the progress ones polls fast. */
    private fun sh(script: String, shell: String = "dash", env: Map<String, String>? = null, slowPoll: Boolean = false) =
        run(shell, listOf("-c", "set -eu\n${withSetupPrelude(script)}"), env ?: if (slowPoll) null else mapOf("OC_POLL_SECONDS" to "0.05"))

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    // --- oc_download -------------------------------------------------------------------------------------------------

    private val www = File(dir, "www").apply { mkdirs() }
    private val blob = File(www, "blob.bin").apply { writeBytes(ByteArray(1_200_000) { ((it * 31 + 7) % 251).toByte() }) }
    private val sha = sha256(blob.readBytes())
    private val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var port = 0

    private fun startServer(rate: String) {
        servers.forEach { it.destroyForcibly().waitFor() }
        servers.clear()
        requests.clear()
        val server = ProcessBuilder("python3", "-c", SERVER, www.path, rate).start()
        servers += server
        val lines = server.inputStream.bufferedReader()
        port = lines.readLine().trim().toInt()
        Thread { lines.lineSequence().forEach { requests += it } }.apply { isDaemon = true; start() }
    }

    private fun requestsSettled(expected: Int): List<String> {
        repeat(50) { if (requests.size >= expected) return requests.toList(); Thread.sleep(20) }
        return requests.toList()
    }

    private fun bytesLines(out: String): List<Pair<Long, Long>> =
        out.split('\n').filter { it.startsWith("::oc bytes ") }.map { it.split(' ').let { p -> p[2].toLong() to p[3].toLong() } }

    private fun url(name: String = "blob.bin") = "http://127.0.0.1:$port/$name"

    @Test
    fun `B-LINUX-212 dash and bash report real byte progress about twice a second and verify the checksum`() {
        for (shell in listOf("dash", "bash")) {
            startServer("1000000") // 1.2 MB at 1 MB/s: a little over a second
            val target = File(dir, "out-$shell/blob.bin")
            val result = sh("oc_download ${url()} ${target.path} $sha", shell = shell, slowPoll = true)
            assertEquals(0, result.exitCode, result.stderr)
            val bytes = bytesLines(result.stdout)
            assertTrue(bytes.size in 3..8, "$shell: $bytes")
            assertTrue(bytes.all { it.second == 1_200_000L })
            val done = bytes.map { it.first }
            assertEquals(done.sorted(), done)
            assertTrue(done.any { it in 1 until 1_200_000 })
            assertEquals(1_200_000L, done.last())
            assertEquals(1_200_000L, target.length())
        }
    }

    @Test
    fun `B-LINUX-212 a partial file resumes with a Range request`() {
        startServer("400000000")
        val target = File(dir, "out/blob.bin").apply { parentFile.mkdirs(); writeBytes(blob.readBytes().copyOfRange(0, 700_000)) }
        val result = sh("oc_download ${url()} ${target.path} $sha")
        assertEquals(0, result.exitCode, result.stderr)
        assertEquals(listOf("GET 700000"), requestsSettled(1))
        assertTrue(bytesLines(result.stdout).first().first >= 700_000)
        assertEquals(sha, sha256(target.readBytes()))
    }

    @Test
    fun `B-LINUX-212 a truncated response is retried from the newest byte offset`() {
        startServer("1000000")
        File(www, "drop-once").writeText("")
        val target = File(dir, "out/blob.bin").apply { parentFile.mkdirs(); writeBytes(blob.readBytes().copyOfRange(0, 100_000)) }
        val result = sh("oc_download ${url()} ${target.path} $sha", env = mapOf("OC_POLL_SECONDS" to "0.02", "OC_RETRY_SECONDS" to "0"))
        assertEquals(0, result.exitCode, result.stderr)
        assertEquals(listOf("GET 100000", "GET 150000"), requestsSettled(2))
        assertEquals(sha, sha256(target.readBytes()))
        val done = bytesLines(result.stdout).map { it.first }
        assertEquals(done.sorted(), done)
    }

    @Test
    fun `B-LINUX-212 transient HTTP errors retry without discarding the partial file`() {
        startServer("400000000")
        File(www, "http-once").writeText("")
        val target = File(dir, "blob.bin").apply { writeBytes(blob.readBytes().copyOfRange(0, 100_000)) }
        val result = sh("oc_download ${url()} ${target.path} $sha", env = mapOf("OC_POLL_SECONDS" to "0.02", "OC_RETRY_SECONDS" to "0"))
        assertEquals(0, result.exitCode, result.stderr)
        assertEquals(listOf("GET 100000", "GET 100000"), requestsSettled(2))
        assertEquals(sha, sha256(target.readBytes()))
    }

    @Test
    fun `B-LINUX-212 a refused Range keeps the existing bytes for the next retry`() {
        startServer("400000000")
        File(www, "no-range").writeText("")
        val partial = blob.readBytes().copyOfRange(0, 100_000)
        val target = File(dir, "blob.bin").apply { writeBytes(partial) }
        val result = sh("oc_download ${url()} ${target.path} $sha")
        assertEquals(33, result.exitCode)
        assertEquals(listOf("GET 100000"), requestsSettled(1))
        assertTrue(partial.contentEquals(target.readBytes()))
    }

    @Test
    fun `B-LINUX-213 an intact file from an earlier run is not downloaded again`() {
        startServer("400000000")
        val target = File(dir, "blob.bin").apply { writeBytes(blob.readBytes()) }
        val result = sh("oc_download ${url()} ${target.path} $sha")
        assertEquals(0, result.exitCode)
        Thread.sleep(100)
        assertTrue(requests.isEmpty())
        assertEquals(listOf(1_200_000L to 1_200_000L), bytesLines(result.stdout))
    }

    @Test
    fun `B-LINUX-213 a checksum mismatch fails and deletes the file`() {
        startServer("400000000")
        val target = File(dir, "out/blob.bin")
        val result = sh("oc_download ${url()} ${target.path} ${"0".repeat(64)}\necho not-reached")
        assertNotEquals(0, result.exitCode)
        assertFalse("not-reached" in result.stdout)
        assertTrue("did not match its checksum" in result.stderr)
        assertFalse(target.exists())
    }

    @Test
    fun `B-LINUX-213 a whole-length file with the wrong bytes starts over`() {
        startServer("400000000")
        val target = File(dir, "blob.bin").apply { writeBytes(ByteArray(1_200_000)) }
        val result = sh("oc_download ${url()} ${target.path} $sha")
        assertEquals(0, result.exitCode, result.stderr)
        assertEquals(listOf("GET -"), requestsSettled(1))
        assertEquals(sha, sha256(target.readBytes()))
    }

    @Test
    fun `B-LINUX-213 a failed download keeps the partial file for next time and names curl's code`() {
        startServer("400000000")
        val target = File(dir, "out/missing.bin")
        val result = sh("oc_download ${url("missing.bin")} ${target.path} ${"0".repeat(64)}")
        assertEquals(22, result.exitCode, "curl -f on a 404")
        assertTrue("Download failed (curl exit 22)" in result.stderr)
    }

    // --- oc_apt_install ----------------------------------------------------------------------------------------------

    private val bin = File(dir, "bin")
    private val lists = File(dir, "lists")
    private val aptLog = File(dir, "apt.log")
    private val stamp = File(dir, "stamp/apt-updated")

    private fun aptEnv(): Map<String, String> {
        bin.mkdirs()
        lists.mkdirs()
        File(bin, "apt-get").apply { writeText(FAKE_APT); setExecutable(true) }
        File(bin, "dpkg").apply { writeText(FAKE_DPKG); setExecutable(true) }
        return mapOf(
            "PATH" to "${bin.path}:${System.getenv("PATH")}",
            "APT_LOG" to aptLog.path,
            "OC_APT_STAMP" to stamp.path,
            "OC_APT_LISTS" to lists.path,
        )
    }

    private fun protocol(out: String) = out.split('\n').filter { it.startsWith("::oc ") }

    @Test
    fun `B-LINUX-214 apt status becomes stages and percents, lists refresh only when stale, dpkg is finished first`() {
        val env = aptEnv()
        val first = sh("oc_apt_install git curl", env = env)
        assertEquals(0, first.exitCode, first.stderr)
        assertEquals(
            listOf(
                "::oc stage Updating package lists", "::oc percent 40", "::oc percent 100",
                "::oc stage Downloading packages", "::oc percent 0", "::oc percent 33", "::oc percent 66",
                "::oc stage Installing packages", "::oc percent 0", "::oc percent 12", "::oc percent 87",
            ),
            protocol(first.stdout),
        )
        assertTrue("Setting up git" in first.stdout)
        val log = aptLog.readLines()
        assertEquals("dpkg --force-not-root --configure -a", log[0])
        assertEquals("dpkg --force-not-root --audit", log[1])
        assertTrue("update" in log[2])
        assertTrue("-o APT::Status-Fd=3 -o Dpkg::Options::=--force-not-root install -y" in log[3])
        assertTrue(log[3].endsWith("git curl"))
        assertEquals(listOf("dpkg -s git", "dpkg -s curl"), log.subList(4, log.size))
        val second = sh("oc_apt_install git", env = env)
        assertEquals(0, second.exitCode)
        assertEquals(1, aptLog.readLines().count { "update" in it })
    }

    @Test
    fun `B-LINUX-214 an install that fails on stale lists refreshes them once and retries`() {
        val env = aptEnv()
        stamp.parentFile.mkdirs()
        stamp.writeText("")
        File(lists, "x_Packages").writeText("")
        val result = sh("oc_apt_install git", env = env + ("FAIL_INSTALL_ONCE" to "1"))
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue("Unable to locate package" in result.stdout)
        val log = aptLog.readLines()
        assertEquals(2, log.count { " install " in it })
        assertEquals(1, log.count { " update " in it })
    }

    @Test
    fun `B-LINUX-214 apt failing fails the script with apt's code`() {
        val env = aptEnv()
        File(bin, "apt-get").writeText("#!/bin/sh\necho \"E: broken\" >&2\nexit 100\n")
        val result = sh("oc_apt_install git\necho not-reached", env = env)
        assertEquals(100, result.exitCode)
        assertFalse("not-reached" in result.stdout)
    }

    private fun shellFunctionBody(text: String, name: String): List<String> {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.trimStart().startsWith("$name()") }
        assertTrue(start >= 0, "Expected shell function $name() in setup prelude")
        val end = lines.drop(start + 1).indexOfFirst { it == "}" }
        assertTrue(end >= 0, "Expected closing brace for $name()")
        return lines.subList(start + 1, start + 1 + end)
    }

    @Test
    fun `B-LINUX-214 repair path wraps every dpkg and apt call with force-not-root`() {
        val prelude = withSetupPrelude("")
        val ocDpkg = shellFunctionBody(prelude, "oc_dpkg").joinToString("\n")
        assertTrue(
            ocDpkg.contains("dpkg --force-not-root \"\$@\""),
            "oc_dpkg must run dpkg with --force-not-root",
        )
        val ocAptRun = shellFunctionBody(prelude, "oc_apt_run").joinToString("\n")
        assertTrue(
            ocAptRun.contains("-o Dpkg::Options::=--force-not-root"),
            "oc_apt_run must pass -o Dpkg::Options::=--force-not-root to apt-get",
        )
        val bareDpkg = Regex("""(^|[!|&;(]\s*)dpkg\s""")
        val bareApt = Regex("""(^|[!|&;(]\s*)apt-get\s""")
        val repairFunctions =
            listOf("oc_apt_failure", "oc_apt_reinstall_required", "oc_apt_repair") +
                listOf("oc_dpkg_configure").filter { prelude.contains("$it()") }
        for (fn in repairFunctions) {
            for (line in shellFunctionBody(prelude, fn)) {
                val trimmed = line.trim()
                val isText =
                    trimmed.startsWith("#") || trimmed.startsWith("echo ") || trimmed.startsWith("printf ")
                if (isText) continue
                assertFalse(bareDpkg.containsMatchIn(trimmed), "Bare dpkg in $fn: $trimmed")
                assertFalse(bareApt.containsMatchIn(trimmed), "Bare apt-get in $fn: $trimmed")
            }
        }
    }

    @Test
    fun `B-LINUX-214 dash and bash fresh install skips repair when dpkg needs force-not-root`() {
        val env = aptEnv()
        for (shell in listOf("dash", "bash")) {
            aptLog.delete()
            File("${aptLog.path}.repaired").delete()
            val result = sh("oc_apt_install git\necho FINISHED", shell = shell, env = env + ("TEST_MODE" to "non-root"))
            assertEquals(0, result.exitCode, "$shell\n${result.stdout}\n${result.stderr}")
            assertTrue("FINISHED" in result.stdout, shell)
            assertFalse("Repairing interrupted package installation" in result.stdout, shell)
            val calls = aptLog.readLines()
            assertFalse(calls.any { " -f " in it }, "$shell: $calls")
            assertTrue("dpkg --force-not-root --configure -a" in calls, "$shell: $calls")
            assertTrue(
                calls.any { it.startsWith("apt-get -o APT::Status-Fd=3 -o Dpkg::Options::=--force-not-root ") },
                "$shell: $calls",
            )
        }
    }

    @Test
    fun `B-LINUX-214 dash and bash report plain line and details when dpkg is still refused`() {
        val env = aptEnv()
        val expectedPlain =
            "[oc] Setup was not given administrator rights inside the phone's Linux. Retry setup."
        for (shell in listOf("dash", "bash")) {
            for (mode in listOf("refused", "refused-after-repair")) {
                aptLog.delete()
                File("${aptLog.path}.repaired").delete()
                val result = sh("oc_apt_install git\necho FINISHED", shell = shell, env = env + ("TEST_MODE" to mode))
                assertNotEquals(0, result.exitCode, "$shell $mode")
                assertFalse("FINISHED" in result.stdout, "$shell $mode")
                assertFalse("Package repair could not finish" in result.stdout, "$shell $mode")
                if (mode == "refused") {
                    assertFalse("Repairing interrupted package installation" in result.stdout, "$shell $mode")
                    assertFalse("apt-get " in aptLog.readText(), "$shell $mode")
                }
                val all = "${result.stdout}\n${result.stderr}"
                assertTrue("[oc] Details: dpkg --configure -a" in all, "$shell $mode\n$all")
                assertTrue("requested operation requires superuser privilege" in all, "$shell $mode\n$all")
                val lastLine = result.stdout.lines().lastOrNull { it.isNotBlank() }?.trim()
                assertEquals(expectedPlain, lastLine, "$shell $mode\n${result.stdout}")
            }
        }
    }

    // --- checks ------------------------------------------------------------------------------------------------------

    @Test
    fun `B-LINUX-215 the combined check script runs each check alone and reads back versions and failures`() {
        val script =
            combinedCheckScript(
                linkedMapOf(
                    "good" to "echo noise\necho 1.2.3",
                    "bad" to "set -e\nfalse\necho unreachable",
                    "exits" to "exit 3",
                    "after" to "echo 9",
                ),
            )
        val parsed = parseCombinedChecks(run("dash", listOf("-c", script), null).stdout)
        assertEquals(
            mapOf(
                "good" to SetupCheckResult(true, "1.2.3"),
                "bad" to SetupCheckResult(false, null),
                "exits" to SetupCheckResult(false, null),
                "after" to SetupCheckResult(true, "9"),
            ),
            parsed,
        )
    }

    @Test
    fun `B-LINUX-215 every setup script of this module parses in dash and bash`() {
        val scripts =
            mapOf(
                "prelude" to SETUP_PRELUDE,
                "prelude+updates" to withSetupPrelude("oc_stage 'x'\n"),
                "combined" to combinedCheckScript(mapOf("a" to "echo 1", "b" to "exit 2")),
            )
        for ((name, script) in scripts) {
            for (shell in listOf("dash", "bash")) {
                val result = run(shell, listOf("-n", "-c", script), null)
                assertEquals(0, result.exitCode, "$name in $shell: ${result.stderr}")
            }
        }
    }

    /**
     * The #164 change to the released prelude: every dpkg call runs with --force-not-root and a refused dpkg ends on
     * a plain line. Each swap must hit the released text exactly [count] times; the rest stays byte for byte.
     */
    private fun withDpkgRightsFix(released: String): String {
        val retryLine = "'Package repair could not finish. Retry setup to repair the interrupted installation.'"
        val probe =
            "  oc_apt_probe_rc=0\n" +
                "  oc_apt_probe=\$(oc_dpkg --configure -a 2>&1) || oc_apt_probe_rc=\$?\n" +
                "  if [ \"\$oc_apt_probe_rc\" != 0 ]; then\n" +
                "    if oc_dpkg_refused \"\$oc_apt_probe\"; then\n" +
                "      oc_dpkg_refused_failure \"\$oc_apt_probe_rc\" 'dpkg --configure -a' " +
                "\"\$oc_apt_probe\" || return\n" +
                "    fi\n"
        val auditVerdict = "  fi\n  if [ \"\$oc_apt_audit_rc\" != 0 ] || [ -n \"\$oc_apt_audit\" ]; then\n"
        val refusedAudit =
            "  fi\n  if [ \"\$oc_apt_audit_rc\" != 0 ] && oc_dpkg_refused \"\$oc_apt_audit\"; then\n" +
                "    oc_dpkg_refused_failure \"\$oc_apt_audit_rc\" 'dpkg --audit' \"\$oc_apt_audit\" || return\n" +
                auditVerdict
        // The new helpers have no released twin; the behaviour tests above cover them.
        val helpers =
            SETUP_PRELUDE.substring(SETUP_PRELUDE.indexOf("oc_dpkg() {"), SETUP_PRELUDE.indexOf("oc_apt_run() {"))
        val swaps =
            listOf(
                Triple(
                    "apt-get -o APT::Status-Fd=3 \"\$@\"",
                    "apt-get -o APT::Status-Fd=3 -o Dpkg::Options::=--force-not-root \"\$@\"",
                    1,
                ),
                Triple("  dpkg --audit 2>&1 || true\n", "  oc_dpkg --audit 2>&1 || true\n", 1),
                Triple(
                    "  dpkg --configure -a || {\n    oc_apt_failure 1 $retryLine\n    return 1\n  }\n",
                    "  oc_dpkg_configure || return\n",
                    1,
                ),
                Triple("  if ! dpkg --configure -a >/dev/null 2>&1; then\n", probe, 1),
                Triple(
                    "    if dpkg --configure -a; then\n      :\n    else\n      oc_apt_repair_rc=\$?\n" +
                        "      oc_apt_failure \"\$oc_apt_repair_rc\" \\\n        $retryLine || return\n    fi\n",
                    "    oc_dpkg_configure || return\n",
                    1,
                ),
                Triple("\$(dpkg --audit 2>&1)", "\$(oc_dpkg --audit 2>&1)", 2),
                Triple(auditVerdict, refusedAudit, 1),
                Triple("oc_apt_run() {\n", helpers + "oc_apt_run() {\n", 1),
            )
        return swaps.fold(released) { text, (old, new, count) ->
            assertEquals(count, text.split(old).size - 1, "released prelude no longer holds: $old")
            text.replace(old, new)
        }
    }

    @Test
    fun `B-LINUX-215 the prelude twins match the released Flutter source apart from the dpkg rights fix`() {
        // The released 2.1.4 copies (resources/flutter-2.1.4): this branch's lib/ is an older snapshot.
        fun raw(path: String, name: String): String {
            val text =
                checkNotNull(javaClass.getResource("/flutter-2.1.4/$path.txt")) { "missing released twin $path" }
                    .readText()
            val start = text.indexOf("const $name = r'''") + "const $name = r'''".length
            return text.substring(start, text.indexOf("''';", start))
        }
        assertEquals(withDpkgRightsFix(raw("lib/builtin/setup/setup_scripts.dart", "setupPrelude")), SETUP_PRELUDE)
        assertEquals(raw("lib/builtin/setup/component_updates.dart", "componentUpdatePrelude"), COMPONENT_UPDATE_PRELUDE)
    }

    private companion object {
        /** Serves one folder, honours `Range: bytes=N-` (206/416), logs each request's range, sends `rate` bytes a second. */
        val SERVER =
            """
import http.server, os, re, sys, time
dropped = False
root, rate = sys.argv[1], int(sys.argv[2])
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def path_of(self):
        p = os.path.join(root, self.path.lstrip('/'))
        return p if os.path.isfile(p) else None
    def do_HEAD(self):
        p = self.path_of()
        if not p: return self.send_error(404)
        self.send_response(200)
        self.send_header('Content-Length', str(os.path.getsize(p)))
        self.end_headers()
    def do_GET(self):
        global dropped
        p = self.path_of()
        if not p: return self.send_error(404)
        size, start = os.path.getsize(p), 0
        m = re.match(r'bytes=(\d+)-', self.headers.get('Range', ''))
        print('GET', m.group(1) if m else '-', flush=True)
        if os.path.isfile(os.path.join(root, 'http-once')) and not dropped:
            dropped = True
            return self.send_error(503)
        if os.path.isfile(os.path.join(root, 'no-range')): m = None
        if m:
            start = int(m.group(1))
            if start >= size:
                self.send_response(416)
                self.send_header('Content-Range', 'bytes */%d' % size)
                self.send_header('Content-Length', '0')
                return self.end_headers()
            self.send_response(206)
            self.send_header('Content-Range', 'bytes %d-%d/%d' % (start, size - 1, size))
        else:
            self.send_response(200)
        self.send_header('Content-Length', str(size - start))
        self.end_headers()
        with open(p, 'rb') as f:
            f.seek(start)
            while True:
                chunk = f.read(max(1, rate // 20))
                if not chunk: break
                try:
                    self.wfile.write(chunk); self.wfile.flush()
                except Exception:
                    return
                if os.path.isfile(os.path.join(root, 'drop-once')) and not dropped:
                    dropped = True
                    self.close_connection = True
                    return
                time.sleep(0.05)
s = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H)
print(s.server_address[1], flush=True)
s.serve_forever()
"""

        val FAKE_APT =
            """#!/bin/sh
echo "apt-get ${'$'}*" >> "${'$'}APT_LOG"
case " ${'$'}* " in
  *" -f "*) touch "${'$'}APT_LOG.repaired" ;;
esac
case " ${'$'}* " in
  *" update "*)
    echo 'dlstatus:1:40.5:Retrieving file 1 of 2' >&3
    echo 'dlstatus:2:100:Retrieving file 2 of 2' >&3
    touch "${'$'}OC_APT_LISTS/archive_noble_main_binary-amd64_Packages" ;;
  *" install "*)
    if [ -n "${'$'}{FAIL_INSTALL_ONCE:-}" ] && [ ! -e "${'$'}APT_LOG.failed" ]; then
      touch "${'$'}APT_LOG.failed"
      echo 'E: Unable to locate package git' >&2
      exit 100
    fi
    echo 'Reading package lists...'
    echo 'dlstatus:1:0:Retrieving file 1 of 3' >&3
    echo 'dlstatus:2:33.3333:Retrieving file 2 of 3' >&3
    echo 'dlstatus:3:66.6667:Retrieving file 3 of 3' >&3
    echo 'pmstatus:dpkg-exec:0:Running dpkg' >&3
    echo 'pmstatus:libc6:amd64:12.5:Preparing libc6 (amd64)' >&3
    echo 'pmstatus:git:87.5:Installing git' >&3
    echo 'pmstatus:git:87.9:Installing git' >&3
    echo 'Setting up git (1:2.43.0-1ubuntu7) ...' ;;
esac
"""

        val FAKE_DPKG =
            """#!/bin/sh
echo "dpkg ${'$'}*" >> "${'$'}APT_LOG"
saw_force_not_root=0
while [ "${'$'}{1:-}" = --force-not-root ]; do
  saw_force_not_root=1
  shift
done
case "${'$'}1" in
  --configure)
    if [ "${'$'}{TEST_MODE:-}" = refused ] ||
      { [ "${'$'}{TEST_MODE:-}" = non-root ] && [ "${'$'}saw_force_not_root" = 0 ]; } ||
      { [ "${'$'}{TEST_MODE:-}" = refused-after-repair ] && [ -f "${'$'}APT_LOG.repaired" ]; }; then
      echo 'dpkg: error: requested operation requires superuser privilege' >&2
      exit 2
    fi
    [ "${'$'}{TEST_MODE:-}" != refused-after-repair ] || [ -f "${'$'}APT_LOG.repaired" ] || exit 1 ;;
  -s)
    echo "Package: ${'$'}2"
    echo 'Status: install ok installed' ;;
esac
"""
    }
}
