package com.nuvio.app.features.watching.sync

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.WorkerAuthClient
import com.nuvio.app.core.auth.WorkerAuthException
import com.nuvio.app.core.auth.WorkerHistoryWrite
import com.nuvio.app.core.auth.WorkerMediaItem
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.sync.LibraryDeltaEvent
import com.nuvio.app.features.library.sync.LibrarySyncAdapter
import com.nuvio.app.features.library.sync.LibrarySyncKey
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressSourceWorkerSync
import com.nuvio.app.features.watchprogress.resolvedProgressKey

internal data class WorkerProgressIdentity(
    val contentType: String,
    val contentId: String,
    val progressKey: String,
    val videoId: String,
)

internal fun encodeWorkerProgressSlug(
    profileId: String,
    contentType: String,
    contentId: String,
    progressKey: String,
    videoId: String,
): String =
    "$profileId#${contentType.length}#$contentType${contentId.length}#$contentId" +
        "${progressKey.length}#$progressKey${videoId.length}#$videoId"

internal fun decodeWorkerProgressSlug(
    profileId: String,
    movieSlug: String,
): WorkerProgressIdentity? {
    val profilePrefix = "$profileId#"
    if (!movieSlug.startsWith(profilePrefix)) return null

    fun readSegment(start: Int, allowEmpty: Boolean): Pair<String, Int>? {
        val lengthEnd = movieSlug.indexOf('#', start)
        if (lengthEnd < 0) return null
        val length = movieSlug.substring(start, lengthEnd).toIntOrNull() ?: return null
        if (length < 0 || (!allowEmpty && length == 0)) return null
        val valueStart = lengthEnd + 1
        val valueEnd = valueStart + length
        if (valueEnd > movieSlug.length) return null
        return movieSlug.substring(valueStart, valueEnd) to valueEnd
    }

    val (contentType, contentLengthStart) = readSegment(profilePrefix.length, allowEmpty = false) ?: return null
    val (contentId, progressLengthStart) = readSegment(contentLengthStart, allowEmpty = false) ?: return null
    val (progressKey, videoLengthStart) = readSegment(progressLengthStart, allowEmpty = false) ?: return null
    val (videoId, videoEnd) = readSegment(videoLengthStart, allowEmpty = true) ?: return null
    if (videoEnd != movieSlug.length) return null
    return WorkerProgressIdentity(
        contentType = contentType,
        contentId = contentId,
        progressKey = progressKey,
        videoId = videoId,
    )
}

internal object WorkerProgressSyncAdapter : ProgressSyncAdapter {
    override val retainsLocalEntriesMissingFromSnapshot: Boolean = true

    override suspend fun pull(
        profileId: Int,
        sinceLastWatched: Long?,
        limit: Int?,
    ): List<ProgressSyncRecord> {
        val token = workerToken()
        val remoteProfileId = workerProfileId(profileId)
        return WorkerAuthClient.pullHistory(token, remoteProfileId).map { item ->
            item.toProgressSyncRecord(remoteProfileId)
        }
    }

    override suspend fun getDeltaCursor(profileId: Int): Long? = null

    override suspend fun push(
        profileId: Int,
        entries: Collection<WatchProgressEntry>,
    ) {
        val token = workerToken()
        val remoteProfileId = workerProfileId(profileId)
        val writes = entries.map { entry ->
            WorkerHistoryWrite(
                movieSlug = encodeWorkerProgressSlug(
                    profileId = remoteProfileId,
                    contentType = entry.contentType,
                    contentId = entry.parentMetaId,
                    progressKey = entry.resolvedProgressKey(),
                    videoId = entry.videoId,
                ),
                movieName = entry.title,
                originName = entry.title,
                posterUrl = entry.poster.orEmpty(),
                seasonNumber = entry.seasonNumber,
                episodeNumber = entry.episodeNumber,
                progressSeconds = entry.lastPositionMs.coerceAtLeast(0L) / 1_000L,
                durationSeconds = entry.durationMs.coerceAtLeast(0L) / 1_000L,
                updatedAt = entry.lastUpdatedEpochMs,
                profileId = remoteProfileId,
            )
        }
        WorkerAuthClient.pushHistory(token, remoteProfileId, writes)
    }

    override suspend fun delete(
        profileId: Int,
        entries: Collection<WatchProgressEntry>,
    ) {
        val token = workerToken()
        val remoteProfileId = workerProfileId(profileId)
        entries.forEach { entry ->
            WorkerAuthClient.deleteHistory(
                token = token,
                profileId = remoteProfileId,
                movieSlug = encodeWorkerProgressSlug(
                    profileId = remoteProfileId,
                    contentType = entry.contentType,
                    contentId = entry.parentMetaId,
                    progressKey = entry.resolvedProgressKey(),
                    videoId = entry.videoId,
                ),
            )
        }
    }
}

internal object WorkerLibrarySyncAdapter : LibrarySyncAdapter {
    override val requiresSnapshotOnRefresh: Boolean = true

    override suspend fun pullSnapshot(
        profileId: Int,
        pageSize: Int,
    ): List<LibraryItem> {
        val token = workerToken()
        val remoteProfileId = workerProfileId(profileId)
        return WorkerAuthClient.pullBookmarks(token, remoteProfileId).map { item ->
            item.toLibraryItem()
        }
    }

    override suspend fun getDeltaCursor(profileId: Int): Long = 0L

    override suspend fun pullDelta(
        profileId: Int,
        sinceEventId: Long,
        limit: Int,
    ): List<LibraryDeltaEvent> = emptyList()

    override suspend fun pushItems(
        profileId: Int,
        items: Collection<LibraryItem>,
    ) {
        val token = workerToken()
        val remoteProfileId = workerProfileId(profileId)
        items.forEach { item ->
            WorkerAuthClient.addBookmark(
                token = token,
                profileId = remoteProfileId,
                movieSlug = item.id,
                movieName = item.name,
                type = item.type,
            )
        }
    }

    override suspend fun deleteItems(
        profileId: Int,
        keys: Collection<LibrarySyncKey>,
    ) {
        val token = workerToken()
        val remoteProfileId = workerProfileId(profileId)
        keys.forEach { key ->
            WorkerAuthClient.removeBookmark(
                token = token,
                profileId = remoteProfileId,
                movieSlug = key.contentId,
                type = key.contentType,
            )
        }
    }
}

private val workerEpisodeKey = Regex("^(.*)_s(\\d+)e(\\d+)$", RegexOption.IGNORE_CASE)

internal fun WorkerMediaItem.toProgressSyncRecord(profileId: String): ProgressSyncRecord {
    val remoteSlug = slug ?: movieSlug ?: legacyId
        ?: throw WorkerAuthException(502, "Worker trả về lịch sử không có mã phim.")
    val identity = decodeWorkerProgressSlug(profileId, remoteSlug)
    val progressKey = identity?.progressKey ?: remoteSlug
    val episodeMatch = workerEpisodeKey.matchEntire(progressKey)
    val contentId = identity?.contentId ?: episodeMatch?.groupValues?.get(1) ?: progressKey
    val isSeries = identity?.contentType?.let { it.equals("series", ignoreCase = true) }
        ?: type?.let { it.equals("series", ignoreCase = true) }
        ?: (episodeMatch != null)
    val season = if (isSeries) seasonNumber ?: episodeMatch?.groupValues?.get(2)?.toIntOrNull() else null
    val episode = if (isSeries) episodeNumber ?: episodeMatch?.groupValues?.get(3)?.toIntOrNull() else null
    val contentType = identity?.contentType ?: type ?: if (isSeries) "series" else "movie"

    return ProgressSyncRecord(
        contentId = contentId,
        contentType = contentType,
        videoId = identity?.videoId ?: contentId,
        season = season,
        episode = episode,
        position = (progressSeconds ?: 0L).coerceAtLeast(0L) * 1_000L,
        duration = (durationSeconds ?: 0L).coerceAtLeast(0L) * 1_000L,
        lastWatched = updatedAt ?: 0L,
        progressKey = progressKey,
        source = WatchProgressSourceWorkerSync,
        name = name ?: movieName,
        poster = posterUrl,
    )
}

private fun WorkerMediaItem.toLibraryItem(): LibraryItem {
    val slug = movieSlug ?: slug ?: legacyId
        ?: throw WorkerAuthException(502, "Worker trả về phim đã lưu không có mã phim.")
    return LibraryItem(
        id = slug,
        type = type?.takeIf(String::isNotBlank) ?: "movie",
        name = movieName?.takeIf(String::isNotBlank)
            ?: name?.takeIf(String::isNotBlank)
            ?: slug,
        poster = posterUrl?.takeIf(String::isNotBlank),
        savedAtEpochMs = id ?: 0L,
        posterShape = PosterShape.Poster,
    )
}

private fun workerToken(): String =
    AuthRepository.currentWorkerToken()
        ?: throw WorkerAuthException(401, "Cần đăng nhập tài khoản Worker để đồng bộ.")

private fun workerProfileId(profileIndex: Int): String =
    ProfileRepository.state.value.profiles
        .firstOrNull { it.profileIndex == profileIndex }
        ?.id
        ?.takeIf(String::isNotBlank)
        ?: throw WorkerAuthException(409, "Không tìm thấy hồ sơ Worker đang hoạt động.")
