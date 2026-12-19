package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.request.ImageRequest
import org.grakovne.lissen.R
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryViewSettings
import org.grakovne.lissen.ui.components.AsyncShimmeringImage
import org.grakovne.lissen.ui.components.AuthorCoverKey
import org.grakovne.lissen.ui.navigation.AppNavigationService

@Composable
fun AuthorComposable(
  author: LibraryEntry.AuthorEntry,
  expanded: Boolean,
  loading: Boolean,
  books: List<Book>,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  onToggle: () -> Unit,
  onPrefetch: () -> Unit,
  viewSettings: LibraryViewSettings = LibraryViewSettings(),
) {
  val context = LocalContext.current

  val imageRequest =
    remember(author.id) {
      ImageRequest
        .Builder(context)
        .data(AuthorCoverKey(author.id))
        .build()
    }

  LibraryGroupComposable(
    groupId = author.id,
    title = author.name,
    itemCount = author.bookCount,
    testTag = "authorItem_${author.id}",
    expanded = expanded,
    loading = loading,
    items = books,
    onToggle = onToggle,
    onPrefetch = onPrefetch,
    viewSettings = viewSettings,
    cover = { modifier ->
      AsyncShimmeringImage(
        imageRequest = imageRequest,
        imageLoader = imageLoader,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier =
          modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(4.dp)),
        error = painterResource(R.drawable.author_fallback),
      )
    },
    itemRows = { GroupBooks(it, imageLoader, navController, LibraryGrouping.AUTHOR, viewSettings) },
  )
}
