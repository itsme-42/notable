package com.ethran.notable.editor.neaten

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import java.util.Date
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A point in page coordinates. */
data class Pt(val x: Float, val y: Float)

/** What a stroke was redrawn as. */
enum class NeatShape { LINE, POLYLINE, POLYGON, RECTANGLE, ELLIPSE, CIRCLE, SMOOTH, UNCHANGED }

/** The redrawn path of one stroke; [points] is empty for [NeatShape.UNCHANGED]. */
data class NeatPath(val shape: NeatShape, val points: List<Pt>)

/**
 * Redraws hand-drawn sketch strokes in a steadier form, one stroke at a time:
 * nearly straight strokes become straight lines (snapped to 0°/45°/90° when close), strokes made of
 * a few straight pieces keep their corners and lose the wobble, closed loops become rectangles,
 * polygons, circles or ellipses, and anything else is smoothed along its own course. Line ends that
 * nearly meet are joined. Pure Kotlin, so it runs in JVM unit tests.
 */
object SketchNeatener {
    /** Strokes smaller than this (bounding-box diagonal, px) are left alone: dots, letters. */
    const val MIN_SIZE = 24f

    /** Line ends of different strokes closer than this are joined. */
    const val JOIN_DISTANCE = 14f

    /** Spacing of the points generated along straight edges and curves. */
    private const val STEP = 5f

    // ---- Classification -------------------------------------------------------------------

    fun redraw(input: List<Pt>): NeatPath {
        val pts = input.zipWithNext().filter { (a, b) -> a != b }.map { it.first } + listOfNotNull(input.lastOrNull())
        if (pts.size < 3) return NeatPath(NeatShape.UNCHANGED, emptyList())
        val diag = diagonal(pts)
        if (diag < MIN_SIZE) return NeatPath(NeatShape.UNCHANGED, emptyList())
        val length = pathLength(pts)
        val r = resample(pts, (length / 4f).roundToInt().coerceIn(32, 256))

        val closed = dist(pts.first(), pts.last()) < max(0.2f * diag, 10f) && length > 1.8f * diag
        return if (closed) redrawClosed(r, diag) else redrawOpen(r, diag)
    }

    private fun redrawOpen(r: List<Pt>, diag: Float): NeatPath {
        val a = r.first()
        val b = r.last()
        val chord = dist(a, b)
        if (chord > 0.5f * diag && isStraight(r, 0, r.lastIndex)) {
            val (s, e) = snapAngle(a, b)
            return NeatPath(NeatShape.LINE, densify(listOf(s, e)))
        }
        val corners = rdp(r, max(0.04f * diag, 4f))
        if (corners.size in 3..7 && corners.zipWithNext().all { (i, j) -> isStraight(r, i, j) }) {
            return NeatPath(NeatShape.POLYLINE, densify(corners.map { r[it] }))
        }
        return NeatPath(NeatShape.SMOOTH, smooth(r, closed = false))
    }

    private fun redrawClosed(r0: List<Pt>, diag: Float): NeatPath {
        // Treat the loop as exactly closed.
        val r = r0.dropLast(1) + r0.first()

        polygonCorners(r, diag)?.let { corners ->
            val pts = corners.map { r[it] }
            val rect = if (pts.size == 4) rectangle(pts) else null
            return if (rect != null) NeatPath(NeatShape.RECTANGLE, densify(rect + rect.first()))
            else NeatPath(NeatShape.POLYGON, densify(pts + pts.first()))
        }

        fitEllipse(r)?.let { return it }
        return NeatPath(NeatShape.SMOOTH, smooth(r, closed = true))
    }

    /** Indices of a closed path's corners, if it is a polygon of 3 to 6 straight edges. */
    private fun polygonCorners(r: List<Pt>, diag: Float): List<Int>? {
        val far = r.indices.maxBy { dist(r[it], r.first()) }
        val eps = max(0.04f * diag, 4f)
        val first = rdp(r.subList(0, far + 1), eps)
        val second = rdp(r.subList(far, r.size), eps).map { it + far }
        var corners = (first + second.drop(1)).dropLast(1) // the last index repeats the first point
        // The stroke's start is arbitrary: drop it when it is not a real corner.
        if (corners.size > 3 && turn(r[corners.last()], r[corners[0]], r[corners[1]]) < 25.0) {
            corners = corners.drop(1)
        }
        if (corners.size !in 3..6) return null
        val loop = corners + corners.first()
        val ok = loop.zipWithNext().all { (i, j) ->
            if (j > i) isStraight(r, i, j) else isStraight(r.subList(i, r.size) + r.subList(1, j + 1), 0, r.size - i + j - 1)
        }
        return if (ok) corners else null
    }

    /** A regular rectangle for four corners whose angles are all near 90°, else null. */
    private fun rectangle(c: List<Pt>): List<Pt>? {
        for (i in 0 until 4) {
            val angle = 180.0 - turn(c[(i + 3) % 4], c[i], c[(i + 1) % 4])
            if (abs(angle - 90.0) > 18.0) return null
        }
        // Mean edge direction, modulo 90°.
        var sx = 0.0
        var sy = 0.0
        for (i in 0 until 4) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            val phi = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            val w = dist(a, b).toDouble()
            sx += w * cos(4 * phi)
            sy += w * sin(4 * phi)
        }
        var theta = atan2(sy, sx) / 4
        if (abs(theta) < Math.toRadians(8.0)) theta = 0.0
        val ux = cos(theta).toFloat()
        val uy = sin(theta).toFloat()
        val us = c.map { it.x * ux + it.y * uy }.sorted()
        val vs = c.map { -it.x * uy + it.y * ux }.sorted()
        val u0 = (us[0] + us[1]) / 2
        val u1 = (us[2] + us[3]) / 2
        val v0 = (vs[0] + vs[1]) / 2
        val v1 = (vs[2] + vs[3]) / 2
        fun at(u: Float, v: Float) = Pt(u * ux - v * uy, u * uy + v * ux)
        val rect = listOf(at(u0, v0), at(u1, v0), at(u1, v1), at(u0, v1))
        // Keep the drawing direction and start corner of the original.
        val ordered = if (signedArea(c) * signedArea(rect) < 0) rect.reversed() else rect
        val start = ordered.indices.minBy { dist(ordered[it], c[0]) }
        return ordered.drop(start) + ordered.take(start)
    }

    private fun fitEllipse(r: List<Pt>): NeatPath? {
        val n = r.size - 1 // the last point repeats the first
        val mx = r.take(n).sumOf { it.x.toDouble() } / n
        val my = r.take(n).sumOf { it.y.toDouble() } / n
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in r.take(n)) {
            val dx = p.x - mx
            val dy = p.y - my
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        var theta = 0.5 * atan2(2 * sxy, sxx - syy)
        val snap = Math.toRadians(10.0)
        if (abs(theta) < snap) theta = 0.0
        if (abs(abs(theta) - PI / 2) < snap) theta = PI / 2
        val c = cos(theta)
        val s = sin(theta)
        val us = r.map { (it.x - mx) * c + (it.y - my) * s }
        val vs = r.map { -(it.x - mx) * s + (it.y - my) * c }
        val cu = (us.max() + us.min()) / 2
        val cv = (vs.max() + vs.min()) / 2
        var a = (us.max() - us.min()) / 2
        var b = (vs.max() - vs.min()) / 2
        if (a <= 0 || b <= 0) return null
        // Mean radial misfit.
        val misfit = us.indices.sumOf { i ->
            val k = sqrt(((us[i] - cu) / a) * ((us[i] - cu) / a) + ((vs[i] - cv) / b) * ((vs[i] - cv) / b))
            abs(k - 1)
        } / us.size
        if (misfit > 0.12) return null
        val circle = min(a, b) / max(a, b) >= 0.82
        if (circle) {
            a = (a + b) / 2
            b = a
        }
        val cx = mx + cu * c - cv * s
        val cy = my + cu * s + cv * c
        // Start where the stroke started and go round the same way.
        val start = atan2((vs[0] - cv) / b, (us[0] - cu) / a)
        val dir = if (signedArea(r) >= 0) 1.0 else -1.0
        // signedArea is in page coordinates; the frame rotation keeps orientation.
        val circumference = PI * (3 * (a + b) - sqrt((3 * a + b) * (a + 3 * b)))
        val count = (circumference / STEP).roundToInt().coerceIn(24, 240)
        val out = (0..count).map { i ->
            val t = start + dir * 2 * PI * i / count
            val u = a * cos(t)
            val v = b * sin(t)
            Pt((cx + u * c - v * s).toFloat(), (cy + u * s + v * c).toFloat())
        }
        return NeatPath(if (circle) NeatShape.CIRCLE else NeatShape.ELLIPSE, out)
    }

    // ---- Strokes --------------------------------------------------------------------------

    /**
     * Redraws [strokes] and returns only the ones that changed, with the same ids, new points and
     * bounds. Pressure along the new path follows the original (smoothed curves) or is the
     * stroke's median pressure (shapes).
     */
    fun neaten(strokes: List<Stroke>, now: Date = Date()): List<Stroke> {
        val paths = strokes.associate { s -> s.id to redraw(s.points.map { Pt(it.x, it.y) }) }
        val joined = joinLineEnds(paths)
        return strokes.mapNotNull { stroke ->
            val path = joined[stroke.id] ?: return@mapNotNull null
            if (path.shape == NeatShape.UNCHANGED || path.points.size < 2) return@mapNotNull null
            val points = withPressure(stroke, path)
            val half = stroke.size
            stroke.copy(
                points = points,
                left = points.minOf { it.x } - half,
                right = points.maxOf { it.x } + half,
                top = points.minOf { it.y } - half,
                bottom = points.maxOf { it.y } + half,
                updatedAt = now,
            )
        }
    }

    private fun withPressure(stroke: Stroke, path: NeatPath): List<StrokePoint> {
        val pressures = stroke.points.mapNotNull { it.pressure }
        if (pressures.isEmpty()) return path.points.map { StrokePoint(it.x, it.y) }
        if (path.shape != NeatShape.SMOOTH) {
            val median = pressures.sorted()[pressures.size / 2]
            return path.points.map { StrokePoint(it.x, it.y, pressure = median) }
        }
        // Follow the original pressure by relative position along the stroke.
        val orig = stroke.points
        val cum = cumulative(orig.map { Pt(it.x, it.y) })
        val total = cum.last().takeIf { it > 0f } ?: 1f
        val newCum = cumulative(path.points)
        val newTotal = newCum.last().takeIf { it > 0f } ?: 1f
        var j = 0
        return path.points.mapIndexed { i, p ->
            val target = newCum[i] / newTotal * total
            while (j < cum.size - 2 && cum[j + 1] < target) j++
            StrokePoint(p.x, p.y, pressure = orig[j].pressure ?: pressures.first())
        }
    }

    /** Moves line ends (of straight results) that nearly meet onto their common average. */
    private fun joinLineEnds(paths: Map<String, NeatPath>): Map<String, NeatPath> {
        data class End(val id: String, val first: Boolean, val p: Pt)

        val ends = paths.flatMap { (id, path) ->
            if (path.shape != NeatShape.LINE && path.shape != NeatShape.POLYLINE) emptyList()
            else listOf(End(id, true, path.points.first()), End(id, false, path.points.last()))
        }
        if (ends.size < 4) return paths
        val moved = mutableMapOf<Pair<String, Boolean>, Pt>()
        val used = BooleanArray(ends.size)
        for (i in ends.indices) {
            if (used[i]) continue
            val group = mutableListOf(i)
            for (j in i + 1 until ends.size) {
                if (!used[j] && ends[j].id != ends[i].id && dist(ends[i].p, ends[j].p) <= JOIN_DISTANCE) group += j
            }
            if (group.size < 2) continue
            group.forEach { used[it] = true }
            val avg = Pt(group.map { ends[it].p.x }.average().toFloat(), group.map { ends[it].p.y }.average().toFloat())
            group.forEach { moved[ends[it].id to ends[it].first] = avg }
        }
        if (moved.isEmpty()) return paths
        return paths.mapValues { (id, path) ->
            val start = moved[id to true]
            val end = moved[id to false]
            if (start == null && end == null) return@mapValues path
            // Re-densify from the corner points with the moved ends.
            val corners = cornersOf(path.points).toMutableList()
            if (start != null) corners[0] = start
            if (end != null) corners[corners.lastIndex] = end
            path.copy(points = densify(corners))
        }
    }

    // ---- Geometry helpers -----------------------------------------------------------------

    private fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)

    private fun diagonal(p: List<Pt>) = hypot(p.maxOf { it.x } - p.minOf { it.x }, p.maxOf { it.y } - p.minOf { it.y })

    private fun pathLength(p: List<Pt>) = p.zipWithNext().sumOf { (a, b) -> dist(a, b).toDouble() }.toFloat()

    private fun cumulative(p: List<Pt>): List<Float> {
        val out = ArrayList<Float>(p.size)
        var acc = 0f
        p.forEachIndexed { i, pt ->
            if (i > 0) acc += dist(p[i - 1], pt)
            out += acc
        }
        return out
    }

    private fun signedArea(p: List<Pt>): Double =
        p.indices.sumOf { i -> val a = p[i]; val b = p[(i + 1) % p.size]; (a.x * b.y - b.x * a.y).toDouble() } / 2

    /** Distance from [p] to the segment [a]–[b]. */
    private fun segDist(p: Pt, a: Pt, b: Pt): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return dist(p, a)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    /** Whether the points from [i] to [j] lie close to the straight segment between them. */
    private fun isStraight(r: List<Pt>, i: Int, j: Int): Boolean {
        val a = r[i]
        val b = r[j]
        val tol = max(0.05f * dist(a, b), 3f)
        return (i..j).all { segDist(r[it], a, b) <= tol }
    }

    /** The turn at [b], in degrees: 0 when a–b–c is straight, 180 when it doubles back. */
    private fun turn(a: Pt, b: Pt, c: Pt): Double {
        val a1 = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
        val a2 = atan2((c.y - b.y).toDouble(), (c.x - b.x).toDouble())
        var d = Math.toDegrees(abs(a2 - a1))
        if (d > 180) d = 360 - d
        return d
    }

    /** Indices kept by Ramer–Douglas–Peucker simplification. */
    private fun rdp(p: List<Pt>, eps: Float): List<Int> {
        val keep = BooleanArray(p.size)
        keep[0] = true
        keep[p.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to p.lastIndex)
        while (stack.isNotEmpty()) {
            val (i, j) = stack.removeLast()
            var best = -1
            var bestD = eps
            for (k in i + 1 until j) {
                val d = segDist(p[k], p[i], p[j])
                if (d > bestD) {
                    bestD = d
                    best = k
                }
            }
            if (best >= 0) {
                keep[best] = true
                stack.addLast(i to best)
                stack.addLast(best to j)
            }
        }
        return p.indices.filter { keep[it] }
    }

    /** The corner points of a densified straight path (its first, turning and last points). */
    private fun cornersOf(p: List<Pt>): List<Pt> = rdp(p, 0.5f).map { p[it] }

    /** [n] points evenly spaced along the path [p]. */
    private fun resample(p: List<Pt>, n: Int): List<Pt> {
        val cum = cumulative(p)
        val total = cum.last()
        if (total == 0f) return listOf(p.first(), p.last())
        val out = ArrayList<Pt>(n)
        var j = 0
        for (i in 0 until n) {
            val target = total * i / (n - 1)
            while (j < p.size - 2 && cum[j + 1] < target) j++
            val span = cum[j + 1] - cum[j]
            val t = if (span == 0f) 0f else ((target - cum[j]) / span).coerceIn(0f, 1f)
            out += Pt(p[j].x + t * (p[j + 1].x - p[j].x), p[j].y + t * (p[j + 1].y - p[j].y))
        }
        return out
    }

    /** Points every [STEP] px along the straight segments between [corners]. */
    private fun densify(corners: List<Pt>): List<Pt> {
        val out = mutableListOf(corners.first())
        for ((a, b) in corners.zipWithNext()) {
            val n = max(1, (dist(a, b) / STEP).roundToInt())
            for (k in 1..n) out += Pt(a.x + (b.x - a.x) * k / n, a.y + (b.y - a.y) * k / n)
        }
        return out
    }

    /** Snaps the segment's angle to the nearest multiple of 45° when within 7°, about its middle. */
    private fun snapAngle(a: Pt, b: Pt): Pair<Pt, Pt> {
        val angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble()))
        val snapped = (angle / 45.0).roundToInt() * 45.0
        if (abs(angle - snapped) > 7.0) return a to b
        val mx = (a.x + b.x) / 2
        val my = (a.y + b.y) / 2
        val half = dist(a, b) / 2
        val rad = Math.toRadians(snapped)
        val dx = (cos(rad) * half).toFloat()
        val dy = (sin(rad) * half).toFloat()
        return Pt(mx - dx, my - dy) to Pt(mx + dx, my + dy)
    }

    /** Moving-average smoothing; open paths keep their ends, closed ones wrap around. */
    private fun smooth(r: List<Pt>, closed: Boolean): List<Pt> {
        val n = if (closed) r.size - 1 else r.size
        val half = (n / 16).coerceIn(2, 6)
        var cur = r.take(n)
        repeat(2) {
            cur = cur.indices.map { i ->
                if (!closed && (i == 0 || i == n - 1)) return@map cur[i]
                var sx = 0f
                var sy = 0f
                var w = 0
                for (k in -half..half) {
                    val idx = if (closed) ((i + k) % n + n) % n else (i + k).coerceIn(0, n - 1)
                    sx += cur[idx].x
                    sy += cur[idx].y
                    w++
                }
                Pt(sx / w, sy / w)
            }
        }
        return if (closed) cur + cur.first() else cur
    }
}
