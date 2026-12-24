package org.grakovne.lissen.ui.components.slider

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.TimerOption
import org.grakovne.lissen.ui.components.timerOptionText
import kotlin.math.roundToInt

@Composable
fun SleepTimerSlider(
  context: Context,
  libraryType: LibraryType,
  option: TimerOption?,
  maxChapters: Int,
  modifier: Modifier = Modifier,
  onUpdate: (TimerOption?) -> Unit,
) {
  val internalValue = SleepTimerSliderMapping.toInternalValue(option, maxChapters)
  val range = SleepTimerSliderMapping.range(maxChapters)
  val floatRange = range.first.toFloat()..range.last.toFloat()

  // the half the user is dragging in, so labels flip while dragging, before the parent
  // recomposes with the new option
  var sliderValue by remember { mutableFloatStateOf(internalValue.toFloat()) }
  LaunchedEffect(option, maxChapters) { sliderValue = internalValue.toFloat() }
  // CommonSlider keeps the first onUpdate lambda it was created with, so the value it
  // re-emits on entry must be compared against the latest one, not the captured one
  val currentInternalValue by rememberUpdatedState(internalValue)

  val currentIndex = sliderValue.roundToInt()
  val chapterSelected = SleepTimerSliderMapping.chapterSelected(sliderValue)

  CommonSlider(
    internalValue = internalValue,
    range = range,
    formatHeader = { value ->
      SleepTimerSliderMapping
        .toTimerOption(value.coerceIn(floatRange), maxChapters)
        .timerOptionText(context, libraryType)
    },
    formatIndex = { index -> SleepTimerSliderMapping.labelFor(index, chapterSelected, atZero = currentIndex == 0).toAny() },
    modifier = modifier.testTag("sleepTimerSlider"),
    labeledIndexes = SleepTimerSliderMapping.labeledIndexes(maxChapters, chapterSelected, atZero = currentIndex == 0),
    onUpdate = { value ->
      sliderValue = value.coerceIn(floatRange)
      // CommonSlider re-emits its current value on entry; forwarding it would re-arm the
      // timer from the current chapter (and clamp a stored count past maxChapters)
      if (sliderValue.roundToInt() != currentInternalValue) {
        onUpdate(SleepTimerSliderMapping.toTimerOption(sliderValue, maxChapters))
      }
    },
  )
}

private fun SleepTimerSliderMapping.Label.toAny(): Any =
  when (this) {
    is SleepTimerSliderMapping.Label.Number -> value
    SleepTimerSliderMapping.Label.Close -> Icons.Outlined.Close
    SleepTimerSliderMapping.Label.MusicNote -> Icons.Outlined.MusicNote
    SleepTimerSliderMapping.Label.Clock -> Icons.Outlined.Timer
  }
