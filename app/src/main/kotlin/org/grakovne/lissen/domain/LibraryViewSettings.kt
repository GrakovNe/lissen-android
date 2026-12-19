package org.grakovne.lissen.domain

import androidx.annotation.Keep
import com.squareup.moshi.JsonClass

@Keep
@JsonClass(generateAdapter = true)
data class LibraryViewSettings(
  val type: LibraryViewType = LibraryViewType.LIST,
)

@Keep
enum class LibraryViewType {
  LIST,
  GRID,
}
