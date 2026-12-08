package com.sahas.hawk

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sahas.hawk.data.DefaultQuality
import com.sahas.hawk.data.DownloadOption
import com.sahas.hawk.data.Downloads
import com.sahas.hawk.data.Engine
import com.sahas.hawk.data.MediaInfo
import com.sahas.hawk.data.Platform
import com.sahas.hawk.data.Settings
import com.sahas.hawk.data.extractUrl
import com.sahas.hawk.ui.HawkUi
import com.sahas.hawk.ui.theme.HawkTheme
import com.sahas.hawk.ui.theme.isDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class Tab { HOME, DOWNLOADS, SETTINGS }

sealed interface Lookup {
    data object Idle : Lookup
    data class Loading(val platform: Platform) : Lookup
    data class Found(val info: MediaInfo) : Lookup
    data class Failed(val message: String) : Lookup
}

class HawkViewModel : ViewModel() {
    var url by mutableStateOf("")
    var lookup by mutableStateOf<Lookup>(Lookup.Idle)
        private set
    var tab by mutableStateOf(Tab.HOME)

    /** Bumped per lookup so each one gets a fresh sheet; a closing sheet can't dismiss its successor. */
    var lookupId by mutableIntStateOf(0)
        private set

    private var job: Job? = null

    fun fetch(text: String = url) {
        val link = extractUrl(text)
        if (link == null) {
            lookup = Lookup.Failed("That doesn't look like a link. Paste the full address, starting with https://")
            return
        }
        url = link
        job?.cancel()
        lookupId++
        lookup = Lookup.Loading(Platform.from(link))
        job = viewModelScope.launch {
            val platform = Platform.from(link)
            val started = SystemClock.elapsedRealtime()
            val info = try {
                Engine.fetch(link).also { Settings.recordLookupMillis(platform, SystemClock.elapsedRealtime() - started) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lookup = Lookup.Failed(e.message ?: "Something went wrong")
                return@launch
            }
            // With a default quality set for this platform there is nothing to ask: start the download right away.
            val preset = DefaultQuality.pick(info, Settings.defaultQuality(info.platform))
            if (preset != null) download(info, preset) else lookup = Lookup.Found(info)
        }
    }

    /** Media that was already found some other way (picked off a page in the in-app browser). */
    fun present(info: MediaInfo) {
        job?.cancel()
        lookupId++
        val preset = DefaultQuality.pick(info, Settings.defaultQuality(info.platform))
        if (preset != null) download(info, preset) else lookup = Lookup.Found(info)
    }

    fun dismissLookup() {
        job?.cancel()
        lookup = Lookup.Idle
    }

    fun download(info: MediaInfo, option: DownloadOption) {
        Downloads.enqueue(info, option)
        lookup = Lookup.Idle
        url = ""
        tab = Tab.DOWNLOADS
    }
}

class MainActivity : ComponentActivity() {
    private val vm: HawkViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            val mode by Settings.themeMode.collectAsStateWithLifecycle()
            val dynamic by Settings.dynamicColor.collectAsStateWithLifecycle()
            val dark = isDark(mode)
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            HawkTheme(mode, dynamic) { HawkUi(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** Entry point for "Share → Hawk" from other apps, and for taps on our notifications. */
    private fun handle(intent: Intent?) {
        when {
            intent?.action == Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                vm.tab = Tab.HOME
                vm.fetch(text.orEmpty())
            }
            intent?.getBooleanExtra(EXTRA_SHOW_DOWNLOADS, false) == true -> vm.tab = Tab.DOWNLOADS
        }
    }

    companion object {
        const val EXTRA_SHOW_DOWNLOADS = "show_downloads"
    }
}
