package org.grakovne.lissen.domain

/**
 * The user's own mark on a book. A book finished by listening has none.
 *
 * [markedAt] is when the user tapped the toggle, in epoch milliseconds. It is the finish date on
 * the server, so every upload of the same mark sends the same one.
 */
data class FinishedMark(
  val libraryItemId: String,
  val currentTime: Double,
  val duration: Double,
  val markedAt: Long,
  val syncState: FinishedMarkSyncState,
)
