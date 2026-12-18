package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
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
import org.grakovne.lissen.R
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.LibraryGridSettings
import org.grakovne.lissen.ui.components.AsyncShimmeringImage
import org.grakovne.lissen.ui.components.BookCoverKey
import org.grakovne.lissen.ui.navigation.AppNavigationService

val LibraryItemCoverSize = 64.dp

@Composable
fun BookComposable(
  book: Book,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  grouping: LibraryGrouping = LibraryGrouping.NONE,
  gridSettings: LibraryGridSettings = LibraryGridSettings.Default,
  sequence: String? = null,
  showAuthor: Boolean = true,
  leading: (@Composable () -> Unit)? = null,
) {
  LibraryItemRowComposable(
    coverItemId = book.id,
    title = sequence?.let { "$it. ${book.title}" } ?: book.title,
    gridSettings = gridSettings,
    gridSubtitle = book.author.takeIf { showAuthor },
    testTag = "bookItem_${book.id}",
    imageLoader = imageLoader,
    onClick = { navController.showPlayer(book.id, book.title, book.subtitle) },
    leading = leading,
    metadata = { BookMetadataComposable(book, grouping) },
  )
}

@Composable
fun LibraryItemRowComposable(
  coverItemId: String,
  title: String,
  testTag: String,
  imageLoader: ImageLoader,
  onClick: () -> Unit,
  leading: (@Composable () -> Unit)? = null,
  gridSettings: LibraryGridSettings = LibraryGridSettings.Default,
  gridSubtitle: String? = null,
  metadata: @Composable () -> Unit,
) {
  if (gridSettings.enabled) {
    LibraryGridItemComposable(title, gridSubtitle, gridSettings.showTitles, testTag, onClick) {
      LibraryBookCover(coverItemId, imageLoader, it)
    }
    return
  }

  val openLabel = stringResource(R.string.a11y_open)

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {}
        .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onClick)
        .testTag(testTag)
        .padding(horizontal = 4.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    leading?.invoke()

    LibraryBookCover(coverItemId, imageLoader, Modifier.size(LibraryItemCoverSize))

    Spacer(Modifier.width(16.dp))

    Column(
      Modifier
        .weight(1f),
    ) {
      Column {
        Text(
          text = title,
          style =
            MaterialTheme.typography.bodyMedium.copy(
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onBackground,
            ),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      metadata()
    }

    Spacer(Modifier.width(16.dp))
  }
}

@Composable
internal fun LibraryBookCover(
  coverItemId: String,
  imageLoader: ImageLoader,
  modifier: Modifier,
) {
  val context = LocalContext.current
  val imageRequest =
    remember(coverItemId) {
      ImageRequest
        .Builder(context)
        .data(BookCoverKey(coverItemId))
        .build()
    }

  AsyncShimmeringImage(
    imageRequest = imageRequest,
    imageLoader = imageLoader,
    contentDescription = null,
    contentScale = ContentScale.FillBounds,
    modifier = modifier.aspectRatio(1f).clip(RoundedCornerShape(4.dp)),
    error = painterResource(R.drawable.cover_fallback),
  )
}

@Composable
fun BookMetadataComposable(
  book: Book,
  grouping: LibraryGrouping = LibraryGrouping.NONE,
) {
  val series = book.series?.takeIf { it.isNotBlank() && grouping != LibraryGrouping.SERIES }
  val author = book.author?.takeIf { it.isNotBlank() && grouping != LibraryGrouping.AUTHOR }

  if (series != null || author != null) {
    Spacer(modifier = Modifier.height(2.dp))
  }

  author?.let {
    Text(
      text = it,
      style =
        MaterialTheme.typography.bodyMedium.copy(
          color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        ),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }

  series?.let {
    Text(
      text = it,
      style =
        MaterialTheme.typography.bodyMedium.copy(
          color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        ),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
