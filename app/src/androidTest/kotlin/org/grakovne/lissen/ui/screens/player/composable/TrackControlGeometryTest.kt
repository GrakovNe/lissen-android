package org.grakovne.lissen.ui.screens.player.composable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.platform.app.InstrumentationRegistry
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.grakovne.lissen.common.ColorScheme
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.SeekTime
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.persistence.preferences.PlaybackPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.MediaRepository
import org.grakovne.lissen.playback.autoskip.AutoSkipPreferences
import org.grakovne.lissen.ui.screens.player.composable.placeholder.TrackControlPlaceholderComposable
import org.grakovne.lissen.ui.theme.LissenTheme
import org.grakovne.lissen.viewmodel.PlayerViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class TrackControlGeometryTest {
  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun placeholderTrackSpansTimeLabels() {
    composeRule.setContent {
      LissenTheme(colorSchemePreference = ColorScheme.LIGHT, materialYouEnabled = false) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag("trackControlRoot"),
          ) {
            TrackControlPlaceholderComposable(seekTime = SeekTime.Default)
          }
        }
      }
    }

    composeRule.waitForIdle()
    assertTrackAlignedWithLabels("00:00:00", "00:00:00")
  }

  @Test
  fun realTrackSpansTimeLabels() {
    val viewModel = mockPlayerViewModel(position = 0.0, duration = 100.0)
    composeRule.setContent {
      LissenTheme(colorSchemePreference = ColorScheme.LIGHT, materialYouEnabled = false) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag("trackControlRoot"),
          ) {
            TrackControlComposable(viewModel = viewModel, seekTime = SeekTime.Default)
          }
        }
      }
    }

    composeRule.waitForIdle()
    // The real labels carry clearAndSetSemantics, so their layout boxes are not
    // queryable; compare track width against the label ink width instead.
    assertTrackAtLeastAsWideAsLabels()
  }

  private fun mockPlayerViewModel(
    position: Double,
    duration: Double,
  ): PlayerViewModel {
    val mediaRepository = mockk<MediaRepository>(relaxed = true)
    val libraryPreferences = mockk<LibraryPreferences>(relaxed = true)
    every { mediaRepository.playingBook } returns MutableStateFlow(null)
    every { mediaRepository.currentChapterIndex } returns MutableStateFlow(0)
    every { mediaRepository.currentChapterPosition } returns MutableStateFlow(position)
    every { mediaRepository.currentChapterDuration } returns MutableStateFlow(duration)
    every { mediaRepository.totalPosition } returns MutableStateFlow(0.0)
    every { mediaRepository.isPlaybackReady } returns MutableStateFlow(true)
    every { mediaRepository.playbackSpeed } returns MutableStateFlow(1f)
    every { mediaRepository.mediaPreparingError } returns MutableStateFlow(false)
    every { mediaRepository.isPlaying } returns MutableStateFlow(false)
    every { mediaRepository.bookmarks } returns MutableStateFlow(emptyList())
    every { mediaRepository.timerOption } returns MutableStateFlow(null)
    every { mediaRepository.timerRemaining } returns MutableStateFlow(null)
    every { libraryPreferences.episodeOrderingFlow } returns MutableStateFlow(emptyMap())
    every { libraryPreferences.preferredLibraryTypeFlow } returns MutableStateFlow(LibraryType.LIBRARY)
    every { libraryPreferences.getPreferredLibraryType() } returns LibraryType.LIBRARY
    return PlayerViewModel(
      mediaRepository = mediaRepository,
      preferences = mockk<PlaybackPreferences>(relaxed = true),
      libraryPreferences = libraryPreferences,
      autoSkipPreferences = mockk<AutoSkipPreferences>(relaxed = true),
      session = mockk<SessionPreferences>(relaxed = true),
    )
  }

  // Both composables sit at position 0 in these tests, so the thumb rests on the
  // track start and the whole visible track is the inactive colour. The thumb centre
  // is therefore the track start; the last inactive pixel is the track end.
  // Colour thresholds are pinned to the light theme (FoxOrange, 0.24-alpha inactive
  // track, LightBackground) selected above.
  private fun assertTrackAlignedWithLabels(
    leftLabel: String,
    rightLabel: String,
  ) {
    val bitmap = composeRule.onNodeWithTag("trackControlRoot").captureToImage().asAndroidBitmap()
    val density =
      InstrumentationRegistry
        .getInstrumentation()
        .targetContext.resources.displayMetrics.density

    val trackRow =
      requireNotNull(
        (0 until bitmap.height).maxByOrNull { y ->
          (0 until bitmap.width).count { x ->
            isInactiveTrack(bitmap.getPixel(x, y)) || isFullTrack(bitmap.getPixel(x, y))
          }
        },
      ) { "empty capture" }
    val thumbXs = (0 until bitmap.width).filter { x -> isFullTrack(bitmap.getPixel(x, trackRow)) }
    require(thumbXs.isNotEmpty()) { "no thumb pixels in track row $trackRow" }
    val thumbCentre = (thumbXs.first() + thumbXs.last()) / 2f
    val trackEnd =
      requireNotNull(
        (0 until bitmap.width).filter { x -> isInactiveTrack(bitmap.getPixel(x, trackRow)) }.maxOrNull(),
      ) { "no inactive track pixels in track row $trackRow" }

    val leftLabelBounds = labelBounds(leftLabel, index = 0)
    val rightLabelBounds = labelBounds(rightLabel, index = if (leftLabel == rightLabel) 1 else 0)
    val tolerancePx = 1.5f * density
    assertTrue(
      "track starts at $thumbCentre px, left label box starts at ${leftLabelBounds.left.value * density} px",
      abs(thumbCentre - leftLabelBounds.left.value * density) <= tolerancePx,
    )
    assertTrue(
      "track ends at $trackEnd px, right label box ends at ${rightLabelBounds.right.value * density} px",
      abs(trackEnd - rightLabelBounds.right.value * density) <= tolerancePx,
    )
  }

  private fun labelBounds(
    text: String,
    index: Int,
  ) = composeRule.onAllNodesWithText(text)[index].getUnclippedBoundsInRoot()

  private fun assertTrackAtLeastAsWideAsLabels() {
    val bitmap = composeRule.onNodeWithTag("trackControlRoot").captureToImage().asAndroidBitmap()
    val trackRow =
      requireNotNull(
        (0 until bitmap.height).maxByOrNull { y ->
          (0 until bitmap.width).count { x ->
            isInactiveTrack(bitmap.getPixel(x, y)) || isFullTrack(bitmap.getPixel(x, y))
          }
        },
      ) { "empty capture" }
    val thumbXs = (0 until bitmap.width).filter { x -> isFullTrack(bitmap.getPixel(x, trackRow)) }
    require(thumbXs.isNotEmpty()) { "no thumb pixels in track row $trackRow" }
    val trackStart = (thumbXs.first() + thumbXs.last()) / 2
    val trackEnd =
      requireNotNull(
        (0 until bitmap.width).filter { x -> isInactiveTrack(bitmap.getPixel(x, trackRow)) }.maxOrNull(),
      ) { "no inactive track pixels in track row $trackRow" }

    // First ink cluster below the track row: the label line. Icons start lower,
    // separated by a vertical gap, so stop at the first row gap of 3+ empty rows.
    var firstInkRow = -1
    var lastInkRow = -1
    var emptyRun = 0
    for (y in trackRow + 1 until bitmap.height) {
      val hasInk = (0 until bitmap.width).any { x -> isLabelInk(bitmap.getPixel(x, y)) }
      if (hasInk) {
        if (firstInkRow < 0) firstInkRow = y
        lastInkRow = y
        emptyRun = 0
      } else if (firstInkRow >= 0 && ++emptyRun >= 3) {
        break
      }
    }
    require(firstInkRow >= 0) { "no label ink below track row $trackRow" }
    val inkExtent =
      (firstInkRow..lastInkRow).flatMap { y ->
        (0 until bitmap.width).filter { x -> isLabelInk(bitmap.getPixel(x, y)) }
      }
    require(inkExtent.isNotEmpty()) { "empty label ink cluster" }
    assertTrue(
      "track spans $trackStart..$trackEnd (${trackEnd - trackStart}px) but label ink spans " +
        "${inkExtent.min()}..${inkExtent.max()} (${inkExtent.max() - inkExtent.min()}px)",
      trackEnd - trackStart >= inkExtent.max() - inkExtent.min(),
    )
  }

  private fun isLabelInk(pixel: Int): Boolean {
    val r = pixel shr 16 and 0xFF
    val g = pixel shr 8 and 0xFF
    val b = pixel and 0xFF
    return r < 160 && g < 160 && b < 160 && abs(r - g) < 30 && abs(g - b) < 30
  }

  private fun isFullTrack(pixel: Int): Boolean {
    val r = pixel shr 16 and 0xFF
    val g = pixel shr 8 and 0xFF
    val b = pixel and 0xFF
    return r > 200 && g < 180 && b < 150 && r - g > 60
  }

  private fun isInactiveTrack(pixel: Int): Boolean {
    val r = pixel shr 16 and 0xFF
    val g = pixel shr 8 and 0xFF
    val b = pixel and 0xFF
    return r > 240 && g in 200..250 && b in 190..250 && r - g >= 10
  }
}
