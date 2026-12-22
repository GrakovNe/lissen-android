package org.grakovne.lissen.ui.components.slider

import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.TimerOption
import kotlin.math.roundToInt

// Pure mapping between TimerOption and the slider's internal value: negative values count
// chapters (-1 is the current chapter), 0 disables the timer, positive values are minutes.
internal object SleepTimerSliderMapping {
  const val MAX_MINUTES = 120
  const val FIRST_LABELED_MINUTE = 5

  sealed interface Label {
    data class Number(
      val value: Int,
    ) : Label

    data object Close : Label

    data object MusicNote : Label

    data object Clock : Label
  }

  fun range(maxChapters: Int): IntRange = -maxChapters.coerceAtLeast(1)..MAX_MINUTES

  fun toInternalValue(
    option: TimerOption?,
    maxChapters: Int,
  ): Int =
    when (option) {
      null -> 0
      is ChaptersTimerOption -> -option.chapters.coerceIn(1, maxChapters.coerceAtLeast(1))
      is DurationTimerOption -> option.duration.coerceIn(1, MAX_MINUTES)
    }

  fun toTimerOption(
    value: Float,
    maxChapters: Int,
  ): TimerOption? {
    val intValue = value.roundToInt().coerceIn(range(maxChapters))

    return when {
      intValue == 0 -> null
      intValue < 0 -> ChaptersTimerOption(-intValue)
      else -> DurationTimerOption(intValue)
    }
  }

  fun chapterSelected(current: Float): Boolean = current.roundToInt() < 0

  fun labeledIndexes(
    maxChapters: Int,
    chapterSelected: Boolean,
    atZero: Boolean = false,
  ): List<Int> =
    (
      if (chapterSelected) {
        (-maxChapters.coerceAtLeast(1)..-1).filter { it % FIRST_LABELED_MINUTE == 0 }
      } else {
        listOf(-1)
      }
    ) + 0 +
      (if (chapterSelected || atZero) listOf(1) else emptyList()) +
      (FIRST_LABELED_MINUTE..MAX_MINUTES step FIRST_LABELED_MINUTE)

  fun labelFor(
    index: Int,
    chapterSelected: Boolean,
    atZero: Boolean = false,
  ): Label =
    when {
      index == 0 -> Label.Close
      index < 0 && chapterSelected -> Label.Number(-index)
      index < 0 -> Label.MusicNote
      index == 1 && (chapterSelected || atZero) -> Label.Clock
      else -> Label.Number(index)
    }
}
