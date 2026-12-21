package com.lux032.musicbridge

import com.lux032.musicbridge.music.AlbumDiscGroup
import com.lux032.musicbridge.music.MusicTrack
import com.lux032.musicbridge.music.groupByDisc
import com.lux032.musicbridge.music.isFavorite

internal data class NumberedAlbumTrack(
    val track: MusicTrack,
    val displayNumber: String,
    val stableKey: String,
)

internal data class FilteredAlbumDiscGroup(
    val discNumber: Int,
    val items: List<NumberedAlbumTrack>,
    val totalDurationMillis: Long,
) {
    val tracks: List<MusicTrack>
        get() = items.map { it.track }

    fun toAlbumDiscGroup(): AlbumDiscGroup<MusicTrack> = AlbumDiscGroup(
        discNumber = discNumber,
        tracks = tracks,
        totalDurationMillis = totalDurationMillis,
    )
}

internal data class AlbumTrackPresentation(
    val totalCount: Int,
    val favoritedCount: Int,
    val isMultiDisc: Boolean,
    val singleDiscItems: List<NumberedAlbumTrack>,
    val discGroups: List<FilteredAlbumDiscGroup>,
    val visibleTracks: List<MusicTrack>,
)

/**
 * Show the album favorite-tracks filter bar only when it adds value:
 * more than 1 track with at least 1 favorite, or kept visible while the filter is already active
 * so unfavoriting the last favorite stays in a calm empty state instead of jumping back abruptly.
 */
internal fun shouldShowAlbumFavoriteFilter(
    totalTrackCount: Int,
    favoritedTrackCount: Int,
    isFilterActive: Boolean,
): Boolean =
    (totalTrackCount > 1 && favoritedTrackCount > 0) || (isFilterActive && totalTrackCount > 0)

/**
 * Computes album track display numbers and collision-proof LazyColumn keys BEFORE filtering so
 * single-disc and multi-disc views preserve each track's original number and row identity when
 * filtered to favorites, and hides discs with zero matching favorites.
 */
internal fun buildAlbumTrackPresentation(
    tracks: List<MusicTrack>,
    isMultiDisc: Boolean,
    favoritesOnly: Boolean,
): AlbumTrackPresentation {
    val favoritedCount = tracks.count { it.isFavorite }
    if (!isMultiDisc) {
        val seenIds = mutableMapOf<String, Int>()
        val numbered = tracks.mapIndexed { index, track ->
            NumberedAlbumTrack(
                track = track,
                displayNumber = (track.trackNumber?.takeIf { it > 0 } ?: (index + 1)).toString(),
                stableKey = stableTrackKey(prefix = "", ratingKey = track.ratingKey, originalIndex = index, seenIds = seenIds),
            )
        }
        val visibleItems = if (favoritesOnly) {
            numbered.filter { it.track.isFavorite }
        } else {
            numbered
        }
        return AlbumTrackPresentation(
            totalCount = tracks.size,
            favoritedCount = favoritedCount,
            isMultiDisc = false,
            singleDiscItems = visibleItems,
            discGroups = emptyList(),
            visibleTracks = visibleItems.map { it.track },
        )
    }

    val filteredGroups = tracks.groupByDisc().mapNotNull { discGroup ->
        val seenIds = mutableMapOf<String, Int>()
        // Multi-disc rows number tracks from 1 within each disc before filtering.
        val numbered = discGroup.tracks.mapIndexed { indexInDisc, track ->
            NumberedAlbumTrack(
                track = track,
                displayNumber = (indexInDisc + 1).toString(),
                stableKey = stableTrackKey(
                    prefix = "d${discGroup.discNumber}:",
                    ratingKey = track.ratingKey,
                    originalIndex = indexInDisc,
                    seenIds = seenIds,
                ),
            )
        }
        val kept = if (favoritesOnly) {
            numbered.filter { it.track.isFavorite }
        } else {
            numbered
        }
        if (kept.isEmpty()) {
            null
        } else {
            FilteredAlbumDiscGroup(
                discNumber = discGroup.discNumber,
                items = kept,
                totalDurationMillis = kept.sumOf { (it.track.durationMillis ?: 0L).coerceAtLeast(0L) },
            )
        }
    }

    return AlbumTrackPresentation(
        totalCount = tracks.size,
        favoritedCount = favoritedCount,
        isMultiDisc = true,
        singleDiscItems = emptyList(),
        discGroups = filteredGroups,
        visibleTracks = filteredGroups.flatMap { it.tracks },
    )
}

/**
 * Resolves the playback queue and starting index when tapping a track on the album detail page:
 * - In the All view, keeps the original [allTracks] order so playback matches Hero album playback
 *   even if discs are interleaved in the input.
 * - In the Favorites view, plays only the filtered [AlbumTrackPresentation.visibleTracks] subset.
 */
internal fun resolveAlbumTrackPlaybackQueue(
    allTracks: List<MusicTrack>,
    presentation: AlbumTrackPresentation,
    favoritesOnly: Boolean,
    clickedTrack: MusicTrack,
): Pair<List<MusicTrack>, Int> {
    val queue = if (favoritesOnly) presentation.visibleTracks else allTracks
    if (queue.isEmpty()) return emptyList<MusicTrack>() to 0
    val index = queue.indexOfFirst { it === clickedTrack }
        .takeIf { it >= 0 }
        ?: queue.indexOfFirst { it.ratingKey == clickedTrack.ratingKey && it.sourceId == clickedTrack.sourceId }
            .coerceAtLeast(0)
    return queue to index
}

private fun stableTrackKey(
    prefix: String,
    ratingKey: String,
    originalIndex: Int,
    seenIds: MutableMap<String, Int>,
): String {
    if (ratingKey.isBlank()) {
        return "${prefix}pos:$originalIndex"
    }
    val occurrence = (seenIds[ratingKey] ?: 0) + 1
    seenIds[ratingKey] = occurrence
    return if (occurrence == 1) {
        "${prefix}id:$ratingKey"
    } else {
        "${prefix}id:$ratingKey#$occurrence"
    }
}
