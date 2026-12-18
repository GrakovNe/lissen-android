package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import org.grakovne.lissen.R
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.ui.components.AsyncShimmeringImage
import org.grakovne.lissen.ui.components.AuthorCoverKey
import org.grakovne.lissen.ui.components.BookCoverKey
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.viewmodel.LibraryViewModel
import kotlin.math.floor

internal const val GRID_MIN_CELL_WIDTH_DP = 110

internal const val GRID_COVER_CORNER_DP = 6

private const val PREFETCH_DWELL_MS = 200L

internal sealed interface GridRow {
  data class Item(
    val entry: LibraryEntry,
  ) : GridRow

  data class Panel(
    val entry: LibraryEntry,
  ) : GridRow
}

internal fun LibraryEntry.groupIdOrNull(): String? =
  when (this) {
    is LibraryEntry.BookEntry -> null
    is LibraryEntry.SeriesEntry -> id
    is LibraryEntry.AuthorEntry -> id
    is LibraryEntry.GenreEntry -> id
    is LibraryEntry.NarratorEntry -> id
    is LibraryEntry.PlaylistEntry -> id
  }

internal fun buildGridRows(
  entries: List<LibraryEntry>,
  expanded: Set<String>,
): List<GridRow> =
  buildList {
    entries.forEach { entry ->
      add(GridRow.Item(entry))

      val id = entry.groupIdOrNull()
      if (id != null && id in expanded) {
        add(GridRow.Panel(entry))
      }
    }
  }

@Composable
fun libraryGridColumns(): Int {
  val widthDp = LocalConfiguration.current.screenWidthDp

  return maxOf(2, floor((widthDp - 24).toDouble() / GRID_MIN_CELL_WIDTH_DP).toInt())
}

@Composable
fun BookGridCell(
  book: Book,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  dense: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val openLabel = stringResource(R.string.a11y_open)

  val imageRequest =
    remember(book.id) {
      ImageRequest
        .Builder(context)
        .data(BookCoverKey(book.id))
        .build()
    }

  Column(
    modifier =
      modifier
        .semantics(mergeDescendants = true) {}
        .clickable(onClickLabel = openLabel, role = Role.Button) {
          navController.showPlayer(book.id, book.title, book.subtitle)
        }.testTag("bookItem_${book.id}"),
  ) {
    AsyncShimmeringImage(
      imageRequest = imageRequest,
      imageLoader = imageLoader,
      contentDescription = null,
      contentScale = ContentScale.FillBounds,
      modifier =
        Modifier
          .fillMaxWidth()
          .aspectRatio(1f)
          .clip(RoundedCornerShape(GRID_COVER_CORNER_DP.dp)),
      error = painterResource(R.drawable.cover_fallback),
    )

    Spacer(Modifier.height(if (dense) 2.dp else 4.dp))

    val titleStyle =
      MaterialTheme.typography
        .let { if (dense) it.labelSmall else it.bodySmall }
        .copy(
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onBackground,
        )

    Text(
      text = book.title,
      style = titleStyle,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun GroupGridTile(
  title: String,
  itemCount: Int,
  testTag: String,
  expanded: Boolean,
  onToggle: () -> Unit,
  onPrefetch: () -> Unit,
  cover: @Composable (Modifier) -> Unit,
) {
  val context = LocalContext.current
  val openLabel = stringResource(R.string.a11y_open)

  LaunchedEffect(testTag) {
    delay(PREFETCH_DWELL_MS)
    onPrefetch()
  }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {}
        .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onToggle)
        .testTag(testTag),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .aspectRatio(1f)
          .clip(RoundedCornerShape(GRID_COVER_CORNER_DP.dp))
          .border(
            width = 2.dp,
            color = if (expanded) MaterialTheme.colorScheme.primary else Color.Transparent,
            shape = RoundedCornerShape(GRID_COVER_CORNER_DP.dp),
          ),
    ) {
      cover(Modifier.align(Alignment.Center))

      Box(
        modifier =
          Modifier
            .align(Alignment.BottomEnd)
            .padding(6.dp)
            .background(
              color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
              shape = CircleShape,
            ).padding(3.dp),
      ) {
        Icon(
          imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
          contentDescription = null,
          tint = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
    }

    Spacer(Modifier.height(4.dp))

    Text(
      text = title,
      style =
        MaterialTheme.typography.bodySmall.copy(
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onBackground,
        ),
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )

    Text(
      text = context.resources.getQuantityString(R.plurals.series_books_count, itemCount, itemCount),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun GridEntryCell(
  entry: LibraryEntry,
  expanded: Boolean,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  libraryViewModel: LibraryViewModel,
) {
  when (entry) {
    is LibraryEntry.BookEntry -> {
      BookGridCell(
        book = entry.book,
        imageLoader = imageLoader,
        navController = navController,
      )
    }

    is LibraryEntry.SeriesEntry -> {
      GroupGridTile(
        title = entry.title,
        itemCount = entry.bookCount,
        testTag = "seriesItem_${entry.id}",
        expanded = expanded,
        onToggle = { libraryViewModel.toggleGroup(entry) },
        onPrefetch = { libraryViewModel.prefetchGroup(entry) },
        cover = { frame ->
          GroupCoverStack(
            groupId = entry.id,
            coverItemIds = entry.coverItemIds,
            imageLoader = imageLoader,
            modifier = frame.fillMaxWidth(0.72f).aspectRatio(1f),
          )
        },
      )
    }

    is LibraryEntry.AuthorEntry -> {
      GroupGridTile(
        title = entry.name,
        itemCount = entry.bookCount,
        testTag = "authorItem_${entry.id}",
        expanded = expanded,
        onToggle = { libraryViewModel.toggleGroup(entry) },
        onPrefetch = { libraryViewModel.prefetchGroup(entry) },
        cover = { frame -> AuthorGridCover(authorId = entry.id, frame = frame, imageLoader = imageLoader) },
      )
    }

    is LibraryEntry.GenreEntry -> {
      GroupGridTile(
        title = entry.name,
        itemCount = entry.bookCount,
        testTag = "genreItem_${entry.id}",
        expanded = expanded,
        onToggle = { libraryViewModel.toggleGroup(entry) },
        onPrefetch = { libraryViewModel.prefetchGroup(entry) },
        cover = { frame -> GroupDrawableCoverGrid(R.drawable.genre_fallback, frame) },
      )
    }

    is LibraryEntry.NarratorEntry -> {
      GroupGridTile(
        title = entry.name,
        itemCount = entry.bookCount,
        testTag = "narratorItem_${entry.id}",
        expanded = expanded,
        onToggle = { libraryViewModel.toggleGroup(entry) },
        onPrefetch = { libraryViewModel.prefetchGroup(entry) },
        cover = { frame -> GroupDrawableCoverGrid(R.drawable.narrator_fallback, frame) },
      )
    }

    is LibraryEntry.PlaylistEntry -> {
      GroupGridTile(
        title = entry.name,
        itemCount = entry.itemCount,
        testTag = "playlistItem_${entry.id}",
        expanded = expanded,
        onToggle = { libraryViewModel.toggleGroup(entry) },
        onPrefetch = { libraryViewModel.prefetchGroup(entry) },
        cover = { frame ->
          GroupCoverStack(
            groupId = entry.id,
            coverItemIds = entry.coverItemIds,
            imageLoader = imageLoader,
            modifier = frame.fillMaxWidth(0.72f).aspectRatio(1f),
          )
        },
      )
    }
  }
}

@Composable
private fun AuthorGridCover(
  authorId: String,
  frame: Modifier,
  imageLoader: ImageLoader,
) {
  val context = LocalContext.current

  val imageRequest =
    remember(authorId) {
      ImageRequest
        .Builder(context)
        .data(AuthorCoverKey(authorId))
        .build()
    }

  AsyncShimmeringImage(
    imageRequest = imageRequest,
    imageLoader = imageLoader,
    contentDescription = null,
    contentScale = ContentScale.FillBounds,
    modifier =
      frame
        .fillMaxWidth(0.72f)
        .aspectRatio(1f)
        .clip(RoundedCornerShape(4.dp)),
    error = painterResource(R.drawable.author_fallback),
  )
}

@Composable
private fun GroupDrawableCoverGrid(
  drawable: Int,
  frame: Modifier,
) {
  Image(
    painter = painterResource(drawable),
    contentDescription = null,
    contentScale = ContentScale.FillBounds,
    modifier =
      frame
        .fillMaxWidth(0.72f)
        .aspectRatio(1f)
        .clip(RoundedCornerShape(4.dp)),
  )
}

@Composable
fun GroupBooksPanel(
  books: List<Book>,
  loading: Boolean,
  columns: Int,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .padding(10.dp),
  ) {
    when {
      loading && books.isEmpty() -> {
        Box(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(vertical = 24.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      else -> {
        books
          .chunked(columns + 2)
          .forEachIndexed { rowIndex, chunk ->
            if (rowIndex > 0) {
              Spacer(Modifier.height(6.dp))
            }

            Row(modifier = Modifier.fillMaxWidth()) {
              chunk.forEach { book ->
                BookGridCell(
                  book = book,
                  imageLoader = imageLoader,
                  navController = navController,
                  dense = true,
                  modifier =
                    Modifier
                      .weight(1f)
                      .padding(horizontal = 3.dp),
                )
              }

              repeat(columns + 2 - chunk.size) {
                Spacer(
                  Modifier
                    .weight(1f)
                    .padding(horizontal = 3.dp),
                )
              }
            }
          }
      }
    }
  }
}
