package com.ethran.notable.sketch

import android.graphics.Bitmap
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.recognition.RecognitionSettingsStore
import com.ethran.notable.recognition.RedrawModel
import com.ethran.notable.recognition.RedrawStyle
import com.ethran.notable.recognition.inkFrame
import com.ethran.notable.recognition.renderInk
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Redraws a page's sketches with the NanoClaw sketch agent of the chosen model (Claude vision on
 * the user's subscription, on the home server over Tailscale), and turns its answer into a
 * [RedrawPlan] for the editor to apply.
 *
 * Contract with the NanoClaw "notable" channel:
 *
 *     POST {nanoClawUrl}/v1/redraw
 *     Authorization: Bearer {token}
 *     multipart/form-data:
 *       image  page.png   black ink on white ([renderInk])
 *       meta   JSON       {"pageId", "model": haiku|sonnet|opus|fable, "style": auto|clean|diagram|
 *                          illustration|minimal, "width", "height", "strokes": [[id, x0, y0, x1, y1]],
 *                          "note": the person's own request (optional)}
 *     200 {"guess", "style", "items": [{"label", "replace": [ids], "svg"}]}   image pixels
 */
@Singleton
class SketchRedrawService @Inject constructor(
    private val settingsStore: RecognitionSettingsStore,
) {
    private val log = ShipBook.getLogger("SketchRedraw")
    private val json = Json { ignoreUnknownKeys = true }

    // Opus on a busy page can take a few minutes (the server waits up to 300 s).
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(330, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    @Serializable
    private data class Item(val label: String = "", val replace: List<String> = emptyList(), val svg: String = "")

    @Serializable
    private data class Reply(
        val guess: String = "",
        val style: String = "",
        val items: List<Item> = emptyList(),
        val error: String? = null,
    )

    suspend fun redraw(
        pageId: String,
        strokes: List<Stroke>,
        model: RedrawModel,
        style: RedrawStyle,
        note: String = "",
    ): AppResult<RedrawPlan, DomainError> {
        val settings = settingsStore.get()
        val base = settings.nanoClawUrl.trim().trimEnd('/')
        if (base.isEmpty() || settings.nanoClawToken.isBlank())
            return AppResult.Error(
                DomainError.UnexpectedState("Set the NanoClaw address and token in Settings → Handwriting.")
            )
        val candidates = SketchPlanner.candidates(strokes)
        val frame = inkFrame(candidates)
            ?: return AppResult.Error(DomainError.UnexpectedState("Nothing drawn on this page."))
        val bitmap = withContext(Dispatchers.Default) { renderInk(candidates) }
            ?: return AppResult.Error(DomainError.UnexpectedState("Nothing drawn on this page."))

        return withContext(Dispatchers.IO) {
            val png = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
            bitmap.recycle()
            val meta = buildJsonObject {
                put("pageId", pageId)
                put("model", model.wire)
                put("style", style.wire)
                if (note.isNotBlank()) put("note", note.trim())
                put("width", frame.width)
                put("height", frame.height)
                put("strokes", JsonArray(SketchPlanner.boxes(candidates, frame).map { b ->
                    JsonArray(listOf(JsonPrimitive(b.id), JsonPrimitive(b.x0.toInt()), JsonPrimitive(b.y0.toInt()),
                        JsonPrimitive(b.x1.toInt()), JsonPrimitive(b.y1.toInt())))
                }))
            }
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("image", "page.png", png.toRequestBody("image/png".toMediaType()))
                .addFormDataPart("meta", null, meta.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val request = Request.Builder()
                .url("$base/v1/redraw")
                .header("Authorization", "Bearer ${settings.nanoClawToken}")
                .post(body)
                .build()
            try {
                http.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    val reply = runCatching { json.decodeFromString(Reply.serializer(), raw) }.getOrNull()
                    when {
                        response.code == 401 ->
                            AppResult.Error(DomainError.UnexpectedState("NanoClaw refused the token."))
                        response.code == 404 ->
                            AppResult.Error(DomainError.UnexpectedState("NanoClaw has no sketch redraw yet (update the notable channel)."))
                        !response.isSuccessful ->
                            AppResult.Error(
                                DomainError.NetworkError("NanoClaw error ${response.code}: ${reply?.error ?: raw.take(200)}")
                            )
                        reply == null ->
                            AppResult.Error(DomainError.UnexpectedState("NanoClaw sent an answer the app can't read."))
                        else -> {
                            log.i("Redraw from ${model.wire}: ${reply.items.size} items, guess '${reply.guess}'")
                            AppResult.Success(
                                SketchPlanner.plan(
                                    pageId, candidates, frame, reply.guess,
                                    reply.items.map { RedrawItem(it.label, it.replace, it.svg) },
                                )
                            )
                        }
                    }
                }
            } catch (e: IOException) {
                log.w("NanoClaw unreachable: ${e.message}")
                AppResult.Error(
                    DomainError.NetworkError("Can't reach NanoClaw at $base. Is Tailscale on? (${e.message})")
                )
            }
        }
    }
}
