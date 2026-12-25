package org.grakovne.lissen.content.cache.temporary

import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfChannelProvider
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.FinishedMark
import org.grakovne.lissen.domain.FinishedMarkSyncState
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

@Singleton
class CachedFinishedMarkProvider
  @Inject
  constructor(
    private val channelProvider: AudiobookshelfChannelProvider,
    private val localCacheRepository: LocalCacheRepository,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // a mark and a progress sync of one book undo each other on the server, so they never run at the same time;
    // never cleaned up: a lock is tiny, and there are at most as many as books synced since the start
    private val serverAccess = ConcurrentHashMap<String, Mutex>()

    // marks a sync has dropped on the server: bringing them back changes nothing for the user
    private val restored = ConcurrentHashMap.newKeySet<String>()

    private val _changes = MutableStateFlow(0L)

    /** Grows when the user changes a mark, here or elsewhere, and once more when a change made here reaches the server. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun finishedFlow(libraryItemId: String): Flow<Boolean> = localCacheRepository.finishedFlow(libraryItemId)

    suspend fun setFinished(
      item: DetailedItem,
      finished: Boolean,
      totalPosition: Double,
    ) {
      Timber.d("Setting finished=$finished (local-first) for ${item.id} at position=${totalPosition.toInt()}s")
      localCacheRepository.setFinished(item, finished, totalPosition)
      restored.remove(item.id)
      _changes.update { it + 1 }

      uploadAsync(item.id)
    }

    /** Uploads a pending mark, or else takes over what the server knows. */
    suspend fun refresh(libraryItemId: String) =
      exclusively(libraryItemId) {
        upload(libraryItemId).foldAsync(
          onSuccess = { adoptServerState(libraryItemId) },
          onFailure = { /* keep the mark pending so it is retried */ },
        )
      }

    suspend fun uploadPending(): List<OperationError> =
      localCacheRepository
        .fetchPendingFinishedMarks()
        .mapNotNull { id ->
          exclusively(id) { upload(id) }
            .fold(onSuccess = { null }, onFailure = { it.code })
        }

    /** The server drops the mark when [sync] moves the position, so the mark is uploaded again after it. */
    suspend fun <T> keepingMark(
      libraryItemId: String,
      sync: suspend () -> OperationResult<T>,
    ): OperationResult<T> =
      exclusively(libraryItemId) {
        expectReset(libraryItemId)

        // a sync cancelled by a switch to another book may have reached the server too; a failed one
        // is about to become an offline session, which has to reach the server before the mark
        var delivered = true
        try {
          sync().also { delivered = it is OperationResult.Success }
        } finally {
          if (delivered) uploadAsync(libraryItemId)
        }
      }

    /** Without the mark on the server, [uploadPending] is to bring it back. */
    suspend fun expectReset(libraryItemId: String) {
      val reset =
        localCacheRepository.updateFinishedMark(
          libraryItemId = libraryItemId,
          from = FinishedMarkSyncState.SYNCED,
          to = FinishedMarkSyncState.PENDING_CREATE,
        )

      if (reset) restored.add(libraryItemId)
    }

    private fun uploadAsync(libraryItemId: String) {
      scope.launch { exclusively(libraryItemId) { upload(libraryItemId) } }
    }

    private suspend fun <T> exclusively(
      libraryItemId: String,
      action: suspend () -> T,
    ): T = serverAccess.computeIfAbsent(libraryItemId) { Mutex() }.withLock { action() }

    private suspend fun upload(libraryItemId: String): OperationResult<Unit> {
      // the server ignores the position of a session older than its last change of the progress
      if (localCacheRepository.hasOfflineSessions(libraryItemId)) {
        return OperationResult.Error(OperationError.InternalError, "offline sessions go first")
      }

      val mark = localCacheRepository.fetchFinishedMark(libraryItemId) ?: return OperationResult.Success(Unit)
      val channel = channelProvider.provideMediaChannel(LibraryType.LIBRARY)

      return when (mark.syncState) {
        FinishedMarkSyncState.SYNCED -> {
          OperationResult.Success(Unit)
        }

        FinishedMarkSyncState.PENDING_CREATE -> {
          channel
            .createFinishedMark(libraryItemId, mark.markedAt)
            .map {
              val synced =
                localCacheRepository.updateFinishedMark(
                  libraryItemId = libraryItemId,
                  from = mark.syncState,
                  to = FinishedMarkSyncState.SYNCED,
                  markedAt = mark.markedAt,
                )

              if (synced && !restored.remove(libraryItemId)) _changes.update { it + 1 }
            }
        }

        FinishedMarkSyncState.PENDING_DELETE -> {
          channel
            .fetchProgress(libraryItemId)
            .flatMap { dropOnServer(mark, it) }
            .map { _changes.update { it + 1 } }
        }
      }
    }

    private suspend fun dropOnServer(
      mark: FinishedMark,
      serverProgress: MediaProgress?,
    ): OperationResult<Unit> {
      val localProgress = localCacheRepository.fetchPlayingItemProgress(mark.libraryItemId)

      // listened to elsewhere since: the server has dropped the mark itself and knows a newer position
      if (serverProgress != null && serverProgress.isResumedAfter(localProgress)) {
        localCacheRepository.dropFinishedMark(mark.libraryItemId, mark.syncState)
        localCacheRepository.adoptProgress(mark.libraryItemId, serverProgress)
        return OperationResult.Success(Unit)
      }

      return channelProvider
        .provideMediaChannel(LibraryType.LIBRARY)
        .dropFinishedMark(
          libraryItemId = mark.libraryItemId,
          currentTime = localProgress?.currentTime ?: mark.currentTime,
          duration = mark.duration,
        ).map { localCacheRepository.dropFinishedMark(mark.libraryItemId, mark.syncState) }
    }

    // position 0 is what a drop interrupted halfway leaves on the server
    private fun MediaProgress.isResumedAfter(local: MediaProgress?) =
      !isFinished && currentTime > 0 && lastUpdate > (local?.lastUpdate ?: 0)

    private suspend fun adoptServerState(libraryItemId: String) =
      channelProvider
        .provideMediaChannel(LibraryType.LIBRARY)
        .fetchProgress(libraryItemId)
        .foldAsync(
          onSuccess = { progress ->
            val droppedElsewhere =
              progress?.isFinished != true &&
                localCacheRepository.dropFinishedMark(libraryItemId, FinishedMarkSyncState.SYNCED)

            localCacheRepository.adoptProgress(libraryItemId, progress)
            if (droppedElsewhere) _changes.update { it + 1 }
          },
          onFailure = { },
        )
  }
