package org.grakovne.lissen.ui.components.slider

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.TimerOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SleepTimerSliderTest {
  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun openingTheSliderEmitsNothing() {
    val selected = mutableListOf<TimerOption?>()
    composeRule.setContent {
      SleepTimerSlider(
        context = LocalContext.current,
        libraryType = LibraryType.LIBRARY,
        option = null,
        maxChapters = 18,
        onUpdate = { selected += it },
      )
    }
    composeRule.waitForIdle()

    assertTrue("opening the slider must not re-emit its current value", selected.isEmpty())
  }

  @Test
  fun draggingOutAndBackToZeroEmitsTheDisabledOptionAgain() {
    var option by mutableStateOf<TimerOption?>(null)
    val selected = mutableListOf<TimerOption?>()
    composeRule.setContent {
      Box(Modifier.fillMaxWidth()) {
        SleepTimerSlider(
          context = LocalContext.current,
          libraryType = LibraryType.LIBRARY,
          option = option,
          maxChapters = 18,
          modifier = Modifier.fillMaxWidth(),
          onUpdate = {
            selected += it
            option = it
          },
        )
      }
    }
    composeRule.waitForIdle()

    val slider = composeRule.onNodeWithTag("sleepTimerSlider")
    slider.assertIsDisplayed()
    val bounds = slider.fetchSemanticsNode().boundsInRoot
    val trackY = bounds.top + bounds.height * 0.78f
    val left = Offset(bounds.left + bounds.width * 0.35f, trackY)
    val right = Offset(bounds.left + bounds.width * 0.65f, trackY)

    fun drag(
      from: Offset,
      step: Float,
      moves: Int = 20,
    ) {
      slider.performTouchInput {
        down(from)
        repeat(moves) {
          moveBy(Offset(step, 0f))
          advanceEventTime(100L)
        }
        up()
      }
    }

    // finger left in short steps: the value rises into the minutes half
    var reachedMinutes = false
    repeat(3) {
      drag(right, step = -5f)
      reachedMinutes =
        runCatching { composeRule.waitUntil(timeoutMillis = WAIT_MS) { selected.any { it is DurationTimerOption } } }.isSuccess
      if (reachedMinutes) return@repeat
    }
    if (!reachedMinutes) {
      throw AssertionError("expected a minutes emission, got $selected")
    }

    // finger right back to zero in short steps, repeatedly if it overshot into chapters;
    // wait for the decay to settle before reading the last emission (zero is passed through)
    var reachedZero = false
    repeat(8) {
      drag(left, step = 5f)
      composeRule.waitForIdle()
      if (selected.lastOrNull() == null) {
        reachedZero = true
        return@repeat
      }
    }
    if (!reachedZero) {
      throw AssertionError("expected the last emission to be null, got $selected")
    }
  }

  private companion object {
    const val WAIT_MS = 10_000L
  }
}
