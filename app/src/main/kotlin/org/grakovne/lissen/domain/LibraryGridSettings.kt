package org.grakovne.lissen.domain

import androidx.annotation.Keep
import com.squareup.moshi.JsonClass

@Keep
@JsonClass(generateAdapter = true)
data class LibraryGridSettings(
  val enabled: Boolean = false,
  val columns: Int = 3,
  val showTitles: Boolean = true,
) {
  fun clamped(): LibraryGridSettings = copy(columns = columns.coerceIn(COLUMN_RANGE))

  companion object {
    val COLUMN_RANGE = 2..4
    val Default = LibraryGridSettings()
  }
}
