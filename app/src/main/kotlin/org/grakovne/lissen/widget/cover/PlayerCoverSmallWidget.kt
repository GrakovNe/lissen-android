package org.grakovne.lissen.widget.cover

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode

class PlayerCoverSmallWidget : PlayerCoverWidget() {
  override val sizeMode = SizeMode.Responsive(setOf(DpSize(48.dp, 48.dp)))

  override val wholeTileToggles = true
}

class PlayerCoverSmallWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = PlayerCoverSmallWidget()
}
