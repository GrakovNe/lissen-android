package org.grakovne.lissen.ui.screens.player.composable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.mockk.mockk
import org.grakovne.lissen.R
import org.grakovne.lissen.playback.autoskip.AutoSkipConfiguration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerSettingsComposableTest {
  @get:Rule
  val composeRule = createComposeRule()

  private val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.player_settings_mark_finished)

  private var finished by mutableStateOf(false)
  private val changes = mutableListOf<Boolean>()

  @Test
  fun theToggleReportsTheOppositeStateAndKeepsItsLabel() {
    show(finishedVisible = true)

    composeRule.onNodeWithTag(TOGGLE).assertTextEquals(label).performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag(TOGGLE).assertTextEquals(label).performClick()
    composeRule.waitForIdle()

    assertEquals(listOf(true, false), changes)
    composeRule.onNodeWithTag(TOGGLE).assertTextEquals(label)
  }

  @Test
  fun aPodcastHasNoToggle() {
    show(finishedVisible = false)

    composeRule.onNodeWithTag("playerSettingsSheet").assertExists()
    composeRule.onAllNodesWithTag(TOGGLE).assertCountEquals(0)
  }

  private fun show(finishedVisible: Boolean) =
    composeRule.setContent {
      PlayerSettingsComposable(
        ordering = null,
        orderingVisible = false,
        orderingEnabled = false,
        onOrderingChanged = {},
        autoSkip = AutoSkipConfiguration.disabled,
        onAutoSkipChanged = {},
        finished = finished,
        finishedVisible = finishedVisible,
        onFinishedChanged = {
          changes.add(it)
          finished = it
        },
        onDismissRequest = {},
        navController = mockk(relaxed = true),
      )
    }

  private companion object {
    private const val TOGGLE = "markFinishedToggle"
  }
}
