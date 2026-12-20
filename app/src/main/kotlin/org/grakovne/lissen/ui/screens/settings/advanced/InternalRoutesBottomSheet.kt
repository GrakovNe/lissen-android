package org.grakovne.lissen.ui.screens.settings.advanced

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.ui.components.LissenModalBottomSheet
import org.grakovne.lissen.ui.screens.common.RequestLocalNetworkPermission

@Composable
fun InternalRoutesBottomSheet(
  routes: List<LocalUrl>,
  onAddRoute: (String) -> Unit,
  onDeleteRoute: (LocalUrl) -> Unit,
  onLocalNetworkAccessGranted: () -> Unit,
  onDismiss: () -> Unit,
) {
  RequestLocalNetworkPermission(onGranted = onLocalNetworkAccessGranted)

  val focusManager = LocalFocusManager.current
  val keyboardController = LocalSoftwareKeyboardController.current
  val inputFocusRequester = remember { FocusRequester() }

  var isAdding by remember { mutableStateOf(false) }
  val input = rememberTextFieldState("")

  LaunchedEffect(isAdding) {
    if (isAdding) {
      inputFocusRequester.requestFocus()
      keyboardController?.show()
    }
  }

  fun stopAdding() {
    isAdding = false
    input.clearText()
    keyboardController?.hide()
    focusManager.clearFocus()
  }

  fun submitRoute() {
    val route = input.text.toString().trim()
    if (route.isEmpty()) {
      stopAdding()
      return
    }

    onAddRoute(route)
    input.clearText()
  }

  LissenModalBottomSheet(
    containerColor = colorScheme.background,
    scrollable = false,
    onDismissRequest = {
      stopAdding()
      onDismiss()
    },
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(bottom = 16.dp)
          .padding(start = 4.dp, end = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        text = stringResource(R.string.settings_screen_internal_connection_url_title),
        style = typography.bodyLarge,
      )

      Spacer(modifier = Modifier.height(8.dp))

      AddRouteRow(
        isAdding = isAdding,
        input = input,
        focusRequester = inputFocusRequester,
        onStartAdding = { isAdding = true },
        onSubmit = { submitRoute() },
      )

      routes.forEach { route ->
        HorizontalDivider()

        RouteRow(
          route = route,
          onDelete = { onDeleteRoute(route) },
        )
      }
    }
  }
}

@Composable
private fun AddRouteRow(
  isAdding: Boolean,
  input: TextFieldState,
  focusRequester: FocusRequester,
  onStartAdding: () -> Unit,
  onSubmit: () -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .testTag("addLocalRouteRow")
        .clickable(enabled = !isAdding, onClick = onStartAdding)
        .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = stringResource(R.string.local_route_add),
        style = typography.bodyMedium,
        color = colorScheme.primary,
      )

      Spacer(modifier = Modifier.height(2.dp))

      if (isAdding) {
        BasicTextField(
          state = input,
          textStyle = typography.bodySmall.copy(color = colorScheme.onSurface),
          cursorBrush = SolidColor(colorScheme.primary),
          keyboardOptions =
            KeyboardOptions(
              keyboardType = KeyboardType.Uri,
              imeAction = ImeAction.Done,
            ),
          onKeyboardAction = KeyboardActionHandler { onSubmit() },
          modifier =
            Modifier
              .fillMaxWidth()
              .testTag("localRouteInput")
              .focusRequester(focusRequester),
          lineLimits = TextFieldLineLimits.SingleLine,
          decorator =
            object : TextFieldDecorator {
              @Composable override fun Decoration(innerTextField: @Composable () -> Unit) {
                Box {
                  if (input.text.isEmpty()) {
                    Text(
                      text = stringResource(R.string.local_route_hint),
                      style = typography.bodySmall,
                      color = colorScheme.onSurfaceVariant.copy(alpha = PLACEHOLDER_ALPHA),
                    )
                  }

                  innerTextField()
                }
              }
            },
        )
      } else {
        Text(
          text = stringResource(R.string.local_route_hint),
          style = typography.bodySmall,
          color = colorScheme.onSurfaceVariant.copy(alpha = PLACEHOLDER_ALPHA),
        )
      }
    }

    IconButton(
      onClick = { if (isAdding) onSubmit() else onStartAdding() },
      modifier = Modifier.testTag("addLocalRoute"),
    ) {
      Icon(
        imageVector = Icons.Outlined.Add,
        contentDescription = stringResource(R.string.local_route_add),
        tint = colorScheme.primary,
        modifier = Modifier.size(24.dp),
      )
    }
  }
}

@Composable
private fun RouteRow(
  route: LocalUrl,
  onDelete: () -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .testTag("localRouteRow")
        .padding(start = 12.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = route.route,
      style = typography.bodyMedium,
      color = colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier =
        Modifier
          .weight(1f)
          .padding(vertical = 14.dp),
    )

    IconButton(
      onClick = onDelete,
      modifier = Modifier.testTag("deleteLocalRoute"),
    ) {
      Icon(
        imageVector = Icons.Outlined.DeleteOutline,
        contentDescription = stringResource(R.string.a11y_delete_local_route),
        tint = colorScheme.error,
        modifier = Modifier.size(24.dp),
      )
    }
  }
}

private const val PLACEHOLDER_ALPHA = 0.55f
