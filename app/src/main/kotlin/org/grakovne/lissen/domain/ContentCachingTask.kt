package org.grakovne.lissen.domain

import androidx.annotation.Keep
import java.io.Serializable

@Keep
data class ContentCachingTask(
  val itemId: String,
  val options: DownloadOption,
  val currentPosition: Double,
  val libraryType: LibraryType? = null,
  val sequential: Boolean = false,
  val seriesId: String? = null,
) : Serializable
