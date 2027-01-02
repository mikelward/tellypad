package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.core.AppChoice
import tv.tellypad.core.RemoteButtons

private val PickerTileWidth = 148.dp
private val PickerTileHeight = 84.dp

/**
 * Apps-only fuzzy + voice picker for assigning an app to a remote button shortcut.
 * Reuses Tellypad's [RemoteButtons.filterAppChoices] matcher and [Keyboard].
 */
@Composable
fun AppPickerScreen(
    title: String,
    choices: List<AppChoice>,
    query: String,
    listening: Boolean,
    onQueryChange: (String) -> Unit,
    onSpeak: () -> Unit,
    onSelect: (AppChoice) -> Unit,
) {
    val onPhone = !LocalContext.current.isTv
    var tvKeyboard by remember { mutableStateOf(false) }
    val systemKeyboard = onPhone || tvKeyboard
    val filtered = remember(query, choices) { RemoteButtons.filterAppChoices(query, choices) }
    val rowState = rememberLazyListState()
    val micButton = remember { FocusRequester() }
    val resultsRow = remember { FocusRequester() }
    val selectedKey = remember { FocusRequester() }
    val textField = remember { FocusRequester() }
    val typingFocus = if (systemKeyboard) textField else selectedKey

    BackHandler(enabled = tvKeyboard) { tvKeyboard = false }

    LaunchedEffect(systemKeyboard) {
        typingFocus.requestFocus()
    }

    LaunchedEffect(query) {
        if (filtered.isNotEmpty()) rowState.scrollToItem(0)
    }

    // After voice fills the query, jump focus to the best matching app so OK assigns it immediately.
    var wasListening by remember { mutableStateOf(false) }
    LaunchedEffect(listening, filtered.size) {
        if (wasListening && !listening && filtered.isNotEmpty()) {
            rowState.scrollToItem(0)
            resultsRow.requestFocus()
        }
        wasListening = listening
    }

    Column(Modifier.fillMaxSize().background(TellypadColors.Background)) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        ) {
            Text(title, fontSize = TextSize.Title, color = TellypadColors.Text)
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(TellypadColors.Surface, RoundedCornerShape(24.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .focusRequester(micButton)
                        .focusProperties { down = if (filtered.isNotEmpty()) resultsRow else typingFocus }
                        .selectable(18.dp, onClick = onSpeak)
                        .background(if (listening) TellypadColors.Accent else TellypadColors.Key, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_mic),
                        contentDescription = stringResource(R.string.search_by_voice),
                        tint = if (listening) TellypadColors.Background else TellypadColors.Text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (systemKeyboard) {
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = TellypadColors.Text, fontSize = TextSize.Heading),
                        cursorBrush = SolidColor(TellypadColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(textField),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    stringResource(if (listening) R.string.listening else R.string.button_shortcut_search_apps),
                                    fontSize = TextSize.Heading,
                                    color = TellypadColors.TextSecondary,
                                )
                            }
                            inner()
                        },
                    )
                } else {
                    Text(
                        text = when {
                            listening -> stringResource(R.string.listening)
                            query.isEmpty() -> stringResource(R.string.button_shortcut_search_apps)
                            else -> query
                        },
                        fontSize = TextSize.Heading,
                        color = if (query.isEmpty() || listening) TellypadColors.TextSecondary else TellypadColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            if (filtered.isEmpty()) {
                Text(
                    stringResource(R.string.button_shortcut_no_apps),
                    fontSize = TextSize.Body,
                    color = TellypadColors.TextSecondary,
                    modifier = Modifier.padding(top = 12.dp),
                )
            } else {
                LazyRow(
                    state = rowState,
                    modifier = Modifier
                        .focusRequester(resultsRow)
                        .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(end = 16.dp),
                ) {
                    items(filtered, key = { choice -> choice.key }) { choice ->
                        AppTile(
                            app = choice.app,
                            modifier = Modifier
                                .width(PickerTileWidth)
                                .height(PickerTileHeight)
                                .focusProperties {
                                    up = micButton
                                    down = typingFocus
                                },
                            regionName = choice.regionBadge ?: choice.regionName,
                            regionDescription = choice.regionName,
                            onClick = { onSelect(choice) },
                        )
                    }
                }
            }
        }
        if (!systemKeyboard) {
            Keyboard(
                selected = selectedKey,
                above = if (filtered.isNotEmpty()) resultsRow else micButton,
                onType = { onQueryChange(query + it) },
                onDelete = { if (query.isNotEmpty()) onQueryChange(query.dropLast(1)) },
                onClear = { onQueryChange("") },
                onTvKeyboard = { tvKeyboard = true },
            )
        }
    }
}
