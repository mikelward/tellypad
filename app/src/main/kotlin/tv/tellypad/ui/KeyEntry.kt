package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
 * Takes a key or address with the TV's own keyboard, or by scanning the local-Wi-Fi QR code from a
 * phone when [phoneUrl] is available. [vpnOn] says a VPN may keep the phone from reaching it.
 */
@Composable
fun KeyEntry(
    label: String = stringResource(R.string.tmdb_key_enter),
    initial: String = "",
    secret: Boolean = true,
    phoneUrl: String? = null,
    phoneQr: QrCodeMatrix? = null,
    vpnOn: Boolean = false,
    validate: (String) -> String? = { null },
    onSave: (String) -> Unit,
) {
    val key = rememberTextFieldState(initial)
    var error by remember { mutableStateOf<String?>(null) }
    var typing by remember { mutableStateOf(false) }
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
    Row(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, fontSize = TextSize.Display)
            BasicTextField(
                key,
                Modifier
                    .fillMaxWidth()
                    .focusRequester(field)
                    .onPreviewKeyEvent {
                        if (
                            !typing &&
                            it.type == KeyEventType.KeyDown &&
                            (it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter)
                        ) {
                            typing = true
                            true
                        } else {
                            false
                        }
                    }
                    .semantics { contentDescription = label }
                    .border(3.dp, TellypadColors.Accent, RoundedCornerShape(TileCorner))
                    .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                    .padding(16.dp),
                textStyle = TextStyle(color = TellypadColors.Text, fontSize = TextSize.Title),
                cursorBrush = SolidColor(TellypadColors.Accent),
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                    showKeyboardOnFocus = typing,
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
        if (!phoneUrl.isNullOrBlank()) {
            PhoneCard(
                title = stringResource(R.string.phone_entry_title),
                description = stringResource(R.string.phone_entry_qr),
                url = phoneUrl,
                qr = phoneQr,
                vpnOn = vpnOn,
            )
        }
    }
}

/**
 * Shows a QR code and local Wi-Fi address for exporting or importing Tellypad settings from a phone.
 */
@Composable
fun TransferScreen(
    page: PhonePage,
    onDone: () -> Unit,
) {
    val done = remember { FocusRequester() }
    LaunchedEffect(Unit) { done.requestFocus() }
    Row(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.transfer_settings), fontSize = TextSize.Display)
            Text(
                stringResource(R.string.transfer_settings_instructions),
                fontSize = TextSize.Heading,
                color = TellypadColors.TextSecondary,
            )
            if (page is PhonePage.Unavailable) {
                Text(
                    stringResource(R.string.transfer_settings_no_wifi),
                    fontSize = TextSize.Body,
                    color = TellypadColors.TextSecondary,
                )
            }
            Text(
                stringResource(R.string.done),
                fontSize = TextSize.Heading,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .focusRequester(done)
                    .selectable(TileCorner, onClick = onDone)
                    .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (page is PhonePage.Showing) {
            PhoneCard(
                title = stringResource(R.string.phone_entry_title),
                description = stringResource(R.string.phone_entry_qr),
                url = page.url,
                qr = page.qr,
                vpnOn = page.vpnOn,
            )
        }
    }
}

/** One API key row shown on [PhoneKeysScreen] with its live status. */
data class PhoneKeyStatus(
    val name: String,
    val about: String,
    val status: String,
)

/**
 * Shows all optional API keys with their live status beside a single QR code so the user can open
 * one mobile web page with signup links and paste boxes for every key at once.
 */
@Composable
fun PhoneKeysScreen(
    keys: List<PhoneKeyStatus>,
    page: PhonePage,
    onDone: () -> Unit,
) {
    val done = remember { FocusRequester() }
    LaunchedEffect(Unit) { done.requestFocus() }
    Row(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.phone_keys_title), fontSize = TextSize.Display)
            Text(
                stringResource(R.string.phone_keys_instructions),
                fontSize = TextSize.Body,
                color = TellypadColors.TextSecondary,
            )
            keys.forEach { item ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(item.name, fontSize = TextSize.Body, color = TellypadColors.Text)
                        Text(item.about, fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary)
                    }
                    Text(item.status, fontSize = TextSize.Body, color = TellypadColors.Accent)
                }
            }
            if (page is PhonePage.Unavailable) {
                Text(
                    stringResource(R.string.phone_keys_no_wifi),
                    fontSize = TextSize.Body,
                    color = TellypadColors.TextSecondary,
                )
            }
            Text(
                stringResource(R.string.done),
                fontSize = TextSize.Heading,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .focusRequester(done)
                    .selectable(TileCorner, onClick = onDone)
                    .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (page is PhonePage.Showing) {
            PhoneCard(
                title = stringResource(R.string.phone_keys_qr_title),
                description = stringResource(R.string.phone_keys_qr_about),
                url = page.url,
                qr = page.qr,
                vpnOn = page.vpnOn,
            )
        }
    }
}
