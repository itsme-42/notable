package com.ethran.notable.editor.neaten

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import com.ethran.notable.editor.utils.Pen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class SketchNeatenerTest {

    /** A hand-like wobble: a few px of smooth, deterministic noise across the path. */
    private fun wobble(i: Int, amp: Float = 2.5f) = (amp * sin(i * 0.7) + amp * 0.5 * sin(i * 2.3)).toFloat()

    private fun line(a: Pt, b: Pt, n: Int = 40): List<Pt> {
        val len = hypot(b.x - a.x, b.y - a.y)
        val nx = -(b.y - a.y) / len
        val ny = (b.x - a.x) / len
        return (0..n).map { i ->
            val t = i.toFloat() / n
            val w = if (i == 0 || i == n) 0f else wobble(i)
            Pt(a.x + (b.x - a.x) * t + nx * w, a.y + (b.y - a.y) * t + ny * w)
        }
    }

    private fun path(vararg corners: Pt): List<Pt> =
        corners.toList().zipWithNext().flatMapIndexed { k, (a, b) -> line(a, b).let { if (k == 0) it else it.drop(1) } }

    private fun ellipse(cx: Float, cy: Float, a: Float, b: Float, n: Int = 90): List<Pt> =
        (0..n).map { i ->
            val t = 2 * PI * i / n
            val w = if (i == 0 || i == n) 0f else wobble(i, 2f)
            Pt((cx + (a + w) * cos(t)).toFloat(), (cy + (b + w) * sin(t)).toFloat())
        }

    @Test
    fun `a shaky nearly horizontal line becomes straight and level`() {
        val result = SketchNeatener.redraw(line(Pt(100f, 200f), Pt(400f, 212f)))
        assertEquals(NeatShape.LINE, result.shape)
        val ys = result.points.map { it.y }
        assertTrue("level: ${ys.min()}..${ys.max()}", ys.max() - ys.min() < 0.01f)
        assertEquals(206f, ys.first(), 0.5f)
    }

    @Test
    fun `a line at an odd angle is straightened but keeps its angle`() {
        val result = SketchNeatener.redraw(line(Pt(100f, 100f), Pt(400f, 220f)))
        assertEquals(NeatShape.LINE, result.shape)
        assertEquals(100f, result.points.first().x, 0.5f)
        assertEquals(220f, result.points.last().y, 0.5f)
    }

    @Test
    fun `an L shape keeps its corner`() {
        val result = SketchNeatener.redraw(path(Pt(100f, 100f), Pt(100f, 300f), Pt(300f, 300f)))
        assertEquals(NeatShape.POLYLINE, result.shape)
        assertTrue(result.points.any { hypot(it.x - 100f, it.y - 300f) < 6f })
    }

    @Test
    fun `a closed wobbly box becomes an upright rectangle`() {
        val result = SketchNeatener.redraw(
            path(Pt(100f, 100f), Pt(305f, 104f), Pt(302f, 250f), Pt(98f, 246f), Pt(100f, 100f))
        )
        assertEquals(NeatShape.RECTANGLE, result.shape)
        val xs = result.points.map { it.x }.distinct().map { it.toInt() }.toSet()
        // Every point lies on one of the two vertical or two horizontal edges.
        val left = result.points.minOf { it.x }
        val right = result.points.maxOf { it.x }
        val top = result.points.minOf { it.y }
        val bottom = result.points.maxOf { it.y }
        result.points.forEach {
            val onEdge = abs(it.x - left) < 0.5f || abs(it.x - right) < 0.5f ||
                abs(it.y - top) < 0.5f || abs(it.y - bottom) < 0.5f
            assertTrue("$it off the rectangle", onEdge)
        }
        assertTrue(xs.isNotEmpty())
    }

    @Test
    fun `a closed triangle stays a triangle`() {
        val result = SketchNeatener.redraw(path(Pt(200f, 100f), Pt(320f, 300f), Pt(80f, 300f), Pt(200f, 100f)))
        assertEquals(NeatShape.POLYGON, result.shape)
    }

    @Test
    fun `a wobbly round loop becomes a circle`() {
        val result = SketchNeatener.redraw(ellipse(300f, 300f, 100f, 96f))
        assertEquals(NeatShape.CIRCLE, result.shape)
        result.points.forEach { assertEquals(98f, hypot(it.x - 300f, it.y - 300f), 3f) }
    }

    @Test
    fun `a flat loop becomes an ellipse`() {
        val result = SketchNeatener.redraw(ellipse(300f, 300f, 160f, 70f))
        assertEquals(NeatShape.ELLIPSE, result.shape)
    }

    @Test
    fun `a curve is smoothed, not turned into corners`() {
        val arc = (0..60).map { i ->
            val t = PI * i / 60
            Pt((300 + 150 * cos(t)).toFloat() + wobble(i), (300 - 150 * sin(t)).toFloat())
        }
        val result = SketchNeatener.redraw(arc)
        assertEquals(NeatShape.SMOOTH, result.shape)
        assertEquals(arc.first(), result.points.first())
        assertEquals(arc.last(), result.points.last())
    }

    @Test
    fun `small marks such as letters are left alone`() {
        assertEquals(NeatShape.UNCHANGED, SketchNeatener.redraw(line(Pt(0f, 0f), Pt(12f, 15f), n = 8)).shape)
    }

    private fun stroke(id: String, pts: List<Pt>) = Stroke(
        id = id, size = 3f, pen = Pen.BALLPEN, top = 0f, bottom = 0f, left = 0f, right = 0f,
        points = pts.mapIndexed { i, p -> StrokePoint(p.x, p.y, pressure = 0.4f + (i % 3) * 0.1f) },
        pageId = "p",
    )

    @Test
    fun `line ends that nearly meet are joined, bounds and ids kept`() {
        val a = stroke("a", line(Pt(100f, 100f), Pt(300f, 100f)))
        val b = stroke("b", line(Pt(308f, 106f), Pt(308f, 300f)))
        val out = SketchNeatener.neaten(listOf(a, b)).associateBy { it.id }
        val endA = out.getValue("a").points.last()
        val startB = out.getValue("b").points.first()
        assertEquals(endA.x, startB.x, 0.01f)
        assertEquals(endA.y, startB.y, 0.01f)
        val sb = out.getValue("b")
        assertEquals(sb.points.minOf { it.y } - 3f, sb.top, 0.01f)
        assertTrue(sb.points.all { it.pressure == 0.5f })
    }
}
