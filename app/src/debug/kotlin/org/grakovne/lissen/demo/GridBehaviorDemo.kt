package org.grakovne.lissen.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R

internal sealed interface GridRow {
  data class Group(
    val key: String,
    val title: String,
    val bookCount: Int,
    val cover: DemoBook?,
  ) : GridRow

  data class Book(
    val book: DemoBook,
  ) : GridRow

  data class StaleEmptyGroup(
    val key: String,
  ) : GridRow
}

@Composable
internal fun GroupedGridDemo(columns: Int) {
  val context = LocalContext.current

  var expanded by
    rememberSaveable {
      mutableStateOf(setOf("author:Martha Ellison", "author:Pete Marlow"))
    }

  val rows =
    remember(expanded) {
      buildGroupedRows(expanded)
    }

  LazyVerticalGrid(
    columns = GridCells.Fixed(columns),
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    rows.forEachIndexed { index, row ->
      when (row) {
        is GridRow.Group -> {
          item(key = row.key, span = { GridItemSpan(maxLineSpan) }) {
            GroupHeaderRow(
              row = row,
              expanded = row.key in expanded,
              countLabel =
                context.resources.getQuantityString(
                  R.plurals.series_books_count,
                  row.bookCount,
                  row.bookCount,
                ),
              onToggle = {
                expanded =
                  if (row.key in expanded) {
                    expanded - row.key
                  } else {
                    expanded + row.key
                  }
              },
            )
          }
        }

        is GridRow.Book -> {
          item(key = "row_$index") { GroupedBookCell(row.book) }
        }

        is GridRow.StaleEmptyGroup -> {
          item(key = "hint_${row.key}", span = { GridItemSpan(maxLineSpan) }) {
            Text(
              text = "Все книги группы прослушаны и скрыты фильтром «скрыть завершённые»",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
              modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            )
          }
        }
      }
    }
  }
}

private fun buildGroupedRows(expanded: Set<String>): List<GridRow> {
  val books = DemoBooks.list
  val rows = mutableListOf<GridRow>()

  rows +=
    GridRow.Group(
      key = "series:Willow Park Tales",
      title = "Willow Park Tales",
      bookCount = 5,
      cover = books[0],
    )
  if ("series:Willow Park Tales" in expanded) {
    books.take(5).forEach { rows += GridRow.Book(it) }
  }

  val authorOrder = books.map { it.author }.distinct().take(7)
  authorOrder.forEach { author ->
    val key = "author:$author"
    val stale = author == "Pete Marlow"
    val groupBooks = if (stale) emptyList() else books.filter { it.author == author }

    rows +=
      GridRow.Group(
        key = key,
        title = author,
        bookCount = if (stale) 3 else groupBooks.size,
        cover = books.firstOrNull { it.author == author },
      )

    if (key in expanded) {
      when {
        groupBooks.isEmpty() -> rows += GridRow.StaleEmptyGroup(key)
        else -> groupBooks.forEach { rows += GridRow.Book(it) }
      }
    }
  }

  return rows
}

@Composable
private fun GroupHeaderRow(
  row: GridRow.Group,
  expanded: Boolean,
  countLabel: String,
  onToggle: () -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (row.cover != null) {
      DemoCover(
        book = row.cover,
        modifier = Modifier.size(44.dp),
        cornerRadius = 4.dp,
        showTitle = false,
      )
    } else {
      Box(
        modifier =
          Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
      )
    }

    Spacer(Modifier.width(14.dp))

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = row.title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )

      Text(
        text = countLabel,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      )
    }

    Icon(
      imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
    )
  }
}

@Composable
private fun GroupedBookCell(book: DemoBook) {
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

    book.series?.let {
      Text(
        text = it,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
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
