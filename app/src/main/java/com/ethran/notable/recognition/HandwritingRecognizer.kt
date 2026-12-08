package com.ethran.notable.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.editor.utils.Pen
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import java.security.MessageDigest

/** What a recognizer reads: one page's strokes, and the language setting. */
data class RecognitionInput(
    val pageId: String,
    val strokes: List<Stroke>,
    val language: RecognitionLanguage,
)

/** Turns handwriting into text. Implementations: [MlKitRecognizer], [NanoClawRecognizer]. */
interface HandwritingRecognizer {
    /** Stored in [com.ethran.notable.data.db.PageText.engine]. */
    val engineId: String

    suspend fun recognize(input: RecognitionInput): AppResult<String, DomainError>
}

/**
 * Strokes that carry writing: highlighter (marker) strokes are drawn over text, not text.
 * Empty strokes are dropped too.
 */
fun writingStrokes(strokes: List<Stroke>): List<Stroke> =
    strokes.filter { it.pen != Pen.MARKER && it.points.isNotEmpty() }

/** Layout input for [InkLayout]: drawing order is creation time, then id for ties. */
fun Stroke.toInkStroke(order: Long) = InkStroke(id, left, top, right, bottom, order)

fun inkStrokesInOrder(strokes: List<Stroke>): List<InkStroke> =
    strokes.sortedWith(compareBy({ it.createdAt }, { it.id }))
        .mapIndexed { i, s -> s.toInkStroke(i.toLong()) }

/**
 * Identifies a set of strokes: the same strokes (ids and last edit times) give the same value in
 * any order. Text recognized from a different fingerprint is stale.
 */
fun inkFingerprint(strokes: List<Stroke>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    writingStrokes(strokes).map { "${it.id}:${it.updatedAt.time}" }.sorted().forEach {
        digest.update(it.toByteArray())
        digest.update(0)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }.take(32)
}

/**
 * Where [renderInk] puts the page in its image: image px = (page − ([left], [top])) × [scale].
 */
data class InkFrame(val left: Float, val top: Float, val scale: Float, val width: Int, val height: Int) {
    fun toImageX(x: Float) = (x - left) * scale
    fun toImageY(y: Float) = (y - top) * scale
    fun toPageX(x: Float) = x / scale + left
    fun toPageY(y: Float) = y / scale + top
}

/** The frame [renderInk] uses for [ink] (already filtered by [writingStrokes]); null if empty. */
fun inkFrame(ink: List<Stroke>, maxSide: Int = 2000): InkFrame? {
    if (ink.isEmpty()) return null
    val margin = 24f
    val left = ink.minOf { it.left } - margin
    val top = ink.minOf { it.top } - margin
    val width = ink.maxOf { it.right } - left + margin
    val height = ink.maxOf { it.bottom } - top + margin
    val scale = minOf(1.5f, maxSide / maxOf(width, height))
    return InkFrame(
        left, top, scale,
        (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1),
    )
}

/**
 * Black ink on white, cropped to the writing with a margin and scaled so the longer side is at
 * most [maxSide] px: what an image recognizer (NanoClaw / Claude vision) reads. Backgrounds and
 * PDFs are left out on purpose: they are not the user's handwriting.
 */
fun renderInk(strokes: List<Stroke>, maxSide: Int = 2000): Bitmap? {
    val ink = writingStrokes(strokes)
    val frame = inkFrame(ink, maxSide) ?: return null
    val left = frame.left
    val top = frame.top
    val scale = frame.scale
    val bitmap = createBitmap(frame.width, frame.height)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)
    val paint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }
    for (s in ink) {
        paint.strokeWidth = (s.size * scale).coerceAtLeast(2f)
        val path = Path()
        s.points.forEachIndexed { i, p ->
            val x = (p.x - left) * scale
            val y = (p.y - top) * scale
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (s.points.size == 1) path.lineTo((s.points[0].x - left) * scale + 0.1f, (s.points[0].y - top) * scale)
        canvas.drawPath(path, paint)
    }
    return bitmap
}
