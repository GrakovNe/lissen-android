package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import org.grakovne.lissen.R
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.SeekTime
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.ui.screens.player.composable.BookCover
import org.grakovne.lissen.ui.screens.player.composable.NavigationBarComposable
import org.grakovne.lissen.ui.screens.player.composable.PlayingQueueComposable
import org.grakovne.lissen.ui.screens.player.composable.TrackControlComposable
import org.grakovne.lissen.ui.screens.player.composable.provideChapterNumberTitle
import org.grakovne.lissen.viewmodel.CachingModelView
import org.grakovne.lissen.viewmodel.PlayerViewModel
import kotlin.math.roundToInt

@Composable
fun ExpandingPlayerSheet(
  expansionState: MiniPlayerExpansionState,
  book: DetailedItem,
  imageLoader: ImageLoader,
  playerViewModel: PlayerViewModel,
  cachingModelView: CachingModelView,
  navController: AppNavigationService,
  libraryType: LibraryType,
  seekTime: SeekTime,
  modifier: Modifier = Modifier,
) {
  val progress = expansionState.progress
  val currentChapterIndex by playerViewModel.currentChapterIndex.collectAsState()
  val context = LocalContext.current
  val density = LocalDensity.current

  BoxWithConstraints(
    modifier = modifier.fillMaxSize().testTag("playerSheet"),
  ) {
    val sheetHeight = lerpDp(MINI_PLAYER_COLLAPSED_HEIGHT, maxHeight, progress)
    val maxOffsetPx = with(density) { (maxHeight - MINI_PLAYER_COLLAPSED_HEIGHT).toPx() }

    if (progress > 0f && progress < 1f) {
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f * progress))
            .pointerInput(Unit) {
              detectTapGestures { expansionState.collapse() }
            },
      )
    }

    Column(
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .height(sheetHeight)
          .clipToBounds()
          .background(colorScheme.background),
    ) {
      SheetTopBar(
        progress = progress,
        onCollapse = expansionState::collapse,
      )

      MorphingHeader(
        expansionState = expansionState,
        progress = progress,
        book = book,
        imageLoader = imageLoader,
        playerViewModel = playerViewModel,
        libraryType = libraryType,
        currentChapterIndex = currentChapterIndex,
        chapterTitle =
          provideChapterNumberTitle(
            currentTrackIndex = currentChapterIndex,
            book = book,
            libraryType = libraryType,
            context = context,
          ),
        maxOffsetPx = maxOffsetPx,
      )

      val controlsAlpha = fadeInAlpha(progress, 0.35f, 0.75f)
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(lerpDp(0.dp, 160.dp, controlsAlpha))
            .clipToBounds()
            .alpha(controlsAlpha),
      ) {
        TrackControlComposable(
          viewModel = playerViewModel,
          seekTime = seekTime,
          modifier = Modifier.fillMaxWidth(),
        )
        if (progress < 0.9f) {
          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { } },
          )
        }
      }

      if (progress > 0.55f) {
        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .alpha(fadeInAlpha(progress, 0.55f, 0.9f))
              .clipToBounds(),
        ) {
          PlayingQueueComposable(
            libraryType = libraryType,
            cachingModelView = cachingModelView,
            viewModel = playerViewModel,
            modifier = Modifier.fillMaxSize(),
          )
        }
      } else {
        Spacer(modifier = Modifier.weight(1f))
      }

      val navAlpha = fadeInAlpha(progress, 0.7f, 1f)
      if (progress > 0.7f) {
        Box(
          modifier =
            Modifier
              .fillMaxWidth()
              .height(lerpDp(0.dp, 64.dp, navAlpha))
              .clipToBounds()
              .alpha(navAlpha),
        ) {
          NavigationBarComposable(
            book = book,
            playerViewModel = playerViewModel,
            contentCachingModelView = cachingModelView,
            navController = navController,
            modifier = Modifier.fillMaxWidth(),
            libraryType = libraryType,
          )
        }
      } else {
        Box(modifier = Modifier.height(0.dp))
      }
    }
  }
}

@Composable
private fun SheetTopBar(
  progress: Float,
  onCollapse: () -> Unit,
) {
  val alpha = fadeInAlpha(progress, 0.7f, 1f)
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .height(lerpDp(0.dp, 56.dp, alpha))
        .clipToBounds()
        .alpha(alpha),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    ) {
      IconButton(
        onClick = onCollapse,
        modifier = Modifier.testTag("playerSheetBackButton"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
          contentDescription = null,
          tint = colorScheme.onSurface,
        )
      }
      Text(
        text = stringResource(R.string.player_screen_title),
        style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        color = colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun MorphingHeader(
  expansionState: MiniPlayerExpansionState,
  progress: Float,
  book: DetailedItem,
  imageLoader: ImageLoader,
  playerViewModel: PlayerViewModel,
  libraryType: LibraryType,
  currentChapterIndex: Int,
  chapterTitle: String,
  maxOffsetPx: Float,
) {
  BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val expandedCover = minOf(maxWidth, maxHeight * 0.33f)
    val coverSize = lerpDp(48.dp, expandedCover, progress)
    val cornerRadius = lerpDp(4.dp, 8.dp, progress)
    val titleSize = (16f + (24f - 16f) * progress.coerceIn(0f, 1f)).sp
    val centered = progress >= 0.45f

    SubcomposeLayout(
      modifier =
        Modifier
          .fillMaxWidth()
          .expansionDrag(expansionState, maxOffsetPx)
          .clipToBounds(),
    ) { constraints ->
      val coverPx = coverSize.toPx().roundToInt()
      val collapsedPx = MINI_PLAYER_COLLAPSED_HEIGHT.toPx().roundToInt()
      val textStartWidth = (constraints.maxWidth - 84.dp.toPx() - 56.dp.toPx()).toInt()
      val textEndWidth = (constraints.maxWidth - 32.dp.toPx()).toInt()
      val textMaxWidth =
        (textStartWidth + (textEndWidth - textStartWidth).toFloat() * progress.coerceIn(0f, 1f))
          .toInt()
          .coerceAtLeast(0)
      val coverPlaceable =
        subcompose("cover") {
          Box(
            modifier =
              Modifier
                .size(coverSize)
                .clip(RoundedCornerShape(cornerRadius))
                .testTag("playerSheetCover"),
          ) {
            BookCover(
              book = book,
              imageLoader = imageLoader,
              modifier = Modifier.fillMaxSize(),
              cornerRadius = cornerRadius,
            )
          }
        }.first().measure(Constraints.fixed(coverPx, coverPx))
      val textPlaceable =
        subcompose("text") {
          Column(
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
          ) {
            Text(
              text = book.title,
              style =
                typography.bodyMedium.copy(
                  fontSize = titleSize,
                  fontWeight = FontWeight.SemiBold,
                  color = colorScheme.onBackground,
                ),
              textAlign = if (centered) TextAlign.Center else TextAlign.Start,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            provideMiniPlayerSubtitle(book, currentChapterIndex)?.let { subtitle ->
              Text(
                text = subtitle,
                style = typography.bodyMedium.copy(color = colorScheme.onBackground.copy(alpha = 0.6f)),
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alpha(fadeOutAlpha(progress, 0f, 0.35f)),
              )
            }
            book
              .subtitle
              ?.takeIf { it.isNotBlank() }
              ?.let { subtitle ->
                Text(
                  text = subtitle,
                  style = typography.bodyMedium.copy(color = colorScheme.onBackground.copy(alpha = 0.6f)),
                  textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.alpha(fadeInAlpha(progress, 0.35f, 0.7f)),
                )
              }
            Text(
              text = chapterTitle,
              style = typography.bodyMedium.copy(color = colorScheme.onBackground.copy(alpha = 0.6f)),
              textAlign = if (centered) TextAlign.Center else TextAlign.Start,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.alpha(fadeInAlpha(progress, 0.5f, 0.85f)),
            )
          }
        }.first()
          .measure(Constraints(maxWidth = textMaxWidth, maxHeight = Constraints.Infinity))
      val playPlaceable =
        subcompose("play") {
          Box(modifier = Modifier.alpha(fadeOutAlpha(progress, 0f, 0.35f))) {
            PlaybackProgressButton(
              playerViewModel = playerViewModel,
              book = book,
              libraryType = libraryType,
              onClick = { playerViewModel.togglePlayPause() },
            )
          }
        }.first()
          .measure(Constraints(maxWidth = 56.dp.toPx().toInt(), maxHeight = 48.dp.toPx().toInt()))
      val layoutHeight =
        (collapsedPx + (coverPx + 12.dp.toPx().roundToInt() + textPlaceable.height - collapsedPx) * progress.coerceIn(0f, 1f))
          .roundToInt()
      val coverX = lerp(20.dp.toPx(), (constraints.maxWidth - coverPx) / 2f, progress).roundToInt()
      val textX = lerp(84.dp.toPx(), 16.dp.toPx(), progress).roundToInt()
      val textY = lerp(0f, coverPx + 12.dp.toPx(), progress).roundToInt()
      val playX = (constraints.maxWidth - 20.dp.toPx() - 48.dp.toPx()).roundToInt()
      val playY = ((collapsedPx - 48.dp.toPx()).roundToInt() / 2).coerceAtLeast(0)
      layout(constraints.maxWidth, layoutHeight) {
        coverPlaceable.place(coverX, 0)
        textPlaceable.place(textX, textY)
        playPlaceable.place(playX, playY)
      }
    }
  }
}

private fun lerp(
  start: Float,
  end: Float,
  progress: Float,
): Float = start + (end - start) * progress.coerceIn(0f, 1f)
