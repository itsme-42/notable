package com.ethran.notable.sketch

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import com.ethran.notable.editor.utils.Pen
import com.ethran.notable.recognition.InkFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.math.hypot

class SvgStrokesTest {
    @Test
    fun `basic elements become one polyline each`() {
        val lines = SvgStrokes.parse(
            """<line x1="1" y1="2" x2="30" y2="2"/><rect x="0" y="0" width="10" height="5"/>
               <polygon points="0,0 10,0 5,8"/><polyline points="0 0, 5 5, 10 0"/>
               <circle cx="50" cy="50" r="20"/><ellipse cx='0' cy='0' rx='30' ry='10'/>"""
        )
        assertEquals(6, lines.size)
        assertEquals(listOf(1f to 2f, 30f to 2f), lines[0].map { it.x to it.y })
        assertEquals(5, lines[1].size) // closed rectangle
        assertEquals(lines[2].first(), lines[2].last()) // polygon closes
        lines[4].forEach { assertEquals(20f, hypot(it.x - 50f, it.y - 50f), 0.01f) }
    }

    @Test
    fun `path subpaths, relative commands and close`() {
        val lines = SvgStrokes.path("M10 10 h20 v20 H10 Z m40 0 l10-5 10 5")
        assertEquals(2, lines.size)
        assertEquals(listOf(10f to 10f, 30f to 10f, 30f to 30f, 10f to 30f, 10f to 10f), lines[0].map { it.x to it.y })
        // After Z the pen is back at (10, 10); m40 0 starts the next subpath at (50, 10).
        assertEquals(listOf(50f to 10f, 60f to 5f, 70f to 10f), lines[1].map { it.x to it.y })
    }

    @Test
    fun `curves end where they should and stay near their control hull`() {
        val c = SvgStrokes.path("M0 0 C 0 100 100 100 100 0").single()
        assertEquals(100f, c.last().x, 0.01f)
        assertEquals(0f, c.last().y, 0.01f)
        assertTrue(c.maxOf { it.y } in 74f..76f) // a symmetric cubic peaks at 3/4 of its control height
        val q = SvgStrokes.path("M0 0 Q 50 100 100 0 T 200 0").single()
        assertEquals(200f, q.last().x, 0.01f)
        assertTrue(q.minOf { it.y } < -40f) // T mirrors the control point below
    }

    @Test
    fun `arcs follow their circle`() {
        val a = SvgStrokes.path("M 0 50 A 50 50 0 0 1 100 50").single()
        assertEquals(100f, a.last().x, 0.05f)
        a.forEach { assertEquals(50f, hypot(it.x - 50f, it.y - 50f), 0.05f) }
        assertTrue(a.all { it.y <= 50.01f }) // sweep 1 from left to right goes over the top (y up the page is smaller)
    }

    @Test
    fun `numbers run together without spaces`() {
        val l = SvgStrokes.path("M1.5.5L-2-3").single()
        assertEquals(listOf(1.5f to 0.5f, -2f to -3f), l.map { it.x to it.y })
    }
}

class SketchPlannerTest {
    private fun stroke(id: String, x0: Float, y0: Float, x1: Float, y1: Float, created: Long, pen: Pen = Pen.BALLPEN) = Stroke(
        id = id, size = 4f, pen = pen, color = 0xFF112233.toInt(),
        top = y0, bottom = y1, left = x0, right = x1,
        points = listOf(StrokePoint(x0, y0, pressure = 0.3f), StrokePoint(x1, y1, pressure = 0.7f), StrokePoint(x1, y0, pressure = 0.5f)),
        pageId = "page", createdAt = Date(created),
    )

    private val frame = InkFrame(left = 100f, top = 200f, scale = 0.5f, width = 500, height = 400)

    @Test
    fun `ids follow drawing order and boxes are in image pixels`() {
        val b = stroke("b", 300f, 400f, 500f, 600f, created = 2)
        val a = stroke("a", 100f, 200f, 120f, 260f, created = 1)
        val marker = stroke("m", 0f, 0f, 10f, 10f, created = 0, pen = Pen.MARKER)
        val cands = SketchPlanner.candidates(listOf(b, marker, a))
        assertEquals(listOf("a", "b"), cands.map { it.id })
        assertEquals(StrokeBox("2", 100f, 100f, 200f, 200f), SketchPlanner.boxes(cands, frame)[1])
    }

    @Test
    fun `an item swaps its strokes for new ones in page coordinates`() {
        val house = stroke("house", 100f, 200f, 300f, 400f, created = 1)
        val roof = stroke("roof", 100f, 150f, 300f, 200f, created = 2)
        val label = stroke("label", 400f, 400f, 450f, 420f, created = 3)
        val cands = SketchPlanner.candidates(listOf(house, roof, label))
        val plan = SketchPlanner.plan(
            "page", cands, frame, "a house",
            listOf(
                RedrawItem("house", listOf("1", "2"), """<rect x="0" y="0" width="100" height="100"/><line x1="0" y1="0" x2="50" y2="-30"/>"""),
                RedrawItem("ghost", listOf("99"), "<line x1='0' y1='0' x2='10' y2='0'/>"), // unknown id: skipped
                RedrawItem("empty", listOf("3"), ""), // draws nothing: the label stays
            ),
        )
        assertEquals(listOf("house", "roof"), plan.removed.map { it.id })
        assertEquals(2, plan.added.size)
        assertEquals(listOf("house"), plan.labels)
        val rect = plan.added[0]
        // Image (0,0)-(100,100) at scale 0.5 from (100,200) is page (100,200)-(300,400).
        assertEquals(100f, rect.points.minOf { it.x }, 0.01f)
        assertEquals(400f, rect.points.maxOf { it.y }, 0.01f)
        assertEquals(96f, rect.left, 0.01f) // pen size 4 around the line
        assertEquals(Pen.BALLPEN, rect.pen)
        assertEquals(0xFF112233.toInt(), rect.color)
        assertTrue(rect.points.all { it.pressure == 0.5f })
        assertTrue("densified", rect.points.size > 100)
        assertTrue(plan.added.none { it.id == "house" || it.id == "roof" })
    }
}
