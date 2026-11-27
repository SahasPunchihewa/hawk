package com.sahas.hawk.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import com.sahas.hawk.ui.theme.BrandBrush
import kotlin.math.exp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.sahas.hawk.HawkViewModel
import com.sahas.hawk.Lookup
import com.sahas.hawk.data.DefaultQuality
import com.sahas.hawk.data.DownloadOption
import com.sahas.hawk.data.MediaInfo
import com.sahas.hawk.data.MediaKind
import com.sahas.hawk.data.Platform
import com.sahas.hawk.data.Settings
import com.sahas.hawk.data.formatBytes
import com.sahas.hawk.data.formatDuration

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSheet(vm: HawkViewModel) {
    // Closing is deliberate only: the back button or the sheet's own Close/Cancel. Swiping down or
    // tapping outside would throw away a finished lookup, which then has to be fetched all over again.
    ModalBottomSheet(
        onDismissRequest = vm::dismissLookup,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false,
        dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true, shouldDismissOnClickOutside = false),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
        ) {
            when (val state = vm.lookup) {
                is Lookup.Loading -> LookupProgress(state.platform, onCancel = vm::dismissLookup)

                is Lookup.Failed -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Rounded.ErrorOutline, null,
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("Couldn't get that one", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = vm::dismissLookup, shape = MaterialTheme.shapes.medium) {
                            Text("Close")
                        }
                        if (vm.url.isNotBlank()) {
                            FilledTonalButton(onClick = { vm.fetch() }, shape = MaterialTheme.shapes.medium) {
                                Text("Try again")
                            }
                        }
                    }
                }

                is Lookup.Found -> Found(state.info, onClose = vm::dismissLookup) { vm.download(state.info, it) }
                Lookup.Idle -> Unit
            }
        }
    }
}

/**
 * A lookup has no real progress to report, so the bar paces itself against how long lookups for
 * this platform have recently taken: it reaches about 90% at the usual time and then creeps,
 * never claiming to be finished before the result is actually in.
 */
@Composable
private fun LookupProgress(platform: Platform, onCancel: () -> Unit) {
    val expected = remember(platform) { Settings.expectedLookupMillis(platform).toFloat() }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val elapsed = (now - start) / 1_000_000f
                progress = (1f - exp(-2.3f * elapsed / expected)).coerceIn(0f, 0.99f)
            }
        }
    }
    val percent = (progress * 100).toInt()
    val presets by Settings.defaultQualities.collectAsStateWithLifecycle()
    val preset = presets[platform]?.takeIf { platform in Settings.presetPlatforms } ?: DefaultQuality.ASK

    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "$percent%",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.fillMaxWidth().height(12.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .progressSemantics(progress),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress).clip(CircleShape).background(BrandBrush))
        }
        Spacer(Modifier.height(20.dp))
        Text(
            if (platform == Platform.OTHER) "Looking up this link…" else "Looking up this ${platform.label} link…",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                preset != DefaultQuality.ASK -> "Will download straight away · ${DefaultQuality.label(preset)}"
                percent < 35 -> "Connecting…"
                percent < 75 -> "Reading the details…"
                else -> "Finding every quality that's available…"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Found(info: MediaInfo, onClose: () -> Unit, onDownload: (DownloadOption) -> Unit) {
    val kinds = remember(info) { info.options.map { it.kind }.distinct() }
    val youtube = info.platform == Platform.YOUTUBE
    // YouTube opens on whatever was downloaded last time: same tab, same quality.
    var kind by remember(info) {
        mutableStateOf(Settings.youtubeLastKind?.takeIf { youtube && it in kinds } ?: kinds.first())
    }
    val options = remember(info, kind) { info.options.filter { it.kind == kind } }
    var selected by remember(info, kind) {
        val remembered = if (youtube) DefaultQuality.indexIn(options, Settings.youtubeLast(kind)) else null
        // With nothing remembered, start YouTube at 1080p: its top rung can be a multi-gigabyte 4K file.
        val sensible = options.indexOfFirst {
            (it.title.takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE) <= 1080
        }
        mutableIntStateOf(remembered ?: if (youtube && kind == MediaKind.VIDEO && sensible > 0) sensible else 0)
    }

    var makeDefault by remember(info) { mutableStateOf(false) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(128.dp).height(80.dp).clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                // Shows through when the site gives no thumbnail (or refuses to serve it).
                Icon(
                    info.platform.icon, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.align(Alignment.Center).size(32.dp),
                )
                AsyncImage(
                    model = info.thumbnail, contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
                )
                info.durationSec?.let {
                    Text(
                        formatDuration(it),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.7f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    info.title, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    listOfNotNull(
                        info.platform.label, info.uploader,
                        "${info.itemCount} items".takeIf { info.itemCount > 1 },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.Top)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close")
            }
        }

        if (kinds.size > 1) {
            Spacer(Modifier.height(20.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                kinds.forEachIndexed { index, k ->
                    SegmentedButton(
                        selected = kind == k,
                        onClick = { kind = k },
                        shape = SegmentedButtonDefaults.itemShape(index, kinds.size),
                        icon = {},
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(k.icon, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(k.label)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEachIndexed { index, option ->
                OptionRow(option, selected = index == selected, onClick = { selected = index })
            }
        }

        val choice = options[selected.coerceIn(options.indices)]
        if (DefaultQuality.keyFor(choice) != null && info.platform in Settings.presetPlatforms) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp).clip(MaterialTheme.shapes.small)
                    .toggleable(value = makeDefault, role = Role.Checkbox, onValueChange = { makeDefault = it })
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = makeDefault, onCheckedChange = null, modifier = Modifier.padding(10.dp))
                Column {
                    Text(
                        if (info.platform == Platform.OTHER) "Always use this quality for other sites"
                        else "Always use this quality for ${info.platform.label}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Skip this step next time. Change it in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        } else {
            Spacer(Modifier.height(16.dp))
        }
        GradientButton(
            text = when (kind) {
                MediaKind.IMAGE -> "Download ${choice.title}"
                else -> "Download ${kind.label.lowercase()} · ${choice.title}"
            },
            icon = Icons.Rounded.Download,
            onClick = {
                if (makeDefault) DefaultQuality.keyFor(choice)?.let { Settings.setDefaultQuality(info.platform, it) }
                if (youtube) Settings.rememberYoutubeChoice(choice)
                onDownload(choice)
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OptionRow(option: DownloadOption, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainerHigh,
        border = if (selected) BorderStroke(1.5.dp, colors.primary) else null,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(option.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(option.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            option.sizeBytes?.let {
                Text("≈ ${formatBytes(it)}", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(10.dp))
        }
    }
}

val MediaKind.label
    get() = when (this) {
        MediaKind.VIDEO -> "Video"
        MediaKind.AUDIO -> "Audio"
        MediaKind.IMAGE -> "Photos"
    }

val MediaKind.icon
    get() = when (this) {
        MediaKind.VIDEO -> Icons.Rounded.Videocam
        MediaKind.AUDIO -> Icons.Rounded.MusicNote
        MediaKind.IMAGE -> Icons.Rounded.Image
    }
