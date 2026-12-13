package org.grakovne.lissen.widget.cover

import androidx.glance.appwidget.SizeMode

class PlayerCoverSmallWidget : PlayerCoverWidget() {
  override val sizeMode = SizeMode.Exact

  override val wholeTileToggles = true
}
