package com.ethran.notable.sketch

import com.ethran.notable.editor.neaten.Pt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reads the line drawing an agent returns (SVG elements: path, line, polyline, polygon, rect,
 * circle, ellipse) into polylines, one per pen stroke: each element, and each subpath of a path,
 * becomes one. Curves and arcs are flattened. Pure Kotlin, so it runs in JVM unit tests.
 */
object SvgStrokes {
    private val element = Regex("""<\s*(path|line|polyline|polygon|rect|circle|ellipse)\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val attribute = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val number = Regex("""[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""")
    private val pathToken = Regex("""[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""")

    fun parse(svg: String): List<List<Pt>> = element.findAll(svg).flatMap { m ->
        val attrs = attribute.findAll(m.groupValues[2]).associate {
            it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] }
        }
        fun f(name: String) = attrs[name]?.let { number.find(it)?.value?.toFloatOrNull() }
        when (m.groupValues[1].lowercase()) {
            "line" -> {
                val x1 = f("x1") ?: 0f
                val y1 = f("y1") ?: 0f
                val x2 = f("x2") ?: 0f
                val y2 = f("y2") ?: 0f
                listOf(listOf(Pt(x1, y1), Pt(x2, y2)))
            }

            "polyline", "polygon" -> {
                val nums = number.findAll(attrs["points"].orEmpty()).mapNotNull { it.value.toFloatOrNull() }.toList()
                val pts = nums.chunked(2).filter { it.size == 2 }.map { Pt(it[0], it[1]) }
                if (pts.size < 2) emptyList()
                else listOf(if (m.groupValues[1].equals("polygon", true)) pts + pts.first() else pts)
            }

            "rect" -> {
                val x = f("x") ?: 0f
                val y = f("y") ?: 0f
                val w = f("width") ?: 0f
                val h = f("height") ?: 0f
                if (w <= 0f || h <= 0f) emptyList()
                else listOf(listOf(Pt(x, y), Pt(x + w, y), Pt(x + w, y + h), Pt(x, y + h), Pt(x, y)))
            }

            "circle" -> {
                val r = f("r") ?: 0f
                if (r <= 0f) emptyList() else listOf(ellipse(f("cx") ?: 0f, f("cy") ?: 0f, r, r))
            }

            "ellipse" -> {
                val rx = f("rx") ?: 0f
                val ry = f("ry") ?: 0f
                if (rx <= 0f || ry <= 0f) emptyList() else listOf(ellipse(f("cx") ?: 0f, f("cy") ?: 0f, rx, ry))
            }

            "path" -> path(attrs["d"].orEmpty())
            else -> emptyList()
        }
    }.filter { it.size >= 2 }.toList()

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float): List<Pt> {
        val n = (PI * (rx + ry) / 4).toInt().coerceIn(24, 180)
        return (0..n).map { i ->
            val t = 2 * PI * i / n
            Pt((cx + rx * cos(t)).toFloat(), (cy + ry * sin(t)).toFloat())
        }
    }

    /** The subpaths of an SVG path's `d`, flattened. */
    fun path(d: String): List<List<Pt>> {
        val tokens = pathToken.findAll(d).map { it.value }.toList()
        val out = mutableListOf<List<Pt>>()
        var cur = mutableListOf<Pt>()
        var x = 0f
        var y = 0f
        var startX = 0f
        var startY = 0f
        // Last control point, for S and T.
        var ctrlX = 0f
        var ctrlY = 0f
        var lastCmd = ' '
        var i = 0
        var cmd = ' '

        fun hasNumber() = i < tokens.size && tokens[i][0].let { !it.isLetter() }
        fun num(): Float = tokens[i++].toFloat()
        fun flush() {
            if (cur.size >= 2) out += cur
            cur = mutableListOf()
        }
        fun lineTo(nx: Float, ny: Float) {
            if (cur.isEmpty()) cur += Pt(x, y)
            cur += Pt(nx, ny)
            x = nx
            y = ny
        }

        while (i < tokens.size) {
            if (tokens[i][0].isLetter()) {
                cmd = tokens[i][0]
                i++
            } else if (cmd == ' ') {
                i++
                continue
            }
            val rel = cmd.isLowerCase()
            val ox = if (rel) x else 0f
            val oy = if (rel) y else 0f
            when (cmd.uppercaseChar()) {
                'M' -> {
                    if (!hasNumber()) continue
                    flush()
                    x = ox + num()
                    y = oy + num()
                    startX = x
                    startY = y
                    cur += Pt(x, y)
                    // Further pairs after a moveto are linetos.
                    cmd = if (rel) 'l' else 'L'
                }

                'L' -> { if (!hasNumber()) continue; lineTo(ox + num(), oy + num()) }
                'H' -> { if (!hasNumber()) continue; lineTo(ox + num(), y) }
                'V' -> { if (!hasNumber()) continue; lineTo(x, oy + num()) }
                'C' -> {
                    if (!hasNumber()) continue
                    val x1 = ox + num(); val y1 = oy + num()
                    val x2 = ox + num(); val y2 = oy + num()
                    val ex = ox + num(); val ey = oy + num()
                    cubic(x1, y1, x2, y2, ex, ey, ::lineTo, x, y)
                    ctrlX = x2; ctrlY = y2
                }

                'S' -> {
                    if (!hasNumber()) continue
                    val (x1, y1) = if (lastCmd.uppercaseChar() in "CS") Pair(2 * x - ctrlX, 2 * y - ctrlY) else Pair(x, y)
                    val x2 = ox + num(); val y2 = oy + num()
                    val ex = ox + num(); val ey = oy + num()
                    cubic(x1, y1, x2, y2, ex, ey, ::lineTo, x, y)
                    ctrlX = x2; ctrlY = y2
                }

                'Q' -> {
                    if (!hasNumber()) continue
                    val x1 = ox + num(); val y1 = oy + num()
                    val ex = ox + num(); val ey = oy + num()
                    quad(x1, y1, ex, ey, ::lineTo, x, y)
                    ctrlX = x1; ctrlY = y1
                }

                'T' -> {
                    if (!hasNumber()) continue
                    val (x1, y1) = if (lastCmd.uppercaseChar() in "QT") Pair(2 * x - ctrlX, 2 * y - ctrlY) else Pair(x, y)
                    val ex = ox + num(); val ey = oy + num()
                    quad(x1, y1, ex, ey, ::lineTo, x, y)
                    ctrlX = x1; ctrlY = y1
                }

                'A' -> {
                    if (!hasNumber()) continue
                    val rx = num(); val ry = num(); val rot = num()
                    val large = num() != 0f; val sweep = num() != 0f
                    val ex = ox + num(); val ey = oy + num()
                    arc(x, y, rx, ry, rot, large, sweep, ex, ey).forEach { lineTo(it.x, it.y) }
                }

                'Z' -> {
                    if (cur.isNotEmpty()) lineTo(startX, startY)
                    flush()
                    x = startX
                    y = startY
                    lastCmd = cmd
                    continue
                }

                else -> { i++; continue }
            }
            lastCmd = cmd
        }
        flush()
        return out
    }

    private fun cubic(
        x1: Float, y1: Float, x2: Float, y2: Float, ex: Float, ey: Float,
        lineTo: (Float, Float) -> Unit, sx: Float, sy: Float,
    ) {
        val len = hypot(x1 - sx, y1 - sy) + hypot(x2 - x1, y2 - y1) + hypot(ex - x2, ey - y2)
        val n = ceil(len / 4f).toInt().coerceIn(4, 64)
        for (k in 1..n) {
            val t = k.toFloat() / n
            val u = 1 - t
            lineTo(
                u * u * u * sx + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * ex,
                u * u * u * sy + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * ey,
            )
        }
    }

    private fun quad(
        x1: Float, y1: Float, ex: Float, ey: Float,
        lineTo: (Float, Float) -> Unit, sx: Float, sy: Float,
    ) {
        val len = hypot(x1 - sx, y1 - sy) + hypot(ex - x1, ey - y1)
        val n = ceil(len / 4f).toInt().coerceIn(4, 48)
        for (k in 1..n) {
            val t = k.toFloat() / n
            val u = 1 - t
            lineTo(u * u * sx + 2 * u * t * x1 + t * t * ex, u * u * sy + 2 * u * t * y1 + t * t * ey)
        }
    }

    /** SVG elliptical arc from (x1, y1) to (x2, y2), endpoint parameterisation (SVG 1.1 F.6.5). */
    private fun arc(
        x1: Float, y1: Float, rx0: Float, ry0: Float, rotDeg: Float,
        large: Boolean, sweep: Boolean, x2: Float, y2: Float,
    ): List<Pt> {
        var rx = abs(rx0).toDouble()
        var ry = abs(ry0).toDouble()
        if (rx == 0.0 || ry == 0.0 || (x1 == x2 && y1 == y2)) return listOf(Pt(x2, y2))
        val phi = Math.toRadians(rotDeg.toDouble())
        val cp = cos(phi)
        val sp = sin(phi)
        val dx = (x1 - x2) / 2.0
        val dy = (y1 - y2) / 2.0
        val x1p = cp * dx + sp * dy
        val y1p = -sp * dx + cp * dy
        val lambda = x1p * x1p / (rx * rx) + y1p * y1p / (ry * ry)
        if (lambda > 1) {
            rx *= sqrt(lambda)
            ry *= sqrt(lambda)
        }
        val num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        var coef = sqrt(max(0.0, num / den))
        if (large == sweep) coef = -coef
        val cxp = coef * rx * y1p / ry
        val cyp = -coef * ry * x1p / rx
        val cx = cp * cxp - sp * cyp + (x1 + x2) / 2.0
        val cy = sp * cxp + cp * cyp + (y1 + y2) / 2.0
        fun angle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val a = acos(((ux * vx + uy * vy) / (hypot(ux, uy) * hypot(vx, vy))).coerceIn(-1.0, 1.0))
            return if (ux * vy - uy * vx < 0) -a else a
        }
        val theta1 = angle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var dtheta = angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if (!sweep && dtheta > 0) dtheta -= 2 * PI
        if (sweep && dtheta < 0) dtheta += 2 * PI
        val n = ceil(abs(dtheta) * max(rx, ry) / 4).toInt().coerceIn(4, 120)
        return (1..n).map { k ->
            val t = theta1 + dtheta * k / n
            val px = rx * cos(t)
            val py = ry * sin(t)
            Pt((cp * px - sp * py + cx).toFloat(), (sp * px + cp * py + cy).toFloat())
        }
    }
}
