package org.grakovne.lissen.ui.screens.settings.advanced

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import org.grakovne.lissen.R
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.ui.screens.settings.composable.EqualizerSettingsComposable
import org.grakovne.lissen.ui.screens.settings.composable.PlaybackVolumeBoostSettingsComposable
import org.grakovne.lissen.ui.screens.settings.composable.SettingsTopAppBar
import org.grakovne.lissen.viewmodel.PlaybackSettingsViewModel

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun PlaybackPreferencesScreen(
  onBack: () -> Unit,
  navController: AppNavigationService,
) {
  val viewModel: PlaybackSettingsViewModel = hiltViewModel()

  Scaffold(
    topBar = {
      SettingsTopAppBar(
        title = stringResource(R.string.playback_preferences_title),
        onBack = onBack,
      )
    },
    modifier =
      Modifier
        .systemBarsPadding()
        .fillMaxHeight(),
  ) { innerPadding ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(innerPadding),
      verticalArrangement = Arrangement.SpaceBetween,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        PlaybackVolumeBoostSettingsComposable(viewModel)

        EqualizerSettingsComposable(viewModel)

        AdvancedSettingsNavigationItemComposable(
          title = stringResource(R.string.settings_screen_seek_time_title),
          description = stringResource(R.string.settings_screen_seek_time_hint),
          onclick = { navController.showSeekSettings() },
        )

        AdvancedSettingsNavigationItemComposable(
          title = stringResource(R.string.sleep_timer_settings_title),
          description = stringResource(R.string.sleep_timer_settings_description),
          onclick = { navController.showSleepTimerSettings() },
        )

        AudioFocusLossPolicyComposable(viewModel)
      }
    }
  }
}
