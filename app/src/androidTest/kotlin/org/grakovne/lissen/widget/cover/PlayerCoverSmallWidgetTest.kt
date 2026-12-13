package org.grakovne.lissen.widget.cover

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasClickAction
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasTestTag
import androidx.test.core.app.ApplicationProvider
import org.grakovne.lissen.R
import org.junit.Test

class PlayerCoverSmallWidgetTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()

  @Test
  fun showsPauseIconWhilePlaying() =
    runGlanceAppWidgetUnitTest {
      setAppWidgetSize(DpSize(48.dp, 48.dp))
      setState(
        preferencesOf(
          PlayerCoverWidget.bookId to "book-1",
          PlayerCoverWidget.isPlaying to true,
        ),
      )
      provideComposable { PlayerCoverSmallWidget().Content(context) }

      onNode(hasTestTag(PlayerCoverWidget.pauseTestTag)).assertExists()
      onNode(hasTestTag(PlayerCoverWidget.playTestTag)).assertDoesNotExist()
    }

  @Test
  fun showsPlayIconWhilePaused() =
    runGlanceAppWidgetUnitTest {
      setAppWidgetSize(DpSize(48.dp, 48.dp))
      setState(
        preferencesOf(
          PlayerCoverWidget.bookId to "book-1",
          PlayerCoverWidget.isPlaying to false,
        ),
      )
      provideComposable { PlayerCoverSmallWidget().Content(context) }

      onNode(hasTestTag(PlayerCoverWidget.playTestTag)).assertExists()
      onNode(hasTestTag(PlayerCoverWidget.pauseTestTag)).assertDoesNotExist()
    }

  @Test
  fun makesTheWholeTileTheOnlyControl() =
    runGlanceAppWidgetUnitTest {
      setAppWidgetSize(DpSize(48.dp, 48.dp))
      setState(
        preferencesOf(
          PlayerCoverWidget.bookId to "book-1",
          PlayerCoverWidget.isPlaying to true,
        ),
      )
      provideComposable { PlayerCoverSmallWidget().Content(context) }

      onAllNodes(hasClickAction()).assertCountEquals(1)
    }

  @Test
  fun labelsTheWholeTileToggle() =
    runGlanceAppWidgetUnitTest {
      setAppWidgetSize(DpSize(48.dp, 48.dp))
      setState(
        preferencesOf(
          PlayerCoverWidget.bookId to "book-1",
          PlayerCoverWidget.isPlaying to true,
        ),
      )
      provideComposable { PlayerCoverSmallWidget().Content(context) }

      onAllNodes(hasClickAction())
        .assertAll(hasContentDescription(context.getString(R.string.a11y_pause)))
    }

  @Test
  fun opensTheAppFromTheTileWhenNothingWasEverPlayed() =
    runGlanceAppWidgetUnitTest {
      setAppWidgetSize(DpSize(48.dp, 48.dp))
      setState(preferencesOf())
      provideComposable { PlayerCoverSmallWidget().Content(context) }

      onAllNodes(hasClickAction())
        .assertCountEquals(1)
        .assertAll(hasContentDescription(context.getString(R.string.a11y_open_app)))
    }
}
