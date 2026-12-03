package org.grakovne.lissen.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.content.cache.persistent.CachingSessionRegistry
import org.grakovne.lissen.content.cache.persistent.ContentCachingManager
import org.grakovne.lissen.persistence.preferences.PreferencesReset
import org.grakovne.lissen.playback.MediaRepository
import org.grakovne.lissen.ui.activity.AppActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import javax.inject.Inject

/** Needs a server with a series; the demo server's "The Adventures of Sherlock Holmes" has three books. */
@OptIn(ExperimentalTestApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class SeriesDownloadE2ETest {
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

  @Inject
  lateinit var registry: CachingSessionRegistry

  @Inject
  lateinit var contentCachingManager: ContentCachingManager

  @get:Rule(order = 2)
  val setupRule =
    object : ExternalResource() {
      override fun before() {
        hiltRule.inject()
        preferencesReset.clearAll()
        E2ESession.restore()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
          mediaRepository.clearPlayingBook()
        }
      }

      override fun after() {
        playbackTeardown.run()
        runBlocking { contentCachingManager.dropAllCache() }
      }
    }

  @get:Rule(order = 3)
  val composeRule = createAndroidComposeRule<AppActivity>()

  private fun openSeriesBook() {
    composeRule.loginToLibrary()
    composeRule.waitUntilBookItemsExist()

    composeRule.onNodeWithContentDescription("Search").performClick()
    composeRule.onNodeWithTag("librarySearchField").performTextInput(SERIES_QUERY)
    composeRule.waitUntilBookItemsExist()
    composeRule.onAllNodes(bookItemMatcher)[0].performClick()

    composeRule.waitUntilAtLeastOneExists(hasTestTag("playerScreen"), TIMEOUT_MS)
  }

  private fun openDownloads() {
    // the tab stays disabled until the book's chapters are loaded
    composeRule.waitUntil(TIMEOUT_MS) {
      mediaRepository.playingBook.value
        ?.chapters
        ?.isNotEmpty() == true
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Downloads").performClick()
    composeRule.waitUntilAtLeastOneExists(hasText("Entire book"), TIMEOUT_MS)
  }

  @Test
  fun series_downloadQueuesTheSeriesAndStopEndsAllOfIt() {
    openSeriesBook()
    openDownloads()

    composeRule.onNodeWithTag("downloadOptionEntireSeries").performClick()
    composeRule.waitUntil(TIMEOUT_MS) { registry.activeSeries.value.isNotEmpty() }

    openDownloads()
    composeRule.onNodeWithText("Stop downloading").performClick()

    composeRule.waitUntil(TIMEOUT_MS) { registry.activeSeries.value.isEmpty() }
    assertTrue(registry.queuedItems().isEmpty())
  }

  private companion object {
    const val SERIES_QUERY = "Sherlock"
  }
}
