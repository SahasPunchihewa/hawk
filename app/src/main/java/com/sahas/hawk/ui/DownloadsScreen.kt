package com.sahas.hawk.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.sahas.hawk.data.DownloadItem
import com.sahas.hawk.data.Downloads
import com.sahas.hawk.data.Status
import com.sahas.hawk.data.formatBytes
import com.sahas.hawk.data.formatDuration

@Composable
fun DownloadsScreen(items: List<DownloadItem>, scaffoldPadding: PaddingValues, onBrowse: () -> Unit) {
    val padding = screenPadding(scaffoldPadding)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Downloads", style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                if (items.any { !it.active }) {
                    TextButton(onClick = { Downloads.clearFinished() }) { Text("Clear list") }
                }
            }
        }
        if (items.isEmpty()) {
            item(key = "empty") {
                Column(
                    Modifier.fillParentMaxHeight(0.7f).fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    GlyphTile(Icons.Rounded.Download, MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    Text("Nothing here yet", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Videos, audio and photos you save will show up here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(20.dp))
                    FilledTonalButton(onClick = onBrowse, shape = MaterialTheme.shapes.medium) { Text("Paste a link") }
                }
            }
        }
        items(items, key = { it.id }) { DownloadCard(it, Modifier.animateItem()) }
    }
}

@Composable
private fun DownloadCard(item: DownloadItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val done = item.status == Status.DONE && item.files.isNotEmpty()

    Surface(
        modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .clickable(enabled = done) { open(context, item) },
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
    ) {
        Row(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHighest)) {
                Icon(
                    item.platform.icon, contentDescription = null,
                    tint = colors.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.align(Alignment.Center).size(26.dp),
                )
                AsyncImage(
                    model = item.thumbnail?.takeIf { it.isNotBlank() } ?: item.files.firstOrNull()?.uri?.takeIf { done },
                    contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
                )
                Box(
                    Modifier.align(Alignment.BottomStart).padding(4.dp).size(22.dp)
                        .clip(CircleShape).background(Color.Black.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.kind.icon, contentDescription = item.kind.label, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                when (item.status) {
                    Status.QUEUED, Status.RUNNING -> {
                        val known = item.status == Status.RUNNING && item.progress > 0f && item.stage == null
                        if (known) {
                            LinearProgressIndicator(
                                progress = { item.progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp),
                                strokeCap = StrokeCap.Round,
                                drawStopIndicator = {},
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp), strokeCap = StrokeCap.Round)
                        }
                        Spacer(Modifier.height(6.dp))
                        Meta(
                            when {
                                item.status == Status.QUEUED -> "Waiting for a free slot…"
                                item.stage != null -> item.stage
                                else -> listOfNotNull(
                                    "${(item.progress * 100).toInt()}%",
                                    item.label,
                                    "${formatDuration(item.etaSec)} left".takeIf { item.etaSec > 0 },
                                ).joinToString(" · ")
                            },
                        )
                    }
                    Status.DONE -> Meta(
                        listOfNotNull(
                            item.platform.label, item.label,
                            item.files.sumOf { it.size }.takeIf { it > 0 }?.let(::formatBytes),
                        ).joinToString(" · "),
                    )
                    Status.FAILED -> Text(
                        item.error ?: "Download failed", style = MaterialTheme.typography.bodySmall,
                        color = colors.error, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                    Status.CANCELED -> Meta("Canceled · ${item.platform.label} · ${item.label}")
                }
            }
            when {
                item.active -> IconButton(onClick = { Downloads.cancel(item.id) }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel download")
                }
                !done -> IconButton(onClick = { Downloads.retry(item.id) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Retry download")
                }
            }
            if (!item.active) ItemMenu(item, done)
        }
    }
}

@Composable
private fun Meta(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ItemMenu(item: DownloadItem, done: Boolean) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More actions") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (done) {
                DropdownMenuItem(text = { Text("Open") }, onClick = { open = false; open(context, item) })
                DropdownMenuItem(text = { Text("Share") }, onClick = { open = false; share(context, item) })
            }
            DropdownMenuItem(
                text = { Text("Copy link") },
                onClick = {
                    open = false
                    val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clip.setPrimaryClip(ClipData.newPlainText("Link", item.url))
                },
            )
            DropdownMenuItem(
                text = { Text("Remove from list") },
                onClick = { open = false; Downloads.remove(item.id, deleteFiles = false) },
            )
            if (done) {
                DropdownMenuItem(
                    text = { Text("Delete from device", color = MaterialTheme.colorScheme.error) },
                    onClick = { open = false; Downloads.remove(item.id, deleteFiles = true) },
                )
            }
        }
    }
}

private fun open(context: Context, item: DownloadItem) {
    val file = item.files.first()
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(file.uri), file.mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    launch(context, intent)
}

private fun share(context: Context, item: DownloadItem) {
    val uris = ArrayList(item.files.map { Uri.parse(it.uri) })
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    intent.setType(item.files.first().mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    launch(context, Intent.createChooser(intent, null))
}

private fun launch(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "The file is gone or no app can open it", Toast.LENGTH_SHORT).show()
    }
}
