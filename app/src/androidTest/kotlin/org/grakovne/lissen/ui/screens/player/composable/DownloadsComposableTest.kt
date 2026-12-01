package org.grakovne.lissen.ui.screens.player.composable

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.grakovne.lissen.domain.LibraryType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DownloadsComposableTest {
  @get:Rule
  val composeRule = createComposeRule()

  private var seriesRequests = 0
  private var dismissals = 0

  private fun show(
    seriesAvailable: Boolean,
    libraryType: LibraryType = LibraryType.LIBRARY,
    isForceCache: Boolean = false,
  ) {
    composeRule.setContent {
      DownloadsComposable(
        isForceCache = isForceCache,
        libraryType = libraryType,
        hasCachedEpisodes = false,
        cachingInProgress = false,
        chaptersCount = 1,
        maxChaptersCount = 5,
        onChaptersCountChanged = {},
        onRequestedDownload = {},
        onRequestedStop = {},
        onRequestedDrop = {},
        onDismissRequest = { dismissals++ },
        seriesAvailable = seriesAvailable,
        onRequestedSeriesDownload = { seriesRequests++ },
      )
    }
  }

  @Test
  fun entireSeriesOptionRequestsSeriesDownloadAndCloses() {
    show(seriesAvailable = true)

    composeRule.onNodeWithText("Entire series").performClick()
    composeRule.waitForIdle()

    assertEquals(1, seriesRequests)
    assertEquals(1, dismissals)
  }

  @Test
  fun entireSeriesOptionHiddenOutsideSeries() {
    show(seriesAvailable = false)

    composeRule.onNodeWithText("Entire book").assertExists()
    composeRule.onNodeWithTag("downloadOptionEntireSeries").assertDoesNotExist()
  }

  @Test
  fun entireSeriesOptionHiddenForPodcasts() {
    show(seriesAvailable = true, libraryType = LibraryType.PODCAST)

    composeRule.onNodeWithText("Entire podcast").assertExists()
    composeRule.onNodeWithTag("downloadOptionEntireSeries").assertDoesNotExist()
  }

  @Test
  fun entireSeriesOptionDisabledInOfflineMode() {
    show(seriesAvailable = true, isForceCache = true)

    composeRule.onNodeWithTag("downloadOptionEntireSeries").assertIsNotEnabled()
  }
}
