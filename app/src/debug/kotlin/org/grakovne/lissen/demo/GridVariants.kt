package org.grakovne.lissen.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ClassicGridVariant(columns: Int) {
  DemoGrid(
    columns = columns,
    horizontalSpacing = 12.dp,
    verticalSpacing = 14.dp,
    contentPadding = 12.dp,
  ) { book ->
    Column {
      DemoCover(
        book = book,
        modifier = Modifier.fillMaxWidth(),
        showTitle = columns < 5,
        titleFontSize = if (columns <= 3) 15.sp else 12.sp,
      )

      Spacer(Modifier.height(6.dp))

      Text(
        text = book.title,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun CoversOnlyGridVariant(columns: Int) {
  val shape = RoundedCornerShape(10.dp)

  DemoGrid(
    columns = columns,
    horizontalSpacing = 10.dp,
    verticalSpacing = 10.dp,
    contentPadding = 12.dp,
  ) { book ->
    DemoCover(
      book = book,
      modifier =
        Modifier
          .fillMaxWidth()
          .shadow(elevation = 2.dp, shape = shape, clip = true),
      cornerRadius = 10.dp,
      showTitle = false,
    )
  }
}

@Composable
internal fun ProgressGridVariant() {
  val primary = MaterialTheme.colorScheme.primary

  DemoGrid(
    columns = 3,
    horizontalSpacing = 12.dp,
    verticalSpacing = 14.dp,
    contentPadding = 12.dp,
  ) { book ->
    Column {
      Box(modifier = Modifier.fillMaxWidth()) {
        DemoCover(book = book, modifier = Modifier.fillMaxWidth(), showTitle = false)

        if (book.progress > 0f) {
          Box(
            modifier =
              Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.35f)),
          ) {
            Box(
              modifier =
                Modifier
                  .fillMaxWidth(book.progress)
                  .height(4.dp)
                  .clip(RoundedCornerShape(2.dp))
                  .background(primary),
            )
          }
        }
      }

      Spacer(Modifier.height(6.dp))

      Text(
        text = book.title,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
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
}

@Composable
internal fun DenseGridVariant() {
  DemoGrid(
    columns = 6,
    horizontalSpacing = 5.dp,
    verticalSpacing = 5.dp,
    contentPadding = 8.dp,
  ) { book ->
    DemoCover(
      book = book,
      modifier = Modifier.fillMaxWidth(),
      cornerRadius = 4.dp,
      showTitle = false,
    )
  }
}

@Composable
internal fun KidsGridVariant() {
  val shape = RoundedCornerShape(28.dp)

  DemoGrid(
    columns = 2,
    horizontalSpacing = 20.dp,
    verticalSpacing = 20.dp,
    contentPadding = 20.dp,
  ) { book ->
    DemoCover(
      book = book,
      modifier =
        Modifier
          .fillMaxWidth()
          .shadow(elevation = 8.dp, shape = shape, clip = true),
      cornerRadius = 28.dp,
      showTitle = false,
    )
  }
}

@Composable
internal fun OverlayGridVariant() {
  DemoGrid(
    columns = 3,
    horizontalSpacing = 10.dp,
    verticalSpacing = 10.dp,
    contentPadding = 12.dp,
  ) { book ->
    Box(modifier = Modifier.fillMaxWidth()) {
      DemoCover(book = book, modifier = Modifier.fillMaxWidth(), cornerRadius = 10.dp, showTitle = false)

      Box(
        modifier =
          Modifier
            .matchParentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(
              Brush.verticalGradient(
                colorStops =
                  arrayOf(
                    0f to Color.Transparent,
                    0.55f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.8f),
                  ),
              ),
            ),
      )

      Text(
        text = book.title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier =
          Modifier
            .align(Alignment.BottomStart)
            .padding(8.dp),
      )
    }
  }
}

@Composable
private fun DemoGrid(
  columns: Int,
  horizontalSpacing: Dp,
  verticalSpacing: Dp,
  contentPadding: Dp,
  content: @Composable (DemoBook) -> Unit,
) {
  LazyVerticalGrid(
    columns = GridCells.Fixed(columns),
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(contentPadding),
    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
    verticalArrangement = Arrangement.spacedBy(verticalSpacing),
  ) {
    items(count = DemoBooks.list.size) { index ->
      content(DemoBooks.list[index])
    }
  }
}
