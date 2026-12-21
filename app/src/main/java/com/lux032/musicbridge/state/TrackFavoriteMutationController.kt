package com.lux032.musicbridge

import com.lux032.musicbridge.music.MusicTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TrackFavoriteRequest(
    val track: MusicTrack,
    val targetFavorite: Boolean,
    val suppressActionMessage: Boolean,
    val syncToRemote: Boolean,
    val generation: Long,
)

internal data class TrackFavoriteSyncOutcome(
    val localResult: Result<Unit>,
    val remoteResult: Result<Unit>,
    val isLatestFeedback: Boolean,
)

/**
 * Serializes per-track favorite mutations so:
 * 1. Already-dispatched remote writes complete before any newer remote write for the same track
 *    begins, guaranteeing final server order matches the user's latest intent (while coalescing
 *    intermediate rapid flips before dispatch).
 * 2. Local SQLite writes from both interactive mutations and external updates share the same
 *    per-track sequential queue, and local persistence errors are surfaced rather than swallowed.
 * 3. Cross-track feedback ordering prevents a slow older mutation from overwriting newer status
 *    messages.
 */
internal class TrackFavoriteMutationController(
    private val scope: CoroutineScope,
    private val applyInMemory: (MusicTrack) -> Unit,
    private val persistLocal: suspend (MusicTrack) -> Unit,
    private val syncRemote: suspend (MusicTrack, Boolean) -> Unit,
    private val onSyncResult: (TrackFavoriteRequest, TrackFavoriteSyncOutcome) -> Unit,
) {
    private val lock = Any()
    private var nextGeneration = 0L
    private var latestFeedbackGeneration = 0L
    private val latestDesired = mutableMapOf<String, TrackFavoriteRequest>()
    private val workerJobs = mutableMapOf<String, Job>()

    fun submit(
        track: MusicTrack,
        targetFavorite: Boolean,
        suppressActionMessage: Boolean = false,
    ) {
        val updatedTrack = track.copy(userRating = if (targetFavorite) 10f else null)
        enqueue(
            updatedTrack = updatedTrack,
            targetFavorite = targetFavorite,
            suppressActionMessage = suppressActionMessage,
            syncToRemote = true,
        )
    }

    /**
     * Applies an externally synchronized track update in memory and routes its SQLite write
     * through the same per-track sequential worker without re-sending it to the server.
     */
    fun submitLocalOnly(updatedTrack: MusicTrack) {
        enqueue(
            updatedTrack = updatedTrack,
            targetFavorite = (updatedTrack.userRating ?: 0f) > 0f,
            suppressActionMessage = true,
            syncToRemote = false,
        )
    }

    private fun enqueue(
        updatedTrack: MusicTrack,
        targetFavorite: Boolean,
        suppressActionMessage: Boolean,
        syncToRemote: Boolean,
    ) {
        val key = "${updatedTrack.sourceId}:${updatedTrack.ratingKey}"
        applyInMemory(updatedTrack)

        synchronized(lock) {
            val generation = ++nextGeneration
            if (syncToRemote && !suppressActionMessage) {
                latestFeedbackGeneration = generation
            }
            latestDesired[key] = TrackFavoriteRequest(
                track = updatedTrack,
                targetFavorite = targetFavorite,
                suppressActionMessage = suppressActionMessage,
                syncToRemote = syncToRemote,
                generation = generation,
            )
            if (workerJobs[key]?.isActive != true) {
                workerJobs[key] = scope.launch { runWorker(key) }
            }
        }
    }

    private suspend fun runWorker(key: String) {
        val selfJob = currentCoroutineContext()[Job]
        try {
            while (true) {
                val request = synchronized(lock) { latestDesired[key] } ?: return

                val localResult = withContext(NonCancellable) {
                    runCatching { persistLocal(request.track) }
                }

                // Coalesce: if a newer intent arrived during local persistence, move straight to
                // the latest intent before dispatching a stale remote write.
                val supersededBeforeRemote = synchronized(lock) {
                    latestDesired[key]?.generation != request.generation
                }
                if (supersededBeforeRemote) continue

                val remoteResult = if (request.syncToRemote) {
                    try {
                        syncRemote(request.track, request.targetFavorite)
                        Result.success(Unit)
                    } catch (cancel: CancellationException) {
                        // Propagate worker/scope cancellation; treat independent remote
                        // cancellation (e.g. TimeoutCancellationException) as a failed attempt
                        // instead of retrying forever.
                        currentCoroutineContext().ensureActive()
                        Result.failure(cancel)
                    } catch (error: Throwable) {
                        Result.failure(error)
                    }
                } else {
                    Result.success(Unit)
                }

                val publishDecision = synchronized(lock) {
                    if (latestDesired[key]?.generation == request.generation) {
                        latestDesired.remove(key)
                        if (workerJobs[key] === selfJob) {
                            workerJobs.remove(key)
                        }
                        val isLatestFeedback = request.syncToRemote &&
                            !request.suppressActionMessage &&
                            request.generation == latestFeedbackGeneration
                        true to isLatestFeedback
                    } else {
                        // A newer intent arrived while the remote write was in flight; loop now
                        // that the older write has finished so server ordering stays deterministic.
                        false to false
                    }
                }
                if (publishDecision.first) {
                    if (request.syncToRemote || localResult.isFailure) {
                        onSyncResult(
                            request,
                            TrackFavoriteSyncOutcome(
                                localResult = localResult,
                                remoteResult = remoteResult,
                                isLatestFeedback = publishDecision.second,
                            ),
                        )
                    }
                    return
                }
            }
        } finally {
            synchronized(lock) {
                if (workerJobs[key] === selfJob) {
                    workerJobs.remove(key)
                }
            }
        }
    }
}
