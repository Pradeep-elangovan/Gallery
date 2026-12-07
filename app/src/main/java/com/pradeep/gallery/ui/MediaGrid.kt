package com.pradeep.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import com.pradeep.gallery.ScrollRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.pradeep.gallery.data.MediaItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class SortMode(val label: String) {
    NEWEST("Newest first"), OLDEST("Oldest first"), NAME("Name"), SIZE("Largest first")
}

enum class TypeFilter(val label: String) { ALL("All"), PHOTOS("Photos"), VIDEOS("Videos") }

fun sortItems(items: List<MediaItem>, sort: SortMode): List<MediaItem> = when (sort) {
    SortMode.NEWEST -> items.sortedByDescending { it.date }
    SortMode.OLDEST -> items.sortedBy { it.date }
    SortMode.NAME -> items.sortedBy { it.name.lowercase() }
    SortMode.SIZE -> items.sortedByDescending { it.size }
}

/** Pinned items first (most recently pinned first); everything else follows in the chosen sort. */
fun splitPinned(
    items: List<MediaItem>,
    pinnedAt: Map<Long, Long>,
    sort: SortMode,
): Pair<List<MediaItem>, List<MediaItem>> {
    val sorted = sortItems(items, sort)
    val pinned = sorted.filter { it.id in pinnedAt }.sortedByDescending { pinnedAt[it.id] }
    val rest = sorted.filter { it.id !in pinnedAt }
    return pinned to rest
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")

private fun dayLabel(ms: Long): String {
    val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(dayFmt)
    }
}

fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private sealed interface Entry {
    val key: String
    data class Header(val label: String, val pin: Boolean, val reorder: Boolean = false) : Entry {
        override val key get() = "h_$label"
    }
    data class Media(val item: MediaItem, val pinned: Boolean) : Entry {
        override val key get() = (if (pinned) "p" else "m") + item.id
    }
    data class Toggle(val expanded: Boolean, val hidden: Int) : Entry {
        override val key get() = "toggle"
    }
}

@Composable
fun MediaGrid(
    pinned: List<MediaItem>,
    rest: List<MediaItem>,
    favorites: Set<Long>,
    sort: SortMode,
    selected: Set<Long>,
    selecting: Boolean,
    onTap: (MediaItem) -> Unit,
    /** Long-press starts selection; dragging afterwards calls this for every item the finger passes over. */
    onLongPress: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    pinnedLimit: Int = 0,
    onReorderPins: (() -> Unit)? = null,
    scrollRequest: ScrollRequest? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val sections = remember(rest, sort, pinned.isEmpty()) {
        when (sort) {
            SortMode.NEWEST, SortMode.OLDEST -> rest.groupBy { dayLabel(it.date) }.toList()
            else -> if (rest.isEmpty()) emptyList() else listOf((if (pinned.isEmpty()) "" else "Everything else") to rest)
        }
    }
    val collapsible = pinnedLimit > 0 && pinned.size > pinnedLimit
    val entries = remember(pinned, sections, collapsible, expanded, pinnedLimit, onReorderPins != null) {
        buildList<Entry> {
            if (pinned.isNotEmpty()) {
                add(Entry.Header("Pinned", true, onReorderPins != null && pinned.size > 1))
                val shown = if (collapsible && !expanded) pinned.take(pinnedLimit) else pinned
                shown.forEach { add(Entry.Media(it, true)) }
                if (collapsible) add(Entry.Toggle(expanded, pinned.size - pinnedLimit))
            }
            sections.forEach { (label, list) ->
                if (label.isNotEmpty()) add(Entry.Header(label, false))
                list.forEach { add(Entry.Media(it, false)) }
            }
        }
    }
    val labels = remember(entries) {
        var cur = ""
        entries.map { if (it is Entry.Header) cur = it.label; cur }
    }

    val ctx = LocalContext.current
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val currentEntries by rememberUpdatedState(entries)
    val currentLong by rememberUpdatedState(onLongPress)
    // A long-press ends with a finger-up that the thumbnail also sees as a tap; ignore that one tap so the
    // item that was just selected isn't immediately deselected again.
    val suppressTap = remember { BooleanArray(1) }

    fun hit(pos: Offset): MediaItem? {
        val info = state.layoutInfo.visibleItemsInfo.firstOrNull {
            pos.x >= it.offset.x && pos.x < it.offset.x + it.size.width &&
                pos.y >= it.offset.y && pos.y < it.offset.y + it.size.height
        } ?: return null
        return (currentEntries.getOrNull(info.index) as? Entry.Media)?.item
    }

    // When the viewer closes, bring the last photo that was viewed into view (ignore a request made before we existed).
    val initialNonce = remember { scrollRequest?.nonce }
    LaunchedEffect(scrollRequest?.nonce) {
        val req = scrollRequest ?: return@LaunchedEffect
        if (req.nonce == initialNonce) return@LaunchedEffect
        var index = currentEntries.indexOfFirst { it is Entry.Media && it.item.id == req.id }
        if (index < 0) {
            // It may be hidden in the collapsed part of the pinned section.
            if (pinned.any { it.id == req.id }) { expanded = true; return@LaunchedEffect }
            return@LaunchedEffect
        }
        val viewport = state.layoutInfo.viewportSize.height
        val visible = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        val fullyVisible = visible != null && visible.offset.y >= 0 && visible.offset.y + visible.size.height <= viewport
        if (!fullyVisible) {
            // Glide from where the person started to where they stopped, landing with the photo mid-screen.
            val cell = state.layoutInfo.visibleItemsInfo
                .firstOrNull { currentEntries.getOrNull(it.index) is Entry.Media }?.size?.height ?: 300
            state.animateScrollToItem(index, -(viewport / 2 - cell / 2))
        }
    }

    Box(modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            state = state,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        hit(off)?.let { suppressTap[0] = true; currentLong(it) }
                    },
                    onDragEnd = { suppressTap[0] = false },
                    onDragCancel = { suppressTap[0] = false },
                    onDrag = { change, _ ->
                        change.consume()
                        hit(change.position)?.let { currentLong(it) }
                        val h = state.layoutInfo.viewportSize.height
                        if (change.position.y < 120f) scope.launch { state.scrollBy(-40f) }
                        else if (change.position.y > h - 120f) scope.launch { state.scrollBy(40f) }
                    },
                )
            },
            contentPadding = contentPadding,
        ) {
            items(
                entries, key = { it.key },
                span = { e -> if (e is Entry.Media) GridItemSpan(1) else GridItemSpan(maxLineSpan) },
            ) { e ->
                when (e) {
                    is Entry.Header -> SectionHeader(e.label, e.pin, if (e.reorder) onReorderPins else null)
                    is Entry.Toggle -> TextButton({ expanded = !e.expanded }, Modifier.fillMaxWidth()) {
                        Text(if (e.expanded) "Show fewer pinned" else "Show all ${pinned.size} pinned (+${e.hidden})")
                    }
                    is Entry.Media -> Thumb(
                        e.item, pinned = e.pinned, fav = e.item.id in favorites,
                        selected = e.item.id in selected, selecting = selecting,
                        onTap = { if (!suppressTap[0]) onTap(e.item) },
                    )
                }
            }
        }
        FastScroller(state, entries.size, { i -> labels.getOrElse(i) { "" } }, Modifier.align(Alignment.CenterEnd))
    }
}

/** A draggable scroll handle with a bubble showing the date section; only visible while scrolling. */
@Composable
private fun FastScroller(state: LazyGridState, total: Int, labelAt: (Int) -> String, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var trackH by remember { mutableIntStateOf(0) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val first by remember { derivedStateOf { state.firstVisibleItemIndex } }
    val visible = total > 60 && (dragging || state.isScrollInProgress)
    val thumbH = with(LocalDensity.current) { 48.dp.roundToPx() }
    val fraction = if (total <= 1) 0f else (first.toFloat() / (total - 1)).coerceIn(0f, 1f)
    val f = if (dragging) dragFraction else fraction

    Box(modifier.fillMaxHeight().width(56.dp).onSizeChanged { trackH = it.height }) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd)) {
            Row(
                Modifier.offset { IntOffset(0, (f * (trackH - thumbH).coerceAtLeast(1)).toInt()) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dragging) {
                    val label = labelAt(first)
                    if (label.isNotEmpty()) {
                        Text(
                            label, color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Box(
                    Modifier.padding(end = 2.dp).size(width = 22.dp, height = 48.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
                        .pointerInput(total, trackH) {
                            detectDragGestures(
                                onDragStart = { dragging = true; dragFraction = fraction },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val travel = (trackH - thumbH).coerceAtLeast(1)
                                    dragFraction = (dragFraction + amount.y / travel).coerceIn(0f, 1f)
                                    scope.launch { state.scrollToItem((dragFraction * (total - 1)).toInt()) }
                                },
                            )
                        },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String, pinIcon: Boolean = false, onReorder: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pinIcon) {
            Icon(Icons.Filled.PushPin, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = if (pinIcon) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (onReorder != null) TextButton(onReorder) { Text("Reorder") }
    }
}

@Composable
fun Thumb(
    item: MediaItem,
    pinned: Boolean,
    fav: Boolean,
    selected: Boolean,
    selecting: Boolean,
    onTap: () -> Unit,
) {
    val ctx = LocalContext.current
    val request = remember(item.uri) { ImageRequest.Builder(ctx).data(item.uri).size(256).crossfade(false).build() }
    Box(
        Modifier
            .aspectRatio(1f)
            .padding(1.dp)
            .clickable(onClick = onTap),
    ) {
        AsyncImage(
            model = request,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
        )
        if (selected) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                    .border(3.dp, MaterialTheme.colorScheme.primary),
            )
        }
        if (selecting) {
            Icon(
                if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                null,
                tint = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp)
                    .background(if (selected) Color.White else Color.Black.copy(alpha = 0.25f), CircleShape),
            )
        }
        if (pinned) {
            Icon(
                Icons.Filled.PushPin, "Pinned", tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape).padding(3.dp),
            )
        }
        if (fav) {
            Icon(
                Icons.Filled.Favorite, "Favorite", tint = Color(0xFFFF5A7A),
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(16.dp),
            )
        }
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(12.dp), tint = Color.White)
                Text(fmtDuration(item.durationMs), color = Color.White, fontSize = 10.sp)
            }
        }
    }
}
