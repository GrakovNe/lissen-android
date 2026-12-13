package org.grakovne.lissen.widget.cover

import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode

class PlayerCoverSmallWidget : PlayerCoverWidget() {
  override val sizeMode = SizeMode.Exact

  override val wholeTileToggles = true
}

class PlayerCoverSmallWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = PlayerCoverSmallWidget()
}
