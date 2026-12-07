package com.pradeep.gallery

import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pradeep.gallery.data.AlbumPin
import com.pradeep.gallery.data.Favorite
import com.pradeep.gallery.data.MediaItem
import com.pradeep.gallery.data.MediaRepo
import com.pradeep.gallery.data.Pin
import com.pradeep.gallery.data.ScanCache
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Asks the grids to bring [id] into view; [nonce] makes repeated requests for the same photo count as new. */
data class ScrollRequest(val id: Long, val nonce: Long)

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = (app as PinGalleryApp).db.dao()

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val pins: StateFlow<List<Pin>> =
        dao.pins().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val favorites: StateFlow<Set<Long>> =
        dao.favorites().map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** bucketId -> pinnedAt for albums pinned to the top of the Albums tab. */
    val albumPins: StateFlow<Map<Long, Long>> =
        dao.albumPins().map { l -> l.associate { it.bucketId to it.pinnedAt } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _stripLocation = MutableStateFlow(prefs.getBoolean("strip_location", true))
    val stripLocation: StateFlow<Boolean> = _stripLocation.asStateFlow()
    /** How many pinned items to show before collapsing; 0 means show all. */
    private val _pinnedLimit = MutableStateFlow(prefs.getInt("pinned_limit", 12))
    val pinnedLimit: StateFlow<Int> = _pinnedLimit.asStateFlow()

    private val _lastExact = MutableStateFlow(prefs.getLong("scan_exact_at", 0L))
    private val _lastSimilar = MutableStateFlow(prefs.getLong("scan_similar_at", 0L))
    /** When the last duplicate scan of each kind finished (0 = never). */
    val lastScanExact: StateFlow<Long> = _lastExact.asStateFlow()
    val lastScanSimilar: StateFlow<Long> = _lastSimilar.asStateFlow()

    fun setLastScan(similar: Boolean, at: Long) {
        if (similar) { _lastSimilar.value = at; prefs.edit().putLong("scan_similar_at", at).apply() }
        else { _lastExact.value = at; prefs.edit().putLong("scan_exact_at", at).apply() }
    }

    suspend fun loadHashCache() = MediaRepo.HashCache(dao.allScanCache())
    suspend fun saveHashCache(c: MediaRepo.HashCache) = dao.upsertScanCache(c.changed())

    fun setStripLocation(v: Boolean) { _stripLocation.value = v; prefs.edit().putBoolean("strip_location", v).apply() }
    fun setPinnedLimit(v: Int) { _pinnedLimit.value = v; prefs.edit().putInt("pinned_limit", v).apply() }

    /** A photo or video opened from another app ("Open with"); it has no MediaStore id, so id = -1. */
    private val _external = MutableStateFlow<MediaItem?>(null)
    val externalItem: StateFlow<MediaItem?> = _external.asStateFlow()

    fun openExternal(uri: Uri, mimeHint: String?) {
        val ctx = getApplication<Application>()
        var name = uri.lastPathSegment ?: "Photo"
        var size = 0L
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    size = c.getLong(1)
                }
            }
        } catch (_: Exception) {}
        val mime = ctx.contentResolver.getType(uri) ?: mimeHint ?: "image/*"
        _external.value = MediaItem(
            id = -1L, uri = uri, name = name, mime = mime, isVideo = mime.startsWith("video"),
            date = System.currentTimeMillis(), size = size, bucketId = 0L, bucket = "Opened from another app",
            durationMs = 0L, width = 0, height = 0,
        )
    }

    fun toggleAlbumPin(bucketId: Long) = viewModelScope.launch {
        if (bucketId in albumPins.value) dao.removeAlbumPin(bucketId)
        else dao.addAlbumPin(AlbumPin(bucketId, System.currentTimeMillis()))
    }

    /** [orderedIds] is the new top-to-bottom order of pins in [scope]. */
    fun reorderPins(scope: String, orderedIds: List<Long>) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        dao.addPins(orderedIds.mapIndexed { i, id -> Pin(id, scope, now + (orderedIds.size - i)) })
    }

    private val _scrollRequest = MutableStateFlow<ScrollRequest?>(null)
    val scrollRequest: StateFlow<ScrollRequest?> = _scrollRequest.asStateFlow()

    /** Called when the viewer closes, with the last photo the person was looking at. */
    fun requestScrollTo(id: Long) {
        if (id >= 0) _scrollRequest.value = ScrollRequest(id, System.nanoTime())
    }

    private var refreshJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    init {
        app.contentResolver.registerContentObserver(
            MediaStore.Files.getContentUri("external"), true, observer,
        )
    }

    /** Debounced so a burst of MediaStore changes triggers a single reload. */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            delay(300)
            _items.value = MediaRepo.load(getApplication())
            _loaded.value = true
        }
    }

    /** If every id is already pinned in [scope] this unpins them; otherwise pins the missing ones. */
    fun togglePin(ids: Collection<Long>, scope: String) = viewModelScope.launch {
        val current = pins.value.filter { it.scope == scope }.map { it.mediaId }.toSet()
        if (ids.all { it in current }) {
            dao.removePins(scope, ids.toList())
        } else {
            val now = System.currentTimeMillis()
            // Keep the selection's relative order: first id ends up first.
            dao.addPins(ids.filter { it !in current }.reversed().mapIndexed { i, id -> Pin(id, scope, now + i) })
        }
    }

    fun toggleFavorite(ids: Collection<Long>) = viewModelScope.launch {
        val current = favorites.value
        if (ids.all { it in current }) dao.removeFavorites(ids.toList())
        else dao.addFavorites(ids.map { Favorite(it) })
    }

    /** Called after the system confirmed trashing/deleting these items. */
    fun onRemoved(ids: Collection<Long>) = viewModelScope.launch {
        dao.removeAllPinsFor(ids.toList())
        dao.removeScanCache(ids.toList())
        dao.removeFavorites(ids.toList())
        refresh()
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}
