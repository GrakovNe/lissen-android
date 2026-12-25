package org.grakovne.lissen.content.cache.temporary

import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfChannelProvider
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.FinishedMarkSyncState
import org.grakovne.lissen.domain.LibraryType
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

    // a mark and a progress sync of one book undo each other on the server, so they never run at the same time
    private val serverAccess = ConcurrentHashMap<String, Mutex>()

    fun finishedFlow(libraryItemId: String): Flow<Boolean> = localCacheRepository.finishedFlow(libraryItemId)

    suspend fun setFinished(
      item: DetailedItem,
      finished: Boolean,
      totalPosition: Double,
    ) {
      Timber.d("Setting finished=$finished (local-first) for ${item.id} at position=${totalPosition.toInt()}s")
      localCacheRepository.setFinished(item, finished, totalPosition)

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

        // a sync cancelled by a switch to another book may have reached the server too
        var delivered = true
        try {
          sync().also { delivered = it is OperationResult.Success }
        } finally {
          if (delivered) uploadAsync(libraryItemId)
        }
      }

    /** Without the mark on the server, [uploadPending] is to bring it back. */
    suspend fun expectReset(libraryItemId: String) =
      localCacheRepository.updateFinishedMark(
        libraryItemId = libraryItemId,
        from = FinishedMarkSyncState.SYNCED,
        to = FinishedMarkSyncState.PENDING_CREATE,
      )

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
            .createFinishedMark(libraryItemId)
            .map { localCacheRepository.updateFinishedMark(libraryItemId, from = mark.syncState, to = FinishedMarkSyncState.SYNCED) }
        }

        FinishedMarkSyncState.PENDING_DELETE -> {
          channel
            .dropFinishedMark(
              libraryItemId = libraryItemId,
              currentTime = localCacheRepository.fetchPlayingItemProgress(libraryItemId)?.currentTime ?: mark.currentTime,
              duration = mark.duration,
            ).map { localCacheRepository.dropFinishedMark(libraryItemId, mark.syncState) }
        }
      }
    }

    private suspend fun adoptServerState(libraryItemId: String) =
      channelProvider
        .provideMediaChannel(LibraryType.LIBRARY)
        .fetchProgress(libraryItemId)
        .foldAsync(
          onSuccess = { progress ->
            if (progress?.isFinished != true) {
              localCacheRepository.dropFinishedMark(libraryItemId, FinishedMarkSyncState.SYNCED)
            }

            localCacheRepository.adoptProgress(libraryItemId, progress)
          },
          onFailure = { },
        )
  }
