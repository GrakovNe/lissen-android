package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * One clock for the group opened in the grid. Its header and its books are separate lazy items,
 * both drawn from [progress], so they open and close as a single piece.
 * A closing group stays in [collapsingGroupId] until it has shrunk away.
 */
@Stable
class GroupRevealState(
  private val scope: CoroutineScope,
) {
  private val animation = Animatable(1f)
  private var toggleJob: Job? = null

  val progress: Float
    get() = animation.value

  var collapsingGroupId by mutableStateOf<String?>(null)
    private set

  /** Call before the group is toggled in the view model. */
  fun onToggle(
    groupId: String,
    wasExpanded: Boolean,
  ) {
    when (wasExpanded) {
      true -> collapse(groupId)
      false -> expand(groupId)
    }
  }

  fun collapse(groupId: String?) {
    collapsingGroupId = groupId ?: return
    // A running animation holds the Animatable's mutator; cancel it or the next one waits it out.
    toggleJob?.cancel()
    toggleJob =
      scope.launch {
        animation.animateTo(0f, RevealSpec)
        if (collapsingGroupId == groupId) collapsingGroupId = null
      }
  }

  /** Drops a closing group at once, for changes that rebuild the whole library. */
  fun reset() {
    // Only a closing animation is in flight while the group is still marked as collapsing.
    if (collapsingGroupId != null) toggleJob?.cancel()
    collapsingGroupId = null
  }

  private fun expand(groupId: String) {
    // Tapped again while closing: open back up from where it is instead of starting over.
    val reopening = collapsingGroupId == groupId
    collapsingGroupId = null
    // The closing animation must not run on: it would hold the mutator and keep shrinking the stack.
    toggleJob?.cancel()
    toggleJob =
      scope.launch(start = CoroutineStart.UNDISPATCHED) {
        if (!reopening) animation.snapTo(0f)
        // Dropping the closing velocity keeps a re-opened stack from dipping before it rises.
        animation.animateTo(1f, RevealSpec, initialVelocity = 0f)
      }
  }
}

@Composable
fun rememberGroupRevealState(): GroupRevealState {
  val scope = rememberCoroutineScope()
  return remember(scope) { GroupRevealState(scope) }
}

/** Shows [GroupRevealState.progress] of the content's height, from the top, and fades with it. */
fun Modifier.reveal(state: GroupRevealState?): Modifier =
  fillMaxWidth()
    .clipToBounds()
    .layout { measurable, constraints ->
      val placeable = measurable.measure(constraints)
      val height = (placeable.height * (state?.progress ?: 1f)).roundToInt()
      layout(placeable.width, height) { placeable.place(0, 0) }
    }.graphicsLayer { alpha = state?.progress ?: 1f }

// The spring AnimatedVisibility uses when a list group opens or closes.
private val RevealSpec = spring<Float>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)
