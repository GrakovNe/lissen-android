package org.grakovne.lissen.ui.screens.settings.composable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.ui.components.timerOptionText
import org.grakovne.lissen.ui.screens.player.composable.MAX_DEFAULT_TIMER_CHAPTERS
import org.grakovne.lissen.ui.screens.player.composable.TimerComposable
import org.grakovne.lissen.viewmodel.PlaybackSettingsViewModel

@Composable
fun DefaultTimerSettingsComposable(
  viewModel: PlaybackSettingsViewModel,
  libraryType: LibraryType,
) {
  var timerExpanded by remember { mutableStateOf(false) }
  val defaultTimerOption by viewModel.defaultTimerOption.collectAsState()

  val context = LocalContext.current

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clickable { timerExpanded = true }
        .padding(horizontal = 24.dp, vertical = 12.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = stringResource(R.string.settings_screen_default_sleep_timer_title),
        style = typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.padding(bottom = 4.dp),
      )
      Text(
        text = defaultTimerOption.timerOptionText(context, libraryType),
        style = typography.bodyMedium,
        color = colorScheme.onSurfaceVariant,
      )
    }
  }

  if (timerExpanded) {
    TimerComposable(
      currentOption = defaultTimerOption,
      libraryType = libraryType,
      maxChapters = MAX_DEFAULT_TIMER_CHAPTERS,
      onOptionSelected = { viewModel.saveDefaultTimerOption(it) },
      onDismissRequest = { timerExpanded = false },
    )
  }
}
