package org.grakovne.lissen.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.grakovne.lissen.R
import kotlin.math.ceil

internal sealed interface ScenarioRow {
  data class Tile(
    val id: String,
    val name: String,
    val count: Int,
    val covers: List<DemoBook>,
  ) : ScenarioRow

  data class Book(
    val id: String,
    val book: DemoBook,
  ) : ScenarioRow

  data class Shimmer(
    val id: String,
  ) : ScenarioRow
}

private data class ScenarioSeries(
  val name: String,
  val books: List<DemoBook>,
)

private sealed interface BaseItem {
  data class Series(
    val series: ScenarioSeries,
  ) : BaseItem

  data class Standalone(
    val book: DemoBook,
  ) : BaseItem
}

@Composable
internal fun GroupedGridDemo(columns: Int) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
  var loadingGroups by remember { mutableStateOf(setOf<String>()) }
  var hideCompleted by rememberSaveable { mutableStateOf(false) }
  var loadedPages by rememberSaveable { mutableIntStateOf(1) }
  var loadingMore by remember { mutableStateOf(false) }

  val series = remember { buildScenarioSeries() }
  val baseItems = remember(series) { buildBaseItems(series) }
  val pageSize = columns * 3
  val totalPages = ceil(baseItems.size / pageSize.toDouble()).toInt()

  val rows =
    remember(expanded, loadingGroups, hideCompleted, loadedPages, loadingMore) {
      buildRows(
        loaded = baseItems.take(loadedPages * pageSize),
        expanded = expanded,
        loadingGroups = loadingGroups,
        hideCompleted = hideCompleted,
        loadingMore = loadingMore,
      )
    }

  val listState = rememberLazyGridState()
  val rowsSize by rememberUpdatedState(rows.size)

  LaunchedEffect(listState) {
    while (true) {
      withFrameNanos { }

      val first = listState.firstVisibleItemIndex
      val lastVisible =
        listState
          .layoutInfo
          .visibleItemsInfo
          .lastOrNull()
          ?.index
          ?: -1
      val size = rowsSize

      if (
        first > 0 &&
        lastVisible >= size - PREFETCH_ROWS &&
        loadedPages < totalPages &&
        loadingMore.not()
      ) {
        loadingMore = true
        delay(PAGE_LOAD_MS)
        loadedPages += 1
        loadingMore = false
      }
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      ScenarioChip(
        selected = hideCompleted,
        label = "скрыть завершённые",
        onClick = {
          hideCompleted = !hideCompleted
        },
      )

      ScenarioChip(
        selected = false,
        label = "в конец списка",
        onClick = {
          scope.launch {
            listState.scrollToItem(rows.size.coerceAtLeast(1) - 2)
          }
        },
      )

      Text(
        text = "страница $loadedPages/$totalPages",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      )

      if (loadingMore) {
        CircularProgressIndicator(
          modifier = Modifier.size(16.dp),
          strokeWidth = 2.dp,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }

    LazyVerticalGrid(
      state = listState,
      columns = GridCells.Fixed(columns),
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      rows.forEachIndexed { _, row ->
        when (row) {
          is ScenarioRow.Tile -> {
            item(key = row.id) {
              ScenarioTileRow(
                row = row,
                countLabel =
                  context.resources.getQuantityString(
                    R.plurals.series_books_count,
                    row.count,
                    row.count,
                  ),
                onToggle = {
                  if (row.id in expanded) {
                    expanded = expanded - row.id
                  } else {
                    expanded = expanded + row.id

                    if (row.id !in loadingGroups) {
                      loadingGroups = loadingGroups + row.id
                      scope.launch {
                        delay(GROUP_LOAD_MS)
                        loadingGroups = loadingGroups - row.id
                      }
                    }
                  }
                },
              )
            }
          }

          is ScenarioRow.Book -> {
            item(key = row.id) { ScenarioBookCell(book = row.book) }
          }

          is ScenarioRow.Shimmer -> {
            item(key = row.id) { ShimmerCell() }
          }
        }
      }
    }
  }
}

private fun buildScenarioSeries(): List<ScenarioSeries> {
  val all = DemoBooks.list
  val finished = setOf("The Quiet Lighthouse", "Moon Bakery")

  val willow =
    all
      .filter { it.series == "Willow Park Tales" }
      .take(8)
      .map { if (it.title in finished) it.copy(completed = true) else it }

  val north = all.filter { it.series == "North Cape Stories" }.take(8)

  val night =
    all
      .filter { it.series == null }
      .take(4)
      .map { it.copy(completed = true, series = "Night Market Tales") }

  return listOf(
    ScenarioSeries("Willow Park Tales", willow),
    ScenarioSeries("North Cape Stories", north),
    ScenarioSeries("Night Market Tales", night),
  )
}

private fun buildBaseItems(series: List<ScenarioSeries>): List<BaseItem> {
  val standalone =
    DemoBooks.list
      .filter { it.series == null }
      .drop(4)
      .take(12)

  val items =
    mutableListOf<BaseItem>(
      BaseItem.Series(series[0]),
      BaseItem.Standalone(standalone[0]),
      BaseItem.Series(series[1]),
      BaseItem.Standalone(standalone[1]),
      BaseItem.Standalone(standalone[2]),
      BaseItem.Series(series[2]),
    )

  standalone.drop(3).forEach { items += BaseItem.Standalone(it) }

  return items
}

private fun buildRows(
  loaded: List<BaseItem>,
  expanded: Set<String>,
  loadingGroups: Set<String>,
  hideCompleted: Boolean,
  loadingMore: Boolean,
): List<ScenarioRow> {
  val rows = mutableListOf<ScenarioRow>()

  loaded.forEach { item ->
    when (item) {
      is BaseItem.Series -> {
        val id = "series:${item.series.name}"
        val visible = item.series.books.filterNot { it.completed && hideCompleted }

        if (visible.isEmpty()) {
          return@forEach
        }

        rows += ScenarioRow.Tile(id = id, name = item.series.name, count = visible.size, covers = item.series.books.take(3))

        if (id in expanded) {
          if (id in loadingGroups) {
            repeat(4) { index ->
              rows += ScenarioRow.Shimmer("load_${item.series.name}_$index")
            }
          } else {
            visible.forEach { book ->
              rows += ScenarioRow.Book("book_${book.title}", book)
            }
          }
        }
      }

      is BaseItem.Standalone -> {
        if (!(hideCompleted && item.book.completed)) {
          rows += ScenarioRow.Book("book_${item.book.title}", item.book)
        }
      }
    }
  }

  if (loadingMore) {
    repeat(6) { index ->
      rows += ScenarioRow.Shimmer("page_more_$index")
    }
  }

  return rows
}

@Composable
private fun ScenarioChip(
  selected: Boolean,
  label: String,
  onClick: () -> Unit,
) {
  Surface(
    color =
      if (selected) {
        MaterialTheme.colorScheme.primary
      } else {
        MaterialTheme.colorScheme.surfaceContainer
      },
    contentColor =
      if (selected) {
        MaterialTheme.colorScheme.onPrimary
      } else {
        MaterialTheme.colorScheme.onSurface
      },
    shape = RoundedCornerShape(50),
    modifier = Modifier.clickable(onClick = onClick),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
    )
  }
}

@Composable
private fun ScenarioTileRow(
  row: ScenarioRow.Tile,
  countLabel: String,
  onToggle: () -> Unit,
) {
  Column(modifier = Modifier.clickable(onClick = onToggle)) {
    GroupCoverTile(row.covers)

    Spacer(Modifier.height(6.dp))

    Text(
      text = row.name,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onBackground,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )

    Text(
      text = countLabel,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun GroupCoverTile(covers: List<DemoBook>) {
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .aspectRatio(1f)
        .clip(RoundedCornerShape(8.dp))
        .background(MaterialTheme.colorScheme.surfaceContainer),
  ) {
    listOf(0, 2, 1)
      .filter { it < covers.size }
      .forEach { index ->
        val middle = index == 1
        val xOffset =
          when (index) {
            0 -> (-14).dp
            2 -> 14.dp
            else -> 0.dp
          }

        DemoCover(
          book = covers[index],
          modifier =
            Modifier
              .align(Alignment.Center)
              .fillMaxWidth(0.6f)
              .offset(
                x = xOffset,
                y = if (middle) 0.dp else 8.dp,
              ),
          cornerRadius = 4.dp,
          showTitle = false,
        )
      }
  }
}

@Composable
private fun ScenarioBookCell(book: DemoBook) {
  Column {
    DemoCover(book = book, modifier = Modifier.fillMaxWidth(), showTitle = false)

    Spacer(Modifier.height(6.dp))

    Text(
      text = book.title,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onBackground,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )

    Text(
      text = book.author,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun ShimmerCell() {
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .aspectRatio(1f)
        .clip(RoundedCornerShape(8.dp))
        .background(
          MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.5f),
        ),
  )
}

@Composable
internal fun SearchGridDemo() {
  val results =
    remember {
      DemoBooks.list.filter { it.title.contains("the", ignoreCase = true) }
    }

  Column(modifier = Modifier.fillMaxSize()) {
    Surface(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      shape = RoundedCornerShape(50),
      color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Outlined.Search,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        )

        Spacer(Modifier.width(12.dp))

        Text(
          text = "the",
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onBackground,
        )
      }
    }

    Text(
      text = "Ячейка несёт автора и серию, как в списке: поиск по автору опознаваем, cover-only при поиске выключен.",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      modifier = Modifier.padding(horizontal = 16.dp),
    )

    LazyVerticalGrid(
      columns = GridCells.Fixed(3),
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      items(results) { book -> SearchResultCell(book = book) }
    }
  }
}

@Composable
private fun SearchResultCell(book: DemoBook) {
  Column {
    DemoCover(book = book, modifier = Modifier.fillMaxWidth(), showTitle = false)

    Spacer(Modifier.height(6.dp))

    Text(
      text = book.title,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onBackground,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )

    Text(
      text = book.author,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    book.series?.let {
      Text(
        text = it,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.45f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private const val PREFETCH_ROWS = 10
private const val PAGE_LOAD_MS = 6000L
private const val GROUP_LOAD_MS = 500L
