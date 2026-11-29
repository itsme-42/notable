package com.ethran.notable.recognition

import com.ethran.notable.data.db.PageText
import com.ethran.notable.data.db.PageTextRepository
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/** The text version of a page as the UI shows it. */
data class MirrorText(
    val text: String,
    val engine: String,
    /** The strokes changed since [text] was recognized. */
    val isStale: Boolean,
    val edited: Boolean,
    val updatedAt: Date?,
)

/**
 * Runs a recognizer on a page and keeps the page's text version ([PageText]) up to date.
 * Callers pass the strokes they have in memory, so unsaved edits are recognized too.
 */
@Singleton
class RecognitionService @Inject constructor(
    private val pageTexts: PageTextRepository,
    private val settingsStore: RecognitionSettingsStore,
    private val mlKit: MlKitRecognizer,
    private val nanoClaw: NanoClawRecognizer,
) {
    suspend fun settings() = settingsStore.get()

    /** The stored text of [pageId], marked stale if [strokes] differ from what it was read from. */
    suspend fun mirror(pageId: String, strokes: List<Stroke>): MirrorText? {
        val stored = pageTexts.get(pageId) ?: return null
        return MirrorText(
            text = stored.text,
            engine = stored.engine,
            isStale = stored.inkFingerprint != inkFingerprint(strokes),
            edited = stored.edited,
            updatedAt = stored.updatedAt,
        )
    }

    /**
     * Recognizes [strokes] with [engine] (the default from settings when null) and stores the
     * result as the page's text. NanoClaw gets the ML Kit text as a draft when one is stored.
     */
    suspend fun recognize(
        pageId: String,
        strokes: List<Stroke>,
        engine: RecognitionEngine? = null,
    ): AppResult<MirrorText, DomainError> {
        val settings = settingsStore.get()
        val input = RecognitionInput(pageId, strokes, settings.language)
        val chosen = engine ?: settings.defaultEngine
        val result = when (chosen) {
            RecognitionEngine.MLKIT -> mlKit.recognize(input)
            RecognitionEngine.NANOCLAW ->
                nanoClaw.recognize(input, draft = pageTexts.get(pageId)?.text.orEmpty())
        }
        val text = when (result) {
            is AppResult.Success -> result.data
            is AppResult.Error -> return result
        }
        val engineId = if (chosen == RecognitionEngine.MLKIT) mlKit.engineId else nanoClaw.engineId
        val row = PageText(
            pageId = pageId,
            text = text,
            engine = engineId,
            inkFingerprint = inkFingerprint(strokes),
            edited = false,
            updatedAt = Date(),
        )
        pageTexts.save(row)
        return AppResult.Success(MirrorText(text, engineId, isStale = false, edited = false, updatedAt = row.updatedAt))
    }

    /** Stores text the user typed or corrected. Keeps the fingerprint: it still mirrors that ink. */
    suspend fun saveEdited(pageId: String, text: String, strokes: List<Stroke>) {
        val previous = pageTexts.get(pageId)
        pageTexts.save(
            PageText(
                pageId = pageId,
                text = text,
                engine = previous?.engine ?: "manual",
                inkFingerprint = previous?.inkFingerprint ?: inkFingerprint(strokes),
                edited = true,
                updatedAt = Date(),
            )
        )
    }

    suspend fun search(query: String) = pageTexts.search(query)
    suspend fun notebookTexts(notebookId: String) = pageTexts.forNotebook(notebookId)
}
