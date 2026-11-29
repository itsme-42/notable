package com.ethran.notable.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.util.Date
import javax.inject.Inject

/**
 * The text version of a handwritten page: its "mirror" page. One row per page, deleted with it.
 *
 * [inkFingerprint] identifies the strokes the text was recognized from (see
 * `com.ethran.notable.recognition.inkFingerprint`); when the page's strokes no longer match it,
 * the text is stale. [edited] marks text the user corrected by hand: re-recognizing asks first.
 */
@Entity(
    tableName = "page_text",
    foreignKeys = [ForeignKey(
        entity = Page::class,
        parentColumns = ["id"],
        childColumns = ["pageId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class PageText(
    @PrimaryKey val pageId: String,
    val text: String,
    /** Which recognizer produced [text]: "mlkit", "nanoclaw", or "manual". */
    val engine: String,
    @ColumnInfo(defaultValue = "") val inkFingerprint: String = "",
    @ColumnInfo(defaultValue = "0") val edited: Boolean = false,
    val updatedAt: Date = Date(),
)

/** A search hit: the page and the notebook it belongs to (null for a quick page). */
data class PageTextHit(
    val pageId: String,
    val notebookId: String?,
    val text: String,
)

@Dao
interface PageTextDao {
    @Query("SELECT * FROM page_text WHERE pageId = :pageId")
    suspend fun get(pageId: String): PageText?

    @Query("SELECT * FROM page_text WHERE pageId = :pageId")
    fun observe(pageId: String): Flow<PageText?>

    @Upsert
    suspend fun upsert(text: PageText)

    @Query("DELETE FROM page_text WHERE pageId = :pageId")
    suspend fun delete(pageId: String)

    /** Pages of [notebookId] that have text, in no particular order (callers sort by page order). */
    @Query(
        "SELECT t.* FROM page_text t JOIN page p ON p.id = t.pageId WHERE p.notebookId = :notebookId"
    )
    suspend fun forNotebook(notebookId: String): List<PageText>

    /**
     * Pages whose text contains [query] (case-insensitive for Latin letters; Hebrew has no case).
     * A plain LIKE scan: fine for a personal library, swap for FTS if it ever gets slow.
     */
    @Query(
        "SELECT t.pageId, p.notebookId, t.text FROM page_text t JOIN page p ON p.id = t.pageId " +
            "WHERE t.text LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY t.updatedAt DESC LIMIT :limit"
    )
    suspend fun search(query: String, limit: Int = 100): List<PageTextHit>
}

class PageTextRepository @Inject constructor(private val dao: PageTextDao) {
    suspend fun get(pageId: String) = dao.get(pageId)
    fun observe(pageId: String) = dao.observe(pageId)
    suspend fun save(text: PageText) = dao.upsert(text)
    suspend fun delete(pageId: String) = dao.delete(pageId)
    suspend fun forNotebook(notebookId: String) = dao.forNotebook(notebookId)

    /** [query] is matched literally: LIKE wildcards in it are escaped. */
    suspend fun search(query: String): List<PageTextHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return dao.search(escaped)
    }
}
