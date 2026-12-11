package com.lux032.musicbridge.model

import com.lux032.musicbridge.AlbumSortOption
import com.lux032.musicbridge.ArtistSummary
import com.lux032.musicbridge.filterArtists
import com.lux032.musicbridge.music.Music032Json
import com.lux032.musicbridge.music.MusicAlbum
import com.lux032.musicbridge.music.LibrarySection
import com.lux032.musicbridge.orderArtistGroupReleases
import com.lux032.musicbridge.releaseSortKey
import com.lux032.musicbridge.sortedByRelease
import com.lux032.musicbridge.backfillArtistReleaseDates
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumReleaseSortTest {
    @Test fun releaseSortKeyParsesSeparatorsAndPartialDates() {
        assertEquals(20040512, album("a", 2004, "2004-05-12").releaseSortKey())
        assertEquals(20041201, album("a", 2004, "2004.12.01").releaseSortKey())
        assertEquals(20040301, album("a", 2004, "2004/3/1").releaseSortKey())
        assertEquals(20040801, album("a", 2004, "20040801").releaseSortKey())
        assertEquals(20040800, album("a", 2004, "2004-08").releaseSortKey())
        assertEquals(20040000, album("a", 2004, "2004").releaseSortKey())
        // A release date can carry a time component.
        assertEquals(20040512, album("a", 2004, "2004-05-12T00:00:00Z").releaseSortKey())
    }

    @Test fun releaseSortKeyFallsBackToYear() {
        assertEquals(19990000, album("a", 1999, null).releaseSortKey())
        assertEquals(19990000, album("a", 1999, "garbage").releaseSortKey())
        // An edited year that contradicts the tagged date wins.
        assertEquals(20100000, album("a", 2010, "2004-05-12").releaseSortKey())
        assertEquals(20040512, album("a", null, "2004-05-12").releaseSortKey())
        assertNull(album("a", null, null).releaseSortKey())
    }

    @Test fun sortsByFullDateWithUndatedLast() {
        val albums = listOf(
            album("YearOnly", 2004, null),
            album("Undated", null, null),
            album("May", 2004, "2004-05-12"),
            album("Older", 2001, "2001-03-03"),
            album("Dec", 2004, "2004.12.01"),
        )
        assertEquals(
            listOf("Dec", "May", "YearOnly", "Older", "Undated"),
            albums.sortedByRelease(newestFirst = true).map { it.title },
        )
        assertEquals(
            listOf("Older", "YearOnly", "May", "Dec", "Undated"),
            albums.sortedByRelease(newestFirst = false).map { it.title },
        )
    }

    @Test fun music032ParsesReleaseDate() {
        val section = LibrarySection("032", "032", "artist")
        val synced = Music032Json.parseAlbum(
            JSONObject("""{"id":1,"title":"A","year":2004,"releaseDate":"2004-12-01"}"""),
            "https://example.org", "token", section, "032",
        )
        assertEquals("2004-12-01", synced.releaseDate)
        val detail = Music032Json.parseAlbum(
            JSONObject("""{"id":2,"title":"B","year":2004,"releaseDate":"","originalReleaseDate":"2004-02-02"}"""),
            "https://example.org", "token", section, "032",
        )
        assertEquals("2004-02-02", detail.releaseDate)
        val jsonNull = Music032Json.parseAlbum(
            JSONObject("""{"id":3,"title":"C","year":2026,"releaseDate":null,"originalReleaseDate":"2026-12-01"}"""),
            "https://example.org", "token", section, "032",
        )
        assertEquals("2026-12-01", jsonNull.releaseDate)
    }

    @Test fun sameYearSinglesSortDecemberBeforeJanuaryAndPreserveOrderOnTie() {
        val singles = listOf(
            album("Alpha Jan", 2026, "2026-01-15"),
            album("Zeta Dec", 2026, "2026-12-01"),
            album("Mid YearOnly", 2026, null),
        )
        assertEquals(
            listOf("Zeta Dec", "Alpha Jan", "Mid YearOnly"),
            singles.sortedByRelease(newestFirst = true, preserveOrderOnTie = true).map { it.title },
        )

        // When only year is available, preserveOrderOnTie keeps server-supplied order instead of A-Z.
        val serverOrderedYearOnly = listOf(
            album("Zeta Dec (no date)", 2026, null),
            album("Alpha Jan (no date)", 2026, null),
            album("Older", 2025, null),
            album("Undated B", null, null),
            album("Undated A", null, null),
        )
        assertEquals(
            listOf("Zeta Dec (no date)", "Alpha Jan (no date)", "Older", "Undated B", "Undated A"),
            serverOrderedYearOnly.sortedByRelease(newestFirst = true, preserveOrderOnTie = true).map { it.title },
        )
    }

    @Test fun orderArtistGroupReleasesProtectsPartialLegacyRecoveryWhileSortingUpdatedServers() {
        // Legacy server sent [Dec(omitted), Jan(omitted)], and local cache only had Jan's date.
        val partiallyRecovered = listOf(
            album("Guest Dec", 2026, null),
            album("Guest Jan", 2026, "2026-01-15"),
        )
        assertEquals(
            listOf("Guest Dec", "Guest Jan"),
            orderArtistGroupReleases(partiallyRecovered, hasLegacyOmittedReleaseDates = true).map { it.title },
        )
        // On an updated server, a missing releaseDate is genuinely year-only and sorts after dated releases.
        assertEquals(
            listOf("Guest Jan", "Guest Dec"),
            orderArtistGroupReleases(partiallyRecovered, hasLegacyOmittedReleaseDates = false).map { it.title },
        )
        // Legacy server where every release in the group recovered a date still sorts numerically.
        val fullyRecovered = listOf(
            album("Alpha Jan", 2026, "2026-01-15"),
            album("Zeta Dec", 2026, "2026-12-01"),
        )
        assertEquals(
            listOf("Zeta Dec", "Alpha Jan"),
            orderArtistGroupReleases(fullyRecovered, hasLegacyOmittedReleaseDates = true).map { it.title },
        )
    }

    @Test fun backfillArtistReleaseDatesUsesLocalLibraryWithoutOverridingServerOrContradictingYear() {
        val remote = listOf(
            album("Guest Dec", 2026, null).copy(ratingKey = "100", sourceId = "s1"),
            album("Guest Jan", 2026, null).copy(ratingKey = "101", sourceId = "s1"),
            album("Already Dated", 2026, "2026-08-08").copy(ratingKey = "102", sourceId = "s1"),
            album("Year Edited", 2025, null).copy(ratingKey = "103", sourceId = "s1"),
            album("Stale Local Fresh Library", 2026, null).copy(ratingKey = "104", sourceId = "s1"),
            album("Wrong Source Collision", 2026, null).copy(ratingKey = "105", sourceId = "s1"),
            album("Blank Source Collision", 2026, null).copy(ratingKey = "106", sourceId = "s1"),
        )
        val local = listOf(
            album("Guest Dec", 2026, "2026-12-05").copy(ratingKey = "100", sourceId = "s1"),
            // Stale 2025 date in artist snapshot must not mask a compatible 2026 library date.
            album("Stale Local Fresh Library", 2025, "2025-05-01").copy(ratingKey = "104", sourceId = "s1"),
        )
        val all = listOf(
            album("Guest Jan", 2026, "2026-01-10").copy(ratingKey = "101", sourceId = "s1"),
            album("Already Dated", 2026, "2026-01-01").copy(ratingKey = "102", sourceId = "s1"),
            // Cached year is null, but cached releaseDate's year (2020) contradicts remote year (2025).
            album("Year Edited", null, "2020-05-01").copy(ratingKey = "103", sourceId = "s1"),
            album("Stale Local Fresh Library", 2026, "2026-06-15").copy(ratingKey = "104", sourceId = "s1"),
            album("Wrong Source Collision", 2026, "2026-11-11").copy(ratingKey = "105", sourceId = "s2"),
            album("Blank Source Collision", 2026, "2026-10-10").copy(ratingKey = "106", sourceId = ""),
        )

        val result = backfillArtistReleaseDates("s1", remote, local, all)
        assertEquals(
            mapOf(
                "100" to "2026-12-05",
                "101" to "2026-01-10",
                "102" to "2026-08-08",
                "103" to null,
                "104" to "2026-06-15",
                "105" to null,
                "106" to null,
            ),
            result.associate { it.ratingKey to it.releaseDate },
        )
    }

    @Test fun legacyYearSortPreferenceMapsToReleaseDate() {
        assertEquals(AlbumSortOption.ReleaseDateDesc, AlbumSortOption.fromStoredName("YearDesc"))
        assertEquals(AlbumSortOption.ReleaseDateAsc, AlbumSortOption.fromStoredName("YearAsc"))
        assertEquals(AlbumSortOption.Artist, AlbumSortOption.fromStoredName("Artist"))
        assertNull(AlbumSortOption.fromStoredName("Unknown"))
    }

    @Test fun artistFilterMatchesNameAndFavorites() {
        val artists = listOf(
            ArtistSummary("ReoNa", null, 3, userRating = 10f),
            ArtistSummary("Ｙｏａｓｏｂｉ", null, 2),
            ArtistSummary("ずっと真夜中でいいのに。", null, 5, userRating = 10f),
        )
        assertEquals(artists, filterArtists(artists, "  ", favoritesOnly = false))
        assertEquals(listOf("Ｙｏａｓｏｂｉ"), filterArtists(artists, "yoa", favoritesOnly = false).map { it.name })
        assertEquals(listOf("ReoNa", "ずっと真夜中でいいのに。"), filterArtists(artists, "", favoritesOnly = true).map { it.name })
        assertEquals(listOf("ずっと真夜中でいいのに。"), filterArtists(artists, "真夜中", favoritesOnly = true).map { it.name })
        assertEquals(emptyList<String>(), filterArtists(artists, "yoa", favoritesOnly = true).map { it.name })
    }

    private fun album(title: String, year: Int?, releaseDate: String?) = MusicAlbum(
        ratingKey = title,
        title = title,
        artistName = "Artist",
        year = year,
        thumbUrl = null,
        userRating = null,
        addedAtEpochSeconds = null,
        lastViewedAtEpochSeconds = null,
        section = LibrarySection("1", "Music", "artist"),
        releaseDate = releaseDate,
    )
}
