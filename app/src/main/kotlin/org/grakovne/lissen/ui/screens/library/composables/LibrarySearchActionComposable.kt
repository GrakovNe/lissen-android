package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.R

@Composable
fun LibrarySearchActionComposable(
  currentSearchToken: String,
  onSearchDismissed: () -> Unit,
  onSearchRequested: (String) -> Unit,
  autoFocus: Boolean = true,
) {
  val focusRequester = remember { FocusRequester() }
  val searchState = rememberTextFieldState(currentSearchToken)
  val lastReportedSearchText = remember { mutableStateOf(currentSearchToken) }

  // a linked search arrives pre-filled: it is read, not typed, so no focus and no keyboard
  LaunchedEffect(autoFocus) {
    if (autoFocus) {
      focusRequester.requestFocus()
    }
  }

  LaunchedEffect(searchState) {
    snapshotFlow { searchState.text.toString() }
      .collect { text ->
        if (text != lastReportedSearchText.value) {
          lastReportedSearchText.value = text
          onSearchRequested(text)
        }
      }
  }

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 4.dp, end = 8.dp)
        .height(40.dp),
  ) {
    IconButton(
      modifier = Modifier.height(36.dp),
      onClick = { onSearchDismissed() },
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
        contentDescription = stringResource(R.string.a11y_back),
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier
          .weight(1f)
          .height(36.dp)
          .background(colorScheme.surfaceContainer, RoundedCornerShape(36.dp))
          .padding(start = 16.dp, end = 4.dp),
    ) {
      BasicTextField(
        state = searchState,
        modifier =
          Modifier
            .testTag("librarySearchField")
            .weight(1f)
            .focusRequester(focusRequester),
        textStyle = typography.bodyLarge.copy(color = colorScheme.onBackground),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions =
          KeyboardOptions.Default.copy(
            imeAction = ImeAction.Search,
          ),
        decorator =
          object : TextFieldDecorator {
            @Composable override fun Decoration(innerTextField: @Composable () -> Unit) {
              if (searchState.text.isEmpty()) {
                Text(
                  text = stringResource(R.string.library_search_hint),
                  color = colorScheme.onSurfaceVariant,
                  style = typography.bodyLarge,
                )
              }
              innerTextField()
            }
          },
      )

      if (searchState.text.isNotEmpty()) {
        IconButton(
          modifier = Modifier.height(36.dp),
          onClick = { searchState.clearText() },
        ) {
          Icon(
            imageVector = Icons.Outlined.Clear,
            contentDescription = stringResource(R.string.a11y_clear),
          )
        }
      }
    }
  }
}
