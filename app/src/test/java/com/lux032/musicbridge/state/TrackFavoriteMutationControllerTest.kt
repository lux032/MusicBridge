package com.lux032.musicbridge

import com.lux032.musicbridge.music.MusicTrack
import com.lux032.musicbridge.music.isFavorite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class TrackFavoriteMutationControllerTest {

    private fun sampleTrack(id: String = "t1", favorite: Boolean = true) = MusicTrack(
        ratingKey = id,
        title = "Track $id",
        streamUrl = "https://example.org/tracks/$id/stream",
        partKey = "part-$id",
        durationMillis = 200_000L,
        userRating = if (favorite) 10f else null,
        sourceId = "s1",
    )

    @Test
    fun serializedRemoteWritesGuaranteeFinalServerOrderAndCoalesceIntermediateFlips() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val memoryStates = Collections.synchronizedList(mutableListOf<Boolean>())
            val persistedStates = Collections.synchronizedList(mutableListOf<Boolean>())
            val serverCommits = Collections.synchronizedList(mutableListOf<Boolean>())
            val inFlightRemoteCount = AtomicInteger(0)
            val maxConcurrentRemoteCount = AtomicInteger(0)
            val firstRemoteStarted = CompletableDeferred<Unit>()
            val releaseFirstRemote = CompletableDeferred<Unit>()
            val published = Collections.synchronizedList(mutableListOf<Pair<TrackFavoriteRequest, TrackFavoriteSyncOutcome>>())
            val done = CompletableDeferred<Unit>()

            val controller = TrackFavoriteMutationController(
                scope = scope,
                applyInMemory = { updated -> memoryStates += updated.isFavorite },
                persistLocal = { updated -> persistedStates += updated.isFavorite },
                syncRemote = { _, targetFavorite ->
                    val current = inFlightRemoteCount.incrementAndGet()
                    maxConcurrentRemoteCount.accumulateAndGet(current, ::maxOf)
                    try {
                        if (!targetFavorite) {
                            firstRemoteStarted.complete(Unit)
                            // Simulate server completing an accepted DELETE request before returning.
                            releaseFirstRemote.await()
                        }
                        serverCommits += targetFavorite
                    } finally {
                        inFlightRemoteCount.decrementAndGet()
                    }
                },
                onSyncResult = { req, outcome ->
                    published += (req to outcome)
                    done.complete(Unit)
                },
            )

            val original = sampleTrack("t1", favorite = true)
            controller.submit(original, targetFavorite = false, suppressActionMessage = true)
            withTimeout(2_000L) { firstRemoteStarted.await() }

            // Rapid flips while DELETE is already dispatched: should coalesce to final target = true
            // and wait for DELETE to finish before dispatching PUT.
            controller.submit(original, targetFavorite = true, suppressActionMessage = true)
            controller.submit(original, targetFavorite = false, suppressActionMessage = true)
            controller.submit(original, targetFavorite = true, suppressActionMessage = true)
            releaseFirstRemote.complete(Unit)

            withTimeout(2_000L) { done.await() }

            assertEquals(1, maxConcurrentRemoteCount.get())
            assertEquals(listOf(false, true), serverCommits.toList())
            assertEquals(listOf(false, true, false, true), memoryStates.toList())
            assertEquals(listOf(false, true), persistedStates.toList())
            assertEquals(1, published.size)
            assertTrue(published.single().first.targetFavorite)
            assertTrue(published.single().second.localResult.isSuccess)
            assertTrue(published.single().second.remoteResult.isSuccess)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun independentRemoteTimeoutCancellationFailsOnceWithoutInfiniteRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val remoteAttempts = AtomicInteger(0)
            val resultDeferred = CompletableDeferred<TrackFavoriteSyncOutcome>()

            val controller = TrackFavoriteMutationController(
                scope = scope,
                applyInMemory = {},
                persistLocal = {},
                syncRemote = { _, _ ->
                    remoteAttempts.incrementAndGet()
                    withTimeout(10L) {
                        delay(500L)
                    }
                },
                onSyncResult = { _, outcome ->
                    resultDeferred.complete(outcome)
                },
            )

            controller.submit(sampleTrack("t-timeout", favorite = true), targetFavorite = false)
            val outcome = withTimeout(2_000L) { resultDeferred.await() }
            delay(50L)

            assertEquals(1, remoteAttempts.get())
            assertTrue(outcome.localResult.isSuccess)
            assertTrue(outcome.remoteResult.isFailure)
            assertTrue(outcome.isLatestFeedback)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun localPersistenceFailureIsSurfacedInOutcomeEvenWhenRemoteSucceedsOrIsOffline() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val outcomeDeferred = CompletableDeferred<TrackFavoriteSyncOutcome>()
            val controller = TrackFavoriteMutationController(
                scope = scope,
                applyInMemory = {},
                persistLocal = { throw IOException("SQLite disk full") },
                syncRemote = { _, _ -> throw java.net.UnknownHostException("offline") },
                onSyncResult = { _, outcome -> outcomeDeferred.complete(outcome) },
            )

            controller.submit(sampleTrack("t-local-err", favorite = true), targetFavorite = false)
            val outcome = withTimeout(2_000L) { outcomeDeferred.await() }

            assertTrue(outcome.localResult.isFailure)
            assertTrue(outcome.remoteResult.isFailure)
            assertEquals("SQLite disk full", outcome.localResult.exceptionOrNull()?.message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun submitLocalOnlySerializesLocalWritesWithInteractiveMutationWithoutRemoteResend() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val localWrites = Collections.synchronizedList(mutableListOf<Boolean>())
            val remoteWrites = Collections.synchronizedList(mutableListOf<Boolean>())
            val firstLocalStarted = CompletableDeferred<Unit>()
            val releaseFirstLocal = CompletableDeferred<Unit>()
            val secondLocalDone = CompletableDeferred<Unit>()

            val controller = TrackFavoriteMutationController(
                scope = scope,
                applyInMemory = {},
                persistLocal = { updated ->
                    if (!updated.isFavorite) {
                        firstLocalStarted.complete(Unit)
                        releaseFirstLocal.await()
                    }
                    localWrites += updated.isFavorite
                    if (updated.isFavorite) {
                        secondLocalDone.complete(Unit)
                    }
                },
                syncRemote = { _, target ->
                    remoteWrites += target
                },
                onSyncResult = { _, _ -> },
            )

            val track = sampleTrack("t-ext", favorite = true)
            controller.submit(track, targetFavorite = false)
            withTimeout(2_000L) { firstLocalStarted.await() }

            // External update arrives while the first local write is still running:
            // must wait for first local write, persist true sequentially, and skip remote resend.
            controller.submitLocalOnly(track.copy(userRating = 10f))
            releaseFirstLocal.complete(Unit)

            withTimeout(2_000L) { secondLocalDone.await() }
            delay(50L)

            assertEquals(listOf(false, true), localWrites.toList())
            assertTrue(remoteWrites.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun remoteFailureDoesNotCancelPlainJobScopeAndSubsequentUndoStillSucceeds() = runBlocking {
        val scope = CoroutineScope(Job() + Dispatchers.Default)
        try {
            val results = Collections.synchronizedList(mutableListOf<Pair<Boolean, Boolean>>())
            val firstDone = CompletableDeferred<Unit>()
            val secondDone = CompletableDeferred<Unit>()
            val attempt = AtomicInteger(0)

            val controller = TrackFavoriteMutationController(
                scope = scope,
                applyInMemory = {},
                persistLocal = {},
                syncRemote = { _, targetFavorite ->
                    if (attempt.incrementAndGet() == 1) throw IOException("simulated error")
                    assertTrue(targetFavorite)
                },
                onSyncResult = { req, outcome ->
                    results += (req.targetFavorite to outcome.remoteResult.isSuccess)
                    if (results.size == 1) firstDone.complete(Unit)
                    if (results.size == 2) secondDone.complete(Unit)
                },
            )

            val track = sampleTrack("t2", favorite = true)
            controller.submit(track, targetFavorite = false, suppressActionMessage = true)
            withTimeout(2_000L) { firstDone.await() }

            controller.submit(track, targetFavorite = true, suppressActionMessage = false)
            withTimeout(2_000L) { secondDone.await() }

            assertEquals(listOf(false to false, true to true), results.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun crossTrackMutationsRunIndependentlyAndOnlyLatestPublishesSharedFeedback() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val holdFirst = CompletableDeferred<Unit>()
            val firstStarted = CompletableDeferred<Unit>()
            val secondResult = CompletableDeferred<Pair<TrackFavoriteRequest, TrackFavoriteSyncOutcome>>()
            val firstResult = CompletableDeferred<Pair<TrackFavoriteRequest, TrackFavoriteSyncOutcome>>()

            val controller = TrackFavoriteMutationController(
                scope = scope,
                applyInMemory = {},
                persistLocal = {},
                syncRemote = { track, _ ->
                    if (track.ratingKey == "t1") {
                        firstStarted.complete(Unit)
                        holdFirst.await()
                    }
                },
                onSyncResult = { req, outcome ->
                    if (req.track.ratingKey == "t2") secondResult.complete(req to outcome)
                    if (req.track.ratingKey == "t1") firstResult.complete(req to outcome)
                },
            )

            controller.submit(sampleTrack("t1", favorite = true), targetFavorite = false)
            withTimeout(2_000L) { firstStarted.await() }

            controller.submit(sampleTrack("t2", favorite = false), targetFavorite = true)
            val (secondReq, secondOutcome) = withTimeout(2_000L) { secondResult.await() }
            assertTrue(secondReq.targetFavorite)
            assertTrue(secondOutcome.isLatestFeedback)

            holdFirst.complete(Unit)
            val (firstReq, firstOutcome) = withTimeout(2_000L) { firstResult.await() }
            assertFalse(firstReq.targetFavorite)
            assertFalse(firstOutcome.isLatestFeedback)
        } finally {
            scope.cancel()
        }
    }
}
