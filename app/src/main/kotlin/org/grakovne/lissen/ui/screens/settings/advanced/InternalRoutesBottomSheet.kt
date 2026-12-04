package org.grakovne.lissen.ui.screens.settings.advanced

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.ui.components.LissenModalBottomSheet

/**
 * The local addresses the server may be reachable on.
 *
 * There is no switch to turn this on and no order to arrange: every address listed is tried, and the
 * first one the server answers on is used. Whether the app is reachable over the local network is a
 * property of the network the phone is on, not something the listener has to manage per network.
 */
@Composable
fun InternalRoutesBottomSheet(
  routes: List<LocalUrl>,
  onAddRoute: (String) -> Unit,
  onDeleteRoute: (LocalUrl) -> Unit,
  onDismiss: () -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val keyboardController = LocalSoftwareKeyboardController.current
  val inputFocusRequester = remember { FocusRequester() }

  var isAdding by remember { mutableStateOf(false) }
  var input by remember { mutableStateOf(TextFieldValue("")) }

  LaunchedEffect(isAdding) {
    if (isAdding) {
      inputFocusRequester.requestFocus()
      keyboardController?.show()
    }
  }

  fun stopAdding() {
    isAdding = false
    input = TextFieldValue("")
    keyboardController?.hide()
    focusManager.clearFocus()
  }

  fun submitRoute() {
    val route = input.text.trim()
    if (route.isEmpty()) {
      stopAdding()
      return
    }

    onAddRoute(route)
    // stay in the field: adding an IP address and its mDNS name back to back is the common case
    input = TextFieldValue("")
  }

  LissenModalBottomSheet(
    containerColor = colorScheme.background,
    scrollable = false,
    onDismissRequest = {
      stopAdding()
      onDismiss()
    },
  ) {
    Column(modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp)) {
      Text(
        text = stringResource(R.string.settings_screen_internal_connection_url_title),
        style = typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
        textAlign = TextAlign.Center,
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
      )

      AddRouteRow(
        isAdding = isAdding,
        input = input,
        focusRequester = inputFocusRequester,
        onValueChanged = { input = it },
        onStartAdding = { isAdding = true },
        onSubmit = { submitRoute() },
      )

      if (routes.isEmpty()) {
        EmptyState()
      } else {
        HorizontalDivider()

        routes.forEach { route ->
          RouteRow(
            route = route,
            onDelete = { onDeleteRoute(route) },
          )

          HorizontalDivider()
        }
      }
    }
  }
}

@Composable
private fun AddRouteRow(
  isAdding: Boolean,
  input: TextFieldValue,
  focusRequester: FocusRequester,
  onValueChanged: (TextFieldValue) -> Unit,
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
        style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        color = colorScheme.primary,
      )

      Spacer(modifier = Modifier.height(2.dp))

      if (isAdding) {
        BasicTextField(
          value = input,
          onValueChange = onValueChanged,
          singleLine = true,
          textStyle = typography.bodySmall.copy(color = colorScheme.onSurface),
          cursorBrush = SolidColor(colorScheme.primary),
          keyboardOptions =
            KeyboardOptions(
              keyboardType = KeyboardType.Uri,
              imeAction = ImeAction.Done,
            ),
          keyboardActions = KeyboardActions(onDone = { onSubmit() }),
          modifier =
            Modifier
              .fillMaxWidth()
              .testTag("localRouteInput")
              .focusRequester(focusRequester),
          decorationBox = { inner ->
            Box {
              if (input.text.isEmpty()) {
                Text(
                  text = stringResource(R.string.local_route_hint),
                  style = typography.bodySmall,
                  color = colorScheme.onSurfaceVariant.copy(alpha = PLACEHOLDER_ALPHA),
                )
              }

              inner()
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

@Composable
private fun EmptyState() {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 28.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      text = stringResource(R.string.local_route_empty),
      style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
      color = colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )

    Spacer(modifier = Modifier.height(6.dp))

    Text(
      text = stringResource(R.string.local_route_empty_hint),
      style = typography.bodySmall,
      color = colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

private const val PLACEHOLDER_ALPHA = 0.55f
