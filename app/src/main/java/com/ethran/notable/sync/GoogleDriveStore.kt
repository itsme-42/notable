package com.ethran.notable.sync

import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import java.io.File

/**
 * Google Drive implementation of [RemoteStore] — SKELETON, not functional yet.
 *
 * Plan (to implement later):
 * - Auth: Google Identity `AuthorizationClient` (Play services) with scope
 *   `https://www.googleapis.com/auth/drive.file`, so the app only sees files it created. Needs an
 *   Android OAuth client in the Google Cloud project (package name + signing SHA-1), consent
 *   screen "In production" so the grant does not expire after 7 days.
 * - Layout: a visible `notable/` folder in My Drive mirroring [SyncPaths].
 * - Drive is id-based: keep a path -> fileId cache (in memory, rebuilt by listing on miss).
 * - ETag: map the file's `version` (or `headRevisionId`) onto [ETag]. `ifMatch` = read the current
 *   version and compare before writing (Drive v3 has no reliable conditional PUT), accepting a
 *   small race window.
 * - [listEtags]/[listCollectionWithMetadata]: one `files.list` with `q='<folderId>' in parents`
 *   and `fields=files(id,name,version,modifiedTime)`.
 * - [move]: `files.update` with addParents/removeParents + name.
 * - Server time: the `Date` header of any response.
 * - Folder ETags do not propagate on Drive, so [ServerCapabilities.collectionEtagPropagates] must
 *   be false (fast sync off). The Drive `changes` feed could replace it later.
 */
class GoogleDriveStore : RemoteStore {

    private fun <T> notYet(): AppResult<T, DomainError> =
        AppResult.Error(DomainError.SyncError("Google Drive sync is not implemented yet.", recoverable = false))

    override fun testConnection(): AppResult<ConnectionTestResult, DomainError> = notYet()
    override fun getServerTime(): AppResult<Long, DomainError> = notYet()
    override fun exists(path: String): AppResult<Boolean, DomainError> = notYet()
    override fun createCollection(path: String): AppResult<Unit, DomainError> = notYet()
    override fun ensureParentDirectories(path: String): AppResult<Unit, DomainError> = notYet()

    override fun putFile(
        path: String, content: ByteArray, contentType: String, ifMatch: ETag?
    ): AppResult<Unit, DomainError> = notYet()

    override fun putFile(
        path: String, localFile: File, contentType: String, ifMatch: ETag?
    ): AppResult<Unit, DomainError> = notYet()

    override fun putFileReturningEtag(
        path: String, content: ByteArray, contentType: String, ifMatch: ETag?
    ): AppResult<ETag?, DomainError> = notYet()

    override fun putFileReturningEtag(
        path: String, localFile: File, contentType: String, ifMatch: ETag?, createOnly: Boolean
    ): AppResult<ETag?, DomainError> = notYet()

    override fun getFile(path: String): AppResult<ByteArray, DomainError> = notYet()
    override fun getFile(path: String, localFile: File): AppResult<ETag?, DomainError> = notYet()
    override fun getFileWithMetadata(path: String): AppResult<DownloadedFile, DomainError> = notYet()
    override fun getFileIfNoneMatch(path: String, etag: ETag): AppResult<DownloadedFile?, DomainError> =
        notYet()

    override fun move(
        from: String, to: String, ifMatchDestination: ETag?, overwrite: Boolean
    ): AppResult<Unit, DomainError> = notYet()

    override fun delete(path: String): AppResult<Unit, DomainError> = notYet()
    override fun listCollection(path: String): AppResult<List<String>, DomainError> = notYet()
    override fun listNames(path: String): AppResult<List<String>, DomainError> = notYet()
    override fun listEtags(path: String): AppResult<Map<String, ETag?>, DomainError> = notYet()
    override fun listCollectionWithMetadata(path: String): AppResult<List<RemoteEntry>, DomainError> =
        notYet()

    override fun probeRoot(path: String): AppResult<RootProbe, DomainError> = notYet()
    override fun resourceEtag(path: String): AppResult<ETag?, DomainError> = notYet()
}
