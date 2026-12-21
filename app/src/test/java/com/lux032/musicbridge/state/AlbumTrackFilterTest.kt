package com.lux032.musicbridge

import com.lux032.musicbridge.music.MusicTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumTrackFilterTest {

    private fun track(
        id: String,
        title: String,
        disc: Int? = 1,
        trackNumber: Int? = null,
        durationMillis: Long? = 180_000L,
        favorite: Boolean = false,
    ) = MusicTrack(
        ratingKey = id,
        title = title,
        streamUrl = "https://example.org/tracks/$id/stream",
        partKey = "part-$id",
        durationMillis = durationMillis,
        userRating = if (favorite) 10f else null,
        discNumber = disc,
        trackNumber = trackNumber,
        sourceId = "s1",
    )

    @Test
    fun visibilityHidesForEmptySingleTrackAndZeroFavoritesUnlessFilterAlreadyActive() {
        assertFalse(shouldShowAlbumFavoriteFilter(totalTrackCount = 0, favoritedTrackCount = 0, isFilterActive = false))
        assertFalse(shouldShowAlbumFavoriteFilter(totalTrackCount = 0, favoritedTrackCount = 0, isFilterActive = true))
        assertFalse(shouldShowAlbumFavoriteFilter(totalTrackCount = 1, favoritedTrackCount = 0, isFilterActive = false))
        assertFalse(shouldShowAlbumFavoriteFilter(totalTrackCount = 1, favoritedTrackCount = 1, isFilterActive = false))
        assertFalse(shouldShowAlbumFavoriteFilter(totalTrackCount = 8, favoritedTrackCount = 0, isFilterActive = false))

        assertTrue(shouldShowAlbumFavoriteFilter(totalTrackCount = 2, favoritedTrackCount = 1, isFilterActive = false))
        assertTrue(shouldShowAlbumFavoriteFilter(totalTrackCount = 8, favoritedTrackCount = 0, isFilterActive = true))
        assertTrue(shouldShowAlbumFavoriteFilter(totalTrackCount = 8, favoritedTrackCount = 3, isFilterActive = true))
    }

    @Test
    fun singleDiscFilterPreservesTrackNumbersAndFallbackIndices() {
        val tracks = listOf(
            track("t1", "Track 1", trackNumber = 1, favorite = false),
            track("t2", "Track 2", trackNumber = 2, favorite = true),
            track("t3", "Track 3", trackNumber = null, favorite = false),
            track("t4", "Track 4", trackNumber = 0, favorite = true),
            track("t5", "Track 5", trackNumber = 9, favorite = true),
        )

        val all = buildAlbumTrackPresentation(tracks, isMultiDisc = false, favoritesOnly = false)
        assertEquals(5, all.totalCount)
        assertEquals(3, all.favoritedCount)
        assertEquals(listOf("1", "2", "3", "4", "9"), all.singleDiscItems.map { it.displayNumber })
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5"), all.visibleTracks.map { it.ratingKey })

        val favs = buildAlbumTrackPresentation(tracks, isMultiDisc = false, favoritesOnly = true)
        assertEquals(5, favs.totalCount)
        assertEquals(3, favs.favoritedCount)
        assertEquals(listOf("t2", "t4", "t5"), favs.singleDiscItems.map { it.track.ratingKey })
        assertEquals(listOf("2", "4", "9"), favs.singleDiscItems.map { it.displayNumber })
        assertEquals(listOf("t2", "t4", "t5"), favs.visibleTracks.map { it.ratingKey })
    }

    @Test
    fun multiDiscFilterHidesEmptyDiscsPreservesPerDiscNumbersAndRecalculatesDuration() {
        val tracks = listOf(
            track("d1-1", "D1-1", disc = 1, trackNumber = 1, durationMillis = 200_000L, favorite = false),
            track("d1-2", "D1-2", disc = 1, trackNumber = 2, durationMillis = 210_000L, favorite = true),
            track("d1-3", "D1-3", disc = 1, trackNumber = 3, durationMillis = 190_000L, favorite = false),
            track("d1-4", "D1-4", disc = 1, trackNumber = 4, durationMillis = 220_000L, favorite = false),
            track("d1-5", "D1-5", disc = 1, trackNumber = 5, durationMillis = 240_000L, favorite = true),
            track("d2-1", "D2-1", disc = 2, trackNumber = 1, durationMillis = 120_000L, favorite = false),
            track("d2-2", "D2-2", disc = 2, trackNumber = 2, durationMillis = 130_000L, favorite = false),
            track("d3-1", "D3-1", disc = 3, trackNumber = 10, durationMillis = 250_000L, favorite = true),
            track("d3-2", "D3-2", disc = 3, trackNumber = 11, durationMillis = 260_000L, favorite = false),
            track("d3-3", "D3-3", disc = 3, trackNumber = 12, durationMillis = 270_000L, favorite = true),
        )

        val favs = buildAlbumTrackPresentation(tracks, isMultiDisc = true, favoritesOnly = true)
        assertTrue(favs.isMultiDisc)
        assertEquals(10, favs.totalCount)
        assertEquals(4, favs.favoritedCount)
        assertEquals(listOf(1, 3), favs.discGroups.map { it.discNumber })

        val disc1 = favs.discGroups[0]
        assertEquals(listOf("d1-2", "d1-5"), disc1.items.map { it.track.ratingKey })
        assertEquals(listOf("2", "5"), disc1.items.map { it.displayNumber })
        assertEquals(450_000L, disc1.totalDurationMillis)
        assertEquals(listOf("d1-2", "d1-5"), disc1.toAlbumDiscGroup().tracks.map { it.ratingKey })

        val disc3 = favs.discGroups[1]
        assertEquals(listOf("d3-1", "d3-3"), disc3.items.map { it.track.ratingKey })
        assertEquals(listOf("1", "3"), disc3.items.map { it.displayNumber })
        assertEquals(520_000L, disc3.totalDurationMillis)

        assertEquals(listOf("d1-2", "d1-5", "d3-1", "d3-3"), favs.visibleTracks.map { it.ratingKey })
    }

    @Test
    fun multiDiscFilterKeepsMultiDiscFlagWhenOnlyOneDiscOrZeroDiscsMatch() {
        val oneDiscMatch = buildAlbumTrackPresentation(
            tracks = listOf(
                track("d1-1", "D1-1", disc = 1, favorite = false),
                track("d2-1", "D2-1", disc = 2, favorite = false),
                track("d2-2", "D2-2", disc = 2, favorite = true),
            ),
            isMultiDisc = true,
            favoritesOnly = true,
        )
        assertTrue(oneDiscMatch.isMultiDisc)
        assertEquals(listOf(2), oneDiscMatch.discGroups.map { it.discNumber })
        assertEquals(listOf("2"), oneDiscMatch.discGroups.single().items.map { it.displayNumber })

        val zeroMatch = buildAlbumTrackPresentation(
            tracks = listOf(
                track("d1-1", "D1-1", disc = 1, favorite = false),
                track("d2-1", "D2-1", disc = 2, favorite = false),
            ),
            isMultiDisc = true,
            favoritesOnly = true,
        )
        assertTrue(zeroMatch.isMultiDisc)
        assertTrue(zeroMatch.discGroups.isEmpty())
        assertTrue(zeroMatch.visibleTracks.isEmpty())
    }

    @Test
    fun resolvePlaybackQueuePreservesInterleavedAllOrderAndUsesFilteredSubsetWhenFavoritesOnly() {
        val d1a = track("d1-a", "D1-A", disc = 1, favorite = true)
        val d2a = track("d2-a", "D2-A", disc = 2, favorite = false)
        val d1b = track("d1-b", "D1-B", disc = 1, favorite = true)
        val interleaved = listOf(d1a, d2a, d1b)

        val allPresentation = buildAlbumTrackPresentation(interleaved, isMultiDisc = true, favoritesOnly = false)
        val (allQueue, allIndex) = resolveAlbumTrackPlaybackQueue(
            allTracks = interleaved,
            presentation = allPresentation,
            favoritesOnly = false,
            clickedTrack = d1a,
        )
        assertEquals(listOf("d1-a", "d2-a", "d1-b"), allQueue.map { it.ratingKey })
        assertEquals(0, allIndex)

        val favPresentation = buildAlbumTrackPresentation(interleaved, isMultiDisc = true, favoritesOnly = true)
        val (favQueue, favIndex) = resolveAlbumTrackPlaybackQueue(
            allTracks = interleaved,
            presentation = favPresentation,
            favoritesOnly = true,
            clickedTrack = d1b,
        )
        assertEquals(listOf("d1-a", "d1-b"), favQueue.map { it.ratingKey })
        assertEquals(1, favIndex)
    }

    @Test
    fun stableKeysAvoidCollisionsBetweenNumericIdsBlankKeysAndDuplicatesAndSurviveFiltering() {
        val singleTracks = listOf(
            track("1", "Real ID 1", disc = 1, favorite = false),
            track("", "Blank at index 1", disc = 1, favorite = true),
            track("1", "Duplicate ID 1", disc = 1, favorite = true),
        )
        val singleAll = buildAlbumTrackPresentation(singleTracks, isMultiDisc = false, favoritesOnly = false)
        val singleAllKeys = singleAll.singleDiscItems.map { it.stableKey }
        assertEquals(3, singleAllKeys.toSet().size)
        val singleFavs = buildAlbumTrackPresentation(singleTracks, isMultiDisc = false, favoritesOnly = true)
        assertEquals(listOf(singleAllKeys[1], singleAllKeys[2]), singleFavs.singleDiscItems.map { it.stableKey })

        val multiTracks = listOf(
            track("1", "D1 ID 1", disc = 1, favorite = false),
            track("", "D1 Blank at 1", disc = 1, favorite = true),
            track("2", "D2 ID 2", disc = 2, favorite = true),
        )
        val multiAll = buildAlbumTrackPresentation(multiTracks, isMultiDisc = true, favoritesOnly = false)
        val d1AllKeys = multiAll.discGroups[0].items.map { it.stableKey }
        assertEquals(2, d1AllKeys.toSet().size)
        assertEquals("d1:id:1", d1AllKeys[0])
        assertEquals("d1:pos:1", d1AllKeys[1])

        val multiFavs = buildAlbumTrackPresentation(multiTracks, isMultiDisc = true, favoritesOnly = true)
        assertEquals(listOf("d1:pos:1"), multiFavs.discGroups[0].items.map { it.stableKey })
    }
}
