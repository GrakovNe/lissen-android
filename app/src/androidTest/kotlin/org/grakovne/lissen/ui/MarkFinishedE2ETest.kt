package org.grakovne.lissen.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.grakovne.lissen.persistence.preferences.PreferencesReset
import org.grakovne.lissen.playback.MediaRepository
import org.grakovne.lissen.ui.activity.AppActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MarkFinishedE2ETest {
  @get:Rule(order = 0)
  val grantPermissionsRule: GrantPermissionRule =
    GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

  @get:Rule(order = 1)
  val hiltRule = HiltAndroidRule(this)

  @Inject
  lateinit var preferencesReset: PreferencesReset

  @Inject
  lateinit var mediaRepository: MediaRepository

  @Inject
  lateinit var playbackTeardown: PlaybackGraphTeardown

  @get:Rule(order = 2)
  val setupRule =
    object : ExternalResource() {
      override fun before() {
        hiltRule.inject()
        preferencesReset.clearAll()
        E2ESession.restore()
      }

      override fun after() {
        playbackTeardown.run()
      }
    }

  @get:Rule(order = 3)
  val composeRule = createAndroidComposeRule<AppActivity>()

  @Test
  fun togglingFinishedUpdatesPlayingBookAndRestoresInitialState() {
    composeRule.loginToLibrary()
    composeRule.waitUntilBookItemsExist()

    composeRule
      .onNodeWithTag("libraryGrid")
      .performScrollToNode(hasText(COPPER_BEECHES, substring = true))

    composeRule.onNodeWithText(COPPER_BEECHES, substring = true).performClick()

    composeRule.waitUntilAtLeastOneExists(hasTestTag("playerScreen"), TIMEOUT_MS)
    composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) { mediaRepository.isPlaybackReady.value }

    val book = mediaRepository.playingBook.value
    assertNotNull(book)
    val initial = book?.progress?.isFinished == true

    composeRule.onNodeWithTag("playerSettingsButton").performClick()
    composeRule.onNodeWithText("Mark as finished").assertIsDisplayed()

    composeRule.onNodeWithText("Mark as finished").performClick()
    composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
      mediaRepository.playingBook.value
        ?.progress
        ?.isFinished == initial.not()
    }

    composeRule.onNodeWithText("Mark as finished").performClick()
    composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
      mediaRepository.playingBook.value
        ?.progress
        ?.isFinished == initial
    }
    assertEquals(
      initial,
      mediaRepository.playingBook.value
        ?.progress
        ?.isFinished,
    )
  }

  private companion object {
    const val COPPER_BEECHES = "The Adventure of the Copper Beeches"
  }
}
