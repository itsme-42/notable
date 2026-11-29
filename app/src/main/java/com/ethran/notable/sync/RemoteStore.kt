package com.ethran.notable.sync

import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import java.io.File

/**
 * The remote storage the sync engine talks to, addressed by slash-separated paths under
 * [SyncPaths.rootDir]. [WebDAVClient] is the first implementation; [GoogleDriveStore] is the
 * second (skeleton). New services (OneDrive, Dropbox, ...) implement this and add a
 * [SyncProvider] entry.
 *
 * Contract every implementation must honor:
 * - [ETag]s are opaque change tokens: a file's tag changes whenever its content changes. A store
 *   without HTTP ETags (e.g. Drive) maps its own revision/version id onto [ETag].
 * - `ifMatch` makes a write conditional on the current tag; a mismatch is a
 *   precondition failure, not a silent overwrite.
 * - "Collection" means directory/folder. Paths always use "/" whatever the backend.
 *
 * NOTE: the sync services still take [WebDAVClient] directly. Moving them to this interface is
 * the next step of the Drive work; until then this documents the surface they use.
 */
interface RemoteStore {
    fun testConnection(): AppResult<ConnectionTestResult, DomainError>
    fun getServerTime(): AppResult<Long, DomainError>

    fun exists(path: String): AppResult<Boolean, DomainError>
    fun createCollection(path: String): AppResult<Unit, DomainError>
    fun ensureParentDirectories(path: String): AppResult<Unit, DomainError>

    fun putFile(
        path: String,
        content: ByteArray,
        contentType: String = "application/octet-stream",
        ifMatch: ETag? = null
    ): AppResult<Unit, DomainError>

    fun putFile(
        path: String,
        localFile: File,
        contentType: String = "application/octet-stream",
        ifMatch: ETag? = null
    ): AppResult<Unit, DomainError>

    fun putFileReturningEtag(
        path: String,
        content: ByteArray,
        contentType: String = "application/octet-stream",
        ifMatch: ETag? = null
    ): AppResult<ETag?, DomainError>

    fun putFileReturningEtag(
        path: String,
        localFile: File,
        contentType: String = "application/octet-stream",
        ifMatch: ETag? = null,
        createOnly: Boolean = false
    ): AppResult<ETag?, DomainError>

    fun getFile(path: String): AppResult<ByteArray, DomainError>
    fun getFile(path: String, localFile: File): AppResult<ETag?, DomainError>
    fun getFileWithMetadata(path: String): AppResult<DownloadedFile, DomainError>

    /** Content and tag if the file's tag differs from [etag]; `null` if unchanged. */
    fun getFileIfNoneMatch(path: String, etag: ETag): AppResult<DownloadedFile?, DomainError>

    fun move(
        from: String,
        to: String,
        ifMatchDestination: ETag? = null,
        overwrite: Boolean = true
    ): AppResult<Unit, DomainError>

    fun delete(path: String): AppResult<Unit, DomainError>

    fun listCollection(path: String): AppResult<List<String>, DomainError>
    fun listNames(path: String): AppResult<List<String>, DomainError>
    fun listEtags(path: String): AppResult<Map<String, ETag?>, DomainError>
    fun listCollectionWithMetadata(path: String): AppResult<List<RemoteEntry>, DomainError>

    /** One round trip answering which children of the sync root exist, plus the server clock. */
    fun probeRoot(path: String): AppResult<RootProbe, DomainError>
    fun resourceEtag(path: String): AppResult<ETag?, DomainError>
}

/** Which remote service sync uses. Persisted by name in [SyncSettings]. */
enum class SyncProvider {
    WEBDAV,

    /** Skeleton only: [GoogleDriveStore] is not functional yet. */
    GOOGLE_DRIVE,
}
