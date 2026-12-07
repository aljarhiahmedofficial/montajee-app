package com.montajee

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One finished file the user saved from the app. */
data class ProjectEntry(
    val id: String,
    val uri: String,
    val displayPath: String,
    val kind: String,
    val tool: String,
    val settings: String,
    val date: Long,
    val poster: String?,
)

/** Small JSON store in filesDir; a poster frame is written next to it for videos. */
object Projects {
    private const val FILE = "projects.json"
    private const val MAX = 80

    private fun store(ctx: Context) = File(ctx.filesDir, FILE)

    fun list(ctx: Context): List<ProjectEntry> = try {
        val f = store(ctx)
        if (!f.exists()) emptyList() else {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ProjectEntry(
                    o.optString("id"), o.optString("uri"), o.optString("displayPath"),
                    o.optString("kind"), o.optString("tool"), o.optString("settings"),
                    o.optLong("date"), o.optString("poster").ifBlank { null },
                )
            }.sortedByDescending { it.date }
        }
    } catch (e: Exception) { emptyList() }

    private fun write(ctx: Context, items: List<ProjectEntry>) {
        val arr = JSONArray()
        items.take(MAX).forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id); put("uri", e.uri); put("displayPath", e.displayPath)
                put("kind", e.kind); put("tool", e.tool); put("settings", e.settings)
                put("date", e.date); put("poster", e.poster ?: "")
            })
        }
        try { store(ctx).writeText(arr.toString()) } catch (_: Exception) {}
    }

    fun add(ctx: Context, uri: String, displayPath: String, kind: Kind, tool: String, settings: String) {
        try {
            val id = System.currentTimeMillis().toString()
            val poster = if (kind == Kind.VIDEO && uri.isNotEmpty()) posterFor(ctx, uri, id) else null
            val e = ProjectEntry(id, uri, displayPath, if (kind == Kind.VIDEO) "video" else "audio",
                tool, settings, System.currentTimeMillis(), poster)
            write(ctx, list(ctx) + e)
        } catch (_: Exception) {}
    }

    fun remove(ctx: Context, entry: ProjectEntry, deleteFile: Boolean) {
        write(ctx, list(ctx).filter { it.id != entry.id })
        entry.poster?.let { p -> try { File(p).delete() } catch (_: Exception) {} }
        if (deleteFile && entry.uri.isNotEmpty()) {
            try {
                val u = Uri.parse(entry.uri)
                when (u.scheme) {
                    "content" -> ctx.contentResolver.delete(u, null, null)
                    "file" -> u.path?.let { File(it).delete() }
                }
            } catch (_: Exception) {}
        }
    }

    private fun posterFor(ctx: Context, uri: String, id: String): String? = try {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, Uri.parse(uri))
            val bmp: Bitmap? = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (bmp == null) null else {
                val dir = File(ctx.filesDir, "posters").apply { mkdirs() }
                val f = File(dir, "p_$id.jpg")
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                bmp.recycle()
                f.absolutePath
            }
        } finally { try { r.release() } catch (_: Exception) {} }
    } catch (e: Exception) { null }

    fun dateText(ms: Long): String = try {
        SimpleDateFormat("d MMM yyyy، HH:mm", Locale("ar")).format(Date(ms))
    } catch (e: Exception) { "" }
}
