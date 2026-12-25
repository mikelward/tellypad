package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.tellypad.R

/** Where to get a bug report with a phone, or why that isn't possible. */
@Composable
fun BugReportScreen(page: PhonePage, onDone: () -> Unit) {
    val done = remember { FocusRequester() }
    LaunchedEffect(Unit) { done.requestFocus() }
    Row(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.bug_report), fontSize = TextSize.Display)
            Text(stringResource(R.string.bug_report_about), color = TellypadColors.TextSecondary, fontSize = TextSize.Body)
            if (page is PhonePage.Unavailable) Text(stringResource(R.string.bug_report_unavailable), fontSize = TextSize.Body)
            Text(
                stringResource(R.string.done),
                fontSize = TextSize.Heading,
                modifier = Modifier
                    .focusRequester(done)
                    .selectable(TileCorner, onClick = onDone)
                    .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (page is PhonePage.Showing) {
            PhoneCard(stringResource(R.string.bug_report_scan), stringResource(R.string.bug_report_qr), page.url, page.qr, page.vpnOn)
        }
    }
}
