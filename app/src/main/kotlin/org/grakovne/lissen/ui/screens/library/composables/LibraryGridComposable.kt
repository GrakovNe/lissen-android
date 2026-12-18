package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import coil3.ImageLoader
import org.grakovne.lissen.R
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryGridSettings
import org.grakovne.lissen.domain.PlaylistItem
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.viewmodel.LibraryGroupsState

internal fun LazyGridState.restoreGroupPosition(
  library: LazyPagingItems<LibraryEntry>,
  groups: LibraryGroupsState,
) {
  val groupId = groups.expanded.singleOrNull() ?: return
  val header = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "group_header_$groupId" } ?: return
  if (firstVisibleItemIndex >= header.index) {
    val index = library.indexOfGroup(groupId)
    if (index >= 0) requestScrollToItem(LIBRARY_HEADER_COUNT + index)
  }
}

private fun LazyPagingItems<LibraryEntry>.indexOfGroup(id: String): Int =
  itemSnapshotList.indexOfFirst { it is LibraryEntry.Group && it.id == id }

internal fun LazyGridScope.libraryItems(
  library: LazyPagingItems<LibraryEntry>,
  settings: LibraryGridSettings,
  grouping: LibraryGrouping,
  groups: LibraryGroupsState,
  state: LazyGridState,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  onToggle: (LibraryEntry.Group) -> Unit,
  onPrefetch: (LibraryEntry.Group) -> Unit,
) {
  val expandedId = groups.expanded.singleOrNull()?.takeIf { settings.enabled }
  val expandedIndex = expandedId?.let { library.indexOfGroup(it) } ?: -1

  fun entries(start: Int, end: Int) {
    items(count = end - start, key = { "library_item_${start + it}" }) { offset ->
      val index = start + offset
      when (val entry = library[index] ?: return@items) {
        is LibraryEntry.BookEntry -> BookComposable(entry.book, imageLoader, navController, grouping, settings)
        is LibraryEntry.Group -> {
          val expanded = entry.id in groups.expanded
          val loading = entry.id in groups.loading
          val books = groups.books[entry.id].orEmpty()
          val groupSettings =
            when (entry) {
              is LibraryEntry.SeriesEntry, is LibraryEntry.PlaylistEntry -> settings
              else -> settings.copy(showTitles = true)
            }
          val toggle = {
            onToggle(entry)
            if (settings.enabled && !expanded) {
              state.keepGroupVisible(index, expandedIndex)
            }
          }
          val prefetch = { onPrefetch(entry) }

          when (entry) {
            is LibraryEntry.SeriesEntry ->
              SeriesComposable(entry, expanded, loading, books, imageLoader, navController, toggle, prefetch, groupSettings)
            is LibraryEntry.AuthorEntry ->
              AuthorComposable(entry, expanded, loading, books, imageLoader, navController, toggle, prefetch, groupSettings)
            is LibraryEntry.GenreEntry ->
              GenreComposable(entry, expanded, loading, books, imageLoader, navController, toggle, groupSettings)
            is LibraryEntry.NarratorEntry ->
              NarratorComposable(entry, expanded, loading, books, imageLoader, navController, toggle, groupSettings)
            is LibraryEntry.PlaylistEntry ->
              PlaylistComposable(entry, expanded, imageLoader, navController, toggle, groupSettings)
          }
        }
      }
    }
  }

  if (expandedIndex == -1) {
    entries(0, library.itemCount)
    return
  }

  // Only the rows after the tapped group move. Paging indices always refer to the original library.
  val group = library.peek(expandedIndex) as LibraryEntry.Group
  val column = expandedIndex % settings.columns
  val rowEnd = (expandedIndex - column + settings.columns).coerceAtMost(library.itemCount)
  entries(0, rowEnd)

  val books = groups.books[group.id].orEmpty()
  val playlist = group as? LibraryEntry.PlaylistEntry
  val series = group as? LibraryEntry.SeriesEntry
  val count = playlist?.itemCount ?: books.size
  val commonAuthor = series?.author?.takeIf { author -> books.all { it.author?.trim().equals(author.trim(), ignoreCase = true) } }

  stickyHeader(key = "group_header_${group.id}") { index ->
    val pinned by remember(state, index) { derivedStateOf { state.firstVisibleItemIndex >= index } }
    GridGroupHeader(
      group = group,
      author = commonAuthor.takeIf { settings.showTitles },
      column = column,
      columns = settings.columns,
      pinned = pinned,
      onCollapse = {
        state.restoreGroupPosition(library, groups)
        onToggle(group)
      },
    )
  }

  if (count == 0) {
    item(key = "group_status_${group.id}", span = { GridItemSpan(maxLineSpan) }) {
      Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        if (group.id in groups.loading) {
          GroupLoadingIndicator()
        } else {
          Text(stringResource(R.string.library_grid_no_items), style = MaterialTheme.typography.bodyMedium)
        }
      }
    }
  }

  items(count = count, key = { "group_item_${group.id}_$it" }) { index ->
    val item = playlist?.items?.get(index)
    if (item is PlaylistItem.EpisodeItem) {
      PlaylistEpisodeComposable(item, imageLoader, navController, settings)
    } else {
      val book = item?.book ?: books[index]
      BookComposable(
        book = book,
        imageLoader = imageLoader,
        navController = navController,
        gridSettings = settings,
        sequence = series?.sequenceLabel(book, index),
        showAuthor = commonAuthor == null && group !is LibraryEntry.AuthorEntry,
      )
    }
  }

  item(key = "group_divider_${group.id}", span = { GridItemSpan(maxLineSpan) }) {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
  }

  // End the sticky header at the group boundary.
  stickyHeader(key = "group_end_${group.id}") { Spacer(Modifier) }
  entries(rowEnd, library.itemCount)
}

private fun LazyGridState.keepGroupVisible(
  index: Int,
  expandedIndex: Int,
) {
  val tile = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "library_item_$index" } ?: return
  val replacingAbove = expandedIndex in 0 until index
  val nearBottom = tile.offset.y + tile.size.height * 2 > layoutInfo.viewportEndOffset
  if (replacingAbove || nearBottom) {
    // The first visible item can belong to the group that is about to disappear.
    val offset = if (nearBottom) 0 else tile.offset.y.coerceAtLeast(0)
    requestScrollToItem(LIBRARY_HEADER_COUNT + index, -offset)
  }
}

@Composable
private fun GridGroupHeader(
  group: LibraryEntry.Group,
  author: String?,
  column: Int,
  columns: Int,
  pinned: Boolean,
  onCollapse: () -> Unit,
) {
  val background = MaterialTheme.colorScheme.background
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .background(background)
        .clickable(role = Role.Button, onClick = onCollapse)
        .testTag("collapseGroup_${group.id}")
        .heightIn(min = 48.dp),
    contentAlignment = Alignment.Center,
  ) {
    if (!pinned) HorizontalDivider()

    Row(
      modifier = if (pinned) Modifier.fillMaxWidth() else Modifier.centerOnColumn(column, columns),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (pinned) {
        Column(Modifier.weight(1f)) {
          LibraryGridLabel(group.name, author, maxLines = 1)
        }
      }

      Row(
        modifier = Modifier.background(background).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(Icons.Outlined.ExpandLess, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.library_grid_collapse), style = MaterialTheme.typography.labelMedium)
      }
    }
  }
}

private fun Modifier.centerOnColumn(
  column: Int,
  columns: Int,
): Modifier =
  layout { measurable, constraints ->
    val label = measurable.measure(constraints)
    val gap = LibraryGridSpacing.roundToPx()
    val pitch = (constraints.maxWidth + gap).toFloat() / columns
    val start = ((column + 0.5f) * pitch - (gap + label.width) / 2).toInt()
    layout(constraints.maxWidth, label.height) {
      label.placeRelative(start.coerceIn(0, constraints.maxWidth - label.width), 0)
    }
  }

internal val LibraryGridSpacing = 16.dp
private const val LIBRARY_HEADER_COUNT = 2
