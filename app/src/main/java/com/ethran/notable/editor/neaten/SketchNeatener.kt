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

    /** A path turning at least this much (degrees, over a short window) has a corner there. */
    private const val CORNER_DEG = 45.0

    /** Open strokes measure turning over at least this many px, so a rounded corner still counts. */
    private const val OPEN_SPAN = 16f

    /** A straight edge fitted through drawn points: a point on it, its unit direction. */
    private class Edge(val cx: Float, val cy: Float, val dx: Float, val dy: Float) {
        fun project(p: Pt): Pt {
            val t = (p.x - cx) * dx + (p.y - cy) * dy
            return Pt(cx + t * dx, cy + t * dy)
        }

        /** Where this edge meets [o], or null when they are nearly parallel. */
        fun meet(o: Edge): Pt? {
            val cross = dx * o.dy - dy * o.dx
            if (abs(cross) < 0.17f) return null // under ~10°
            val t = ((o.cx - cx) * o.dy - (o.cy - cy) * o.dx) / cross
            return Pt(cx + t * dx, cy + t * dy)
        }
    }

    fun redraw(input: List<Pt>): NeatPath {
        val pts = input.zipWithNext().filter { (a, b) -> a != b }.map { it.first } + listOfNotNull(input.lastOrNull())
        if (pts.size < 3) return NeatPath(NeatShape.UNCHANGED, emptyList())
        val diag = diagonal(pts)
        if (diag < MIN_SIZE) return NeatPath(NeatShape.UNCHANGED, emptyList())
        val closeAt = closingIndex(pts, diag)
        return if (closeAt != null) redrawClosed(pts.subList(0, closeAt + 1))
        else redrawOpen(pts)
    }

    /**
     * For a stroke that comes back to its start: the index where it does, so a tail running past
     * the start is cut off. Null for an open stroke.
     */
    private fun closingIndex(p: List<Pt>, diag: Float): Int? {
        val cum = cumulative(p)
        val total = cum.last()
        if (total < 1.8f * diag) return null
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in p.indices) {
            if (cum[i] < 0.6f * total) continue
            val d = dist(p[i], p[0])
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return if (best >= 0 && bestD < max(0.2f * diag, 10f)) best else null
    }

    private fun redrawOpen(p: List<Pt>): NeatPath {
        val length = pathLength(p)
        val r0 = resample(p, (length / 4f).roundToInt().coerceIn(32, 256))
        val m0 = window(r0, OPEN_SPAN)
        // A sharp turn right at either end is a pen-down or lift-off hook: cut it off.
        val hook = max(2 * m0, (r0.size * 0.1f).roundToInt())
        val raw = findCorners(r0, closed = false, m = m0)
        val from = raw.filter { it <= hook }.maxOrNull() ?: 0
        val to = raw.filter { it >= r0.lastIndex - hook }.minOrNull() ?: r0.lastIndex
        val r = if (from == 0 && to == r0.lastIndex) r0
        else resample(r0.subList(from, to + 1), (to - from + 1).coerceAtLeast(2))
        val m = window(r, OPEN_SPAN)
        val corners = if (r === r0) raw else findCorners(r, closed = false, m = m)
        if (corners.size <= 5) {
            val bounds = listOf(0) + corners + r.lastIndex
            val edges = bounds.zipWithNext().map { (a, b) ->
                fitEdge(r, a, b, closed = false, m = m, trimStart = true, trimEnd = true) ?: return NeatPath(NeatShape.SMOOTH, smooth(r, closed = false))
            }
            val start = edges.first().project(r.first())
            val end = edges.last().project(r.last())
            if (edges.size == 1) {
                val (s, e) = snapAngle(start, end)
                return NeatPath(NeatShape.LINE, densify(listOf(s, e)))
            }
            val inner = edges.zipWithNext().mapIndexed { k, (e1, e2) -> e1.meet(e2) ?: r[corners[k]] }
            return NeatPath(NeatShape.POLYLINE, densify(listOf(start) + inner + end))
        }
        return NeatPath(NeatShape.SMOOTH, smooth(r, closed = false))
    }

    private fun redrawClosed(p: List<Pt>): NeatPath {
        val n = 128
        val ring = resample(p + p.first(), n + 1).dropLast(1) // n distinct points around the loop
        val m = window(ring + ring.first())
        val corners = findCorners(ring, closed = true, m = m)
        if (corners.size in 3..6) {
            val edges = (corners + corners.first()).zipWithNext().map { (a, b) ->
                fitEdge(ring, a, b, closed = true, m = m, trimStart = true, trimEnd = true)
            }
            if (edges.all { it != null }) {
                val e = edges.filterNotNull()
                // Corner k joins the edge arriving at it (k-1) and the one leaving it (k).
                val pts = corners.indices.map { k -> e[(k + e.size - 1) % e.size].meet(e[k]) ?: ring[corners[k]] }
                val rect = if (pts.size == 4) rectangle(pts) else null
                return if (rect != null) NeatPath(NeatShape.RECTANGLE, densify(rect + rect.first()))
                else NeatPath(NeatShape.POLYGON, densify(pts + pts.first()))
            }
            // Corners but bent edges: a shaky small loop can still be a clean ellipse; anything
            // looser is not forced into one.
            fitEllipse(ring + ring.first(), maxMisfit = 0.06)?.let { return it }
            return NeatPath(NeatShape.SMOOTH, smooth(ring + ring.first(), closed = true))
        }
        fitEllipse(ring + ring.first())?.let { return it }
        return NeatPath(NeatShape.SMOOTH, smooth(ring + ring.first(), closed = true))
    }

    /** Half-width (in points) of the window corners are measured over: ~3% of the path, ≥ [minSpan] px. */
    private fun window(r: List<Pt>, minSpan: Float = 10f): Int {
        val spacing = pathLength(r) / (r.size - 1)
        return maxOf(2, r.size / 32, kotlin.math.ceil(minSpan / spacing).toInt())
    }

    /** Indices where the path turns sharply, strongest first then in path order; one per corner. */
    private fun findCorners(r: List<Pt>, closed: Boolean, m: Int): List<Int> {
        val n = r.size
        fun at(i: Int) = if (closed) r[((i % n) + n) % n] else r[i]
        val range = if (closed) 0 until n else m until n - m
        if (range.isEmpty()) return emptyList()
        val t = DoubleArray(n)
        for (i in range) t[i] = turn(at(i - m), at(i), at(i + m))
        fun gap(a: Int, b: Int) = abs(a - b).let { if (closed) min(it, n - it) else it }
        val chosen = mutableListOf<Int>()
        for (c in range.filter { t[it] >= CORNER_DEG }.sortedByDescending { t[it] }) {
            if (chosen.none { gap(it, c) <= 2 * m }) chosen += c
        }
        return chosen.sorted()
    }

    /**
     * The straight line through the points from [a] to [b] (wrapping for a closed ring), leaving
     * out [m] points at trimmed ends where a rounded corner or a hook bends away. Null if those
     * points do not lie close to a line.
     */
    private fun fitEdge(r: List<Pt>, a: Int, b: Int, closed: Boolean, m: Int, trimStart: Boolean, trimEnd: Boolean): Edge? {
        val n = r.size
        val span = if (closed) ((b - a) % n + n) % n else b - a
        var from = if (trimStart) m else 0
        var to = span - if (trimEnd) m else 0
        if (to - from < 3) {
            from = min(1, span)
            to = max(from, span - 1)
        }
        val pts = (from..to).map { r[((a + it) % n + n) % n] }
        if (pts.size < 2) return null
        val mx = pts.sumOf { it.x.toDouble() } / pts.size
        val my = pts.sumOf { it.y.toDouble() } / pts.size
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in pts) {
            val dx = p.x - mx
            val dy = p.y - my
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        val theta = 0.5 * atan2(2 * sxy, sxx - syy)
        val edge = Edge(mx.toFloat(), my.toFloat(), cos(theta).toFloat(), sin(theta).toFloat())
        val len = dist(r[a], r[((b % n) + n) % n])
        val off = pts.map { dist(it, edge.project(it)) }
        val rms = sqrt(off.sumOf { (it * it).toDouble() } / off.size)
        val ok = rms <= 0.03 * len + 1.0 && off.max() <= 0.08f * len + 2.5f
        return if (ok) edge else null
    }

    /** A regular rectangle for four corners whose angles are all near 90°, else null. */
    private fun rectangle(c: List<Pt>): List<Pt>? {
        for (i in 0 until 4) {
            val angle = 180.0 - turn(c[(i + 3) % 4], c[i], c[(i + 1) % 4])
            if (abs(angle - 90.0) > 20.0) return null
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

    private fun fitEllipse(r: List<Pt>, maxMisfit: Double = 0.12): NeatPath? {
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
        if (misfit > maxMisfit) return null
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
