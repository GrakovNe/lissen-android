package org.grakovne.lissen.domain

import androidx.annotation.Keep

@Keep
enum class FinishedMarkSyncState {
  SYNCED,
  PENDING_CREATE,
  PENDING_DELETE,
}
