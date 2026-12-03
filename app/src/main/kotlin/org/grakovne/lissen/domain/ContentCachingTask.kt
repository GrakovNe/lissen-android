package org.grakovne.lissen.domain

import androidx.annotation.Keep
import java.io.Serializable

@Keep
data class ContentCachingTask(
  val itemId: String,
  val options: DownloadOption,
  val currentPosition: Double,
  val libraryType: LibraryType? = null,
  // set for a series download: its books are fetched one at a time and can be stopped together
  val seriesId: String? = null,
  val skipFinished: Boolean = false,
) : Serializable
