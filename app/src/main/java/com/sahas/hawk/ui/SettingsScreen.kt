package com.sahas.hawk.ui

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sahas.hawk.data.Account
import com.sahas.hawk.data.DefaultQuality
import com.sahas.hawk.data.Engine
import com.sahas.hawk.data.Platform
import com.sahas.hawk.data.Settings
import com.sahas.hawk.data.ThemeMode
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(scaffoldPadding: PaddingValues) {
    val mode by Settings.themeMode.collectAsStateWithLifecycle()
    val dynamic by Settings.dynamicColor.collectAsStateWithLifecycle()
    val version by Engine.version.collectAsStateWithLifecycle()
    val updating by Engine.updating.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var updateNote by remember { mutableStateOf<String?>(null) }
    var login by remember { mutableStateOf<Account?>(null) }
    // Cookie state lives outside Compose; bump this to re-read it after a sign-in or sign-out.
    var accountsVersion by remember { mutableIntStateOf(0) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenPadding(scaffoldPadding)),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Section("APPEARANCE") {
            Column(Modifier.padding(16.dp)) {
                Text("Theme", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(10.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")
                    modes.forEachIndexed { index, (value, label) ->
                        SegmentedButton(
                            selected = mode == value,
                            onClick = { Settings.setTheme(value) },
                            shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        ) { Text(label) }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Divider()
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Match my wallpaper", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Use this phone's Material You colours instead of Hawk's",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = dynamic, onCheckedChange = Settings::setDynamic)
                }
            }
        }

        Section("DEFAULT QUALITY") {
            val presets by Settings.defaultQualities.collectAsStateWithLifecycle()
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphTile(Platform.YOUTUBE.icon, Color(Platform.YOUTUBE.color))
                Spacer(Modifier.width(14.dp))
                Text("YouTube", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(
                    "Asks · remembers your last choice",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
            for (platform in Settings.presetPlatforms) {
                Divider()
                val preset = presets[platform] ?: DefaultQuality.ASK
                var open by remember { mutableStateOf(false) }
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphTile(platform.icon, Color(platform.color))
                    Spacer(Modifier.width(14.dp))
                    Text(
                        if (platform == Platform.OTHER) "Other sites" else platform.label,
                        Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    )
                    Box {
                        FilledTonalButton(onClick = { open = true }) {
                            Text(DefaultQuality.label(preset))
                            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            for ((key, label) in DefaultQuality.choices) {
                                DropdownMenuItem(
                                    text = { Text(label, fontWeight = if (key == preset) FontWeight.Bold else null) },
                                    onClick = { Settings.setDefaultQuality(platform, key); open = false },
                                )
                            }
                        }
                    }
                }
            }
        }
        Text(
            "With a quality set, links from that app download straight away. If a video doesn't have that " +
                "quality, Hawk takes the closest one below.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp),
        )

        Section("ACCOUNTS") {
            Account.entries.forEachIndexed { index, account ->
                if (index > 0) Divider()
                val signedIn = remember(accountsVersion) { account.signedIn }
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val platform = Platform.valueOf(account.name)
                    GlyphTile(platform.icon, Color(platform.color))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(account.label, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (signedIn) "Signed in" else account.hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (signedIn) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (signedIn) {
                        OutlinedButton(onClick = { account.signOut(); accountsVersion++ }) { Text("Sign out") }
                    } else {
                        FilledTonalButton(onClick = { login = account }) { Text("Sign in") }
                    }
                }
            }
        }
        Text(
            "You sign in on the site itself. Hawk never sees your password — it only reuses the session on this phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp),
        )

        Section("DOWNLOAD ENGINE") {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("yt-dlp ${version?.removePrefix("yt-dlp")?.trim() ?: "…"}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        updateNote ?: "Updates itself daily. If a site suddenly stops working, update now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (updating) {
                    CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.5.dp)
                } else {
                    FilledTonalButton(onClick = {
                        scope.launch {
                            updateNote = try {
                                if (Engine.update()) "Updated to the latest version" else "Already on the latest version"
                            } catch (e: Throwable) {
                                "Update failed — check your connection"
                            }
                        }
                    }) { Text("Update") }
                }
            }
        }

        Section("WHERE FILES GO") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((what, where) in listOf("Videos" to "Movies/Hawk", "Audio" to "Music/Hawk", "Photos" to "Pictures/Hawk")) {
                    Row {
                        Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(where, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "Only download things you own or have permission to save.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }

    login?.let { account ->
        LoginDialog(account) {
            CookieManager.getInstance().flush()
            login = null
            accountsVersion++
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Text(
        title, style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
    )
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginDialog(account: Account, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close") }
                    Text(
                        "Sign in to ${account.label}", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClose) { Text("Done") }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = WebViewClient()
                            loadUrl(account.loginUrl)
                        }
                    },
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}
