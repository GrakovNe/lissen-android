package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Vertical drag on the cover/title area; horizontal movement is left for SwipeToDismissBox. */
@Composable
fun Modifier.expansionDrag(
  state: MiniPlayerExpansionState,
  maxOffsetPx: Float,
): Modifier =
  pointerInput(state, maxOffsetPx) {
    val touchSlop = viewConfiguration.touchSlop
    var totalX = 0f
    var totalY = 0f
    var verticalDrag = false
    val velocityTracker = VelocityTracker()
    detectDragGestures(
      onDragStart = {
        totalX = 0f
        totalY = 0f
        verticalDrag = false
        velocityTracker.resetTracking()
      },
      onDrag = { change, dragAmount ->
        velocityTracker.addPointerInputChange(change)
        if (!verticalDrag) {
          totalX += dragAmount.x
          totalY += dragAmount.y
          if (abs(totalY) > touchSlop && abs(totalY) > abs(totalX)) {
            verticalDrag = true
            state.onDragStart(maxOffsetPx)
          } else {
            return@detectDragGestures
          }
        }
        change.consume()
        state.onDragBy(dragAmount.y)
      },
      onDragEnd = {
        if (verticalDrag) {
          verticalDrag = false
          state.onDragEnd(velocityTracker.calculateVelocity().y)
        }
      },
      onDragCancel = {
        if (verticalDrag) {
          verticalDrag = false
          state.onDragCancel()
        }
      },
    )
  }

internal val MINI_PLAYER_COLLAPSED_HEIGHT: Dp = 64.dp

internal fun progressForDragOffset(
  startProgress: Float,
  dragOffsetPx: Float,
  maxOffsetPx: Float,
): Float {
  if (maxOffsetPx <= 0f) return startProgress.coerceIn(0f, 1f)
  return (startProgress - dragOffsetPx / maxOffsetPx).coerceIn(0f, 1f)
}

internal fun shouldExpandOnRelease(
  progress: Float,
  velocityPxPerSec: Float,
  flingThresholdPxPerSec: Float,
): Boolean = progress >= 0.5f || velocityPxPerSec < -flingThresholdPxPerSec

internal fun fadeInAlpha(
  progress: Float,
  start: Float,
  end: Float,
): Float = if (end <= start) progress.coerceIn(0f, 1f) else ((progress - start) / (end - start)).coerceIn(0f, 1f)

internal fun fadeOutAlpha(
  progress: Float,
  start: Float,
  end: Float,
): Float = 1f - fadeInAlpha(progress, start, end)

internal fun lerpDp(
  start: Dp,
  end: Dp,
  progress: Float,
): Dp = start + (end - start) * progress.coerceIn(0f, 1f)

/** One clock for the mini player expanding into the player. Mirrors GroupRevealState. */
@Stable
class MiniPlayerExpansionState(
  private val scope: CoroutineScope,
) {
  private val animation = Animatable(0f)
  private var settleJob: Job? = null
  private var dragJob: Job? = null

  val progress: Float
    get() = animation.value

  var isDragging by mutableStateOf(false)
    private set

  var isExpanded by mutableStateOf(false)
    private set

  val isActive: Boolean
    get() = isDragging || isExpanded || animation.value > 0f

  private var dragStartProgress = 0f
  private var dragOffsetPx = 0f
  private var maxOffsetPx = 1f

  fun onDragStart(maxOffsetPx: Float) {
    settleJob?.cancel()
    dragJob?.cancel()
    isDragging = true
    dragStartProgress = animation.value
    dragOffsetPx = 0f
    this.maxOffsetPx = maxOffsetPx
  }

  fun onDragBy(deltaPx: Float) {
    if (!isDragging) return
    dragOffsetPx += deltaPx
    val target = progressForDragOffset(dragStartProgress, dragOffsetPx, maxOffsetPx)
    dragJob?.cancel()
    dragJob =
      scope.launch(start = CoroutineStart.UNDISPATCHED) {
        animation.snapTo(target)
      }
  }

  fun onDragEnd(velocityPxPerSec: Float) {
    if (!isDragging) return
    isDragging = false
    val velocity = velocityPxPerSec / maxOffsetPx
    when (shouldExpandOnRelease(animation.value, velocityPxPerSec, FLING_THRESHOLD_PX_PER_SEC)) {
      true -> animateTo(1f, velocity)
      false -> animateTo(0f, velocity)
    }
  }

  fun onDragCancel() {
    if (!isDragging) return
    isDragging = false
    animateTo(if (animation.value >= 0.5f) 1f else 0f, initialVelocity = 0f)
  }

  fun expand() = animateTo(1f, initialVelocity = 0f)

  fun collapse() = animateTo(0f, initialVelocity = 0f)

  private fun animateTo(
    target: Float,
    initialVelocity: Float,
  ) {
    isExpanded = target == 1f
    settleJob?.cancel()
    settleJob =
      scope.launch {
        animation.animateTo(target, ExpansionSpec, initialVelocity = initialVelocity)
        if (target == 0f && animation.value == 0f) isExpanded = false
      }
  }

  companion object {
    const val FLING_THRESHOLD_PX_PER_SEC = 600f
  }
}

@Composable
fun rememberMiniPlayerExpansionState(): MiniPlayerExpansionState {
  val scope = rememberCoroutineScope()
  return remember(scope) { MiniPlayerExpansionState(scope) }
}

private val ExpansionSpec = spring<Float>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)
