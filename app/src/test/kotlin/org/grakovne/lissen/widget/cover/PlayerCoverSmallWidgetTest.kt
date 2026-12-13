package org.grakovne.lissen.widget.cover

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.SizeMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlayerCoverSmallWidgetTest {
  @Test
  fun `small widget renders the one by one cell size`() {
    val sizes = (PlayerCoverSmallWidget().sizeMode as SizeMode.Responsive).sizes

    assertEquals(setOf(DpSize(48.dp, 48.dp)), sizes)
  }

  @Test
  fun `small widget toggles playback from the whole tile`() {
    assertTrue(PlayerCoverSmallWidget().wholeTileToggles)
  }

  @Test
  fun `regular cover widget keeps the app launch on the tile background`() {
    assertFalse(PlayerCoverWidget().wholeTileToggles)
  }
}
