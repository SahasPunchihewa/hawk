package com.sahas.hawk.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sahas.hawk.HawkViewModel
import com.sahas.hawk.Lookup
import com.sahas.hawk.Tab
import com.sahas.hawk.data.Downloads

@Composable
fun HawkUi(vm: HawkViewModel) {
    val items by Downloads.items.collectAsStateWithLifecycle()
    val activeCount = items.count { it.active }

    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(activeCount > 0) {
        if (activeCount > 0 && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavItem(vm, Tab.HOME, "Home", Icons.Rounded.Home)
                NavItem(vm, Tab.DOWNLOADS, "Downloads", Icons.Rounded.Download, badge = activeCount)
                NavItem(vm, Tab.SETTINGS, "Settings", Icons.Rounded.Tune)
            }
        },
    ) { padding ->
        AnimatedContent(
            targetState = vm.tab,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            modifier = Modifier.fillMaxSize(),
            label = "tab",
        ) { tab ->
            when (tab) {
                Tab.HOME -> HomeScreen(vm, padding)
                Tab.DOWNLOADS -> DownloadsScreen(items, padding, onBrowse = { vm.tab = Tab.HOME })
                Tab.SETTINGS -> SettingsScreen(padding, onMedia = vm::present) { vm.fetch(it) }
            }
        }
    }

    if (vm.lookup != Lookup.Idle) key(vm.lookupId) { MediaSheet(vm) }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavItem(
    vm: HawkViewModel, tab: Tab, label: String, icon: ImageVector, badge: Int = 0,
) {
    NavigationBarItem(
        selected = vm.tab == tab,
        onClick = { vm.tab = tab },
        label = { Text(label) },
        icon = {
            BadgedBox(badge = { if (badge > 0) Badge { Text("$badge") } }) {
                Icon(icon, contentDescription = null)
            }
        },
    )
}

/** Shared screen frame: status-bar-safe padding plus the screen's own gutters. */
fun screenPadding(scaffold: PaddingValues) = PaddingValues(
    start = 20.dp, end = 20.dp,
    top = scaffold.calculateTopPadding() + 16.dp,
    bottom = scaffold.calculateBottomPadding() + 24.dp,
)

/** A soft tinted tile holding a glyph — used for platform marks and list affordances. */
@Composable
fun GlyphTile(icon: ImageVector, tint: Color, modifier: Modifier = Modifier, gradient: Brush? = null) {
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .then(if (gradient != null) Modifier.background(gradient) else Modifier.background(tint.copy(alpha = 0.16f)))
            .padding(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (gradient != null) Color.White else tint)
    }
}
