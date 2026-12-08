package com.ethran.notable.recognition

import com.ethran.notable.data.db.CryptoHelper
import com.ethran.notable.data.db.KvProxy
import com.ethran.notable.utils.AppResult
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

const val RECOGNITION_SETTINGS_KEY = "RECOGNITION_SETTINGS"

/** Which language(s) the page is written in. */
enum class RecognitionLanguage {
    /** Hebrew and English: each word's script is guessed from its writing direction. */
    AUTO,
    HEBREW,
    ENGLISH,
}

enum class RecognitionEngine {
    /** Google ML Kit Digital Ink, on the device. */
    MLKIT,

    /** The NanoClaw agent on the home server, over Tailscale (Claude vision, subscription). */
    NANOCLAW,
}

/** Redraw sketches: straight away with the saved model (and the agent guessing the style), or ask each time. */
enum class RedrawMode { AUTO, ASK }

/** The Claude model of the NanoClaw sketch agent; [wire] is its name on the server. */
enum class RedrawModel(val wire: String, val label: String) {
    HAIKU("haiku", "Haiku"),
    SONNET("sonnet", "Sonnet"),
    OPUS("opus", "Opus"),
    FABLE("fable", "Fable"),
}

/** How the sketch agent redraws; [AUTO] lets it guess what was drawn and pick. */
enum class RedrawStyle(val wire: String) { AUTO("auto"), CLEAN("clean"), DIAGRAM("diagram"), ILLUSTRATION("illustration"), MINIMAL("minimal") }

@Serializable
data class RecognitionSettings(
    val language: RecognitionLanguage = RecognitionLanguage.AUTO,
    val defaultEngine: RecognitionEngine = RecognitionEngine.MLKIT,
    /** Base URL of the NanoClaw "notable" channel, e.g. http://marvin-main.<tailnet>.ts.net:8787 */
    val nanoClawUrl: String = "",
    /** Bearer token for the channel. Stored encrypted (Android Keystore); plain only in memory. */
    val nanoClawToken: String = "",
    val redrawMode: RedrawMode = RedrawMode.AUTO,
    val redrawModel: RedrawModel = RedrawModel.FABLE,
    /** The style last picked when asking; automatic mode always uses [RedrawStyle.AUTO]. */
    val redrawStyle: RedrawStyle = RedrawStyle.AUTO,
)

/** Reads and writes [RecognitionSettings], keeping the NanoClaw token encrypted at rest. */
@Singleton
class RecognitionSettingsStore @Inject constructor(
    private val kvProxy: KvProxy,
    private val cryptoHelper: CryptoHelper,
) {
    private val log = ShipBook.getLogger("RecognitionSettings")
    private val mutex = Mutex()

    suspend fun get(): RecognitionSettings {
        val stored = kvProxy.getOrDefault(
            RECOGNITION_SETTINGS_KEY, RecognitionSettings.serializer(), RecognitionSettings()
        )
        if (stored.nanoClawToken.isBlank()) return stored
        return when (val plain = cryptoHelper.decrypt(stored.nanoClawToken)) {
            is AppResult.Success -> stored.copy(nanoClawToken = plain.data)
            is AppResult.Error -> {
                log.w("Could not decrypt the NanoClaw token: ${plain.error.userMessage}")
                stored.copy(nanoClawToken = "")
            }
        }
    }

    suspend fun update(transform: (RecognitionSettings) -> RecognitionSettings) = mutex.withLock {
        val next = transform(get())
        val token = if (next.nanoClawToken.isBlank()) "" else
            when (val enc = cryptoHelper.encrypt(next.nanoClawToken)) {
                is AppResult.Success -> enc.data
                is AppResult.Error -> {
                    log.e("Could not encrypt the NanoClaw token; not saving it: ${enc.error.userMessage}")
                    ""
                }
            }
        kvProxy.setKv(
            RECOGNITION_SETTINGS_KEY, next.copy(nanoClawToken = token), RecognitionSettings.serializer()
        )
    }
}
