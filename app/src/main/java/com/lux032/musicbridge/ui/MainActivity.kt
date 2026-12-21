package com.lux032.musicbridge

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.lux032.musicbridge.music.MusicAlbum
import com.lux032.musicbridge.music.AlbumTracksResult
import com.lux032.musicbridge.music.LibrarySection
import com.lux032.musicbridge.music.MusicTrack
import com.lux032.musicbridge.service.OfflineDownloadService.Companion.ACTION_OPEN_DOWNLOADS
import com.lux032.musicbridge.service.PlaybackForegroundService.Companion.ACTION_OPEN_PLAYBACK_DETAIL
import com.lux032.musicbridge.ui.settings.SettingsActions
import com.lux032.musicbridge.ui.settings.SettingsScreen
import com.lux032.musicbridge.ui.settings.SettingsViewState
import com.lux032.musicbridge.ui.theme.MusicBridgeTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


class MainActivity : ComponentActivity() {
    var onHardwareVolumeStep: ((Int) -> Boolean)? = null
    internal val appState: AppState by lazy { ViewModelProvider(this)[AppState::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Strings.init(this)
        requestNotificationPermissionIfNeeded()
        // App is always dark, so force light system-bar icons (transparent bars) regardless of
        // the device's light/dark setting — otherwise dark icons can be invisible on our background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handlePlaybackIntent(intent)
        setContent {
            MusicBridgeTheme {
                // Content draws its own full-screen gradient; a transparent scaffold avoids
                // painting a solid background underneath it every frame.
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                ) { innerPadding ->
                    MusicBridgeApp(
                        // Applied per-section inside: the playback screen goes edge-to-edge so
                        // its artwork backdrop paints behind the transparent system bars.
                        contentPadding = innerPadding,
                        systemBarTopPadding = innerPadding.calculateTopPadding(),
                        systemBarBottomPadding = innerPadding.calculateBottomPadding(),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePlaybackIntent(intent)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Strings.init(this)
    }

    private fun handlePlaybackIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_OPEN_PLAYBACK_DETAIL && action != ACTION_OPEN_DOWNLOADS) return
        // Consume this command so Activity recreation does not re-trigger navigation.
        intent.action = null
        setIntent(intent)

        when (action) {
            ACTION_OPEN_PLAYBACK_DETAIL -> {
                val playerState = appState.miniPlayerState
                if (playerState != null && playerState.tracks.getOrNull(playerState.currentIndex) != null) {
                    appState.openPlaybackDetail()
                }
            }
            ACTION_OPEN_DOWNLOADS -> {
                appState.openDownloadedTracks()
            }
        }
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (onHardwareVolumeStep?.invoke(+5) == true) return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (onHardwareVolumeStep?.invoke(-5) == true) return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
            }
        }
    }
}
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun MusicBridgeApp(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    systemBarTopPadding: androidx.compose.ui.unit.Dp = 0.dp,
    systemBarBottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val context = LocalContext.current
    val activity = context as? MainActivity
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val state = remember(activity) { requireNotNull(activity).appState }
    val layoutInfo = rememberAppLayoutInfo()

    var miniPlayerHeightPx by remember { mutableIntStateOf(0) }
    var isVolumeOverlayVisible by remember { mutableStateOf(false) }
    var volumeOverlayNonce by remember { mutableIntStateOf(0) }
    val hasMiniPlayer by remember(state) {
        derivedStateOf { state.miniPlayerState != null }
    }

    // Global artwork tint: the whole app background and accent highlights follow the
    // now-playing artwork. Null when nothing is playing -> DefaultArtworkPalette, i.e. the
    // original neutral dark look. Every page (including detail pages) shares this one tint.
    val nowPlayingArtworkUrl by remember(state) {
        derivedStateOf {
            val playerState = state.miniPlayerState ?: return@derivedStateOf null
            playerState.tracks.getOrNull(playerState.currentIndex)?.thumbUrl
                ?: playerState.album.thumbUrl
        }
    }
    val nowPlayingPalette = rememberAnimatedArtworkPalette(nowPlayingArtworkUrl)
    // Track / play-state snapshot for list markers. Derived so position ticks in
    // miniPlayerState don't invalidate every reader of LocalNowPlaying.
    val nowPlayingMarker by remember(state) {
        derivedStateOf { state.miniPlayerState.toNowPlayingMarker() }
    }

    val activeSection = state.activeSection
    val activeEntry = state.navigationEntries.last()
    val pageStateHolder = rememberSaveableStateHolder()
    val retainedEntryIds = remember { mutableSetOf<Long>() }
    val entryIds = state.navigationEntries.map { it.id }
    LaunchedEffect(entryIds) {
        // removeState also disables saving for an outgoing page still animating after pop.
        (retainedEntryIds - entryIds.toSet()).forEach(pageStateHolder::removeState)
        retainedEntryIds.clear()
        retainedEntryIds.addAll(entryIds)
    }
    // Docked navigation bar (Design D). Section content already sits above the system
    // navigation inset, so only the bar's own content height counts here.
    val bottomNavigationHeight = DockedNavigationHeight
    val isNavigationRailVisible = layoutInfo.useNavigationRail && activeSection != AppSection.PlaybackDetail
    val navigationBottomPadding = if (isNavigationRailVisible) 0.dp else bottomNavigationHeight
    val contentBottomPadding = with(density) {
        if (activeSection == AppSection.PlaybackDetail) {
            20.dp
        } else if (hasMiniPlayer) {
            miniPlayerHeightPx.toDp() + navigationBottomPadding -
                (if (isNavigationRailVisible) systemBarBottomPadding else 0.dp) + 16.dp
        } else {
            navigationBottomPadding + 20.dp
        }
    }
    val volumeOverlayBottomPadding = with(density) {
        if (activeSection == AppSection.PlaybackDetail) {
            24.dp
        } else if (hasMiniPlayer) {
            miniPlayerHeightPx.toDp() + navigationBottomPadding +
                (if (isNavigationRailVisible) 0.dp else systemBarBottomPadding) + 12.dp
        } else {
            navigationBottomPadding + systemBarBottomPadding + 12.dp
        }
    }

    fun showVolumeOverlay() {
        isVolumeOverlayVisible = true
        volumeOverlayNonce += 1
    }

    LaunchedEffect(Unit) {
        state.probeStartup032Profile()
        if (!state.hasLoadedLocalAlbums) {
            state.loadAlbumsFromLocalStore()
        }
        // Warm the Sonos room list in the background so the output picker has devices to
        // show the first time the user opens it — no manual pull-to-discover needed.
        state.refreshSonosRooms(announce = false)
    }

    LaunchedEffect(state.albumSearchQuery, state.allAlbums.size) {
        state.searchAlbums(state.albumSearchQuery)
    }

    LaunchedEffect(
        state.selectedSonosRoom?.coordinatorUuid,
        state.selectedSonosRoom?.coordinatorBaseUrl,
        state.volumeSyncKey,
    ) {
        val room = state.selectedSonosRoom ?: return@LaunchedEffect
        state.loadVolume(room)
    }

    LaunchedEffect(state.connectionPreferences) {
        launch { state.loadArtists() }
        launch { state.loadPlaylists() }
    }

    DisposableEffect(activity, state.selectedSonosRoom, state.sonosVolume, state.hasLoadedSonosVolume) {
        activity?.onHardwareVolumeStep = { step ->
            val room = state.selectedSonosRoom
            if (room == null) {
                false
            } else {
                val baseVolume = if (state.hasLoadedSonosVolume) state.sonosVolume else 0f
                val targetVolume = (baseVolume + step).coerceIn(0f, 100f)
                state.applyVolumeChange(room, targetVolume)
                showVolumeOverlay()
                true
            }
        }

        onDispose {
            if (activity?.onHardwareVolumeStep != null) {
                activity.onHardwareVolumeStep = null
            }
        }
    }

    LaunchedEffect(volumeOverlayNonce) {
        if (volumeOverlayNonce == 0) return@LaunchedEffect
        delay(2_000)
        isVolumeOverlayVisible = false
    }

    BackHandler(enabled = state.navigationStack.size > 1) {
        when (activeSection) {
            AppSection.AlbumDetail,
            AppSection.WorkDetail,
            AppSection.ArtistAlbums,
            AppSection.PlaylistDetail,
            AppSection.PlaybackDetail,
            AppSection.FavoriteCollection,
            AppSection.RecentAdded,
            AppSection.AllAlbums,
            AppSection.Search,
            AppSection.Artists,
            AppSection.Playlists,
            AppSection.Downloads,
            AppSection.Settings -> state.navigateBack()
            AppSection.Home -> Unit
        }
    }
    
    val isBottomBarVisible = activeSection != AppSection.PlaybackDetail
    val overlayRoom = state.selectedSonosRoom
    // Track / album menus read this to offer "添加到歌单" (032 servers only).
    val playlistEditor = remember(state, state.canCreatePlaylists) {
        if (state.canCreatePlaylists) {
            PlaylistEditor(canAdd = state::canAddToPlaylist, requestAdd = state::requestAddToPlaylist)
        } else {
            null
        }
    }
    val similarRadioLauncher = remember(state) {
        SimilarRadioLauncher(
            canStart = state::canStartSimilarRadio,
            startFromTrack = state::startSimilarRadioFromTrack,
        )
    }

    // The player and work detail paint edge-to-edge and apply safe insets internally;
    // other sections sit inside the scaffold's safe padding while the root gradient
    // below paints full-bleed behind the transparent system bars. The padding is applied
    // per-section inside the AnimatedContent below so the exiting page keeps its own
    // padding for the whole transition instead of jumping mid-fade.

    SharedTransitionLayout {
    CompositionLocalProvider(
        LocalAppLayoutInfo provides layoutInfo,
        LocalOverscrollFactory provides null,
        LocalArtworkPalette provides nowPlayingPalette,
        LocalNowPlaying provides nowPlayingMarker,
        LocalSharedTransitionScope provides this@SharedTransitionLayout,
        LocalPlaylistEditor provides playlistEditor,
        LocalSimilarRadioLauncher provides similarRadioLauncher,
    ) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(nowPlayingPalette.backgroundTop, nowPlayingPalette.backgroundBottom),
                )
            ),
    ) {
    Row(
        modifier = Modifier.fillMaxSize(),
    ) {
        if (isNavigationRailVisible) {
            // The rail owns its system insets; do not apply scaffold insets twice.
            AppNavigationRail(
                primarySection = state.primarySection,
                modifier = Modifier.padding(
                    bottom = if (hasMiniPlayer) with(density) { miniPlayerHeightPx.toDp() } else 0.dp,
                ),
                onSectionChange = state::switchPrimarySection,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
        AnimatedContent(
            targetState = activeEntry,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = { sectionTransitionSpec(state.lastNavAction) },
            label = "sectionTransition",
        ) { currentEntry ->
        val currentSection = currentEntry.section
        pageStateHolder.SaveableStateProvider(currentEntry.id) {
        CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (currentSection == AppSection.PlaybackDetail || currentSection == AppSection.WorkDetail) Modifier
                    else Modifier.padding(contentPadding)
                ),
        ) {
        // Pages select columns from their actual safe space, not the window behind the rail.
        val pageLayoutInfo = AppLayoutInfo(width = maxWidth, height = maxHeight)
        CompositionLocalProvider(LocalAppLayoutInfo provides pageLayoutInfo) {

            if (currentSection == AppSection.AllAlbums) {
                val savedPos = state.getSavedLazyScrollPosition(AppSection.AllAlbums)
                val allAlbumsGridState = rememberLazyGridState(
                    initialFirstVisibleItemIndex = savedPos.index,
                    initialFirstVisibleItemScrollOffset = savedPos.offset,
                )
                DisposableEffect(Unit) {
                    onDispose {
                        state.saveLazyScrollPosition(
                            AppSection.AllAlbums,
                            allAlbumsGridState.firstVisibleItemIndex,
                            allAlbumsGridState.firstVisibleItemScrollOffset,
                        )
                    }
                }
                AllAlbumsSection(
                    albums = if (state.albumSearchQuery.isBlank()) state.allAlbums else state.albumSearchResults,
                    searchQuery = state.albumSearchQuery,
                    isSearchLoading = state.isAlbumSearchLoading,
                    sortOption = state.albumSortOption,
                    favoritesOnly = state.albumFavoritesOnly,
                    decadeFilter = state.albumDecadeFilter,
                    bottomContentPadding = contentBottomPadding,
                    gridState = allAlbumsGridState,
                    onSearchQueryChange = { state.albumSearchQuery = it },
                    onBack = state::navigateBack,
                    onAlbumClick = state::openAlbumDetail,
                    onAlbumQueueAction = state::enqueueAlbum,
                    onPlayAlbum = state::playAlbum,
                    onSortOptionChange = state::updateAlbumSortOption,
                    onFavoritesOnlyChange = state::updateAlbumFavoritesOnly,
                    onDecadeFilterChange = state::updateAlbumDecadeFilter,
                )
            } else {
                if (currentSection == AppSection.Artists) {
                    val savedPos = state.getSavedLazyScrollPosition(AppSection.Artists)
                    val artistsGridState = rememberLazyGridState(
                        initialFirstVisibleItemIndex = savedPos.index,
                        initialFirstVisibleItemScrollOffset = savedPos.offset,
                    )
                    val artistsListState = rememberLazyListState(
                        initialFirstVisibleItemIndex = savedPos.index,
                        initialFirstVisibleItemScrollOffset = savedPos.offset,
                    )
                    DisposableEffect(Unit) {
                        onDispose {
                            val (index, offset) = if (state.artistPresentation == ArtistPresentation.Covers) {
                                artistsGridState.firstVisibleItemIndex to artistsGridState.firstVisibleItemScrollOffset
                            } else {
                                artistsListState.firstVisibleItemIndex to artistsListState.firstVisibleItemScrollOffset
                            }
                            state.saveLazyScrollPosition(AppSection.Artists, index, offset)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = layoutInfo.horizontalPadding, top = 16.dp, end = layoutInfo.horizontalPadding, bottom = contentBottomPadding),
                    ) {
                        ArtistsSection(
                            artists = state.artists,
                            presentation = state.artistPresentation,
                            searchQuery = state.artistSearchQuery,
                            favoritesOnly = state.artistFavoritesOnly,
                            gridState = artistsGridState,
                            listState = artistsListState,
                            onPresentationChange = state::updateArtistPresentation,
                            onSearchQueryChange = { state.artistSearchQuery = it },
                            onFavoritesOnlyChange = state::updateArtistFavoritesOnly,
                            onBack = state::navigateBack,
                            onGoHome = { state.switchPrimarySection(AppSection.Home) },
                            onArtistClick = state::openArtistAlbums,
                        )
                    }
                } else if (currentSection == AppSection.Search) {
                    val search = state.searchCoordinator
                    Box(modifier = Modifier.fillMaxSize()) {
                        SearchSection(
                            queryInput = search.queryInput,
                            activeQuery = search.activeQuery,
                            selectedTab = search.selectedTab,
                            history = search.history,
                            isOverviewLoading = search.isOverviewLoading,
                            overviewError = search.overviewError,
                            overview = search.overview,
                            downloadedOnly = search.downloadedOnly,
                            localSource = search.localSource,
                            categoryStates = search.categoryStates,
                            bottomContentPadding = contentBottomPadding,
                            activeSourceId = state.connectionPreferences.id,
                            onQueryInputChange = search::onQueryInputChanged,
                            onSubmitSearch = { search.submitSearch() },
                            onToggleDownloadedOnly = search::toggleDownloadedOnly,
                            onSelectHistoryQuery = search::selectHistoryQuery,
                            onRemoveHistoryQuery = search::removeHistoryQuery,
                            onClearHistory = search::clearHistory,
                            onSelectTab = search::selectTab,
                            onRetryOverview = search::retryOverview,
                            onRetryCategory = search::retryCategory,
                            onLoadMoreCategory = search::loadMoreCategory,
                            onNavigateBackFromResults = { search.navigateBackFromResults() },
                            onClearToRecent = { search.clearToRecent(clearInput = true) },
                            onOpenBestMatch = search::openBestMatch,
                            onOpenArtist = search::openArtist,
                            onOpenAlbum = search::openAlbum,
                            onPlayTrack = search::playTrack,
                            onPlayArtist = { artist, shuffle ->
                                search.recordHistoryIfActive()
                                state.playArtist(artist, shuffle = shuffle)
                            },
                            onEnqueueArtist = { artist, placement ->
                                search.recordHistoryIfActive()
                                state.enqueueArtist(artist, placement)
                            },
                            onToggleArtistFavorite = state::toggleArtistFavorite,
                            onPlayAlbum = { album ->
                                search.recordHistoryIfActive()
                                state.playAlbum(album)
                            },
                            onEnqueueAlbum = { album, placement ->
                                search.recordHistoryIfActive()
                                state.enqueueAlbum(album, placement)
                            },
                            onToggleAlbumFavorite = state::toggleAlbumFavorite,
                            onEnqueueTrack = { track, placement ->
                                search.recordHistoryIfActive()
                                state.enqueueTrack(track, placement)
                            },
                            onToggleTrackFavorite = state::toggleTrackFavorite,
                        )
                    }
                } else if (currentSection == AppSection.Playlists) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = layoutInfo.horizontalPadding, top = 16.dp, end = layoutInfo.horizontalPadding, bottom = contentBottomPadding),
                    ) {
                        PlaylistsSection(
                            playlists = state.playlists,
                            onGoHome = { state.switchPrimarySection(AppSection.Home) },
                            onPlaylistClick = state::openPlaylistDetail,
                            onOpenFavorites = state::openFavoriteTracks,
                            onOpenDownloadedTracks = state::openDownloadedTracks,
                            isAiGenerating = state.isAiGenerating,
                            onGenerateAiPlaylist = state::generateAiPlaylist,
                            onCancelAiGeneration = state::cancelAiGeneration,
                            isSyncing = state.isPlaylistSyncing,
                            syncProgress = state.playlistSyncProgress,
                            onSyncAllPlaylists = state::syncAllPlaylistsTracks,
                            canCreatePlaylist = state.canCreatePlaylists,
                            onCreatePlaylist = { name, description -> state.createPlaylist(name, description) },
                            onOpenCreatedPlaylist = state::openCreatedPlaylist,
                        )
                    }
                } else if (currentSection == AppSection.PlaylistDetail) {
                    val downloadedTrackKeys by state.downloadedTrackKeys.collectAsState()
                    val downloadProgress by state.activeDownloadProgress.collectAsState()
                    val downloadTasks by state.downloadTasks.collectAsState()
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        PlaylistDetailSection(
                            playlistResult = state.playlistTrackResult,
                            outputTargetName = state.selectedPlaybackTarget.displayName,
                            isPlaybackLoading = state.isPlaybackCommandLoading,
                            isFavoriteLoading = state.isFavoriteMutationLoading,
                            bottomContentPadding = contentBottomPadding,
                            downloadedTrackKeys = downloadedTrackKeys,
                            downloadProgress = downloadProgress,
                            downloadTasks = downloadTasks,
                            onDownloadTrack = state::downloadTrack,
                            onDeleteDownloadedTrack = state::deleteDownloadedTrack,
                            onDownloadPlaylist = state::downloadPlaylist,
                            onDeleteDownloadedPlaylist = state::deleteDownloadedPlaylistTracks,
                            onPausePlaylistDownloads = state::pausePlaylistDownloads,
                            onResumePlaylistDownloads = state::resumePlaylistDownloads,
                            onCancelPlaylistDownloads = state::cancelPlaylistDownloads,
                            onBack = state::navigateBack,
                            onToggleTrackFavorite = state::toggleTrackFavorite,
                            // Only plays from the mix's own queue count for it (server design §7.1).
                            onQueueTrack = { track, placement -> state.enqueueTrack(track.copy(playbackContext = null), placement) },
                            onPlayPlaylist = { playlistResult ->
                                state.startPlaylistPlayback(playlistResult, shuffle = false)
                            },
                            onShufflePlaylist = { playlistResult ->
                                state.startPlaylistPlayback(playlistResult, shuffle = true)
                            },
                            aiDescription = state.aiPlaylistDescription,
                            onSaveAiPlaylist = state::saveCurrentAiPlaylist,
                            canEditPlaylist = state.playlistTrackResult?.playlist?.let(state::canEditPlaylist) == true,
                            onRemoveTrack = state::removeTrackFromOpenPlaylist,
                            onReorderTracks = { playlist, tracks ->
                                state.reorderOpenPlaylistTracks(playlist, tracks)
                            },
                            onUpdatePlaylist = { playlist, name, description ->
                                state.updatePlaylist(playlist, name, description)
                            },
                            onDeletePlaylist = { playlist -> state.deletePlaylist(playlist) },
                            onNotify = { message -> state.notifyPlaylist(message) },
                            dailyMix = state.openDailyMix?.takeIf {
                                state.playlistTrackResult?.playlist?.ratingKey == dailyMixPlaylistKey(it.mix.id)
                            },
                            onRateDailyMix = state::rateOpenDailyMix,
                            onReplaceDailyMix = state::replaceOpenDailyMix,
                            onSaveDailyMix = state::saveOpenDailyMix,
                            onToggleRecommendationBlock = state::toggleRecommendationBlock,
                            onPlayTrack = { playlist, track, index ->
                                val currentResult = state.playlistTrackResult
                                if (currentResult != null) {
                                    val tracksFromIndex = currentResult.tracks.drop(index)
                                    val fakeAlbum = MusicAlbum(
                                        ratingKey = playlist.ratingKey,
                                        title = playlist.title,
                                        artistName = null,
                                        year = null,
                                        thumbUrl = playlist.thumbUrl,
                                        userRating = null,
                                        addedAtEpochSeconds = null,
                                        lastViewedAtEpochSeconds = null,
                                        section = LibrarySection("", "", ""),
                                        sourceId = playlist.sourceId,
                                    )
                                    state.startSingleTrackPlayback(fakeAlbum, tracksFromIndex, 0)
                                }
                            },
                        )
                    }

                } else if (currentSection == AppSection.WorkDetail) {
                    currentEntry.workId?.let { workId ->
                        WorkDetailSection(
                            sourceId = currentEntry.sourceId,
                            workId = workId,
                            safePadding = contentPadding,
                            bottomPadding = contentBottomPadding,
                            outputName = state.selectedPlaybackTarget.displayName,
                            playbackBusy = state.isPlaybackCommandLoading,
                            load = state::fetchWork,
                            loadSeries = state::fetchWorkSeries,
                            onBack = state::navigateBack,
                            onOpen = state::openWork,
                            onAlbum = state::openAlbumDetail,
                            onPlay = { work, shuffle, series -> state.playWork(currentEntry.sourceId, work, shuffle, series) },
                            onQueue = state::enqueueWorkTracks,
                            onTrack = { work, tracks, index ->
                                val album = MusicAlbum(
                                    ratingKey = "work:${work.id}", title = work.title, artistName = null,
                                    year = work.year.takeIf { it > 0 }, thumbUrl = work.artworkUrl, userRating = null,
                                    addedAtEpochSeconds = null, lastViewedAtEpochSeconds = null,
                                    section = LibrarySection("", "", ""), sourceId = currentEntry.sourceId,
                                )
                                state.startSingleTrackPlayback(album, tracks, index)
                            },
                        )
                    }
                } else if (currentSection == AppSection.PlaybackDetail) {
                    val sleepTimerState by state.sleepTimerState.collectAsState()
                    // No outer padding: the player draws its own full-bleed artwork-tinted
                    // backdrop and applies content padding internally.
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        PlaybackDetailSection(
                            state = state.miniPlayerState,
                            rooms = state.sonosRooms,
                            isRoomScanning = state.isSonosLoading,
                            topSystemBarInset = systemBarTopPadding,
                            bottomSystemBarInset = systemBarBottomPadding,
                            playbackMode = state.playbackMode,
                            sleepTimerState = sleepTimerState,
                            localPlaybackPolicy = state.currentLocalPlaybackPolicy(),
                            cachedOriginalTrackKeys = state.cachedOriginalTrackKeys,
                            loudnessPlan = state.currentLocalLoudnessPlan,
                            loudnessEnabled = state.loudnessSettings.enabled,
                            isLoudnessServerSupported = state.isLoudnessSupportedForActiveServer,
                            isLoading = state.isPlaybackCommandLoading,
                            isFavoriteLoading = state.isFavoriteMutationLoading,
                            onBack = state::navigateBack,
                            onPrevious = { state.playPrevious() },
                            onNext = { state.playNext() },
                            onTogglePause = state::togglePause,
                            onSeek = state::seekPlayback,
                            onAlbumClick = state::openAlbumDetail,
                            onArtistClick = state::openArtistLink,
                            loadTrackWorks = state::fetchTrackWorks,
                            loadWorkInfo = state::fetchWorkInfo,
                            loadTrackCredits = state::fetchTrackCredits,
                            onOpenWork = state::openWork,
                            onToggleTrackFavorite = state::toggleTrackFavorite,
                            onSelectTrack = { index -> state.playQueueIndex(index) },
                            onMoveQueueTrack = state::moveQueueTrack,
                            onRemoveQueueTrack = state::removeQueueTrack,
                            onClearUpcomingKeepCurrent = state::clearUpcomingTracksKeepCurrent,
                            onClearQueueAndStop = state::clearQueueAndStop,
                            queueNotice = state.queueNotice,
                            onConsumeQueueNotice = state::consumeQueueNotice,
                            similarRadioState = state.similarRadioState,
                            isSimilarRadioSupported = state.isSimilarRadioSupportedForCurrentQueue,
                            onStartSimilarRadioFromCurrent = state::startSimilarRadioFromCurrentTrack,
                            onToggleAutoPlaySimilar = { enabled ->
                                state.setAutoPlaySimilarEnabled(enabled, announceInQueue = true)
                            },
                            onRefreshAutoSimilarBatch = state::refreshAutoSimilarBatch,
                            onLoadMoreAutoSimilarTracks = state::loadMoreAutoSimilarTracks,
                            onSelectPlaybackMode = state::updatePlaybackMode,
                            onSelectTarget = state::switchPlaybackTarget,
                            onRefreshRooms = state::refreshSonosRooms,
                            onStartSleepTimer = { hours, minutes ->
                                state.startSleepTimer(hours, minutes)
                            },
                            onStartSleepTimerAfterCurrentTrack = state::startSleepTimerAfterCurrentTrack,
                            onCancelSleepTimer = state::cancelSleepTimer,
                            lyricsRepository = state.lyricsRepository,
                            lyricsTranslationSettings = state.lyricsTranslationSettings,
                            onLyricsTranslationSettingsChange = state::updateLyricsTranslationSettings,
                            readLivePositionMillis = state.miniPlayerState
                                ?.takeIf { it.target == PlaybackTarget.LocalDevice }
                                ?.let { mini ->
                                    val expectedIndex = mini.currentIndex
                                    {
                                        state.localPlaybackEngine
                                            .takeIf { it.isActive && it.currentIndex == expectedIndex }
                                            ?.currentPositionMillis
                                            ?.coerceAtLeast(0L)
                                    }
                                },
                            sonosVolume = state.sonosVolume,
                            hasLoadedSonosVolume = state.hasLoadedSonosVolume,
                            onVolumeChange = state.miniPlayerState?.sonosRoom?.let { room ->
                                { newValue: Float -> state.applyVolumeChange(room, newValue) }
                            },
                        )
                    }
                } else if (currentSection == AppSection.ArtistAlbums) {
                    val artistAlbumsListState = rememberLazyListState()
                    var artistPageLoaded by rememberSaveable { mutableStateOf(false) }
                    val selectedArtistIdentity = state.selectedArtist?.let { it.ratingKey ?: it.name }
                    DisposableEffect(selectedArtistIdentity) {
                        onDispose { state.cancelArtistTracks() }
                    }
                    val playArtistQueue: (ArtistSummary, List<MusicTrack>, Int) -> Unit = { artist, queue, index ->
                        if (queue.isNotEmpty()) {
                            val queueAlbum = MusicAlbum(
                                ratingKey = artist.ratingKey ?: artist.name, title = artist.name,
                                artistName = artist.name, year = null, thumbUrl = artist.coverUrl,
                                userRating = null, addedAtEpochSeconds = null, lastViewedAtEpochSeconds = null,
                                section = LibrarySection("", "", ""), sourceId = artist.sourceId,
                            )
                            state.startSingleTrackPlayback(queueAlbum, queue, index)
                        }
                    }
                    LaunchedEffect(selectedArtistIdentity) {
                        state.selectedArtist?.let {
                            // Returning must not clear paginated tracks: the restored list
                            // would otherwise shrink and clamp its saved scroll position.
                            if (!artistPageLoaded ||
                                (state.artistTracks.isEmpty() && state.artistTracksTotal > 0 && state.artistTracksError == null)
                            ) {
                                state.loadArtistTracks(it)
                                state.loadArtistAlbums(it)
                                artistPageLoaded = true
                            }
                        }
                    }
                    val downloadedTrackKeys by state.downloadedTrackKeys.collectAsState()
                    val downloadProgress by state.activeDownloadProgress.collectAsState()
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        ArtistAlbumsSection(
                            artist = state.selectedArtist,
                            isResolving = state.isResolvingArtist,
                            outputTargetName = state.selectedPlaybackTarget.displayName,
                            isPlaybackLoading = state.isPlaybackCommandLoading,
                            isFavoriteLoading = state.isFavoriteMutationLoading,
                            artistTracks = state.artistTracks,
                            isArtistTracksLoading = state.isArtistTracksLoading,
                            topTracks = state.artistTopTracks,
                            topTracksArePopular = state.artistTopTracksArePopular,
                            tracksTotal = state.artistTracksTotal,
                            tracksError = state.artistTracksError,
                            hasMoreTracks = state.artistTracksOffset < state.artistTracksTotal,
                            trackSort = state.artistTrackSort,
                            trackOrder = state.artistTrackOrder,
                            showTrackSorting = state.connectionPreferences.type == MusicServerType.Music032,
                            onTrackSortChange = state::setArtistTrackSort,
                            onLoadMoreTracks = state::loadMoreArtistTracks,
                            onRetryTracks = {
                                if (state.artistTracks.isEmpty()) state.selectedArtist?.let(state::loadArtistTracks)
                                else state.loadMoreArtistTracks()
                            },
                            onPlayTopTrack = { artist, _, index -> playArtistQueue(artist, state.artistTopTracks, index) },
                            bottomContentPadding = contentBottomPadding,
                            listState = artistAlbumsListState,
                            downloadedTrackKeys = downloadedTrackKeys,
                            downloadProgress = downloadProgress,
                            onDownloadTrack = state::downloadTrack,
                            onDeleteDownloadedTrack = state::deleteDownloadedTrack,
                            onBack = state::navigateBack,
                            onAlbumClick = state::openAlbumDetail,
                            onAlbumQueueAction = state::enqueueAlbum,
                            onPlayAlbum = state::playAlbum,
                            onShuffleArtist = state::shuffleArtist,
                            onToggleArtistFavorite = state::toggleArtistFavorite,
                            onQueueTrack = state::enqueueTrack,
                            onPlayTrack = { artist, _, index ->
                                playArtistQueue(artist, state.artistTracks, index)
                            },
                            credits = state.artistCredits.state,
                            onCreditRoleChange = state.artistCredits::selectRole,
                            onLoadMoreCredits = state.artistCredits::loadMore,
                            onRetryCredits = state.artistCredits::retry,
                            onPlayCreditTrack = { artist, index ->
                                playArtistQueue(artist, state.artistCredits.state.tracks.map { it.track }, index)
                            },
                        )
                    }
                } else if (currentSection == AppSection.FavoriteCollection) {
                    val savedPos = state.getSavedLazyScrollPosition(AppSection.FavoriteCollection)
                    val favoriteGridState = rememberLazyGridState(
                        initialFirstVisibleItemIndex = savedPos.index,
                        initialFirstVisibleItemScrollOffset = savedPos.offset,
                    )
                    DisposableEffect(Unit) {
                        onDispose {
                            state.saveLazyScrollPosition(
                                AppSection.FavoriteCollection,
                                favoriteGridState.firstVisibleItemIndex,
                                favoriteGridState.firstVisibleItemScrollOffset,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        AlbumCollectionSection(
                            title = Strings.favoriteAlbumsCollection,
                            albums = state.favoriteAlbums,
                            bottomContentPadding = contentBottomPadding,
                            gridState = favoriteGridState,
                            onBack = state::navigateBack,
                            onAlbumClick = state::openAlbumDetail,
                            onAlbumQueueAction = state::enqueueAlbum,
                            onPlayAlbum = state::playAlbum,
                        )
                    }
                } else if (currentSection == AppSection.RecentAdded) {
                    val savedPos = state.getSavedLazyScrollPosition(AppSection.RecentAdded)
                    LaunchedEffect(savedPos.index) {
                        state.ensureRecentAddedVisibleForIndex(savedPos.index)
                    }
                    val recentAddedGridState = rememberLazyGridState(
                        initialFirstVisibleItemIndex = savedPos.index,
                        initialFirstVisibleItemScrollOffset = savedPos.offset,
                    )
                    DisposableEffect(Unit) {
                        onDispose {
                            state.saveLazyScrollPosition(
                                AppSection.RecentAdded,
                                recentAddedGridState.firstVisibleItemIndex,
                                recentAddedGridState.firstVisibleItemScrollOffset,
                            )
                        }
                    }
                    val visibleRecentAdded = remember(state.recentAddedAlbums, state.recentAddedVisibleCount) {
                        state.recentAddedAlbums.take(state.recentAddedVisibleCount)
                    }
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        AlbumCollectionSection(
                            title = Strings.recentAdded,
                            albums = visibleRecentAdded,
                            bottomContentPadding = contentBottomPadding,
                            gridState = recentAddedGridState,
                            hasMore = visibleRecentAdded.size < state.recentAddedAlbums.size,
                            onLoadMore = state::loadMoreRecentAdded,
                            onBack = state::navigateBack,
                            onAlbumClick = state::openAlbumDetail,
                            onAlbumQueueAction = state::enqueueAlbum,
                            onPlayAlbum = state::playAlbum,
                        )
                    }
                } else if (currentSection == AppSection.AlbumDetail) {
                    val albumTrackListState = rememberLazyListState()
                    val downloadedTrackKeys by state.downloadedTrackKeys.collectAsState()
                    val downloadProgress by state.activeDownloadProgress.collectAsState()
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        AlbumDetailSection(
                            trackResult = state.trackResult,
                            outputTargetName = state.selectedPlaybackTarget.displayName,
                            isPlaybackLoading = state.isPlaybackCommandLoading,
                            isFavoriteLoading = state.isFavoriteMutationLoading,
                            bottomContentPadding = contentBottomPadding,
                            trackListState = albumTrackListState,
                            downloadedTrackKeys = downloadedTrackKeys,
                            downloadProgress = downloadProgress,
                            onDownloadTrack = state::downloadTrack,
                            onDeleteDownloadedTrack = state::deleteDownloadedTrack,
                            onDownloadAlbum = state::downloadAlbum,
                            onDeleteDownloadedAlbum = state::deleteDownloadedAlbum,
                            onDeleteDownloadedDisc = state::deleteDownloadedDisc,
                            onReturnHome = state::navigateBack,
                            onArtistClick = state::openArtistLink,
                            onToggleAlbumFavorite = state::toggleAlbumFavorite,
                            onToggleTrackFavorite = state::toggleTrackFavorite,
                            onUnfavoriteTrackInFilter = { track ->
                                state.setTrackFavorite(
                                    track = track,
                                    targetFavorite = false,
                                    suppressActionMessage = true,
                                )
                                state.notifyPlaylist(
                                    message = Strings.albumTrackUnfavoritedNotice(track.title),
                                    actionLabel = Strings.undo,
                                    onAction = {
                                        state.setTrackFavorite(
                                            track = track,
                                            targetFavorite = true,
                                            suppressActionMessage = true,
                                        )
                                    },
                                )
                            },
                            onQueueAlbum = state::enqueueAlbum,
                            onQueueTrack = state::enqueueTrack,
                            onPlayAlbum = { albumTrackResult: AlbumTracksResult ->
                                state.startAlbumPlayback(albumTrackResult)
                            },
                            onPlayDisc = { album, discGroup ->
                                state.playAlbumDisc(album, discGroup.tracks)
                            },
                            onQueueDisc = { album, discGroup, placement ->
                                state.enqueueTracks(
                                    tracks = discGroup.tracks,
                                    placement = placement,
                                    label = "${album.title} · ${Strings.discLabel(discGroup.discNumber)}",
                                )
                            },
                            onPlayTrack = { album: MusicAlbum, queueTracks: List<MusicTrack>, startIndex: Int ->
                                if (queueTracks.isNotEmpty()) {
                                    state.startSingleTrackPlayback(
                                        album = album,
                                        tracks = queueTracks,
                                        trackIndex = startIndex.coerceIn(0, queueTracks.lastIndex),
                                    )
                                }
                            },
                            loadTrackWorks = state::fetchTrackWorks,
                            loadWorkInfo = state::fetchWorkInfo,
                            loadTrackCredits = state::fetchTrackCredits,
                            onOpenWork = state::openWork,
                        )
                    }
                } else if (currentSection == AppSection.Downloads) {
                    val downloadedAlbums by state.downloadedAlbums.collectAsState()
                    val downloadTasks by state.downloadTasks.collectAsState()
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        DownloadsSection(
                            albums = downloadedAlbums,
                            downloadTasks = downloadTasks,
                            bottomContentPadding = contentBottomPadding,
                            onBack = state::navigateBack,
                            onPlayAlbum = state::playDownloadedAlbum,
                            onPlayDisc = state::playDownloadedDisc,
                            onPlayTrack = { group, track, index ->
                                // Locate the tapped track by identity: the rendered order can
                                // differ from the group order, and a wrong index plays the
                                // wrong song.
                                val exactIndex = group.tracks.indexOfFirst {
                                    it.sourceId == track.sourceId && it.ratingKey == track.ratingKey
                                }.takeIf { it >= 0 } ?: index
                                state.playDownloadedAlbum(group, startIndex = exactIndex)
                            },
                            onDeleteAlbum = state::deleteDownloadedAlbum,
                            onDeleteTrack = { track ->
                                state.deleteDownloadedTrack(track.toTrackStream())
                            },
                            onShuffleAll = state::shuffleAllDownloadedTracks,
                            onPauseTask = state::pauseDownloadTask,
                            onResumeTask = state::resumeDownloadTask,
                            onRetryTask = state::retryDownloadTask,
                            onCancelTask = state::cancelDownloadTask,
                            onPauseAllTasks = state::pauseAllDownloads,
                            onResumeAllTasks = state::resumeAllDownloads,
                            onRetryAllFailedTasks = state::retryAllFailedDownloads,
                            onCancelAllTasks = state::cancelAllDownloads,
                        )
                    }
                } else if (currentSection == AppSection.Home) {
                    val savedPos = state.getSavedLazyScrollPosition(AppSection.Home)
                    val homeListState = rememberLazyListState(
                        initialFirstVisibleItemIndex = savedPos.index,
                        initialFirstVisibleItemScrollOffset = savedPos.offset,
                    )
                    DisposableEffect(Unit) {
                        onDispose {
                            state.saveLazyScrollPosition(
                                AppSection.Home,
                                homeListState.firstVisibleItemIndex,
                                homeListState.firstVisibleItemScrollOffset,
                            )
                        }
                    }
                    HomeSection(
                        connectionPreferences = state.connectionPreferences,
                        allAlbums = state.allAlbums,
                        recentPlayedAlbums = state.recentPlayedAlbums,
                        favoriteAlbums = state.favoriteAlbums,
                        recentAddedAlbums = state.recentAddedAlbums,
                        playbackTarget = state.selectedPlaybackTarget,
                        sonosRooms = state.sonosRooms,
                        isRoomScanning = state.isSonosLoading,
                        isLoading = state.isLoading,
                        errorMessage = state.errorMessage,
                        actionMessage = state.actionMessage,
                        bottomContentPadding = contentBottomPadding,
                        listState = homeListState,
                        onSelectTarget = state::switchPlaybackTarget,
                        onRefreshRooms = state::refreshSonosRooms,
                        onRefreshFavorites = { scope.launch { state.refreshAlbums() } },
                        onAlbumClick = state::openAlbumDetail,
                        onAlbumQueueAction = state::enqueueAlbum,
                        onPlayAlbum = state::playAlbum,
                        onOpenAllAlbums = {
                            state.albumSearchQuery = ""
                            state.navigateTo(AppSection.AllAlbums)
                        },
                        onOpenArtists = {
                            state.artistSearchQuery = ""
                            state.navigateTo(AppSection.Artists)
                        },
                        onOpenFavorites = { state.navigateTo(AppSection.FavoriteCollection) },
                        onOpenRecentAdded = { state.navigateTo(AppSection.RecentAdded) },
                        artistCount = state.artists.size,
                        homeWorks = state.homeWorks,
                        isWorksLoading = state.isWorksLoading,
                        worksError = state.worksError,
                        onRotateWorks = state::rotateHomeWorks,
                        onRetryWorks = { state.loadHomeWorks(force = true) },
                        onOpenWork = { state.openWork(state.homeWorksSourceId, it.id) },
                        onPlayWork = { work, shuffle -> state.playWork(state.homeWorksSourceId, work, shuffle) },
                        dailyMixes = state.dailyMixes,
                        playingMixKey = state.miniPlayerState?.album?.ratingKey?.takeIf { it.startsWith("mix:") },
                        onOpenDailyMix = state::openDailyMixDetail,
                        onPlayDailyMix = { mix, shuffle -> state.playDailyMix(mix, shuffle) },
                        homeLayout = state.homeLayout,
                    )
                    LaunchedEffect(state.connectionPreferences) {
                        state.loadDailyMixes()
                        state.loadHomeWorks()
                    }
                } else if (currentSection == AppSection.Settings) {
                    val scrollState = rememberScrollState(
                        initial = state.getSavedScrollValue(AppSection.Settings),
                    )
                    DisposableEffect(Unit) {
                        onDispose {
                            state.saveScrollValue(AppSection.Settings, scrollState.value)
                        }
                    }
                    SettingsScreen(
                        state = SettingsViewState(
                            serverProfiles = state.serverProfiles,
                            activeServerId = state.connectionPreferences.id,
                            opusTranscodeMode = state.opusTranscodeMode,
                            sonosHiResTranscodeMode = state.sonosHiResTranscodeMode,
                            wifiQuality = state.wifiStreamingLimit,
                            cellularQuality = state.cellularStreamingLimit,
                            localOpusBitrate = state.localOpusBitrate,
                            wifiPrecacheCount = state.wifiPrecacheCount,
                            cellularPrecacheCount = state.cellularPrecacheCount,
                            localCacheSize = state.localCacheSize,
                            downloadWifiOnly = state.downloadWifiOnly,
                            downloadFormat = state.downloadFormat,
                            autoPlaySimilarEnabled = state.similarRadioState.autoPlayEnabled,
                            homeLayout = state.homeLayout,
                            loudnessSettings = state.loudnessSettings,
                            loudnessCapabilities = state.loudnessCapabilities,
                            cachedLoudnessLibraryMedianLufs = state.cachedLoudnessLibraryMedianLufs,
                            isLoudnessServerSupported = state.isLoudnessSupportedForActiveServer,
                            activeSonosRoomName = state.miniPlayerState?.sonosRoom?.roomName,
                        ),
                        actions = SettingsActions(
                            onOpusTranscodeModeChange = state::updateOpusTranscodeMode,
                            onSonosHiResTranscodeModeChange = state::updateSonosHiResTranscodeMode,
                            onWifiQualityChange = { state.updateLocalStreamingLimit(wifi = true, limit = it) },
                            onCellularQualityChange = { state.updateLocalStreamingLimit(wifi = false, limit = it) },
                            onLocalOpusBitrateChange = state::updateLocalOpusBitrate,
                            onWifiPrecacheCountChange = { state.updateLocalPrecacheCount(wifi = true, count = it) },
                            onCellularPrecacheCountChange = { state.updateLocalPrecacheCount(wifi = false, count = it) },
                            onLocalCacheSizeChange = state::updateLocalCacheSize,
                            onDownloadWifiOnlyChange = state::updateDownloadWifiOnly,
                            onDownloadFormatChange = state::updateDownloadFormat,
                            onAutoPlaySimilarChange = { enabled ->
                                state.setAutoPlaySimilarEnabled(enabled, announceInQueue = false)
                            },
                            onLoudnessEnabledChange = state::updateLoudnessEnabled,
                            onLoudnessTargetChange = state::updateLoudnessTarget,
                            onLoudnessModeChange = state::updateLoudnessMode,
                            onLoudnessPeakProtectionChange = state::updateLoudnessPeakProtection,
                            onRefreshLoudnessCapabilities = state::refreshLoudnessCapabilities,
                            onClearLocalCache = state::clearLocalAudioCache,
                            onClearAllDownloads = state::clearAllDownloads,
                            onSaveServer = state::saveServerProfile,
                            onTestServerConnection = state::testServerConnection,
                            onSwitchServer = state::switchServer,
                            onDeleteServer = state::deleteServer,
                            onRefreshHome = { scope.launch { state.refreshAlbums() } },
                            loadLocalCacheUsedBytes = { state.localCacheUsedBytes() },
                            loadOfflineDownloadedBytes = { state.totalDownloadedBytes() },
                            onHomeLayoutChange = state::updateHomeLayout,
                            onResetHomeLayout = state::resetHomeLayout,
                        ),
                        scrollState = scrollState,
                        bottomContentPadding = contentBottomPadding,
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        }
        }
        }

        }

        if (!isNavigationRailVisible) {
            // The dock tucks away under the opening player. On collapse it is simply there,
            // opaque and still, while the player sheet drops behind it — a rising dock
            // crossing the falling sheet added a second, opposing motion (ghosting).
            androidx.compose.animation.AnimatedVisibility(
                visible = isBottomBarVisible,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = androidx.compose.animation.EnterTransition.None,
                exit = slideOutVertically(
                    animationSpec = tween(200),
                    targetOffsetY = { it },
                ) + fadeOut(tween(160)),
            ) {
            BottomNavigationBar(
                primarySection = state.primarySection,
                onSectionChange = { section: AppSection ->
                    when (section) {
                        AppSection.Home,
                        AppSection.Search,
                        AppSection.Playlists,
                        AppSection.Settings -> state.switchPrimarySection(section)
                        else -> Unit
                    }
                }
            )
            }
        }

        }
    }

        // Global playback spans the window, including below the rail.
        // The mini player stays composed while the full player is open so its shared
        // elements can morph to/from the player page; caller-managed visibility hides the
        // pill itself in that state. This AnimatedVisibility only animates playback
        // start/stop (slide the bar in/out).
        androidx.compose.animation.AnimatedVisibility(
            visible = hasMiniPlayer,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // Keep the shared-element source composed while the full player is open,
                // but place its hidden layout behind the detail page so it cannot win hit
                // testing over the transport controls.
                .zIndex(if (activeSection == AppSection.PlaybackDetail) -1f else 1f),
            enter = slideInVertically(
                animationSpec = tween(300, easing = FastOutSlowInEasing),
                initialOffsetY = { it },
            ) + fadeIn(tween(300)),
            exit = slideOutVertically(
                animationSpec = tween(240),
                targetOffsetY = { it },
            ) + fadeOut(tween(180)),
        ) {
            // Docked room bar: sits flush on top of the navigation bar (or on the system
            // navigation inset when the tablet rail replaces the bottom bar).
            BottomMiniPlayerHost(
                appState = state,
                modifier = Modifier
                    .padding(
                        bottom = if (isNavigationRailVisible) 0.dp else navigationBottomPadding + systemBarBottomPadding,
                    )
                    .onSizeChanged { miniPlayerHeightPx = it.height },
                bottomInset = if (isNavigationRailVisible) systemBarBottomPadding else 0.dp,
                isPlayerOpen = activeSection == AppSection.PlaybackDetail,
                onOpenPlayback = state::openPlaybackDetail,
            )
        }

        state.playlistAddRequest?.let { addition ->
            AddToPlaylistSheet(
                addition = addition,
                playlists = state.playlists,
                isMutating = state.isPlaylistMutating,
                onPick = { playlist -> state.addToPlaylist(playlist, addition) },
                onCreate = { name, description -> state.createPlaylist(name, description, addition) },
                onDismiss = state::dismissAddToPlaylist,
            )
        }

        // Playlist write feedback sits just above the docked chrome (room bar / navigation).
        PlaylistNoticeHost(
            notice = state.playlistNotice,
            onConsumed = state::consumePlaylistNotice,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(2f)
                .padding(
                    start = layoutInfo.horizontalPadding,
                    end = layoutInfo.horizontalPadding,
                    bottom = volumeOverlayBottomPadding,
                ),
        )

        if (state.artistChoices.isNotEmpty()) {
            ArtistChoiceDialog(
                choices = state.artistChoices,
                onDismiss = state::dismissArtistChoices,
                onChoose = state::openArtistRef,
            )
        }

        // Slide + fade the volume overlay in/out instead of popping it. The nullable room is
        // unwrapped outside AnimatedVisibility so the overlay stays composed while exiting.
        overlayRoom?.let { room ->
            androidx.compose.animation.AnimatedVisibility(
                visible = isVolumeOverlayVisible,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = layoutInfo.horizontalPadding,
                        end = layoutInfo.horizontalPadding,
                        bottom = volumeOverlayBottomPadding,
                    ),
                enter = slideInVertically(
                    animationSpec = tween(280, easing = FastOutSlowInEasing),
                    initialOffsetY = { it / 2 },
                ) + fadeIn(tween(280)),
                exit = slideOutVertically(
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    targetOffsetY = { it / 2 },
                ) + fadeOut(tween(180)),
            ) {
                GlobalVolumeOverlay(
                    room = room,
                    volume = state.sonosVolume,
                    hasLoadedVolume = state.hasLoadedSonosVolume,
                    isVolumeLoading = state.isVolumeLoading,
                    isVolumeChanging = state.isVolumeChanging,
                    onVolumeChange = { newValue ->
                        state.applyVolumeChange(room, newValue)
                        showVolumeOverlay()
                    },
                )
            }
        }

    }
    }
}
}
