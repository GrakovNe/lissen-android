package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MiniPlayerExpansionStateTest {
  @Test
  fun `dragging up raises progress from the drag start`() {
    assertEquals(0.5f, progressForDragOffset(0f, -500f, 1000f))
  }

  @Test
  fun `dragging down from expanded lowers progress`() {
    assertEquals(0.75f, progressForDragOffset(1f, 250f, 1000f))
  }

  @Test
  fun `progress clamps at both ends`() {
    assertEquals(1f, progressForDragOffset(0.9f, -5000f, 1000f))
    assertEquals(0f, progressForDragOffset(0.1f, 5000f, 1000f))
  }

  @Test
  fun `releases past half way expand even without a fling`() {
    assertTrue(shouldExpandOnRelease(0.51f, 0f, 600f))
    assertFalse(shouldExpandOnRelease(0.49f, 0f, 600f))
  }

  @Test
  fun `an upward fling expands from below half way`() {
    assertTrue(shouldExpandOnRelease(0.2f, -601f, 600f))
    assertFalse(shouldExpandOnRelease(0.2f, -599f, 600f))
  }

  @Test
  fun `fade curves stay zero before and one after their range`() {
    assertEquals(0f, fadeInAlpha(0.1f, 0.35f, 0.75f))
    assertEquals(1f, fadeInAlpha(0.9f, 0.35f, 0.75f))
    assertEquals(0.5f, fadeInAlpha(0.55f, 0.35f, 0.75f), 0.001f)
    assertEquals(1f, fadeOutAlpha(0f, 0f, 0.35f))
    assertEquals(0f, fadeOutAlpha(0.35f, 0f, 0.35f))
  }

  @Test
  fun `lerpDp interpolates between collapsed and expanded sizes`() {
    assertEquals(48f, lerpDp(48.dp, 240.dp, 0f).value, 0.001f)
    assertEquals(144f, lerpDp(48.dp, 240.dp, 0.5f).value, 0.001f)
    assertEquals(240f, lerpDp(48.dp, 240.dp, 1f).value, 0.001f)
  }
}
