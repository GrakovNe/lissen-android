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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R

internal data class DemoGroup(
  val name: String,
  val books: List<DemoBook>,
  val staleCount: Int? = null,
)

@Composable
internal fun GroupedGridDemo(
  columns: Int,
  initialGroup: String?,
) {
  var currentGroup by
    rememberSaveable {
      mutableStateOf(initialGroup)
    }

  val groups = remember { buildGroups() }
  val activeGroup = groups.firstOrNull { it.name == currentGroup }

  if (activeGroup == null) {
    GroupTilesGrid(
      groups = groups,
      columns = columns,
      onOpen = { currentGroup = it.name },
    )
  } else {
    GroupDrillView(
      group = activeGroup,
      columns = columns,
      onBack = { currentGroup = null },
    )
  }
}

private fun buildGroups(): List<DemoGroup> {
  val books = DemoBooks.list

  return books
    .map { it.author }
    .distinct()
    .map { name ->
      val groupBooks = books.filter { it.author == name }

      if (name == "Pete Marlow") {
        DemoGroup(name = name, books = emptyList(), staleCount = 3)
      } else {
        DemoGroup(name = name, books = groupBooks)
      }
    }
}

@Composable
private fun GroupTilesGrid(
  groups: List<DemoGroup>,
  columns: Int,
  onOpen: (DemoGroup) -> Unit,
) {
  val context = LocalContext.current

  LazyVerticalGrid(
    columns = GridCells.Fixed(columns),
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    items(groups) { group ->
      val count = group.staleCount ?: group.books.size

      Column(modifier = Modifier.clickable { onOpen(group) }) {
        GroupCoverTile(group)

        Spacer(Modifier.height(6.dp))

        Text(
          text = group.name,
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onBackground,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )

        Text(
          text = context.resources.getQuantityString(R.plurals.series_books_count, count, count),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun GroupCoverTile(group: DemoGroup) {
  val covers = group.books.take(3)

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
private fun GroupDrillView(
  group: DemoGroup,
  columns: Int,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val count = group.staleCount ?: group.books.size

  Column(modifier = Modifier.fillMaxSize()) {
    Surface(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      shape = RoundedCornerShape(50),
      color = MaterialTheme.colorScheme.surfaceContainer,
      onClick = onBack,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        )

        Spacer(Modifier.width(12.dp))

        Text(
          text = group.name,
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onBackground,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )

        Spacer(Modifier.width(8.dp))

        Text(
          text = context.resources.getQuantityString(R.plurals.series_books_count, count, count),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        )
      }
    }

    if (group.books.isEmpty()) {
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Все книги группы прослушаны и скрыты фильтром «скрыть завершённые»",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
          textAlign = TextAlign.Center,
        )
      }
    } else {
      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        items(group.books) { book ->
          GroupedBookCell(book = book)
        }
      }
    }
  }
}

@Composable
internal fun GroupedBookCell(book: DemoBook) {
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
