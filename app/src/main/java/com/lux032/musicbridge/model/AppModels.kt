package com.lux032.musicbridge

import com.lux032.musicbridge.music.ArtistRef
import com.lux032.musicbridge.music.MusicAlbum
import com.lux032.musicbridge.music.MusicTrack
import com.lux032.musicbridge.sonos.SonosRoom

enum class AppSection {
    Home,
    Search,
    Artists,
    Playlists,
    AlbumDetail,
    WorkDetail,
    ArtistAlbums,
    PlaylistDetail,
    PlaybackDetail,
    FavoriteCollection,
    RecentAdded,
    AllAlbums,
    Settings,
    Downloads,
}

enum class MessageTone {
    Info,
    Error,
}

data class MiniPlayerState(
    val album: MusicAlbum,
    val tracks: List<MusicTrack>,
    val currentIndex: Int,
    val target: PlaybackTarget,
    val isPaused: Boolean,
    val isBuffering: Boolean = false,
    val currentPositionMillis: Long = 0L,
    val durationMillis: Long? = null,
) {
    /** The Sonos room being driven, when this playback targets a speaker. */
    val sonosRoom: SonosRoom?
        get() = (target as? PlaybackTarget.Sonos)?.room
}

/** Where audio is rendered: the phone itself, or a Sonos room on the LAN. */
sealed interface PlaybackTarget {
    data object LocalDevice : PlaybackTarget

    data class Sonos(val room: SonosRoom) : PlaybackTarget
}

/** Human-readable label for the target ("本机播放" or the room name). */
val PlaybackTarget.displayName: String
    get() = when (this) {
        PlaybackTarget.LocalDevice -> Strings.localPlayback
        is PlaybackTarget.Sonos -> room.roomName
    }

data class SleepTimerState(
    val endEpochMillis: Long? = null,
    val remainingMillis: Long = 0L,
    val stopAfterCurrentTrack: Boolean = false,
) {
    val isCountdownActive: Boolean
        get() = endEpochMillis != null && remainingMillis > 0L

    val isActive: Boolean
        get() = isCountdownActive || stopAfterCurrentTrack
}

enum class PlaybackMode {
    Sequential,
    RepeatAll,
    RepeatOne,
    Shuffle;

    val label: String
        get() = when (this) {
            Sequential -> Strings.sequential
            RepeatAll -> Strings.repeatAll
            RepeatOne -> Strings.repeatOne
            Shuffle -> Strings.shuffle
        }
}

enum class QueuePlacement {
    Next,
    End,
}

/** Sort orders for the all-albums grid. Title/Artist keep the alphabet index bar. */
enum class AlbumSortOption {
    Title,
    Artist,
    ReleaseDateDesc,
    ReleaseDateAsc,
    RecentlyAdded,
    RecentlyPlayed;

    val label: String
        get() = when (this) {
            Title -> Strings.sortTitle
            Artist -> Strings.sortArtist
            ReleaseDateDesc -> Strings.sortReleaseDateDesc
            ReleaseDateAsc -> Strings.sortReleaseDateAsc
            RecentlyAdded -> Strings.recentAdded
            RecentlyPlayed -> Strings.recentPlayed
        }

    companion object {
        /** Accepts persisted names, including the pre-release-date year sorts. */
        fun fromStoredName(name: String?): AlbumSortOption? = when (name) {
            null -> null
            "YearDesc" -> ReleaseDateDesc
            "YearAsc" -> ReleaseDateAsc
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

private val RELEASE_DATE_PATTERN = Regex("""^(\d{4})(?:[-./]?(\d{1,2})(?:[-./]?(\d{1,2}))?)?""")

private data class ReleaseDateParts(val year: Int, val month: Int?, val day: Int?)

/**
 * True when [releaseDate] starts with a valid 4-digit year compatible with [year]
 * (matching [year] when present). Rejects unparseable strings and dates contradicting an edited year.
 */
internal fun isReleaseDateCompatibleWithYear(releaseDate: String?, year: Int?): Boolean {
    val trimmed = releaseDate?.trim()?.takeIf(String::isNotEmpty) ?: return false
    val match = RELEASE_DATE_PATTERN.find(trimmed) ?: return false
    val dateYear = match.groupValues[1].toIntOrNull()?.takeIf { it in 1..9999 } ?: return false
    val validYear = year?.takeIf { it in 1..9999 }
    return validYear == null || dateYear == validYear
}

/**
 * Extracts year/month/day for sorting and display: a [MusicAlbum.year] that contradicts the
 * tagged date's year wins (user-edited value), and an album without a usable date falls back
 * to its year. Null when neither exists.
 */
private fun MusicAlbum.effectiveReleaseDateParts(): ReleaseDateParts? {
    val validYear = year?.takeIf { it in 1..9999 }
    val match = releaseDate?.trim()?.let(RELEASE_DATE_PATTERN::find)
    if (match != null) {
        val dateYear = match.groupValues[1].toInt()
        if (dateYear > 0 && (validYear == null || validYear == dateYear)) {
            val month = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..12 }
            val day = if (month == null) null else match.groupValues[3].toIntOrNull()?.takeIf { it in 1..31 }
            return ReleaseDateParts(dateYear, month, day)
        }
    }
    return validYear?.let { ReleaseDateParts(it, month = null, day = null) }
}

/**
 * Comparable release key `yyyyMMdd`; missing month/day count as 0, so a bare year sorts
 * after that year's dated releases when newest-first (same as the 032 web "date" sort).
 */
fun MusicAlbum.releaseSortKey(): Int? = effectiveReleaseDateParts()?.let { (y, m, d) ->
    y * 10_000 + (m ?: 0) * 100 + (d ?: 0)
}

/** Formats [MusicAlbum.releaseDate] (or [MusicAlbum.year] fallback) as `YYYY-MM-DD`, `YYYY-MM`, or `YYYY`. */
fun MusicAlbum.formattedReleaseDate(): String? = effectiveReleaseDateParts()?.let { (y, m, d) ->
    buildString {
        append(y.toString().padStart(4, '0'))
        if (m != null) {
            append('-').append(m.toString().padStart(2, '0'))
            if (d != null) append('-').append(d.toString().padStart(2, '0'))
        }
    }
}

internal fun splitArtistNames(text: String): List<String> =
    text.split(", ", "、", " / ", "; ").map(String::trim).filter(String::isNotEmpty).distinct()

/** Performers for this track, falling back to [album] artists when the track carries none. */
internal fun MusicTrack.resolvedPerformers(album: MusicAlbum? = null): List<ArtistRef> = when {
    artists.isNotEmpty() -> artists
    !artistName.isNullOrBlank() -> splitArtistNames(artistName).map { ArtistRef("", it) }
    album != null && album.artists.isNotEmpty() -> album.artists
    album != null && !album.artistName.isNullOrBlank() -> splitArtistNames(album.artistName).map { ArtistRef("", it) }
    else -> emptyList()
}

/**
 * True when this track has explicit performer metadata that differs from [album]'s credited
 * artist(s), e.g. compilations, featured guests, or multi-singer tracks.
 */
internal fun MusicTrack.hasDifferentPerformersFrom(album: MusicAlbum): Boolean {
    if (artists.isEmpty() && artistName.isNullOrBlank()) return false
    if (artists.isNotEmpty() && album.artists.isNotEmpty()) {
        return artists.map(ArtistRef::id) != album.artists.map(ArtistRef::id) ||
            (!artistName.isNullOrBlank() && !album.artistName.isNullOrBlank() && artistName != album.artistName)
    }
    val trackNames = if (artists.isNotEmpty()) {
        artists.map { it.name.trim().lowercase() }.toSet()
    } else {
        splitArtistNames(artistName.orEmpty()).map { it.lowercase() }.toSet()
    }
    val albumNames = if (album.artists.isNotEmpty()) {
        album.artists.map { it.name.trim().lowercase() }.toSet()
    } else {
        splitArtistNames(album.artistName.orEmpty()).map { it.lowercase() }.toSet()
    }
    if (trackNames.isEmpty() || albumNames.isEmpty()) {
        val rawTrack = artistName?.trim()?.lowercase().orEmpty()
        val rawAlbum = album.artistName?.trim()?.lowercase().orEmpty()
        return rawTrack.isNotEmpty() && rawTrack != rawAlbum
    }
    return trackNames != albumNames
}

/** A track's own credit when it differs from the album display. */
internal fun MusicTrack.albumTrackRowPerformerSummary(album: MusicAlbum, compact: Boolean = false): String? {
    if (!hasDifferentPerformersFrom(album)) return null
    val names = if (artists.isNotEmpty()) artists.map(ArtistRef::name) else splitArtistNames(artistName.orEmpty())
    if (compact && names.size > 2) {
        val separator = if (artists.isEmpty()) Strings.performerSeparator else artists[1].joinPhrase ?: ", "
        return Strings.trackPerformersSummary(names[0], names[1], names.size, separator)
    }
    return artistName?.takeIf(String::isNotBlank) ?: names.joinToString(", ").takeIf(String::isNotEmpty)
}

/**
 * Sorts by [releaseSortKey] (keys computed once); undated albums always last.
 * When [preserveOrderOnTie] is true, equal keys keep their input order (preserving server-side
 * ordering when month/day precision is absent); otherwise ties break alphabetically by title.
 */
fun List<MusicAlbum>.sortedByRelease(
    newestFirst: Boolean,
    preserveOrderOnTie: Boolean = false,
): List<MusicAlbum> {
    if (preserveOrderOnTie) {
        val keyed = mapIndexed { index, album -> Triple(album, album.releaseSortKey(), index) }
        val byKey: Comparator<Triple<MusicAlbum, Int?, Int>> = if (newestFirst) {
            compareByDescending(nullsFirst()) { it.second }
        } else {
            compareBy(nullsLast()) { it.second }
        }
        return keyed.sortedWith(byKey.thenBy { it.third }).map { it.first }
    }
    val keyed = map { Triple(it, it.releaseSortKey(), it.title.lowercase()) }
    val byKey: Comparator<Triple<MusicAlbum, Int?, String>> = if (newestFirst) {
        compareByDescending(nullsFirst()) { it.second }
    } else {
        compareBy(nullsLast()) { it.second }
    }
    return keyed.sortedWith(byKey.thenBy { it.third }).map { it.first }
}

/**
 * Orders one artist-page release group newest-first. When a legacy server omitted `releaseDate`
 * on `releases[]` and backfill still left year-only gaps in this group, retains the server's
 * original full-date ordering so partially recovered cache dates cannot invert newer releases.
 */
internal fun orderArtistGroupReleases(
    albums: List<MusicAlbum>,
    hasLegacyOmittedReleaseDates: Boolean,
): List<MusicAlbum> {
    if (hasLegacyOmittedReleaseDates && albums.any { it.year != null && it.releaseDate.isNullOrBlank() }) {
        return albums
    }
    return albums.sortedByRelease(newestFirst = true, preserveOrderOnTie = true)
}

/** Decade buckets for filtering the album grid by release year. Albums with no year
 *  metadata only appear under [All]. */
enum class AlbumDecadeFilter {
    All,
    D2020s,
    D2010s,
    D2000s,
    D1990s,
    Earlier;

    val label: String
        get() = when (this) {
            All -> Strings.decadeAll
            D2020s -> "2020s"
            D2010s -> "2010s"
            D2000s -> "2000s"
            D1990s -> "90s"
            Earlier -> Strings.decadeEarlier
        }

    fun matches(year: Int?): Boolean = when (this) {
        All -> true
        D2020s -> year != null && year >= 2020
        D2010s -> year != null && year in 2010..2019
        D2000s -> year != null && year in 2000..2009
        D1990s -> year != null && year in 1990..1999
        Earlier -> year != null && year < 1990
    }
}

/** Legacy local quality values, retained only to migrate v1 preferences. */
enum class LocalStreamQuality(val id: String, val maxAudioBitrateKbps: Int?) {
    ORIGINAL("original", null),
    HIGH_320("high_320", 320),
    MEDIUM_192("medium_192", 192),
    LOW_128("low_128", 128);

    val label: String
        get() = when (this) {
            ORIGINAL -> Strings.qualityOriginal
            HIGH_320 -> "320 kbps"
            MEDIUM_192 -> "192 kbps"
            LOW_128 -> "128 kbps"
        }

    companion object {
        val DEFAULT_WIFI = ORIGINAL
        val DEFAULT_CELLULAR = MEDIUM_192
        fun fromId(id: String?): LocalStreamQuality =
            entries.firstOrNull { it.id == id } ?: ORIGINAL
    }
}

/** Source-bitrate ceiling for on-device playback. Files at or below the ceiling stay direct. */
enum class LocalStreamingLimit(val id: String, val maxSourceBitrateKbps: Int?) {
    MAXIMUM("maximum", null),
    KBPS_2000("2000", 2000),
    KBPS_1000("1000", 1000),
    KBPS_320("320", 320),
    KBPS_256("256", 256),
    KBPS_192("192", 192),
    KBPS_128("128", 128),
    KBPS_96("96", 96);

    val label: String get() = maxSourceBitrateKbps?.let { "$it kbps" } ?: Strings.qualityMaximum

    companion object {
        val DEFAULT_WIFI = MAXIMUM
        val DEFAULT_CELLULAR = KBPS_320
        fun fromId(id: String?): LocalStreamingLimit = entries.firstOrNull { it.id == id } ?: MAXIMUM
    }
}

/** Opus output tiers used only by Android local playback. */
enum class LocalOpusBitrate(val id: String, val kbps: Int) {
    KBPS_256("256", 256),
    KBPS_192("192", 192),
    KBPS_160("160", 160),
    KBPS_128("128", 128),
    KBPS_96("96", 96),
    KBPS_64("64", 64);

    val label: String get() = "$kbps kbps"

    companion object {
        val DEFAULT = KBPS_128
        fun fromId(id: String?): LocalOpusBitrate = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class LocalPrecacheCount(val id: String, val count: Int) {
    OFF("0", 0), ONE("1", 1), TWO("2", 2), THREE("3", 3),
    FIVE("5", 5), TEN("10", 10), FIFTEEN("15", 15);

    val label: String get() = if (count == 0) Strings.precacheOff else Strings.precacheTrackCount(count)

    companion object {
        val DEFAULT_WIFI = THREE
        val DEFAULT_CELLULAR = ONE
        fun fromId(id: String?): LocalPrecacheCount = entries.firstOrNull { it.id == id } ?: OFF
    }
}

data class LocalPlaybackPolicy(
    val streamingLimit: LocalStreamingLimit,
    val opusBitrate: LocalOpusBitrate,
    val precacheCount: LocalPrecacheCount,
)

/** Target loudness baseline for on-device EBU R128 normalization. */
enum class LoudnessTarget(val id: String) {
    LIBRARY_MEDIAN("library_median"),
    LOUD("loud"),
    STANDARD("standard"),
    DYNAMIC("dynamic");

    companion object {
        val DEFAULT = LIBRARY_MEDIAN
        fun fromId(id: String?): LoudnessTarget =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Selects track vs album loudness measurement for on-device normalization. */
enum class LoudnessMode(val id: String) {
    SMART("smart"),
    TRACK("track"),
    ALBUM("album");

    companion object {
        val DEFAULT = SMART
        fun fromId(id: String?): LoudnessMode =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Peak-protection strategy for positive loudness gain on low-level tracks. */
enum class LoudnessPeakProtection(val id: String, val maxGainReductionDb: Double) {
    SOFT_LIMITER("soft_limiter", 3.5),
    STRONG_LIMITER("strong_limiter", 6.0),
    STRICT_LINEAR("strict_linear", 0.0);

    companion object {
        val DEFAULT = SOFT_LIMITER
        fun fromId(id: String?): LoudnessPeakProtection =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

data class LoudnessNormalizationSettings(
    val enabled: Boolean = false,
    val target: LoudnessTarget = LoudnessTarget.DEFAULT,
    val mode: LoudnessMode = LoudnessMode.DEFAULT,
    val peakProtection: LoudnessPeakProtection = LoudnessPeakProtection.DEFAULT,
)

/** Format policy for manually downloaded offline tracks. */
enum class OfflineDownloadFormat(val id: String) {
    ORIGINAL("original"),
    OPUS("opus");

    val label: String
        get() = when (this) {
            ORIGINAL -> Strings.downloadFormatOriginal
            OPUS -> Strings.downloadFormatOpus
        }

    companion object {
        val DEFAULT = ORIGINAL
        fun fromId(id: String?): OfflineDownloadFormat =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

data class OfflineDownloadPolicy(
    val wifiOnly: Boolean = true,
    val format: OfflineDownloadFormat = OfflineDownloadFormat.DEFAULT,
    val opusBitrate: LocalOpusBitrate = LocalOpusBitrate.DEFAULT,
)

/** Cap for the on-device audio cache, in megabytes. */
enum class LocalCacheSize(val id: String, val megabytes: Int) {
    MB_512("512", 512),
    GB_1("1024", 1024),
    GB_2("2048", 2048),
    GB_4("4096", 4096),
    GB_8("8192", 8192);

    val bytes: Long get() = megabytes.toLong() * 1024L * 1024L
    val megabytesLabel: String
        get() = if (megabytes >= 1024) "${megabytes / 1024} GB" else "$megabytes MB"

    companion object {
        val DEFAULT = GB_2
        fun fromId(id: String?): LocalCacheSize =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class PlayerIcon {
    Back,
    Previous,
    Play,
    Pause,
    Next,
}

enum class FavoriteIconStyle {
    Outline,
    Filled,
}

enum class ArtistPresentation {
    Covers,
    List,
}

internal const val SONOS_MAX_SAMPLE_RATE_HZ = 48000

internal val LOSSLESS_AUDIO_CODECS = setOf("flac", "alac", "wav", "wave", "aiff", "dsd", "dff", "dsf", "pcm")

enum class SonosHiResTranscodeMode(val id: String) {
    TRANSCODE_MP3("transcode_mp3"),
    TRANSCODE_FLAC_48K("transcode_flac_48k"),
    DIRECT_ORIGINAL("direct_original");

    companion object {
        val DEFAULT = TRANSCODE_MP3
        fun fromId(id: String?): SonosHiResTranscodeMode =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class OpusTranscodeMode(val id: String, val mimeType: String) {
    /** 直连秒播：服务端实时转码 MP3 320k 直投 Sonos */
    DIRECT_MP3("direct_mp3", "audio/mpeg"),

    /** 无损中继：服务端转码 FLAC（预热缓存后投送） */
    PROXY_FLAC("proxy_flac", "audio/flac");

    companion object {
        val DEFAULT = DIRECT_MP3
        fun fromId(id: String?): OpusTranscodeMode =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class NavIcon {
    Home,
    Search,
    Artists,
    Playlists,
    Settings,
    Covers,
    List,
}

enum class HomeModule(val id: String) {
    DailyMixes("daily_mixes"),
    QuickKeys("quick_keys"),
    RecentPlayed("recent_played"),
    Works("works"),
    FavoriteAlbums("favorite_albums"),
    RecentAdded("recent_added");

    val title: String
        get() = when (this) {
            DailyMixes -> Strings.dailyMixes
            QuickKeys -> Strings.homeQuickKeysTitle
            RecentPlayed -> Strings.recentPlayed
            Works -> Strings.browseWorks
            FavoriteAlbums -> Strings.favoriteAlbums
            RecentAdded -> Strings.recentAdded
        }

    companion object {
        fun fromId(id: String?): HomeModule? = entries.firstOrNull { it.id == id }
    }
}

data class HomeModuleConfig(
    val module: HomeModule,
    val visible: Boolean = true,
)

fun defaultHomeLayout(): List<HomeModuleConfig> =
    HomeModule.entries.map { HomeModuleConfig(module = it, visible = true) }

fun normalizeHomeLayout(items: List<HomeModuleConfig>): List<HomeModuleConfig> {
    val seen = mutableSetOf<HomeModule>()
    val result = mutableListOf<HomeModuleConfig>()
    items.forEach { item ->
        if (seen.add(item.module)) {
            result.add(item)
        }
    }
    HomeModule.entries.forEach { module ->
        if (seen.add(module)) {
            result.add(HomeModuleConfig(module = module, visible = true))
        }
    }
    return result
}
