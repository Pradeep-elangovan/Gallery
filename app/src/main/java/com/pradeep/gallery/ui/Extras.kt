package com.pradeep.gallery.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.pradeep.gallery.GalleryViewModel
import com.pradeep.gallery.data.MediaItem
import com.pradeep.gallery.data.MediaRepo
import org.osmdroid.config.Configuration
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.io.File

// ---------------------------------------------------------------- Recycle bin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(vm: GalleryViewModel, actions: MediaActions, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var trashed by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    LaunchedEffect(reload) { trashed = MediaRepo.load(ctx, trashed = true) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(selected.isEmpty()) { onBack() }

    val targets = if (selected.isEmpty()) trashed else trashed.filter { it.id in selected }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(if (selected.isEmpty()) "Recycle bin" else "${selected.size} selected") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                IconButton({ actions.restore(targets) { selected = emptySet(); reload++ } }, enabled = trashed.isNotEmpty()) {
                    Icon(Icons.Filled.RestoreFromTrash, "Restore")
                }
                IconButton({ actions.deleteForever(targets) { selected = emptySet(); reload++ } }, enabled = trashed.isNotEmpty()) {
                    Icon(Icons.Filled.DeleteForever, "Delete forever")
                }
            },
        )
        Text(
            "Deleted items stay here for 30 days. Tap an item to select; with nothing selected, actions apply to everything.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (trashed.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Recycle bin is empty") }
        } else {
            MediaGrid(
                pinned = emptyList(), rest = trashed, favorites = emptySet(), sort = SortMode.NEWEST,
                selected = selected, selecting = selected.isNotEmpty(),
                onTap = { selected = if (it.id in selected) selected - it.id else selected + it.id },
                onLongPress = { selected = selected + it.id },
            )
        }
    }
}

// ---------------------------------------------------------------- Duplicates

private fun fmtScanDate(ms: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(ms))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(vm: GalleryViewModel, actions: MediaActions, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by vm.items.collectAsStateWithLifecycle()
    val lastExact by vm.lastScanExact.collectAsStateWithLifecycle()
    val lastSimilar by vm.lastScanSimilar.collectAsStateWithLifecycle()
    var similar by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var groups by remember { mutableStateOf<List<List<MediaItem>>?>(null) }
    var scanLabel by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var job by remember { mutableStateOf<Job?>(null) }
    val last = if (similar) lastSimilar else lastExact

    fun reset() { job?.cancel(); scanning = false; groups = null; selected = emptySet() }

    fun startScan(full: Boolean) {
        job?.cancel()
        scanning = true; groups = null; progress = 0 to 0
        val mode = similar
        val prev = last
        val startedAt = System.currentTimeMillis()
        job = scope.launch {
            try {
                val cache = vm.loadHashCache()
                val pool = if (mode) items.filter { !it.isVideo } else items
                // "New only": photos that arrived after the previous scan, compared against everything remembered.
                val focus = if (full || prev == 0L) null else pool.filter { it.added > prev }.map { it.id }.toSet()
                val found = if (mode) MediaRepo.findSimilar(ctx, items, cache, focus, { a, b -> progress = a to b })
                else MediaRepo.findDuplicates(ctx, items, cache, focus) { a, b -> progress = a to b }
                vm.saveHashCache(cache)
                vm.setLastScan(mode, startedAt)
                groups = found
                // Default: keep the first (for similar: the largest file) of every group, select the rest.
                selected = found.flatMap { it.drop(1) }.map { it.id }.toSet()
                scanLabel = if (focus == null) "Whole gallery" else "${focus.size} new photos checked"
            } finally {
                scanning = false
            }
        }
    }

    BackHandler { job?.cancel(); onBack() }
    val present = remember(items) { items.map { it.id }.toSet() }
    // Items deleted after the scan disappear from the results instead of triggering a rescan.
    val shown = remember(groups, present) {
        groups?.map { g -> g.filter { it.id in present } }?.filter { it.size > 1 }
    }
    val doomed = remember(selected, items) { items.filter { it.id in selected } }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Duplicates") },
            navigationIcon = { IconButton({ job?.cancel(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!similar, { if (similar) { similar = false; reset() } }, { Text("Exact copies") })
            FilterChip(similar, { if (!similar) { similar = true; reset() } }, { Text("Similar photos") })
        }
        val g = shown
        when {
            scanning -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val (done, total) = progress
                if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    if (total > 0) "Checking $done of $total" else "Preparing…",
                    Modifier.padding(top = 12.dp),
                )
                TextButton({ reset() }) { Text("Cancel") }
            }
            g == null -> {
                // Start panel: first scan covers everything; later scans can be limited to new photos.
                val pool = if (similar) items.filter { !it.isVideo } else items
                val newCount = if (last == 0L) 0 else pool.count { it.added > last }
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                    if (last == 0L) {
                        Text("No scan yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "The first scan checks your whole gallery (${pool.size} items). Later scans can check only new photos.",
                            Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button({ startScan(true) }, Modifier.fillMaxWidth()) { Text("Scan whole gallery") }
                    } else {
                        Text("Last scan", style = MaterialTheme.typography.titleMedium)
                        Text(fmtScanDate(last), Modifier.padding(bottom = 12.dp))
                        Button({ startScan(false) }, Modifier.fillMaxWidth(), enabled = newCount > 0) {
                            Text(if (newCount > 0) "Scan new photos only ($newCount)" else "No new photos since last scan")
                        }
                        OutlinedButton({ startScan(true) }, Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Text("Scan whole gallery again")
                        }
                        Text(
                            "Photos checked before are remembered, so even a full rescan is faster than the first one.",
                            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            g.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (similar) "No similar photos found" else "No exact copies found.\nTry \"Similar photos\" for resized or re-saved copies.",
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text("$scanLabel · ${fmtScanDate(last)}", Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ groups = null }) { Text("Scan again") }
            }
            else -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$scanLabel · ${fmtScanDate(last)}", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ groups = null }) { Text("Scan again") }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(g) { group ->
                        Column {
                            Text(
                                if (similar) "${group.size} similar photos"
                                else "${group.size} copies · ${Formatter.formatFileSize(ctx, group.first().size)} each",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { m ->
                                    Box(Modifier.size(88.dp).clickable {
                                        selected = if (m.id in selected) selected - m.id else selected + m.id
                                    }) {
                                        AsyncImage(m.uri, m.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        Checkbox(m.id in selected, null, Modifier.align(Alignment.TopStart))
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${doomed.size} selected · frees ${Formatter.formatFileSize(ctx, doomed.sumOf { it.size })}",
                        Modifier.weight(1f))
                    Button({ actions.trash(doomed) { selected = emptySet() } }, enabled = doomed.isNotEmpty()) {
                        Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(6.dp)); Text("Delete")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Map

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(vm: GalleryViewModel, onOpen: (MediaItem) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val items by vm.items.collectAsStateWithLifecycle()
    var geo by remember { mutableStateOf<List<MediaRepo.GeoItem>?>(null) }
    LaunchedEffect(Unit) { geo = MediaRepo.geoTagged(ctx, items) }
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Map") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        val g = geo
        when {
            g == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Reading locations…") }
            g.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No geotagged photos") }
            else -> OsmMap(g, onOpen)
        }
    }
}

@Composable
private fun OsmMap(geo: List<MediaRepo.GeoItem>, onOpen: (MediaItem) -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = ctx.packageName
            osmdroidBasePath = File(ctx.cacheDir, "osm")
            osmdroidTileCache = File(ctx.cacheDir, "osm/tiles")
        }
        MapView(ctx).apply { setMultiTouchControls(true) }
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); map.onDetach() }
    }
    AndroidView(
        factory = { map },
        modifier = Modifier.fillMaxSize(),
        update = { m ->
            m.overlays.clear()
            val pts = geo.map { GeoPoint(it.lat, it.lon) }
            geo.forEach { g ->
                m.overlays.add(Marker(m).apply {
                    position = GeoPoint(g.lat, g.lon)
                    title = g.item.name
                    setOnMarkerClickListener { _, _ -> onOpen(g.item); true }
                })
            }
            m.post {
                if (pts.size == 1) {
                    m.controller.setZoom(13.0); m.controller.setCenter(pts[0])
                } else {
                    m.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts), false, 100)
                }
                m.invalidate()
            }
        },
    )
}
