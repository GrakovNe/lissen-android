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

@Singleton
class CachedFinishedMarkProvider
  @Inject
  constructor(
    private val channelProvider: AudiobookshelfChannelProvider,
    private val localCacheRepository: LocalCacheRepository,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // a mark and a progress sync undo each other on the server, so they never run at the same time
    private val serverAccess = Mutex()

    fun finishedFlow(libraryItemId: String): Flow<Boolean> = localCacheRepository.finishedFlow(libraryItemId)

    suspend fun setFinished(
      item: DetailedItem,
      finished: Boolean,
      totalPosition: Double,
    ) {
      Timber.d("Setting finished=$finished (local-first) for ${item.id} at position=${totalPosition.toInt()}s")
      localCacheRepository.setFinished(item, finished, totalPosition)

      scope.launch { serverAccess.withLock { upload(item.id) } }
    }

    /** Uploads a pending mark, or else takes over what the server knows. */
    suspend fun refresh(libraryItemId: String) =
      serverAccess.withLock {
        upload(libraryItemId).foldAsync(
          onSuccess = { adoptServerState(libraryItemId) },
          onFailure = { /* keep the mark pending so it is retried */ },
        )
      }

    suspend fun uploadPending(): List<OperationError> =
      localCacheRepository
        .fetchPendingFinishedMarks()
        .mapNotNull { id ->
          serverAccess
            .withLock { upload(id) }
            .fold(onSuccess = { null }, onFailure = { it.code })
        }

    /** The server drops the mark when [sync] moves the position, so the mark is uploaded again after it. */
    suspend fun <T> keepingMarks(
      libraryItemIds: Set<String>,
      sync: suspend () -> OperationResult<T>,
    ): OperationResult<T> =
      serverAccess.withLock {
        libraryItemIds.forEach {
          localCacheRepository.updateFinishedMark(it, from = FinishedMarkSyncState.SYNCED, to = FinishedMarkSyncState.PENDING_CREATE)
        }

        sync().also { result ->
          if (result is OperationResult.Success) libraryItemIds.forEach { upload(it) }
        }
      }

    private suspend fun upload(libraryItemId: String): OperationResult<Unit> {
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
              currentTime = localCacheRepository.fetchPlayingItemProgress(libraryItemId)?.currentTime ?: 0.0,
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

            progress?.let { localCacheRepository.adoptProgress(libraryItemId, it) }
          },
          onFailure = { },
        )
  }
