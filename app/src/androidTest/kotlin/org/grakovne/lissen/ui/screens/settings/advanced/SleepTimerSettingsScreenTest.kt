package org.grakovne.lissen.ui.screens.settings.advanced

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.TimerOption
import org.grakovne.lissen.viewmodel.PlaybackSettingsViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SleepTimerSettingsScreenTest {
  @get:Rule
  val composeRule = createComposeRule()

  private fun viewModelWith(defaultTimerOption: TimerOption?): PlaybackSettingsViewModel {
    val viewModel = mockk<PlaybackSettingsViewModel>(relaxed = true)
    every { viewModel.sleepTimerFade } returns MutableStateFlow(30)
    every { viewModel.defaultTimerOption } returns MutableStateFlow(defaultTimerOption)
    return viewModel
  }

  @Test
  fun timerSettingsScreen_showsDefaultTimerRowNextToFadeControls() {
    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModelWith(null),
        libraryType = LibraryType.LIBRARY,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("Fade out").assertIsDisplayed()
    composeRule.onNodeWithText("30 seconds").assertIsDisplayed()
    composeRule.onNodeWithText("Default sleep timer while playing").assertIsDisplayed()
    composeRule.onNodeWithText("Disabled").assertIsDisplayed()
  }

  @Test
  fun timerSettingsScreen_defaultTimerRowShowsStoredDuration() {
    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModelWith(DurationTimerOption(45)),
        libraryType = LibraryType.LIBRARY,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("Default sleep timer while playing").assertIsDisplayed()
    composeRule.onNodeWithText("45 minutes").assertIsDisplayed()
  }

  @Test
  fun timerSettingsScreen_defaultTimerRowShowsSingleChapterDescription() {
    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModelWith(ChaptersTimerOption(1)),
        libraryType = LibraryType.LIBRARY,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("At the end of the chapter").assertIsDisplayed()
  }

  @Test
  fun timerSettingsScreen_defaultTimerRowShowsNextChapterDescription() {
    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModelWith(ChaptersTimerOption(2)),
        libraryType = LibraryType.LIBRARY,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("At the end of the next chapter").assertIsDisplayed()
  }

  @Test
  fun timerSettingsScreen_defaultTimerRowShowsChapterCountDescription() {
    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModelWith(ChaptersTimerOption(3)),
        libraryType = LibraryType.LIBRARY,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("After 3 chapters").assertIsDisplayed()
  }

  @Test
  fun timerSettingsScreen_defaultTimerRowShowsEpisodeDescriptionsForPodcasts() {
    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModelWith(ChaptersTimerOption(3)),
        libraryType = LibraryType.PODCAST,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("After 3 episodes").assertIsDisplayed()
  }

  @Test
  fun timerSettingsScreen_pickingPresetInSheetSavesDefaultTimerOption() {
    val viewModel = viewModelWith(null)

    composeRule.setContent {
      SleepTimerSettingsScreenContent(
        viewModel = viewModel,
        libraryType = LibraryType.LIBRARY,
        onBack = {},
      )
    }

    composeRule.onNodeWithText("Default sleep timer while playing").performClick()

    composeRule.waitUntilAtLeastOneExists(
      matcher = hasText("Sleep Timer"),
      timeoutMillis = WAIT_MS,
    )

    composeRule
      .onNode(hasText("15") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
      .performClick()

    verify {
      viewModel.saveDefaultTimerOption(
        withArg { option -> assertTrue(option is DurationTimerOption && option.duration == 15) },
      )
    }
  }

  private companion object {
    const val WAIT_MS = 10_000L
  }
}
