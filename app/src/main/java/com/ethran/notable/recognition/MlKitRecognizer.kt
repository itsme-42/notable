package com.ethran.notable.recognition

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device recognition with Google ML Kit Digital Ink. ML Kit reads one line at a time, in one
 * language, so the page goes through [InkLayout] first: each line's runs of Hebrew or English
 * words are recognized with that language's model and joined back in writing order.
 *
 * Models (~20 MB each) download on first use, so the first run needs a network connection; after
 * that it works offline.
 */
@Singleton
class MlKitRecognizer @Inject constructor() : HandwritingRecognizer {
    private val log = ShipBook.getLogger("MlKitRecognizer")
    override val engineId = "mlkit"

    private val clients = mutableMapOf<String, DigitalInkRecognizer>()
    private val clientsMutex = Mutex()

    override suspend fun recognize(input: RecognitionInput): AppResult<String, DomainError> =
        withContext(Dispatchers.Default) {
            val strokes = writingStrokes(input.strokes)
            if (strokes.isEmpty()) return@withContext AppResult.Success("")
            val byId = strokes.associateBy { it.id }
            val lines = InkLayout.layout(inkStrokesInOrder(strokes))
            try {
                val text = lines.map { line ->
                    var preContext = ""
                    line.runs.map { run ->
                        val tag = languageTag(run.script, input.language)
                        val ink = buildInk(run.strokes.mapNotNull { byId[it.id] })
                        val area = writingArea(run.strokes)
                        val result = await(
                            client(tag).recognize(
                                ink,
                                RecognitionContext.builder()
                                    .setPreContext(preContext.takeLast(20))
                                    .setWritingArea(area)
                                    .build()
                            )
                        )
                        val best = result.candidates.firstOrNull()?.text.orEmpty()
                        preContext = best
                        best
                    }.filter { it.isNotBlank() }.joinToString(" ")
                }.joinToString("\n")
                AppResult.Success(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MlKitException) {
                log.e("ML Kit recognition failed", e)
                // Most often: the model could not be downloaded (no network on first use).
                AppResult.Error(DomainError.NetworkError("Handwriting recognition failed: ${e.message}"))
            } catch (e: Exception) {
                log.e("Handwriting recognition failed", e)
                AppResult.Error(DomainError.UnexpectedState(e.message ?: "Handwriting recognition failed"))
            }
        }

    /**
     * The model for a run: the user's single language when one is set; in AUTO, the run's guessed
     * script, and Hebrew when the direction gave no answer (the user writes mostly Hebrew).
     */
    private fun languageTag(script: Script, language: RecognitionLanguage): String = when (language) {
        RecognitionLanguage.HEBREW -> HEBREW
        RecognitionLanguage.ENGLISH -> ENGLISH
        RecognitionLanguage.AUTO -> if (script == Script.LATIN) ENGLISH else HEBREW
    }

    private fun buildInk(strokes: List<Stroke>): Ink {
        val ink = Ink.builder()
        for (s in strokes) {
            val stroke = Ink.Stroke.builder()
            val base = s.createdAt.time
            s.points.forEachIndexed { i, p ->
                // Points carry their time offset when the pen reported it; otherwise a steady pace
                // keeps the order, which is all ML Kit needs.
                val t = base + (p.dt?.toLong() ?: (i * 8L))
                stroke.addPoint(Ink.Point.create(p.x, p.y, t))
            }
            ink.addStroke(stroke.build())
        }
        return ink.build()
    }

    private fun writingArea(strokes: List<InkStroke>): WritingArea {
        val w = strokes.maxOf { it.right } - strokes.minOf { it.left }
        val h = strokes.maxOf { it.bottom } - strokes.minOf { it.top }
        return WritingArea(w.coerceAtLeast(1f), h.coerceAtLeast(1f))
    }

    /** A recognizer for [tag], its model downloaded first if needed. */
    private suspend fun client(tag: String): DigitalInkRecognizer = clientsMutex.withLock {
        clients[tag]?.let { return it }
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag)
            ?: throw IllegalStateException("No handwriting model for \"$tag\"")
        val model = DigitalInkRecognitionModel.builder(id).build()
        val manager = RemoteModelManager.getInstance()
        if (!await(manager.isModelDownloaded(model))) {
            log.i("Downloading handwriting model $tag")
            await(manager.download(model, DownloadConditions.Builder().build()))
        }
        DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
            .also { clients[tag] = it }
    }

    private suspend fun <T> await(task: Task<T>): T = suspendCancellableCoroutine { cont ->
        task.addOnSuccessListener { cont.resume(it) }
        task.addOnFailureListener { cont.resumeWithException(it) }
        task.addOnCanceledListener { cont.cancel() }
    }

    companion object {
        const val HEBREW = "he"
        const val ENGLISH = "en-US"
    }
}
