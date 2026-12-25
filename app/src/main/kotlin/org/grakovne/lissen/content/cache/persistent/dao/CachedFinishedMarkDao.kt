package org.grakovne.lissen.content.cache.persistent.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import org.grakovne.lissen.content.cache.persistent.entity.CachedFinishedMarkEntity
import org.grakovne.lissen.domain.FinishedMarkSyncState

@Dao
interface CachedFinishedMarkDao {
  @Query("SELECT * FROM cached_finished_mark WHERE libraryItemId = :libraryItemId")
  suspend fun fetchByLibraryItemId(libraryItemId: String): CachedFinishedMarkEntity?

  /** A mark waits for the offline sessions of its book. */
  @Query(
    """
    SELECT libraryItemId
    FROM cached_finished_mark
    WHERE syncState != 'SYNCED'
      AND libraryItemId NOT IN (SELECT libraryItemId FROM offline_playback_session)
    """,
  )
  suspend fun fetchPendingIds(): List<String>

  @Query("SELECT libraryItemId FROM cached_finished_mark WHERE syncState != 'PENDING_DELETE'")
  suspend fun fetchMarkedIds(): List<String>

  /** The user's mark decides; without one, the latest known progress does. */
  @Query(
    """
    SELECT COALESCE(
      (SELECT syncState != 'PENDING_DELETE' FROM cached_finished_mark WHERE libraryItemId = :libraryItemId),
      (SELECT isFinished FROM media_progress WHERE bookId = :libraryItemId),
      0
    )
    """,
  )
  fun finishedFlow(libraryItemId: String): Flow<Boolean>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(mark: CachedFinishedMarkEntity)

  /** With [markedAt], a mark dropped and set again meanwhile is left alone. */
  @Query(
    """
    UPDATE cached_finished_mark
    SET syncState = :to
    WHERE libraryItemId = :libraryItemId
      AND syncState = :from
      AND (:markedAt IS NULL OR markedAt = :markedAt)
    """,
  )
  suspend fun updateSyncState(
    libraryItemId: String,
    from: FinishedMarkSyncState,
    to: FinishedMarkSyncState,
    markedAt: Long? = null,
  ): Int

  @Query("DELETE FROM cached_finished_mark WHERE libraryItemId = :libraryItemId AND syncState = :syncState")
  suspend fun delete(
    libraryItemId: String,
    syncState: FinishedMarkSyncState,
  ): Int

  @Query("DELETE FROM cached_finished_mark")
  suspend fun deleteAll()
}
