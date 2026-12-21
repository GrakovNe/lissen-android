package org.grakovne.lissen.ui.screens.player.composable.placeholder

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.domain.SeekTime
import org.grakovne.lissen.ui.extensions.formatTime
import org.grakovne.lissen.ui.screens.player.composable.common.provideForwardIcon
import org.grakovne.lissen.ui.screens.player.composable.common.provideReplayIcon

@Composable
fun TrackControlPlaceholderComposable(
  seekTime: SeekTime,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .fillMaxWidth(),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 10.dp),
    ) {
      val sliderState = remember { SliderState() }
      val sliderColors =
        SliderDefaults.colors(
          thumbColor = colorScheme.primary,
          activeTrackColor = colorScheme.primary,
          inactiveTrackColor = colorScheme.primary.copy(alpha = 0.24f),
        )
      val sliderInteractionSource = remember { MutableInteractionSource() }
      // The thumb gets its own idle source so it keeps its round shape while dragged.
      val thumbInteractionSource = remember { MutableInteractionSource() }

      Slider(
        state = sliderState,
        onValueChange = {},
        onValueChangeFinished = {},
        colors = sliderColors,
        interactionSource = sliderInteractionSource,
        thumb = {
          SliderDefaults.Thumb(
            interactionSource = thumbInteractionSource,
            colors = sliderColors,
            thumbSize = DpSize(20.dp, 20.dp),
          )
        },
        track = {
          SliderDefaults.Track(
            sliderState = it,
            modifier = Modifier.height(4.dp),
            colors = sliderColors,
            drawStopIndicator = null,
            thumbTrackGapSize = 0.dp,
            trackInsideCornerSize = 2.dp,
          )
        },
        modifier = Modifier.fillMaxWidth(),
      )
    }

    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp),
    ) {
      Column {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .offset(y = (-4).dp)
              .padding(horizontal = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = 0.formatTime(true),
            style = typography.bodySmall,
            color = colorScheme.onBackground.copy(alpha = 0.6f),
          )
          Text(
            text = 0.formatTime(true),
            style = typography.bodySmall,
            color = colorScheme.onBackground.copy(alpha = 0.6f),
          )
        }
      }

      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .align(Alignment.BottomCenter),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = {},
          enabled = true,
        ) {
          Icon(
            imageVector = Icons.Rounded.SkipPrevious,
            contentDescription = null,
            tint = colorScheme.onBackground,
            modifier = Modifier.size(36.dp),
          )
        }

        IconButton(onClick = {}) {
          Icon(
            imageVector = provideReplayIcon(seekTime),
            contentDescription = null,
            tint = colorScheme.onBackground,
            modifier = Modifier.size(48.dp),
          )
        }

        IconButton(
          onClick = {},
          modifier = Modifier.size(72.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.PlayCircleFilled,
            contentDescription = null,
            tint = colorScheme.primary,
            modifier = Modifier.fillMaxSize(),
          )
        }

        IconButton(onClick = {}) {
          Icon(
            imageVector = provideForwardIcon(seekTime),
            contentDescription = null,
            tint = colorScheme.onBackground,
            modifier = Modifier.size(48.dp),
          )
        }

        IconButton(
          onClick = {},
          enabled = false,
        ) {
          Icon(
            imageVector = Icons.Rounded.SkipNext,
            contentDescription = null,
            tint = colorScheme.onBackground.copy(alpha = 0.3f),
            modifier = Modifier.size(36.dp),
          )
        }
      }
    }
  }
}
