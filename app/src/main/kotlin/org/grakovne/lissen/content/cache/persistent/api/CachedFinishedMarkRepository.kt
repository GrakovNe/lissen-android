package org.grakovne.lissen.content.cache.persistent.api

import kotlinx.coroutines.flow.Flow
import org.grakovne.lissen.content.cache.persistent.dao.CachedFinishedMarkDao
import org.grakovne.lissen.content.cache.persistent.entity.CachedFinishedMarkEntity
import org.grakovne.lissen.domain.FinishedMark
import org.grakovne.lissen.domain.FinishedMarkSyncState
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CachedFinishedMarkRepository
  @Inject
  constructor(
    private val dao: CachedFinishedMarkDao,
  ) {
    fun finishedFlow(libraryItemId: String): Flow<Boolean> = dao.finishedFlow(libraryItemId)

    suspend fun fetchMark(libraryItemId: String): FinishedMark? =
      dao
        .fetchByLibraryItemId(libraryItemId)
        ?.let {
          FinishedMark(
            libraryItemId = it.libraryItemId,
            currentTime = it.currentTime,
            duration = it.duration,
            syncState = it.syncState,
          )
        }

    suspend fun fetchPendingIds(): List<String> = dao.fetchPendingIds()

    suspend fun upsertMark(mark: FinishedMark) {
      dao.upsert(
        CachedFinishedMarkEntity(
          libraryItemId = mark.libraryItemId,
          currentTime = mark.currentTime,
          duration = mark.duration,
          syncState = mark.syncState,
        ),
      )
    }

    suspend fun updateSyncState(
      libraryItemId: String,
      from: FinishedMarkSyncState,
      to: FinishedMarkSyncState,
    ) = dao.updateSyncState(libraryItemId = libraryItemId, from = from, to = to)

    suspend fun deleteMark(
      libraryItemId: String,
      syncState: FinishedMarkSyncState,
    ): Boolean = dao.delete(libraryItemId, syncState) > 0

    suspend fun dropAll() = dao.deleteAll()
  }
