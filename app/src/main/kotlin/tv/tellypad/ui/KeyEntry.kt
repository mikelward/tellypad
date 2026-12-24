package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tv.tellypad.R

/**
 * Takes a key with the TV's own keyboard, not Tellypad's, so it can be pasted from the Google TV
 * app on a phone.
 */
@Composable
fun KeyEntry(
    label: String = stringResource(R.string.tmdb_key_enter),
    initial: String = "",
    secret: Boolean = true,
    validate: (String) -> String? = { null },
    onSave: (String) -> Unit,
) {
    val key = rememberTextFieldState(initial)
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(key.text) { error = null }
    val save = {
        val value = key.text.trim().toString()
        val problem = validate(value)
        if (problem != null) {
            error = problem
        } else {
            onSave(value)
        }
    }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    Column(
        Modifier.fillMaxSize().padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, fontSize = TextSize.Display)
        BasicTextField(
            key,
            Modifier
                .fillMaxWidth()
                .focusRequester(field)
                .semantics { contentDescription = label }
                .border(3.dp, TellypadColors.Accent, RoundedCornerShape(TileCorner))
                .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                .padding(16.dp),
            textStyle = TextStyle(color = TellypadColors.Text, fontSize = TextSize.Title),
            cursorBrush = SolidColor(TellypadColors.Accent),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                if (secret) KeyboardType.Password else KeyboardType.Uri,
                ImeAction.Done,
            ),
            onKeyboardAction = { save() },
        )
        error?.let {
            Text(it, color = TellypadColors.TextSecondary, fontSize = TextSize.Body)
        }
        Text(
            stringResource(R.string.save),
            fontSize = TextSize.Heading,
            modifier = Modifier
                .selectable(TileCorner, onClick = save)
                .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}
