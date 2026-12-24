package org.grakovne.lissen.ui.components

import android.content.Context
import org.grakovne.lissen.R
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.TimerOption

internal fun TimerOption?.timerOptionText(
  context: Context,
  libraryType: LibraryType,
): String =
  when (this) {
    null -> {
      context.getString(R.string.timer_option_disabled)
    }

    is DurationTimerOption -> {
      context.resources.getQuantityString(R.plurals.timer_option_after_time, duration, duration)
    }

    is ChaptersTimerOption -> {
      when (chapters) {
        1 -> {
          when (libraryType) {
            LibraryType.LIBRARY -> context.getString(R.string.timer_option_after_current_chapter)
            LibraryType.PODCAST -> context.getString(R.string.timer_option_after_current_episode)
          }
        }

        2 -> {
          when (libraryType) {
            LibraryType.LIBRARY -> context.getString(R.string.timer_option_after_next_chapter)
            LibraryType.PODCAST -> context.getString(R.string.timer_option_after_next_episode)
          }
        }

        else -> {
          when (libraryType) {
            LibraryType.LIBRARY -> context.resources.getQuantityString(R.plurals.timer_option_after_chapters, chapters, chapters)
            LibraryType.PODCAST -> context.resources.getQuantityString(R.plurals.timer_option_after_episodes, chapters, chapters)
          }
        }
      }
    }
  }
