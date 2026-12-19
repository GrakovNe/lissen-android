package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R
import org.grakovne.lissen.ui.adaptive.isWideLayout

/** Cells carry [LibraryGridItemPadding] themselves, so covers end up 16.dp apart. */
val LibraryGridSpacing = 8.dp

/** Same insets as a list row, so the ripple reaches past the cover instead of stopping at its edge. */
val LibraryGridItemPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)

@Composable
@ReadOnlyComposable
fun libraryGridColumns(): Int =
  when (isWideLayout()) {
    true -> LIBRARY_GRID_WIDE_COLUMNS
    false -> LIBRARY_GRID_COLUMNS
  }

private const val LIBRARY_GRID_COLUMNS = 3

private const val LIBRARY_GRID_WIDE_COLUMNS = 5

@Composable
fun LibraryGridItemComposable(
  title: String,
  subtitle: String?,
  testTag: String,
  onClick: () -> Unit,
  clickLabel: String = stringResource(R.string.a11y_open),
  cover: @Composable (Modifier) -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {}
        .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
        .testTag(testTag)
        .padding(LibraryGridItemPadding),
  ) {
    cover(Modifier.fillMaxWidth())

    Spacer(Modifier.height(8.dp))

    // The same caption as the recently listened carousel.
    Column(Modifier.padding(horizontal = 4.dp)) {
      LibraryGridLabel(title, subtitle)
    }
  }
}

@Composable
fun LibraryGridLabel(
  title: String,
  subtitle: String?,
) {
  Text(
    text = title,
    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
  )

  Spacer(Modifier.height(2.dp))

  if (!subtitle.isNullOrBlank()) {
    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * Lays its children out in rows of [columns] cells, spaced like the library grid. Used inside a single lazy item,
 * where the group's own item composables emit one tile after another.
 */
@Composable
fun LibraryGridRows(
  columns: Int,
  content: @Composable () -> Unit,
) {
  Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
    val gap = LibraryGridSpacing.roundToPx()
    // GridCells.Fixed hands the leftover pixels to the first columns; match it or the rows drift by 1-2 px.
    val available = constraints.maxWidth - gap * (columns - 1)
    val base = (available / columns).coerceAtLeast(0)
    val remainder = if (available > 0) available % columns else 0
    val widths = List(columns) { column -> base + if (column < remainder) 1 else 0 }
    val placeables =
      measurables.mapIndexed { index, measurable ->
        measurable.measure(Constraints.fixedWidth(widths[index % columns]))
      }
    val rows = placeables.chunked(columns)
    val heights = rows.map { row -> row.maxOf { it.height } }

    layout(constraints.maxWidth, heights.sum()) {
      var y = 0
      rows.forEachIndexed { rowIndex, row ->
        var x = 0
        row.forEachIndexed { column, placeable ->
          placeable.placeRelative(x, y)
          x += widths[column] + gap
        }
        y += heights[rowIndex]
      }
    }
  }
}
