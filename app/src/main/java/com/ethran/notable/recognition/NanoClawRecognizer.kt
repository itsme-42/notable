package com.ethran.notable.recognition

import android.graphics.Bitmap
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
 * Recognition by the NanoClaw agent on the home server (reached over Tailscale): the page is sent
 * as an image, the agent reads it with Claude vision on the user's subscription and answers with
 * the text. Better than ML Kit on messy writing and on lines that mix Hebrew and English.
 *
 * Contract with the NanoClaw "notable" channel (server side lives in the NanoClaw repo):
 *
 *     POST {nanoClawUrl}/v1/recognize
 *     Authorization: Bearer {token}
 *     multipart/form-data:
 *       image  page.png   black ink on white, cropped to the writing
 *       meta   JSON       {"pageId": "...", "language": "auto|he|en", "draft": "ML Kit text or empty"}
 *     200 {"text": "..."}     plain text, lines separated by \n, logical (reading) order
 *     401 bad token · 4xx/5xx {"error": "..."}
 */
@Singleton
class NanoClawRecognizer @Inject constructor(
    private val settingsStore: RecognitionSettingsStore,
) : HandwritingRecognizer {
    private val log = ShipBook.getLogger("NanoClawRecognizer")
    override val engineId = "nanoclaw"

    private val json = Json { ignoreUnknownKeys = true }

    // The agent may take a while (container start, vision call): generous read timeout.
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    @Serializable
    private data class Meta(val pageId: String, val language: String, val draft: String = "")

    @Serializable
    private data class Reply(val text: String? = null, val error: String? = null)

    override suspend fun recognize(input: RecognitionInput): AppResult<String, DomainError> =
        recognize(input, draft = "")

    suspend fun recognize(input: RecognitionInput, draft: String): AppResult<String, DomainError> {
        val settings = settingsStore.get()
        val base = settings.nanoClawUrl.trim().trimEnd('/')
        if (base.isEmpty() || settings.nanoClawToken.isBlank())
            return AppResult.Error(
                DomainError.UnexpectedState("Set the NanoClaw address and token in Settings → Handwriting.")
            )
        val bitmap = withContext(Dispatchers.Default) { renderInk(input.strokes) }
            ?: return AppResult.Success("")

        return withContext(Dispatchers.IO) {
            val png = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
            bitmap.recycle()
            val language = when (input.language) {
                RecognitionLanguage.AUTO -> "auto"
                RecognitionLanguage.HEBREW -> "he"
                RecognitionLanguage.ENGLISH -> "en"
            }
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("image", "page.png", png.toRequestBody("image/png".toMediaType()))
                .addFormDataPart(
                    "meta", null,
                    json.encodeToString(Meta.serializer(), Meta(input.pageId, language, draft))
                        .toRequestBody("application/json".toMediaType())
                )
                .build()
            val request = Request.Builder()
                .url("$base/v1/recognize")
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
                        !response.isSuccessful ->
                            AppResult.Error(
                                DomainError.NetworkError(
                                    "NanoClaw error ${response.code}: ${reply?.error ?: raw.take(200)}"
                                )
                            )
                        reply?.text == null ->
                            AppResult.Error(DomainError.UnexpectedState("NanoClaw sent no text."))
                        else -> AppResult.Success(reply.text)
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
