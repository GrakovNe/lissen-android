package org.grakovne.lissen.widget.cover

import androidx.glance.appwidget.SizeMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlayerCoverSmallWidgetTest {
  @Test
  fun `small widget renders at the exact cell size`() {
    assertEquals(SizeMode.Exact, PlayerCoverSmallWidget().sizeMode)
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
