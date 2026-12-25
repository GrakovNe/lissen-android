package org.grakovne.lissen.channel.audiobookshelf.common.model

import androidx.annotation.Keep
import com.squareup.moshi.JsonClass

@Keep
@JsonClass(generateAdapter = true)
data class MediaProgressUpdateRequest(
  val isFinished: Boolean? = null,
  val finishedAt: Long? = null,
  val currentTime: Double? = null,
  val progress: Double? = null,
)
