package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R

@Composable
internal fun LibraryGridItemComposable(
  title: String,
  subtitle: String?,
  showTitles: Boolean,
  testTag: String,
  onClick: () -> Unit,
  clickLabel: String = stringResource(R.string.a11y_open),
  cover: @Composable (Modifier) -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {
          if (!showTitles) contentDescription = title
        }.clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
        .testTag(testTag)
        .padding(vertical = 8.dp),
  ) {
    cover(Modifier.fillMaxWidth().aspectRatio(1f))

    if (showTitles) {
      Spacer(Modifier.height(6.dp))

      LibraryGridLabel(title, subtitle, maxLines = if (subtitle.isNullOrBlank()) 3 else 2)
    }
  }
}

@Composable
internal fun LibraryGridLabel(
  title: String,
  subtitle: String?,
  maxLines: Int,
) {
  Text(
    text = title,
    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
  )

  if (!subtitle.isNullOrBlank()) {
    Spacer(Modifier.height(2.dp))
    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
