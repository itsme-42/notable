package com.ethran.notable.recognition

import org.junit.Assert.assertEquals
import org.junit.Test

class InkLayoutTest {

    private var order = 0L

    /** A letter-sized stroke at ([x], [y]) (top-left), 30 px wide and 40 px tall. */
    private fun letter(x: Float, y: Float, w: Float = 30f, h: Float = 40f) =
        InkStroke("s${order}", x, y, x + w, y + h, order++)

    /** A word written left to right: letters drawn in increasing x. */
    private fun latinWord(x: Float, y: Float, letters: Int = 4) =
        (0 until letters).map { letter(x + it * 32f, y) }

    /** A word written right to left: letters drawn in decreasing x, starting at [right]. */
    private fun hebrewWord(right: Float, y: Float, letters: Int = 4) =
        (0 until letters).map { letter(right - 30f - it * 32f, y) }

    @Test
    fun linesComeTopToBottomWhateverTheDrawingOrder() {
        val second = latinWord(0f, 200f)
        val first = latinWord(0f, 50f)
        val lines = InkLayout.layout(second + first)
        assertEquals(2, lines.size)
        assertEquals(first.map { it.id }.toSet(), lines[0].strokes.map { it.id }.toSet())
        assertEquals(second.map { it.id }.toSet(), lines[1].strokes.map { it.id }.toSet())
    }

    @Test
    fun aDotAboveALetterStaysOnItsLine() {
        val word = latinWord(0f, 100f)
        val dot = letter(40f, 88f, w = 4f, h = 4f)
        val lines = InkLayout.layout(word + dot)
        assertEquals(1, lines.size)
        assertEquals(5, lines[0].strokes.size)
    }

    @Test
    fun writingDirectionGivesTheScript() {
        assertEquals(Script.LATIN, InkLayout.scriptOf(latinWord(0f, 0f)))
        assertEquals(Script.HEBREW, InkLayout.scriptOf(hebrewWord(400f, 0f)))
        assertEquals(Script.UNKNOWN, InkLayout.scriptOf(listOf(letter(0f, 0f))))
    }

    @Test
    fun aHebrewLineWithAnEnglishWordSplitsIntoRunsInWritingOrder() {
        // Hebrew word on the right, written first; then an English word to its left; then Hebrew again.
        val heb1 = hebrewWord(900f, 100f)
        val eng = latinWord(500f, 100f)
        val heb2 = hebrewWord(400f, 100f)
        val runs = InkLayout.layout(heb1 + eng + heb2).single().runs
        assertEquals(listOf(Script.HEBREW, Script.LATIN, Script.HEBREW), runs.map { it.script })
        assertEquals(heb1.map { it.id }, runs[0].strokes.map { it.id })
        assertEquals(eng.map { it.id }, runs[1].strokes.map { it.id })
    }

    @Test
    fun aOneStrokeWordTakesItsLineMajority() {
        val heb = hebrewWord(900f, 100f)
        val single = listOf(letter(300f, 100f))
        val runs = InkLayout.layout(heb + single).single().runs
        assertEquals(listOf(Script.HEBREW), runs.map { it.script })
        assertEquals(5, runs.single().strokes.size)
    }

    @Test
    fun emptyPageHasNoLines() {
        assertEquals(emptyList<InkLine>(), InkLayout.layout(emptyList()))
    }
}
