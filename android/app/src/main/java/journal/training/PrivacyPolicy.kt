package journal.training

import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun PrivacyPolicyAction() {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Icon(painterResource(R.drawable.ic_privacy_info), null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.privacy_policy))
    }
    if (!open) return
    val asset = if (LocalConfiguration.current.locales[0].language == "en") "privacy-en.html" else "privacy-ru.html"
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                AndroidView(
                    factory = { context -> WebView(context).apply {
                        settings.blockNetworkLoads = true
                        settings.allowContentAccess = false
                        settings.allowFileAccess = false
                        loadUrl("file:///android_asset/$asset")
                    } },
                    onRelease = WebView::destroy,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                TextButton(onClick = { open = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        }
    }
}
