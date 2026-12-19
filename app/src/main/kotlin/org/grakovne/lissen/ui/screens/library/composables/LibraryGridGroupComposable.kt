package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.animation.animateContentSize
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
import org.grakovne.lissen.domain.LibraryViewSettings
import org.grakovne.lissen.domain.LibraryViewType
import org.grakovne.lissen.domain.groupId
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.viewmodel.LibraryGroupsState

/**
 * The group opened in the grid. Its books are not drawn inside its tile, as in the list, but after the whole row,
 * which ends at [rowEnd]: the library items from there on follow the books.
 */
data class GridExpansion(
  val groupId: String,
  val group: LibraryEntry,
  val index: Int,
  val column: Int,
  val rowEnd: Int,
)

fun LazyPagingItems<LibraryEntry>.gridExpansion(
  groupId: String?,
  columns: Int,
): GridExpansion? {
  groupId ?: return null
  // Found in the data, not remembered: a recreated screen keeps the expanded group but loses any remembered index.
  val index = itemSnapshotList.indexOfFirst { it?.groupId() == groupId }
  if (index < 0) return null
  val group = itemSnapshotList[index] ?: return null
  val column = index % columns
  return GridExpansion(groupId, group, index, column, rowEnd = minOf(index - column + columns, itemCount))
}

fun LazyGridScope.expandedGroup(
  expansion: GridExpansion,
  columns: Int,
  groups: LibraryGroupsState,
  state: LazyGridState,
  reveal: GroupRevealState,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
  onCollapse: () -> Unit,
) {
  val id = expansion.groupId

  stickyHeader(key = expansion.headerKey) { headerIndex ->
    val pinned by remember(state, headerIndex) { derivedStateOf { state.firstVisibleItemIndex >= headerIndex } }

    Box(Modifier.testTag("groupBar_$id").reveal(reveal)) {
      ExpandedGroupHeader(
        expansion = expansion,
        author = (expansion.group as? LibraryEntry.SeriesEntry)?.author,
        columns = columns,
        pinned = pinned,
        onCollapse = {
          state.scrollBackToGroup(expansion)
          onCollapse()
        },
      )
    }
  }

  item(key = expansion.itemsKey, span = { GridItemSpan(maxLineSpan) }) {
    // animateContentSize covers books that arrive after the group has opened: the loader grows into them.
    Column(Modifier.testTag("groupBooks_$id").reveal(reveal).animateContentSize()) {
      ExpandedGroupItems(expansion, groups, columns, imageLoader, navController)
      HorizontalDivider(Modifier.padding(vertical = 8.dp))
    }
  }

  // Ends the sticky header at the group boundary.
  stickyHeader(key = expansion.endKey) { Spacer(Modifier) }
}

/** After closing from a pinned header, brings back the tile the group was opened from. */
fun LazyGridState.scrollBackToGroup(expansion: GridExpansion) {
  val header = layoutInfo.visibleItemsInfo.firstOrNull { it.key == expansion.headerKey } ?: return
  if (firstVisibleItemIndex >= header.index) {
    requestScrollToItem(header.index - (expansion.rowEnd - expansion.index))
  }
}

/**
 * Opening a group closes the open one. When that one is above the tapped tile its items go away,
 * so the tile is held at its spot on screen: nothing moves under the finger.
 */
fun LazyGridState.keepTileInPlace(
  tileKey: Any,
  index: Int,
  expansion: GridExpansion?,
) {
  if (expansion == null || index < expansion.rowEnd) return
  val tile = layoutInfo.visibleItemsInfo.firstOrNull { it.key == tileKey } ?: return
  requestScrollToItem(tile.index - expansion.itemKeys.size, -tile.offset.y)
}

private val GridExpansion.headerKey: String
  get() = "group_header_$groupId"

private val GridExpansion.itemsKey: String
  get() = "group_items_$groupId"

private val GridExpansion.endKey: String
  get() = "group_end_$groupId"

/** What [expandedGroup] adds to the grid, in order. */
private val GridExpansion.itemKeys: List<String>
  get() = listOf(headerKey, itemsKey, endKey)

/** The number of lazy items [expandedGroup] adds. */
val GridExpansion.lazyItemCount: Int
  get() = itemKeys.size

@Composable
private fun ExpandedGroupItems(
  expansion: GridExpansion,
  groups: LibraryGroupsState,
  columns: Int,
  imageLoader: ImageLoader,
  navController: AppNavigationService,
) {
  val books = groups.books[expansion.groupId].orEmpty()
  val loading = expansion.groupId in groups.loading
  val grid = LibraryViewSettings(type = LibraryViewType.GRID)

  when (val group = expansion.group) {
    is LibraryEntry.SeriesEntry -> {
      GridItems(loading, books, columns) { SeriesBooks(group, it, imageLoader, navController, grid) }
    }

    is LibraryEntry.AuthorEntry -> {
      GridItems(loading, books, columns) {
        GroupBooks(it, imageLoader, navController, LibraryGrouping.AUTHOR, grid)
      }
    }

    is LibraryEntry.GenreEntry -> {
      GridItems(loading, books, columns) { GroupBooks(it, imageLoader, navController, viewSettings = grid) }
    }

    is LibraryEntry.NarratorEntry -> {
      GridItems(loading, books, columns) { GroupBooks(it, imageLoader, navController, viewSettings = grid) }
    }

    is LibraryEntry.PlaylistEntry -> {
      GridItems(false, group.items, columns) { PlaylistItems(it, imageLoader, navController, grid) }
    }

    is LibraryEntry.BookEntry -> {
      Unit
    }
  }
}

@Composable
private fun <T> GridItems(
  loading: Boolean,
  items: List<T>,
  columns: Int,
  itemRows: @Composable (List<T>) -> Unit,
) {
  GroupItems(loading, items) { LibraryGridRows(columns) { itemRows(it) } }
}

@Composable
private fun ExpandedGroupHeader(
  expansion: GridExpansion,
  author: String?,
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
        .testTag("collapseGroup_${expansion.groupId}")
        .heightIn(min = 48.dp),
    contentAlignment = Alignment.Center,
  ) {
    if (!pinned) HorizontalDivider()

    Row(
      modifier =
        when {
          pinned -> Modifier.fillMaxWidth().padding(LibraryGridItemPadding)
          else -> Modifier.centerOnColumn(expansion.column, columns)
        },
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // Once pinned, the header names the group whose tile has scrolled away.
      if (pinned) {
        Column(Modifier.weight(1f)) {
          LibraryGridLabel(expansion.group.title(), author)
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

private fun LibraryEntry.title(): String =
  when (this) {
    is LibraryEntry.SeriesEntry -> title
    is LibraryEntry.AuthorEntry -> name
    is LibraryEntry.GenreEntry -> name
    is LibraryEntry.NarratorEntry -> name
    is LibraryEntry.PlaylistEntry -> name
    is LibraryEntry.BookEntry -> book.title
  }

/** Centres the label under the opened tile's column, on top of the divider line. */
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
