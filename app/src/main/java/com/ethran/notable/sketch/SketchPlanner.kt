package com.ethran.notable.sketch

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import com.ethran.notable.editor.neaten.Pt
import com.ethran.notable.recognition.InkFrame
import com.ethran.notable.recognition.writingStrokes
import java.util.Date
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** One stroke as the agent sees it: a short id and its box in image pixels. */
data class StrokeBox(val id: String, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

/** One redrawn drawing from the agent: the strokes it replaces and its new lines (SVG). */
data class RedrawItem(val label: String, val replace: List<String>, val svg: String)

/** What applying a redraw does to a page: these strokes go, these come. */
data class RedrawPlan(
    val pageId: String,
    val removed: List<Stroke>,
    val added: List<Stroke>,
    val labels: List<String>,
    val guess: String,
)

/**
 * Prepares a page for the sketch agent and turns its answer into stroke changes. Pure Kotlin
 * (apart from data classes), so it runs in JVM unit tests.
 */
object SketchPlanner {
    /** Spacing of points along the new lines, in page px. */
    private const val STEP = 5f

    /** The strokes the agent may replace, in drawing order; their ids are "1", "2", … in this order. */
    fun candidates(strokes: List<Stroke>): List<Stroke> =
        writingStrokes(strokes).sortedWith(compareBy({ it.createdAt }, { it.id }))

    fun boxes(candidates: List<Stroke>, frame: InkFrame): List<StrokeBox> =
        candidates.mapIndexed { i, s ->
            StrokeBox(
                (i + 1).toString(),
                frame.toImageX(s.left), frame.toImageY(s.top),
                frame.toImageX(s.right), frame.toImageY(s.bottom),
            )
        }

    /**
     * The change for [items]: each item's strokes (looked up by short id among [candidates]) are
     * removed and its SVG lines added, drawn with the pen, colour, size and typical pressure of the
     * first stroke it replaces. Items that replace nothing known, or draw nothing, are skipped.
     */
    fun plan(
        pageId: String,
        candidates: List<Stroke>,
        frame: InkFrame,
        guess: String,
        items: List<RedrawItem>,
        now: Date = Date(),
    ): RedrawPlan {
        val byId = candidates.mapIndexed { i, s -> (i + 1).toString() to s }.toMap()
        val removed = LinkedHashMap<String, Stroke>()
        val added = mutableListOf<Stroke>()
        val labels = mutableListOf<String>()
        for (item in items) {
            val replaced = item.replace.mapNotNull { byId[it.trim()] }.filter { it.id !in removed }
            if (replaced.isEmpty()) continue
            val lines = SvgStrokes.parse(item.svg)
                .map { line -> line.map { Pt(frame.toPageX(it.x), frame.toPageY(it.y)) } }
                .filter { line -> line.size >= 2 && length(line) > 1f }
            if (lines.isEmpty()) continue
            val template = replaced.first()
            val pressure = template.points.mapNotNull { it.pressure }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
            for (line in lines) added += newStroke(template, densify(line), pressure, now)
            replaced.forEach { removed[it.id] = it }
            if (item.label.isNotBlank()) labels += item.label
        }
        return RedrawPlan(pageId, removed.values.toList(), added, labels, guess)
    }

    private fun newStroke(template: Stroke, line: List<Pt>, pressure: Float?, now: Date): Stroke {
        val points = line.map { StrokePoint(it.x, it.y, pressure = pressure) }
        val half = template.size
        return template.copy(
            id = UUID.randomUUID().toString(),
            points = points,
            left = points.minOf { it.x } - half,
            right = points.maxOf { it.x } + half,
            top = points.minOf { it.y } - half,
            bottom = points.maxOf { it.y } + half,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun length(p: List<Pt>) = p.zipWithNext().sumOf { (a, b) -> hypot(a.x - b.x, a.y - b.y).toDouble() }.toFloat()

    /** Points every [STEP] page px along the line, keeping all of its own points. */
    private fun densify(p: List<Pt>): List<Pt> {
        val out = mutableListOf(p.first())
        for ((a, b) in p.zipWithNext()) {
            val n = max(1, (hypot(b.x - a.x, b.y - a.y) / STEP).roundToInt())
            for (k in 1..n) out += Pt(a.x + (b.x - a.x) * k / n, a.y + (b.y - a.y) * k / n)
        }
        return out
    }
}
