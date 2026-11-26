package com.sahas.hawk.data

import android.content.Context
import androidx.core.content.ContextCompat
import com.sahas.hawk.DownloadService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import java.io.File
import java.util.UUID

/** The download list: live state for the UI, persisted so history survives restarts. */
object Downloads {
    val items = MutableStateFlow<List<DownloadItem>>(emptyList())

    private lateinit var app: Context
    private val file get() = File(app.filesDir, "downloads.json")

    fun init(context: Context) {
        app = context.applicationContext
        items.value = runCatching {
            val arr = JSONArray(file.readText())
            List(arr.length()) { DownloadItem.fromJson(arr.getJSONObject(it)) }.map {
                // Anything still "running" belongs to a process that no longer exists.
                if (it.active) it.copy(status = Status.FAILED, error = "Interrupted — tap retry") else it
            }
        }.getOrDefault(emptyList())
    }

    fun get(id: String) = items.value.firstOrNull { it.id == id }

    fun enqueue(info: MediaInfo, option: DownloadOption): DownloadItem {
        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = info.url,
            platform = info.platform,
            title = info.title,
            thumbnail = info.thumbnail,
            kind = option.kind,
            label = when (option.kind) {
                MediaKind.VIDEO -> if (option.title.first().isDigit()) option.title else "Best"
                else -> option.title
            },
            spec = option.spec,
            createdAt = System.currentTimeMillis(),
        )
        items.update { listOf(item) + it }
        persist()
        start(item.id)
        return item
    }

    fun retry(id: String) {
        update(id, save = true) {
            it.copy(status = Status.QUEUED, progress = 0f, error = null, stage = null, files = emptyList())
        }
        start(id)
    }

    fun cancel(id: String) {
        ContextCompat.startForegroundService(app, DownloadService.intent(app, DownloadService.ACTION_CANCEL, id))
    }

    /** Removes the entry; with [deleteFiles] the saved media is deleted from the device too. */
    fun remove(id: String, deleteFiles: Boolean) {
        val item = get(id) ?: return
        if (item.active) cancel(id)
        if (deleteFiles) Storage.delete(app, item.files)
        items.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    fun clearFinished() {
        items.update { list -> list.filter { it.active } }
        persist()
    }

    fun update(id: String, save: Boolean = false, transform: (DownloadItem) -> DownloadItem) {
        items.update { list -> list.map { if (it.id == id) transform(it) else it } }
        if (save) persist()
    }

    private fun start(id: String) {
        ContextCompat.startForegroundService(app, DownloadService.intent(app, DownloadService.ACTION_START, id))
    }

    @Synchronized
    private fun persist() {
        val arr = JSONArray(items.value.map { it.toJson() })
        runCatching { file.writeText(arr.toString()) }
    }
}
