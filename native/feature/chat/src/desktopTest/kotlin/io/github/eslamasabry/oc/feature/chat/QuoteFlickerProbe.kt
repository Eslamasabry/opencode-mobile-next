package io.github.eslamasabry.oc.feature.chat

import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * TEMPORARY (issue 165, removed once read): the check's records cut every flicker finding at about 200 characters, so
 * this draws the recorder's own findings file (`build/flicker/findings-<pid>.tsv`, untruncated per finding) for this
 * job's tests into PNGs under `build/quote-selected-text`, which the check returns. It runs when the test JVM exits,
 * after every test of the run. Asserts nothing, changes nothing.
 */
internal object QuoteFlickerProbe {
    private var installed = false

    @Synchronized
    fun install() {
        if (installed) return
        installed = true
        Runtime.getRuntime().addShutdownHook(Thread(::draw))
    }

    private fun draw() {
        val dir = File(System.getProperty("oc.flicker.dir") ?: "build/flicker")
        val rows =
            dir.listFiles { f -> f.name.startsWith("findings-") && f.name.endsWith(".tsv") }.orEmpty()
                .flatMap { it.readLines() }
                .filter { line -> MINE.any { it in line } }
                .ifEmpty { listOf("no open finding of this job's tests in ${dir.path}") }
        val lines =
            rows.flatMap { row ->
                row.replace('\t', ' ').chunked(WRAP).mapIndexed { i, s -> if (i == 0) s else "    $s" } + ""
            }
        val out = File("build/quote-selected-text").apply { mkdirs() }
        lines.chunked(PAGE).forEachIndexed { page, part ->
            val image = BufferedImage(WIDTH, MARGIN * 2 + part.size * LINE, BufferedImage.TYPE_INT_RGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.color = Color.WHITE
            g.fillRect(0, 0, image.width, image.height)
            g.color = Color.BLACK
            g.font = Font(Font.MONOSPACED, Font.PLAIN, FONT)
            part.forEachIndexed { i, s -> g.drawString(s, MARGIN, MARGIN + (i + 1) * LINE - LINE / 4) }
            g.dispose()
            ImageIO.write(image, "png", File(out, "flicker-probe-${page + 1}.png"))
        }
    }

    private val MINE = listOf("B-165", "QuoteSelectedTextRenders", "ComposerQuoteChipTest")
    private const val WRAP = 100
    private const val PAGE = 60
    private const val FONT = 18
    private const val LINE = 26
    private const val MARGIN = 20
    private const val WIDTH = 1240
}
