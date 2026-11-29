package com.ethran.notable.recognition

/**
 * Pure geometry that turns a page's strokes into what a line recognizer can read: lines, top to
 * bottom; inside each line, runs of words in one script, in writing order. No Android types, so it
 * is unit-tested on the JVM.
 *
 * Script is guessed from writing direction: Hebrew is written right to left, so inside a word the
 * strokes (in the order they were drawn) move left; English moves right. A one-stroke word gives no
 * direction and takes its line's majority, or [Script.UNKNOWN] when the line has none either.
 */

/** A stroke as layout needs it: its bounds and the order it was drawn in ([order], ascending). */
data class InkStroke(
    val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val order: Long,
) {
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
    val height get() = bottom - top
}

enum class Script { HEBREW, LATIN, UNKNOWN }

/** Consecutive words of one [script] in a line, strokes in drawing order. */
data class InkRun(val script: Script, val strokes: List<InkStroke>)

data class InkLine(val runs: List<InkRun>) {
    val strokes get() = runs.flatMap { it.strokes }
}

object InkLayout {

    /** Strokes shorter than this (page px) don't set the line height: dots, dashes, diacritics. */
    private const val MIN_LINE_HEIGHT = 12f

    /** A horizontal gap wider than this fraction of the line height separates two words. */
    private const val WORD_GAP = 0.45f

    fun layout(strokes: List<InkStroke>): List<InkLine> {
        if (strokes.isEmpty()) return emptyList()
        val lineHeight = typicalHeight(strokes)
        return splitLines(strokes, lineHeight).map { line -> InkLine(runs(line, lineHeight)) }
    }

    /** Median stroke height, ignoring tiny strokes; the scale for line and word thresholds. */
    internal fun typicalHeight(strokes: List<InkStroke>): Float {
        val heights = strokes.map { it.height }.filter { it >= MIN_LINE_HEIGHT }.sorted()
        if (heights.isEmpty()) return MIN_LINE_HEIGHT * 2
        return heights[heights.size / 2]
    }

    /**
     * Groups strokes into lines: a stroke joins the line whose vertical band its centre falls in;
     * bands grow as strokes join. Lines come back top to bottom.
     */
    internal fun splitLines(strokes: List<InkStroke>, lineHeight: Float): List<List<InkStroke>> {
        class Band(var top: Float, var bottom: Float, val members: MutableList<InkStroke>) {
            // The band's core: the median centre of its members keeps ascenders from merging lines.
            fun center() = members.map { it.centerY }.sorted()[members.size / 2]
        }

        val bands = mutableListOf<Band>()
        // Big strokes first: they anchor the bands, small marks then attach to the nearest one.
        for (s in strokes.sortedByDescending { it.height }) {
            // Small marks (dots, diacritics, punctuation) sit above or below the letters' middle,
            // so they may reach further to find their line than a full letter may.
            val reach = if (s.height < lineHeight * 0.4f) lineHeight * 1.1f else lineHeight * 0.6f
            val band = bands
                .filter { kotlin.math.abs(it.center() - s.centerY) <= reach }
                .minByOrNull { kotlin.math.abs(it.center() - s.centerY) }
            if (band != null) {
                band.members += s
                band.top = minOf(band.top, s.top)
                band.bottom = maxOf(band.bottom, s.bottom)
            } else {
                bands += Band(s.top, s.bottom, mutableListOf(s))
            }
        }
        return bands.sortedBy { it.center() }.map { band -> band.members.sortedBy { it.order } }
    }

    /** Splits one line into words by horizontal gaps, then joins neighbouring same-script words. */
    internal fun runs(line: List<InkStroke>, lineHeight: Float): List<InkRun> {
        val words = splitWords(line, lineHeight)
        val scripts = words.map { scriptOf(it) }
        val majority = scripts.filter { it != Script.UNKNOWN }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: Script.UNKNOWN
        val resolved = scripts.map { if (it == Script.UNKNOWN) majority else it }

        // Words in the order they were written: what comes first in the text.
        val ordered = words.indices.sortedBy { i -> words[i].minOf { it.order } }
        val runs = mutableListOf<InkRun>()
        for (i in ordered) {
            val last = runs.lastOrNull()
            if (last != null && last.script == resolved[i]) {
                runs[runs.lastIndex] = last.copy(strokes = last.strokes + words[i])
            } else {
                runs += InkRun(resolved[i], words[i])
            }
        }
        return runs.map { run -> run.copy(strokes = run.strokes.sortedBy { it.order }) }
    }

    /** Clusters strokes left to right; a gap wider than [WORD_GAP] x line height starts a word. */
    internal fun splitWords(line: List<InkStroke>, lineHeight: Float): List<List<InkStroke>> {
        val byX = line.sortedBy { it.left }
        val words = mutableListOf<MutableList<InkStroke>>()
        var right = Float.NEGATIVE_INFINITY
        for (s in byX) {
            if (words.isEmpty() || s.left - right > lineHeight * WORD_GAP) {
                words += mutableListOf(s)
                right = s.right
            } else {
                words.last() += s
                right = maxOf(right, s.right)
            }
        }
        return words
    }

    /**
     * Writing direction of one word: the correlation between drawing order and horizontal position.
     * Clearly negative (moving left) reads as Hebrew, clearly positive as Latin.
     */
    internal fun scriptOf(word: List<InkStroke>): Script {
        if (word.size < 2) return Script.UNKNOWN
        val inOrder = word.sortedBy { it.order }
        val n = inOrder.size
        val xs = inOrder.map { it.centerX.toDouble() }
        val ts = (0 until n).map { it.toDouble() }
        val mx = xs.average()
        val mt = ts.average()
        var cov = 0.0
        var vx = 0.0
        var vt = 0.0
        for (i in 0 until n) {
            cov += (xs[i] - mx) * (ts[i] - mt)
            vx += (xs[i] - mx) * (xs[i] - mx)
            vt += (ts[i] - mt) * (ts[i] - mt)
        }
        if (vx == 0.0 || vt == 0.0) return Script.UNKNOWN
        val r = cov / kotlin.math.sqrt(vx * vt)
        return when {
            r <= -0.3 -> Script.HEBREW
            r >= 0.3 -> Script.LATIN
            else -> Script.UNKNOWN
        }
    }
}
