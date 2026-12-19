package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.seriesSequence
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryViewSettings
import org.grakovne.lissen.ui.navigation.AppNavigationService

@Composable
fun SeriesComposable(
  series: LibraryEntry.SeriesEntry,
  expanded: Boolean,
  loading: Boolean,
  books: List<Book>,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  onToggle: () -> Unit,
  onPrefetch: () -> Unit,
  viewSettings: LibraryViewSettings = LibraryViewSettings(),
) {
  LibraryGroupComposable(
    groupId = series.id,
    title = series.title,
    subtitle = series.author?.takeIf { it.isNotBlank() },
    itemCount = series.bookCount,
    testTag = "seriesItem_${series.id}",
    expanded = expanded,
    loading = loading,
    items = books,
    onToggle = onToggle,
    onPrefetch = onPrefetch,
    viewSettings = viewSettings,
    cover = { GroupCoverStack(groupId = series.id, coverItemIds = series.coverItemIds, imageLoader = imageLoader, modifier = it) },
    itemRows = { SeriesBooks(series, it, imageLoader, navController, viewSettings) },
  )
}

@Composable
fun SeriesBooks(
  series: LibraryEntry.SeriesEntry,
  books: List<Book>,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  viewSettings: LibraryViewSettings = LibraryViewSettings(),
) {
  val sequences = books.mapIndexed { index, book -> book.seriesSequence(series.title) ?: "${index + 1}" }
  val widthReserve = "0".repeat(sequences.maxOfOrNull { sequence -> sequence.length } ?: 1)
  // The grid names a shared author once, above the books.
  val showAuthor = series.commonAuthor(books) == null

  books.forEachIndexed { index, book ->
    BookComposable(
      book = book,
      imageLoader = imageLoader,
      navController = navController,
      grouping = LibraryGrouping.SERIES,
      viewSettings = viewSettings,
      sequence = sequences[index],
      showAuthor = showAuthor,
      leading = { SeriesSequenceLabel(number = sequences[index], widthReserve = widthReserve) },
    )
  }
}

/** The series author when every loaded book is theirs. */
fun LibraryEntry.SeriesEntry.commonAuthor(books: List<Book>): String? =
  author
    ?.takeIf { it.isNotBlank() }
    ?.takeIf { author -> books.all { it.author?.trim().equals(author.trim(), ignoreCase = true) } }

@Composable
private fun SeriesSequenceLabel(
  number: String,
  widthReserve: String,
) {
  val style =
    MaterialTheme.typography.bodyMedium.copy(
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
    )

  Box(
    modifier = Modifier.padding(end = 10.dp),
    contentAlignment = Alignment.CenterEnd,
  ) {
    Text(text = widthReserve, style = style, maxLines = 1, modifier = Modifier.alpha(0f))
    Text(text = number, style = style, maxLines = 1)
  }
}
