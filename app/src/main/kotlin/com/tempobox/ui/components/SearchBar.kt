package com.tempobox.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction

/**
 * Toolbar entry point for list search: shown in a top bar's action slot next
 * to the existing sort menu (and layout toggles). Tapping it swaps the title
 * area for a [SearchTitleField].
 */
@Composable
fun SearchIconButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Filled.Search, contentDescription = "Search")
    }
}

/**
 * Inline search field that replaces a top bar's title while searching. Typing
 * filters the hosting list live. The trailing icon clears the text when there
 * is any, and dismisses the search (restoring the full list) once it is empty.
 */
@Composable
fun SearchTitleField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    placeholder: String = "Search",
) {
    val focusRequester = remember { FocusRequester() }
    // Not rememberSaveable: the callers' queries are not saved state, so a
    // recreated field must start from the query that filters the list.
    val state = remember { TextFieldState(query, TextRange(query.length)) }
    val sync = remember { SearchQuerySync() }
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    fun send(text: String) {
        sync.onEdit(text)
        currentOnQueryChange(text)
    }
    // Runs inside each user edit, so the caller hears about it before any
    // later input (a tab tap that closes the search) is handled.
    val reportEdits = remember {
        InputTransformation {
            val text = asCharSequence().toString()
            if (text != state.text.toString()) send(text)
        }
    }
    LaunchedEffect(query) {
        sync.onQuery(query, state.text.toString())?.let(state::setTextAndPlaceCursorAtEnd)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            state = state,
            inputTransformation = reportEdits,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyLarge
                .copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorator = { innerTextField ->
                Box {
                    if (state.text.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            },
        )
        val empty = state.text.isEmpty()
        IconButton(
            onClick = {
                if (empty) {
                    onClose()
                } else {
                    // Programmatic edits skip the input transformation.
                    state.clearText()
                    send("")
                }
            },
        ) {
            Icon(
                Icons.Filled.Close,
                contentDescription = if (empty) "Close search" else "Clear search",
            )
        }
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}
