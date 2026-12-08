package com.ethran.notable.editor.neaten

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shapes drawn the way a hand draws them on the tablet: densely sampled (every ~1.5 px), rounded
 * corners, slow wobble plus fine jitter, the end running past the start, and small pen-down hooks.
 * Each shape is checked over many random drawings.
 */
class HandDrawnShapesTest {

    private val seeds = 1..25

    private fun polygon(sides: Int, cx: Float, cy: Float, r: Float, rotDeg: Double): List<Pt> =
        (0 until sides).map { i ->
            val t = Math.toRadians(rotDeg) + 2 * PI * i / sides
            Pt((cx + r * cos(t)).toFloat(), (cy + r * sin(t)).toFloat())
        }

    private fun rect(x0: Float, y0: Float, w: Float, h: Float, rotDeg: Double = 0.0): List<Pt> {
        val cx = x0 + w / 2
        val cy = y0 + h / 2
        val c = cos(Math.toRadians(rotDeg)).toFloat()
        val s = sin(Math.toRadians(rotDeg)).toFloat()
        return listOf(Pt(x0, y0), Pt(x0 + w, y0), Pt(x0 + w, y0 + h), Pt(x0, y0 + h)).map {
            val dx = it.x - cx
            val dy = it.y - cy
            Pt(cx + dx * c - dy * s, cy + dx * s + dy * c)
        }
    }

    /** Points every 1 px along straight segments through [corners]. */
    private fun dense(corners: List<Pt>): List<Pt> {
        val out = mutableListOf(corners.first())
        for ((a, b) in corners.zipWithNext()) {
            val n = max(1, hypot(b.x - a.x, b.y - a.y).roundToInt())
            for (k in 1..n) out += Pt(a.x + (b.x - a.x) * k / n, a.y + (b.y - a.y) * k / n)
        }
        return out
    }

    /** Box-filter smoothing over ±[half] points: rounds the corners like a moving hand. */
    private fun roundCorners(p: List<Pt>, half: Int, closed: Boolean): List<Pt> = p.indices.map { i ->
        var sx = 0f
        var sy = 0f
        var w = 0
        for (k in -half..half) {
            val idx = if (closed) ((i + k) % p.size + p.size) % p.size else (i + k).coerceIn(0, p.size - 1)
            sx += p[idx].x
            sy += p[idx].y
            w++
        }
        Pt(sx / w, sy / w)
    }

    /** Wobble and jitter, then keep every ~1.5 px. */
    private fun shaky(p: List<Pt>, rnd: Random, wobble: Float = 0.35f, jitter: Float = 0.5f): List<Pt> {
        var ox = 0f
        var oy = 0f
        val out = p.map {
            ox = 0.93f * ox + wobble * rnd.nextGaussian().toFloat()
            oy = 0.93f * oy + wobble * rnd.nextGaussian().toFloat()
            Pt(it.x + ox + jitter * rnd.nextGaussian().toFloat(), it.y + oy + jitter * rnd.nextGaussian().toFloat())
        }
        return out.filterIndexed { i, _ -> i % 3 != 2 }
    }

    /** A closed shape through [corners], started at the first corner, overshooting the start. */
    private fun closedShape(corners: List<Pt>, rnd: Random, fillet: Int = 12, overshoot: Float = 18f): List<Pt> {
        val loop = dense(corners + corners.first()).dropLast(1)
        val rounded = roundCorners(loop, fillet, closed = true)
        val extra = rounded.take(overshoot.roundToInt())
        val hook = listOf(Pt(rounded[0].x - 4f, rounded[0].y + 5f), Pt(rounded[0].x - 2f, rounded[0].y + 2f))
        return shaky(hook + rounded + extra, rnd)
    }

    private fun openShape(corners: List<Pt>, rnd: Random, fillet: Int = 10): List<Pt> {
        val rounded = roundCorners(dense(corners), fillet, closed = false)
        val last = rounded.last()
        val hook = listOf(Pt(last.x + 3f, last.y + 4f), Pt(last.x + 4f, last.y + 8f))
        return shaky(rounded + hook, rnd)
    }

    private fun ellipse(cx: Float, cy: Float, a: Float, b: Float, rotDeg: Double, rnd: Random, overshootDeg: Double = 25.0): List<Pt> {
        val c = cos(Math.toRadians(rotDeg))
        val s = sin(Math.toRadians(rotDeg))
        val start = rnd.nextDouble() * 2 * PI
        val steps = 900
        val sweep = 2 * PI + Math.toRadians(overshootDeg)
        val pts = (0..steps).map { i ->
            val t = start + sweep * i / steps
            val u = a * cos(t)
            val v = b * sin(t)
            Pt((cx + u * c - v * s).toFloat(), (cy + u * s + v * c).toFloat())
        }
        return shaky(pts, rnd)
    }

    private fun check(name: String, expected: NeatShape, draw: (Random) -> List<Pt>) {
        val wrong = seeds.mapNotNull { seed ->
            val got = SketchNeatener.redraw(draw(Random(seed.toLong()))).shape
            if (got == expected) null else "seed $seed → $got"
        }
        assertTrue("$name should be $expected, but ${wrong.size}/${seeds.count()}: $wrong", wrong.isEmpty())
    }

    @Test fun square() = check("square", NeatShape.RECTANGLE) { closedShape(rect(100f, 100f, 220f, 220f), it) }

    @Test fun wideRectangle() = check("wide rectangle", NeatShape.RECTANGLE) { closedShape(rect(100f, 100f, 360f, 150f), it) }

    @Test fun smallSquare() = check("small square", NeatShape.RECTANGLE) { closedShape(rect(100f, 100f, 90f, 90f), it, fillet = 6, overshoot = 8f) }

    @Test fun veryRoundedSquare() = check("very rounded square", NeatShape.RECTANGLE) { closedShape(rect(100f, 100f, 220f, 220f), it, fillet = 22) }

    @Test fun tiltedRectangle() = check("tilted rectangle", NeatShape.RECTANGLE) { closedShape(rect(100f, 100f, 260f, 160f, 25.0), it) }

    @Test fun diamond() = check("diamond", NeatShape.RECTANGLE) { closedShape(rect(100f, 100f, 200f, 200f, 45.0), it) }

    @Test fun triangle() = check("triangle", NeatShape.POLYGON) { closedShape(polygon(3, 300f, 300f, 140f, -90.0), it) }

    @Test fun pentagon() = check("pentagon", NeatShape.POLYGON) { closedShape(polygon(5, 300f, 300f, 140f, -90.0), it, fillet = 8) }

    @Test fun circle() = check("circle", NeatShape.CIRCLE) { ellipse(300f, 300f, 120f, 120f, 0.0, it) }

    @Test fun smallCircle() = check("small circle", NeatShape.CIRCLE) { ellipse(300f, 300f, 40f, 40f, 0.0, it) }

    @Test fun ellipse() = check("ellipse", NeatShape.ELLIPSE) { ellipse(300f, 300f, 180f, 90f, 0.0, it) }

    @Test fun tiltedEllipse() = check("tilted ellipse", NeatShape.ELLIPSE) { ellipse(300f, 300f, 200f, 80f, 30.0, it) }

    @Test fun line() = check("line", NeatShape.LINE) { openShape(listOf(Pt(100f, 100f), Pt(420f, 130f)), it) }

    @Test fun shortLine() = check("short line", NeatShape.LINE) { openShape(listOf(Pt(100f, 100f), Pt(170f, 100f)), it) }

    @Test fun lShape() = check("L shape", NeatShape.POLYLINE) { openShape(listOf(Pt(100f, 100f), Pt(100f, 320f), Pt(300f, 320f)), it) }

    @Test fun zigzag() = check("zigzag", NeatShape.POLYLINE) {
        openShape(listOf(Pt(100f, 300f), Pt(180f, 120f), Pt(260f, 300f), Pt(340f, 120f)), it)
    }

    @Test fun arc() = check("arc", NeatShape.SMOOTH) { rnd ->
        shaky((0..600).map { i -> val t = PI * i / 600; Pt((300 + 150 * cos(t)).toFloat(), (300 - 150 * sin(t)).toFloat()) }, rnd)
    }

    @Test
    fun `a rectangle comes out with sharp corners where the drawn ones were`() {
        val drawn = rect(100f, 100f, 220f, 160f)
        val out = SketchNeatener.redraw(closedShape(drawn, Random(3))).points
        for (corner in drawn) {
            val nearest = out.minOf { hypot(it.x - corner.x, it.y - corner.y) }
            assertTrue("corner $corner missed by $nearest", nearest < 8f)
        }
        // Tilted rectangles keep their tilt.
        val tilted = SketchNeatener.redraw(closedShape(rect(100f, 100f, 260f, 160f, 25.0), Random(3))).points
        val a = tilted[0]
        val b = tilted.first { hypot(it.x - a.x, it.y - a.y) > 50f }
        val angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble()))
        val mod = ((angle % 90) + 90) % 90
        assertEquals(25.0, mod, 4.0)
    }
}
