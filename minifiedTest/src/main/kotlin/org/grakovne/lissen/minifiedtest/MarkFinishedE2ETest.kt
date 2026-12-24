package org.grakovne.lissen.minifiedtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiAutomatorTestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkFinishedE2ETest {
  @Test
  fun player_settings_markAsFinishedTogglesAndRestores() =
    loggedInApp {
      openFirstBook()
      clickUntil(By.res("playerSettingsButton"), By.text("Mark as finished"))

      val initial = finishedToggleChecked()
      clickElement(By.text("Mark as finished"))
      assertTrue("toggle should flip from $initial", awaitFinishedToggleChecked(initial.not()))
      clickElement(By.text("Mark as finished"))
      assertTrue("toggle should return to $initial", awaitFinishedToggleChecked(initial))
    }

  // The custom toggle does not surface its state in the accessibility tree, so read the
  // track colour from a screenshot: dark when on, surface-coloured when off.
  private fun UiAutomatorTestScope.finishedToggleChecked(): Boolean {
    val text = device.findObject(By.text("Mark as finished")) ?: return false
    val bitmap = device.takeScreenshot() ?: return false
    val x = text.visibleBounds.right + 30
    val y = text.visibleBounds.centerY()
    if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) return false

    val pixel = bitmap.getPixel(x, y)
    val luminance = android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel)
    return luminance < 3 * 128
  }

  private fun UiAutomatorTestScope.awaitFinishedToggleChecked(expected: Boolean): Boolean {
    val deadline = System.currentTimeMillis() + 45_000
    while (System.currentTimeMillis() < deadline) {
      try {
        if (finishedToggleChecked() == expected) return true
      } catch (_: StaleObjectException) {
      }
      Thread.sleep(300)
    }
    return false
  }
}
