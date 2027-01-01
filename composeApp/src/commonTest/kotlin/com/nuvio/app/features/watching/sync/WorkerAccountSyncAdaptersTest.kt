package com.nuvio.app.features.watching.sync

import com.nuvio.app.core.auth.WorkerMediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class WorkerAccountSyncAdaptersTest {
    @Test
    fun `episode progress slugs retain the active profile and exact playback identity`() {
        val firstSlug = encodeWorkerProgressSlug(
            profileId = "profile_1",
            contentType = "series",
            contentId = "show#id",
            progressKey = "show_s1e2",
            videoId = "show:1:2#provider",
        )
        val nextEpisodeSlug = encodeWorkerProgressSlug(
            profileId = "profile_1",
            contentType = "series",
            contentId = "show#id",
            progressKey = "show_s1e3",
            videoId = "show:1:3#provider",
        )
        val otherProfileSlug = encodeWorkerProgressSlug(
            profileId = "profile_2",
            contentType = "series",
            contentId = "show#id",
            progressKey = "show_s1e2",
            videoId = "show:1:2#provider",
        )

        assertNotEquals(firstSlug, nextEpisodeSlug)
        assertNotEquals(firstSlug, otherProfileSlug)
        assertEquals(
            WorkerProgressIdentity("series", "show#id", "show_s1e2", "show:1:2#provider"),
            decodeWorkerProgressSlug("profile_1", firstSlug),
        )
        assertNull(decodeWorkerProgressSlug("profile_2", firstSlug))

        val record = WorkerMediaItem(
            slug = firstSlug,
            seasonNumber = 1,
            episodeNumber = 2,
            progressSeconds = 145L,
        ).toProgressSyncRecord("profile_1")
        assertEquals("show#id", record.contentId)
        assertEquals("show:1:2#provider", record.videoId)
        assertEquals(1, record.season)
        assertEquals(2, record.episode)
        assertEquals(145_000L, record.position)
    }

    @Test
    fun `malformed encoded progress slugs are not decoded as worker identities`() {
        assertNull(decodeWorkerProgressSlug("profile_1", "profile_1#5#short"))
    }

    @Test
    fun `worker episode fields do not turn movies into episode progress`() {
        val movieSlug = encodeWorkerProgressSlug(
            profileId = "profile_1",
            contentType = "movie",
            contentId = "movie-id",
            progressKey = "movie-id",
            videoId = "movie-video",
        )
        val record = WorkerMediaItem(
            slug = movieSlug,
            seasonNumber = 1,
            episodeNumber = 1,
        ).toProgressSyncRecord("profile_1")

        assertEquals("movie", record.contentType)
        assertNull(record.season)
        assertNull(record.episode)
    }
}
