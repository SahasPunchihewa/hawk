package com.sahas.hawk.ui

import android.os.Build
import android.webkit.CookieManager
import com.sahas.hawk.data.PhotoExtractor
import com.sahas.hawk.data.MediaInfo
import org.json.JSONTokener
import org.json.JSONObject
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import android.widget.Toast
import android.webkit.WebView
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
import com.sahas.hawk.data.Browser
import com.sahas.hawk.data.DefaultQuality
import com.sahas.hawk.data.Engine
import com.sahas.hawk.data.Platform
import com.sahas.hawk.data.Settings
import com.sahas.hawk.data.ThemeMode
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(scaffoldPadding: PaddingValues, onMedia: (MediaInfo) -> Unit, onFetch: (String) -> Unit) {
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
                        TextButton(onClick = { account.signOut(); accountsVersion++ }) { Text("Sign out") }
                        FilledTonalButton(onClick = { login = account }) { Text("Open") }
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
        LoginDialog(
            account,
            onDownload = { url ->
                login = null
                accountsVersion++
                onFetch(url)
            },
            onMedia = { info ->
                login = null
                accountsVersion++
                onMedia(info)
            },
            onClose = {
                CookieManager.getInstance().flush()
                login = null
                accountsVersion++
            },
        )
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

/**
 * The site itself, inside Hawk. Signed out it is the sign-in page; signed in it is a browser with
 * a Download button that hands whatever is on screen (a video, reel or story) to the downloader.
 */
@Composable
private fun LoginDialog(
    account: Account, onDownload: (String) -> Unit, onMedia: (MediaInfo) -> Unit, onClose: () -> Unit,
) {
    // Video files the page has asked for, newest last: the fallback when the player hides its source.
    val requested = remember { java.util.Collections.synchronizedList(ArrayList<String>()) }
    val context = LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    // Read live: signing in happens inside this very dialog.
    var signedIn by remember { mutableStateOf(account.signedIn) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            signedIn = account.signedIn
        }
    }
    // Back steps through the site's pages first, and only then leaves.
    val back = { web?.takeIf { it.canGoBack() }?.goBack() ?: onClose() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close") }
                    Text(
                        if (signedIn) account.label else "Sign in to ${account.label}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (signedIn) {
                        FilledTonalButton(
                            onClick = {
                                val url = web?.url.orEmpty()
                                val path = url.substringAfter("://").substringAfter('/', "").substringBefore('#')
                                // Facebook often keeps the feed's address while a story plays on top of it.
                                val noAddress = path.isBlank() || path.startsWith("?") || path.startsWith("home")
                                val story = Regex("stor(y|ies)|highlight", RegexOption.IGNORE_CASE).containsMatchIn(url)
                                CookieManager.getInstance().flush()
                                if (!noAddress && !story) {
                                    // An ordinary video page: the downloader can offer every quality.
                                    onDownload(url)
                                } else {
                                    // Otherwise take the file the page itself is showing right now.
                                    web?.evaluateJavascript(ON_SCREEN_MEDIA) { raw ->
                                        val found = runCatching {
                                            JSONObject(JSONTokener(raw ?: "null").nextValue() as String)
                                        }.getOrNull()
                                        var media = found?.optString("u").orEmpty()
                                        var isVideo = found?.optBoolean("v") == true
                                        if (account == Account.INSTAGRAM && story) {
                                            // Instagram's player streams in pieces; ask for the real file instead,
                                            // naming what is on screen so a highlight yields just that item.
                                            val shown = found?.optJSONArray("h")
                                                ?.let { names -> List(names.length()) { names.optString(it) } }
                                                .orEmpty().filter { it.isNotBlank() }.take(12)
                                            onDownload(if (shown.isEmpty()) url else "$url#hawk=${shown.joinToString(",")}")
                                            return@evaluateJavascript
                                        }
                                        if (!media.startsWith("http") && (isVideo || story)) {
                                            synchronized(requested) { requested.lastOrNull() }?.let {
                                                media = it
                                                isVideo = true
                                            }
                                        }
                                        when {
                                            media.startsWith("http") ->
                                                onMedia(PhotoExtractor.captured(url, media, isVideo, found?.optString("p")))
                                            !noAddress -> onDownload(url)
                                            else -> Toast.makeText(
                                                context, "Open a video, reel or story first, then tap Download",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.padding(end = 8.dp),
                        ) { Text("Download") }
                    } else {
                        TextButton(onClick = onClose) { Text("Done") }
                    }
                }
                if (signedIn) {
                    Text(
                        "Open a video, reel or story, then tap Download.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            Browser.configure(this)
                            webViewClient = object : Browser.Client() {
                                override fun shouldInterceptRequest(
                                    view: WebView, request: WebResourceRequest,
                                ): WebResourceResponse? {
                                    val u = request.url
                                    if (u.path.orEmpty().endsWith(".mp4")) {
                                        // Players fetch in byte ranges; without them the address is the whole file.
                                        val whole = u.buildUpon().clearQuery().apply {
                                            for (name in u.queryParameterNames) {
                                                if (name != "bytestart" && name != "byteend") {
                                                    appendQueryParameter(name, u.getQueryParameter(name))
                                                }
                                            }
                                        }.build().toString()
                                        requested.remove(whole)
                                        requested.add(whole)
                                    }
                                    return null
                                }
                            }
                            loadUrl(if (account.signedIn) account.homeUrl else account.loginUrl)
                            web = this
                        }
                    },
                    onRelease = { web = null; it.destroy() },
                )
            }
        }
    }
}

/**
 * Finds what fills the screen: the biggest visible video, or failing that the biggest visible
 * image. Returns {v: is video, u: file address, p: poster, h: file names of the images showing};
 * u may be empty or a blob: address.
 */
private val ON_SCREEN_MEDIA = """
    (function () {
      function shown(e) {
        var r = e.getBoundingClientRect();
        var w = Math.min(r.right, innerWidth) - Math.max(r.left, 0);
        var h = Math.min(r.bottom, innerHeight) - Math.max(r.top, 0);
        return w > 0 && h > 0 ? w * h : 0;
      }
      function name(u) { return (u || '').split('?')[0].split('/').pop(); }
      var screen = innerWidth * innerHeight, video = null, va = 0, image = null, ia = 0, names = [];
      [].forEach.call(document.querySelectorAll('img'), function (i) {
        if (i.getBoundingClientRect().width > innerWidth * 0.3 && shown(i)) names.push(name(i.currentSrc || i.src));
      });
      [].forEach.call(document.querySelectorAll('video'), function (v) {
        var a = shown(v);
        if (a > va) { va = a; video = v; }
      });
      if (video && va > screen * 0.15) {
        var source = video.querySelector('source');
        if (video.poster) names.unshift(name(video.poster));
        return JSON.stringify({ v: true, u: video.currentSrc || video.src || (source && source.src) || '', p: video.poster || '', h: names });
      }
      [].forEach.call(document.querySelectorAll('img'), function (i) {
        var a = shown(i);
        if (a > ia && i.naturalWidth >= 300) { ia = a; image = i; }
      });
      if (image && ia > screen * 0.45) return JSON.stringify({ v: false, u: image.currentSrc || image.src, p: '', h: names });
      return JSON.stringify({ h: names });
    })()
""".trimIndent()
