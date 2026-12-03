package com.pradeep.gallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.security.MessageDigest

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String,
    val isVideo: Boolean,
    val date: Long,          // millis, date taken or added
    val size: Long,
    val bucketId: Long,
    val bucket: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    /** When the file arrived on the device (MediaStore DATE_ADDED), in millis. */
    val added: Long = 0L,
)

data class Album(val bucketId: Long, val name: String, val count: Int, val cover: MediaItem)

/** Pinned items for [scope] first (most recently pinned first), then everything else in date order. */
fun orderWithPins(items: List<MediaItem>, pins: List<Pin>, scope: String): List<MediaItem> {
    val pinnedAt = pins.filter { it.scope == scope }.associate { it.mediaId to it.pinnedAt }
    if (pinnedAt.isEmpty()) return items
    val (pinned, rest) = items.partition { it.id in pinnedAt }
    return pinned.sortedByDescending { pinnedAt[it.id] } + rest
}

fun buildAlbums(items: List<MediaItem>): List<Album> =
    items.groupBy { it.bucketId }
        .map { (id, list) -> Album(id, list.first().bucket, list.size, list.first()) }
        .sortedByDescending { it.cover.date }

object MediaRepo {

    suspend fun load(ctx: Context, trashed: Boolean = false): List<MediaItem> = withContext(Dispatchers.IO) {
        val out = ArrayList<MediaItem>()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
        )
        val selection =
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putString(
                ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaStore.Files.FileColumns.DATE_ADDED} DESC",
            )
            putInt(
                MediaStore.QUERY_ARG_MATCH_TRASHED,
                if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE,
            )
        }
        ctx.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            projection, query, null,
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_ID)
            val iBucketName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val iDur = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val video = c.getInt(iType) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val taken = c.getLong(iTaken)
                out += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    name = c.getString(iName) ?: "",
                    mime = c.getString(iMime) ?: "",
                    isVideo = video,
                    date = if (taken > 0) taken else c.getLong(iAdded) * 1000,
                    size = c.getLong(iSize),
                    bucketId = c.getLong(iBucket),
                    bucket = c.getString(iBucketName) ?: "Unknown",
                    durationMs = c.getLong(iDur),
                    width = c.getInt(iW),
                    height = c.getInt(iH),
                    added = c.getLong(iAdded) * 1000,
                )
            }
        }
        out.sortedByDescending { it.date }
    }

    /** Hashes remembered between scans, so only new photos have to be read again. */
    class HashCache(initial: List<ScanCache>) {
        private val map = initial.associateBy { it.mediaId }.toMutableMap()
        private val dirty = mutableSetOf<Long>()
        fun md5(id: Long, size: Long) = map[id]?.takeIf { it.size == size }?.md5
        fun dhash(id: Long, size: Long) = map[id]?.takeIf { it.size == size }?.dhash
        private fun entry(id: Long, size: Long) = map[id]?.takeIf { it.size == size } ?: ScanCache(id, size, null, null)
        fun putMd5(id: Long, size: Long, v: String) { map[id] = entry(id, size).copy(md5 = v); dirty += id }
        fun putDhash(id: Long, size: Long, v: Long) { map[id] = entry(id, size).copy(dhash = v); dirty += id }
        fun changed(): List<ScanCache> = dirty.mapNotNull { map[it] }
    }

    /**
     * Groups of byte-identical files. With [focus] set, only groups containing at least one of those ids are
     * returned (and only same-size candidates involving them are hashed), which makes "new photos only" scans quick.
     */
    suspend fun findDuplicates(
        ctx: Context, items: List<MediaItem>, cache: HashCache, focus: Set<Long>?,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<List<MediaItem>> = withContext(Dispatchers.IO) {
        val candidates = items.filter { it.size > 0 }
            .groupBy { it.size }
            .values.filter { g -> g.size > 1 && (focus == null || g.any { it.id in focus }) }
        val total = candidates.sumOf { it.size }
        var done = 0
        candidates
            .flatMap { sameSize ->
                sameSize.groupBy { m ->
                    coroutineContext.ensureActive()
                    val h = cache.md5(m.id, m.size) ?: md5(ctx, m.uri)?.also { cache.putMd5(m.id, m.size, it) }
                    if (++done % 10 == 0) progress(done, total)
                    h
                }.filterKeys { it != null }
                    .values.filter { g -> g.size > 1 && (focus == null || g.any { it.id in focus }) }
            }
            .sortedByDescending { it.first().size * it.size }
    }

    private fun md5(ctx: Context, uri: Uri): String? {
        return try {
            val md = MessageDigest.getInstance("MD5")
            val stream = ctx.contentResolver.openInputStream(uri) ?: return null
            stream.use { s ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Near-duplicates (resized, re-compressed, re-saved copies, bursts) via a 64-bit difference hash of a
     * small thumbnail. Photos whose hashes differ by at most [maxDistance] bits end up in the same group.
     * With [focus] set, only pairs involving at least one of those ids are compared.
     */
    suspend fun findSimilar(
        ctx: Context, items: List<MediaItem>, cache: HashCache, focus: Set<Long>?,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> }, maxDistance: Int = 5,
    ): List<List<MediaItem>> = withContext(Dispatchers.IO) {
        val photos = items.filter { !it.isVideo }
        val hashes = LongArray(photos.size)
        val ok = BooleanArray(photos.size)
        photos.forEachIndexed { i, m ->
            coroutineContext.ensureActive()
            val h = cache.dhash(m.id, m.size) ?: dHash(ctx, m.uri)?.also { cache.putDhash(m.id, m.size, it) }
            if (h != null) { hashes[i] = h; ok[i] = true }
            if (i % 10 == 0) progress(i + 1, photos.size)
        }
        val isFocus = BooleanArray(photos.size) { focus == null || photos[it].id in focus }
        val parent = IntArray(photos.size) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }
            return r
        }
        for (i in photos.indices) {
            if (!ok[i]) continue
            coroutineContext.ensureActive()
            for (j in i + 1 until photos.size) {
                if (ok[j] && (isFocus[i] || isFocus[j]) &&
                    java.lang.Long.bitCount(hashes[i] xor hashes[j]) <= maxDistance
                ) parent[find(j)] = find(i)
            }
        }
        photos.indices.filter { ok[it] }
            .groupBy { find(it) }
            .values.filter { it.size > 1 }
            .map { g -> g.map { photos[it] }.sortedByDescending { it.size } }
            .sortedByDescending { it.size }
    }

    private fun dHash(ctx: Context, uri: Uri): Long? = try {
        val thumb = ctx.contentResolver.loadThumbnail(uri, Size(96, 96), null)
        val small = Bitmap.createScaledBitmap(thumb, 9, 8, true)
        fun lum(px: Int) = ((px shr 16) and 0xFF) * 299 + ((px shr 8) and 0xFF) * 587 + (px and 0xFF) * 114
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            h = (h shl 1) or (if (lum(small.getPixel(x, y)) > lum(small.getPixel(x + 1, y))) 1L else 0L)
        }
        h
    } catch (_: Exception) {
        null
    }

    data class GeoItem(val item: MediaItem, val lat: Double, val lon: Double)

    suspend fun geoTagged(ctx: Context, items: List<MediaItem>): List<GeoItem> =
        withContext(Dispatchers.IO) {
            items.filter { !it.isVideo }.mapNotNull { item ->
                try {
                    val src = try { MediaStore.setRequireOriginal(item.uri) } catch (_: Exception) { item.uri }
                    ctx.contentResolver.openInputStream(src)?.use { s ->
                        val ll = ExifInterface(s).latLong
                        if (ll != null) GeoItem(item, ll[0], ll[1]) else null
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
}
