package org.grakovne.lissen.ui.screens.player.composable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.TimerOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TimerComposableTest {
  @get:Rule
  val composeRule = createComposeRule()

  private fun showSheet(
    currentOption: TimerOption?,
    maxChapters: Int,
    onOptionSelected: (TimerOption?) -> Unit = {},
  ) {
    composeRule.setContent {
      TimerComposable(
        currentOption = currentOption,
        libraryType = LibraryType.LIBRARY,
        maxChapters = maxChapters,
        onOptionSelected = onOptionSelected,
        onDismissRequest = {},
      )
    }
    composeRule.waitUntilAtLeastOneExists(matcher = hasText("Sleep Timer"), timeoutMillis = WAIT_MS)
  }

  private fun assertButtonAbsent(text: String) {
    composeRule.onAllNodes(hasText(text) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertCountEquals(0)
  }

  private fun button(text: String) =
    composeRule.onNode(hasText(text) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

  @Test
  fun chaptersOptionShowsChapterPresetsAndNextChapterHeader() {
    val selected = mutableListOf<TimerOption?>()
    showSheet(ChaptersTimerOption(2), maxChapters = 18) { selected += it }

    composeRule.onNodeWithText("At the end of the next chapter").assertIsDisplayed()

    listOf("2", "3", "5", "7").forEach { button(it).assertIsDisplayed() }
    listOf("10", "15", "30", "60").forEach { assertButtonAbsent(it) }

    button("3").performClick()

    assertEquals(listOf(ChaptersTimerOption(3)), selected)
  }

  @Test
  fun openingTheSheetDoesNotReEmitAClampedChaptersOption() {
    val selected = mutableListOf<TimerOption?>()
    showSheet(ChaptersTimerOption(3), maxChapters = 2) { selected += it }

    composeRule.onNodeWithText("At the end of the next chapter").assertIsDisplayed()
    assertTrue("opening the sheet must not rewrite the stored option", selected.isEmpty())
  }

  @Test
  fun singleChapterShowsCurrentChapterHeader() {
    showSheet(ChaptersTimerOption(1), maxChapters = 18)

    composeRule.onNodeWithText("At the end of the chapter").assertIsDisplayed()
  }

  @Test
  fun threeChaptersShowsAfterChaptersHeader() {
    showSheet(ChaptersTimerOption(3), maxChapters = 18)

    composeRule.onNodeWithText("After 3 chapters").assertIsDisplayed()
  }

  @Test
  fun durationOptionShowsDurationPresets() {
    val selected = mutableListOf<TimerOption?>()
    showSheet(DurationTimerOption(15), maxChapters = 18) { selected += it }

    composeRule.onNodeWithText("15 minutes").assertIsDisplayed()

    listOf("10", "15", "30", "60").forEach { button(it).assertIsDisplayed() }
    listOf("2", "3", "5", "7").forEach { assertButtonAbsent(it) }

    button("30").performClick()

    assertTrue(selected.single() is DurationTimerOption && (selected.single() as DurationTimerOption).duration == 30)
  }

  @Test
  fun disabledOptionShowsDurationPresets() {
    showSheet(null, maxChapters = 18)

    composeRule.onNodeWithText("Disabled").assertIsDisplayed()
    listOf("10", "15", "30", "60").forEach { button(it).assertIsDisplayed() }
  }

  @Test
  fun chapterPresetsPastTheLastChapterAreDisabled() {
    showSheet(ChaptersTimerOption(1), maxChapters = 1)

    listOf("2", "3", "5", "7").forEach { button(it).assertIsNotEnabled() }
  }

  @Test
  fun chapterPresetsWithinTheRemainingChaptersAreEnabled() {
    showSheet(ChaptersTimerOption(2), maxChapters = 3)

    button("2").assertIsEnabled()
    button("3").assertIsEnabled()
    button("5").assertIsNotEnabled()
    button("7").assertIsNotEnabled()
  }

  private companion object {
    const val WAIT_MS = 10_000L
  }
}
