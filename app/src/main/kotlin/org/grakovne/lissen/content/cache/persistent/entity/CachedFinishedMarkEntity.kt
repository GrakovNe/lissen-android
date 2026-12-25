package org.grakovne.lissen.content.cache.persistent.entity

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.squareup.moshi.JsonClass
import org.grakovne.lissen.domain.FinishedMarkSyncState

@Keep
@JsonClass(generateAdapter = true)
@Entity(tableName = "cached_finished_mark")
data class CachedFinishedMarkEntity(
  @PrimaryKey val libraryItemId: String,
  val currentTime: Double,
  val duration: Double,
  val markedAt: Long,
  val syncState: FinishedMarkSyncState,
)
