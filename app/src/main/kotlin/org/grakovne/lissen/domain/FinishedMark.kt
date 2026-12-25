package org.grakovne.lissen.domain

/** The user's own mark on a book. A book finished by listening has none. */
data class FinishedMark(
  val libraryItemId: String,
  val duration: Double,
  val syncState: FinishedMarkSyncState,
)
