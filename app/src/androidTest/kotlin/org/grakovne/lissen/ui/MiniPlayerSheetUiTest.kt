package org.grakovne.lissen.ui

import android.Manifest
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.PlayingChapter
import org.grakovne.lissen.persistence.preferences.PreferencesReset
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.MediaRepository
import org.grakovne.lissen.ui.activity.AppActivity
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MiniPlayerSheetUiTest {
  @get:Rule(order = 0)
  val grantPermissionsRule: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

  @get:Rule(order = 1)
  val hiltRule = HiltAndroidRule(this)

  @Inject
  lateinit var preferencesReset: PreferencesReset

  @Inject
  lateinit var session: SessionPreferences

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
        session.saveHost("https://fake.local")
        session.saveUsername("demo")
        session.saveToken("fake-token")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
          mediaRepository.clearPlayingBook()
        }
      }

      override fun after() {
        playbackTeardown.run()
      }
    }

  @get:Rule(order = 3)
  val composeRule = createAndroidComposeRule<AppActivity>()

  private fun waitForTag(
    tag: String,
    timeoutMillis: Long = TIMEOUT_MS,
  ) {
    composeRule.waitUntil(timeoutMillis) {
      runCatching {
        composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
      }.getOrDefault(false)
    }
  }

  @Test
  fun dragUpExpandsSheetAndDragDownCollapses() {
    waitForTag("libraryScreen")

    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      mediaRepository.registerPlayingBook(fakeBook())
    }
    waitForTag("miniPlayer")
    composeRule.onNodeWithTag("miniPlayer").assertIsDisplayed()

    composeRule.onNodeWithTag("miniPlayer").performTouchInput {
      swipe(
        start = Offset(100f, 80f),
        end = Offset(100f, -1800f),
        durationMillis = 900,
      )
    }
    waitForTag("playerSheet")
    composeRule.onNodeWithTag("playerSheetCover").assertIsDisplayed()
    composeRule.onNodeWithTag("trackControls").assertIsDisplayed()

    composeRule.onNodeWithTag("playerSheetCover").performTouchInput {
      swipe(
        start = Offset(100f, 100f),
        end = Offset(100f, 1800f),
        durationMillis = 900,
      )
    }
    waitForTag("miniPlayer")
    composeRule.onNodeWithTag("miniPlayer").assertIsDisplayed()
  }

  private fun fakeBook() =
    DetailedItem(
      id = "sheet-book-1",
      title = "The Demo Book",
      subtitle = "A subtitle for the morph",
      author = "Demo Author",
      narrator = null,
      publisher = null,
      series = emptyList(),
      year = null,
      abstract = null,
      files = emptyList(),
      chapters =
        listOf(
          PlayingChapter(
            available = true,
            podcastEpisodeState = null,
            duration = 600.0,
            start = 0.0,
            end = 600.0,
            title = "Chapter One",
            id = "chapter-1",
          ),
          PlayingChapter(
            available = true,
            podcastEpisodeState = null,
            duration = 600.0,
            start = 600.0,
            end = 1200.0,
            title = "Chapter Two",
            id = "chapter-2",
          ),
          PlayingChapter(
            available = true,
            podcastEpisodeState = null,
            duration = 600.0,
            start = 1200.0,
            end = 1800.0,
            title = "Chapter Three",
            id = "chapter-3",
          ),
        ),
      progress = null,
      libraryId = "lib-1",
      libraryType = LibraryType.LIBRARY,
      localProvided = false,
      createdAt = 0L,
      updatedAt = 0L,
    )
}
